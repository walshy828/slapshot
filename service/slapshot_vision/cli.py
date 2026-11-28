"""Command line: analyse a clip, or render the synthetic test clip.

    python -m slapshot_vision.cli analyze clip.mp4 --out results/
    python -m slapshot_vision.cli synth demo.mp4
"""
from __future__ import annotations

import argparse
import json
import os

import cv2

from . import pipeline, synth


def main() -> None:
    ap = argparse.ArgumentParser(prog="slapshot_vision")
    sub = ap.add_subparsers(dest="cmd", required=True)

    a = sub.add_parser("analyze", help="track shots in a behind-the-shooter clip")
    a.add_argument("video")
    a.add_argument("--out", default=".", help="folder for <name>.json and <name>.png")
    a.add_argument("--corners", help="net corners, 8 normalized numbers TL TR BR BL; detected if omitted")
    a.add_argument("--fov", type=float, default=66.0, help="field of view along the long side, degrees")
    a.add_argument("--focal-px", type=float)
    a.add_argument("--capture-fps", type=float, help="real capture rate for slow-motion files")
    a.add_argument("--impacts-ms", help="comma-separated times impact sounds were heard")

    s = sub.add_parser("synth", help="render a test clip with five known shots")
    s.add_argument("video")
    s.add_argument("--fps", type=float, default=120.0)

    args = ap.parse_args()
    if args.cmd == "synth":
        synth.render(args.video, synth.make_camera(), synth.default_shots(), fps=args.fps)
        print(f"wrote {args.video}")
        return

    impacts = [float(x) for x in args.impacts_ms.split(",")] if args.impacts_ms else None
    result, background = pipeline.analyze(
        args.video, corners=args.corners, fov_long_deg=args.fov, focal_px=args.focal_px, capture_fps=args.capture_fps, impacts_ms=impacts
    )
    os.makedirs(args.out, exist_ok=True)
    stem = os.path.join(args.out, os.path.splitext(os.path.basename(args.video))[0])
    with open(stem + ".json", "w") as f:
        json.dump(result, f, indent=1)
    cv2.imwrite(stem + ".png", pipeline.annotate(background, result))

    for w in result["warnings"]:
        print("warning:", w)
    for sh in result["shots"]:
        where = sh["zone"] or sh["miss"]
        flag = "  (close call)" if sh["close_call"] else ""
        print(
            f"#{sh['index']} {sh['release_ms'] / 1000:6.2f}s  {sh['outcome']:<8} {where:<16} "
            f"{sh['speed_mph']:5.1f} mph ±{sh['speed_sigma_mph']:.1f}  "
            f"x {sh['net_x_in']:.1f} in, y {sh['net_y_in']:.1f} in ±{sh['net_sigma_in']:.1f}{flag}"
        )
    print(f"wrote {stem}.json and {stem}.png")


if __name__ == "__main__":
    main()
