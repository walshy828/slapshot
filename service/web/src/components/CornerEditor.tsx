import { useRef, useState } from "preact/hooks";

/** Four draggable corners (TL TR BR BL, normalized 0-1) over a still, with the net's thirds drawn between them. */
export function CornerEditor({ src, width, height, corners, onChange }: {
  src: string;
  width: number;
  height: number;
  corners: number[];
  onChange: (c: number[]) => void;
}) {
  const box = useRef<HTMLDivElement>(null);
  const [dragging, setDragging] = useState<number | null>(null);
  const pts = [0, 1, 2, 3].map((i) => [corners[i * 2] * width, corners[i * 2 + 1] * height]);

  const toNorm = (e: PointerEvent) => {
    const r = box.current!.getBoundingClientRect();
    return [Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)), Math.min(1, Math.max(0, (e.clientY - r.top) / r.height))];
  };

  const down = (e: PointerEvent) => {
    // Grab the nearest corner, so a fingertip doesn't have to land exactly on the dot.
    const [x, y] = toNorm(e);
    let best = 0;
    let bestD = Infinity;
    for (let i = 0; i < 4; i++) {
      const d = Math.hypot((corners[i * 2] - x) * width, (corners[i * 2 + 1] - y) * height);
      if (d < bestD) { best = i; bestD = d; }
    }
    const r = box.current!.getBoundingClientRect();
    if (bestD * (r.width / width) > 60) return; // too far from any corner
    (e.currentTarget as Element).setPointerCapture(e.pointerId);
    setDragging(best);
    e.preventDefault();
  };

  const move = (e: PointerEvent) => {
    if (dragging === null) return;
    const [x, y] = toNorm(e);
    const next = corners.slice();
    next[dragging * 2] = x;
    next[dragging * 2 + 1] = y;
    onChange(next);
  };

  // Thirds of the opening, interpolated along the edges (close enough to the true perspective for a guide).
  const lerp = (a: number[], b: number[], f: number) => [a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f];
  const [tl, tr, br, bl] = pts;
  const grid = [1 / 3, 2 / 3].flatMap((f) => [
    [lerp(tl, tr, f), lerp(bl, br, f)],
    [lerp(tl, bl, f), lerp(tr, br, f)],
  ]);
  const r = Math.max(width, height) / 55;

  return (
    <div class="frame" ref={box} onPointerDown={down} onPointerMove={move} onPointerUp={() => setDragging(null)} onPointerCancel={() => setDragging(null)}>
      <img src={src} alt="A frame from your clip" />
      <svg viewBox={`0 0 ${width} ${height}`} preserveAspectRatio="none">
        <polygon points={pts.map((p) => p.join(",")).join(" ")} fill="rgba(255,77,90,0.12)" stroke="#ff4d5a" stroke-width={r / 3} />
        {grid.map(([a, b]) => <line x1={a[0]} y1={a[1]} x2={b[0]} y2={b[1]} stroke="rgba(255,77,90,0.5)" stroke-width={r / 6} />)}
        {pts.map((p, i) => <circle class="handle" cx={p[0]} cy={p[1]} r={dragging === i ? r * 1.4 : r} />)}
      </svg>
    </div>
  );
}
