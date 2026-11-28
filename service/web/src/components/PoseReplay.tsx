import { useEffect, useRef, useState } from "preact/hooks";
import type { PoseTrack, Reference, Shoots, ShotType } from "../api";

const SKELETON = "#39ff88";
const FRONT = "#ffc94d";
const BACK = "#4dc3ff";

/** MediaPipe landmark pairs drawn as bones (shoulders, arms, trunk, legs and feet). */
const BONES: [number, number][] = [
  [11, 12], [11, 13], [13, 15], [12, 14], [14, 16], [11, 23], [12, 24], [23, 24],
  [23, 25], [25, 27], [27, 31], [24, 26], [26, 28], [28, 32],
];

/** A left shot carries the stick on the left, so the right leg is the front (target-side) leg. */
const legs = (shoots: Shoots) =>
  shoots === "LEFT" ? { front: [24, 26, 28], back: [23, 25, 27] } : { front: [23, 25, 27], back: [24, 26, 28] };

/** The frame shown at a time: the last one at or before it. */
function frameAt(track: PoseTrack, ms: number) {
  const f = track.frames;
  if (!f.length) return null;
  let lo = 0;
  let hi = f.length - 1;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if (f[mid].t <= ms) lo = mid;
    else hi = mid - 1;
  }
  return f[lo];
}

/**
 * The clip with the tracked skeleton and knee bends drawn on top, as in the Android app, plus live bars comparing
 * each knee with its target range for this shot type.
 */
export function PoseReplay({ src, track, shoots, shotType, ref_ }: {
  src: string;
  track: PoseTrack;
  shoots: Shoots;
  shotType: ShotType;
  ref_: Reference | null;
}) {
  const video = useRef<HTMLVideoElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [skeleton, setSkeleton] = useState(true);
  const [speed, setSpeed] = useState(1);
  const [knees, setKnees] = useState<{ front: number; back: number }>({ front: -1, back: -1 });
  const [error, setError] = useState(false);
  const { front, back } = legs(shoots);

  useEffect(() => {
    let raf = 0;
    let lastT = -1;
    const draw = () => {
      raf = requestAnimationFrame(draw);
      const v = video.current;
      const c = canvas.current;
      if (!v || !c) return;
      const ms = v.currentTime * 1000;
      const w = c.clientWidth;
      const h = c.clientHeight;
      const dpr = devicePixelRatio || 1;
      if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) {
        c.width = Math.round(w * dpr);
        c.height = Math.round(h * dpr);
        lastT = -1;
      }
      if (ms === lastT && !v.seeking) return;
      lastT = ms;
      const ctx = c.getContext("2d")!;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, w, h);
      const f = frameAt(track, ms);
      setKnees((k) => (f && (k.front !== f.frontKnee || k.back !== f.backKnee) ? { front: f.frontKnee, back: f.backKnee } : k));
      if (!skeleton || !f || f.xy.length < 66) return;
      const pt = (i: number): [number, number] | null => {
        const x = f.xy[i * 2];
        const y = f.xy[i * 2 + 1];
        return x < 0 || y < 0 ? null : [(x / 1000) * w, (y / 1000) * h];
      };
      const stroke = Math.max(3, w / 120);
      ctx.lineCap = "round";
      ctx.lineWidth = stroke;
      for (const [a, b] of BONES) {
        const pa = pt(a);
        const pb = pt(b);
        if (!pa || !pb) continue;
        ctx.strokeStyle = front.includes(a) && front.includes(b) ? FRONT : back.includes(a) && back.includes(b) ? BACK : SKELETON;
        ctx.beginPath();
        ctx.moveTo(pa[0], pa[1]);
        ctx.lineTo(pb[0], pb[1]);
        ctx.stroke();
      }
      ctx.fillStyle = "#fff";
      for (let i = 11; i <= 32; i++) {
        const p = pt(i);
        if (p) {
          ctx.beginPath();
          ctx.arc(p[0], p[1], stroke * 0.8, 0, Math.PI * 2);
          ctx.fill();
        }
      }
      ctx.font = `700 ${Math.max(13, w / 26)}px -apple-system, system-ui, sans-serif`;
      ctx.shadowColor = "#000";
      ctx.shadowBlur = 4;
      const label = (joint: number, deg: number, color: string) => {
        const p = pt(joint);
        if (!p || deg < 0) return;
        ctx.fillStyle = color;
        ctx.fillText(`${deg}°`, p[0] + stroke * 2, p[1]);
      };
      label(front[1], f.frontKnee, FRONT);
      label(back[1], f.backKnee, BACK);
      ctx.shadowBlur = 0;
    };
    raf = requestAnimationFrame(draw);
    return () => cancelAnimationFrame(raf);
  }, [track, skeleton, shoots]);

  const setRate = (r: number) => {
    setSpeed(r);
    if (video.current) video.current.playbackRate = r;
  };
  const jump = (ms: number) => {
    const v = video.current;
    if (!v) return;
    v.currentTime = Math.max(0, ms / 1000);
    v.play().catch(() => {});
  };

  const range = (key: string) => ref_?.metrics.find((m) => m.key === key)?.ranges[shotType];
  const aspect = Math.min(3, Math.max(0.3, track.aspect || 16 / 9));

  return (
    <div>
      {/* Sized to the video's shape so the 0-1 landmark coordinates land on the picture. */}
      <div class="frame" style={{ aspectRatio: String(aspect), width: `min(100%, ${70 * aspect}vh)`, margin: "0 auto", touchAction: "auto" }}>
        <video
          ref={video} src={src} playsInline muted loop controls preload="metadata" onError={() => setError(true)}
          style={{ width: "100%", height: "100%", display: "block", objectFit: "fill" }}
        />
        <canvas ref={canvas} style={{ position: "absolute", inset: 0, width: "100%", height: "100%", pointerEvents: "none" }} />
      </div>
      {error && <p class="error">This browser couldn't play the replay.</p>}
      <p class="hint">
        <span style={{ color: FRONT }}>Yellow</span> = front leg, <span style={{ color: BACK }}>blue</span> = back leg. Numbers are
        knee bend (0° = straight).
      </p>

      <div style={{ marginTop: 10 }}>
        <KneeBar label="Front knee bend" value={knees.front} color={FRONT} target={range("front_knee_release")} when="at release" />
        <KneeBar label="Back knee bend" value={knees.back} color={BACK} target={range("back_knee_load")} when="while loading" />
      </div>

      <div class="scroll-x">
        <button class={`chip ${skeleton ? "on" : ""}`} onClick={() => setSkeleton(!skeleton)}>Skeleton</button>
        {[1, 0.5, 0.25].map((r) => <button class={`chip ${speed === r ? "on" : ""}`} onClick={() => setRate(r)}>{r === 1 ? "1×" : `${r}×`}</button>)}
        {track.shots.map((s, i) => <button class="chip" onClick={() => jump(s.loadMs)}>Shot {i + 1}</button>)}
      </div>
    </div>
  );
}

/** Live value against its target band; the band is the range that counts at the moment named by `when`. */
function KneeBar({ label, value, color, target, when }: { label: string; value: number; color: string; target?: [number, number]; when: string }) {
  const max = 110;
  const pos = (v: number) => `${Math.max(0, Math.min(100, (v / max) * 100))}%`;
  const inRange = target && value >= target[0] && value <= target[1];
  return (
    <div class="bar-row" style={{ marginBottom: 10 }}>
      <div class="top">
        <span>{label}</span>
        <b style={{ color: value < 0 ? "var(--muted)" : inRange ? "var(--goal)" : color }}>{value < 0 ? "–" : `${value}°`}</b>
      </div>
      <div class="bar">
        {target && <div class="band" style={{ left: pos(target[0]), width: `calc(${pos(target[1])} - ${pos(target[0])})` }} />}
        {value >= 0 && <div class="mark" style={{ left: pos(value), background: color }} />}
      </div>
      {target && <div class="hint" style={{ marginTop: 2 }}>Target {target[0]}–{target[1]}° {when}</div>}
    </div>
  );
}
