import type { Shot } from "../api";
import { callClass } from "../lib";

const COLOR = { goal: "#2fbf71", iron: "#f5a524", miss: "#e5484d", unknown: "#8a94a3" };

/**
 * The net face from the shooter's side, with every placed shot on it and the goals counted in each third. Same
 * layout as the Android app's chart: room for misses either side and above, scaled to this net.
 */
export function NetChart({ shots, widthIn, heightIn, target }: {
  shots: Shot[];
  widthIn: number;
  heightIn: number;
  /** Target zone to outline: left, top (down from the crossbar), right, bottom, in inches. */
  target?: [number, number, number, number] | null;
}) {
  const w = widthIn;
  const h = heightIn;
  const minX = (-w * 5) / 12;
  const maxX = (w * 17) / 12;
  const top = h * 1.5;
  const W = maxX - minX;
  // SVG units are inches; y runs down from `top` inches above the floor.
  const x = (inch: number) => Math.min(maxX - 2, Math.max(minX + 2, inch)) - minX;
  const y = (up: number) => top - Math.min(top - 2, Math.max(0, up));
  const placed = shots.filter((s) => s.netXIn != null && s.netYIn != null);
  const dot = Math.max(w, h) / 34;

  const counts: { col: number; row: number; n: number }[] = [];
  for (let col = 0; col < 3; col++)
    for (let row = 0; row < 3; row++) {
      const n = placed.filter(
        (s) => s.call === "GOAL" && clamp(Math.floor(s.netXIn! / (w / 3))) === col && clamp(Math.floor(s.netYIn! / (h / 3))) === row,
      ).length;
      if (n) counts.push({ col, row, n });
    }

  return (
    <div>
      <svg viewBox={`0 0 ${W} ${top}`} style={{ width: "100%", display: "block" }} role="img" aria-label="Where the shots went">
        <line x1={0} y1={y(0)} x2={W} y2={y(0)} stroke="#93a5c2" stroke-width={0.6} />
        {[1 / 3, 2 / 3].map((f) => (
          <>
            <line x1={x(w * f)} y1={y(0)} x2={x(w * f)} y2={y(h)} stroke="#22385a" stroke-width={0.5} />
            <line x1={x(0)} y1={y(h * f)} x2={x(w)} y2={y(h * f)} stroke="#22385a" stroke-width={0.5} />
          </>
        ))}
        {counts.map(({ col, row, n }) => (
          <text x={x((col + 0.5) * (w / 3))} y={y(h - (row + 0.5) * (h / 3))} fill="rgba(147,165,194,0.35)" font-size={h / 5}
            font-weight="800" text-anchor="middle" dominant-baseline="central">{n}</text>
        ))}
        {target && !(target[0] <= 0 && target[1] <= 0 && target[2] >= w && target[3] >= h) && (
          <rect x={x(target[0])} y={y(h - target[1])} width={x(target[2]) - x(target[0])} height={y(h - target[3]) - y(h - target[1])}
            fill="rgba(47,191,113,0.12)" stroke="#2fbf71" stroke-width={0.6} stroke-dasharray="2 1.5" />
        )}
        <path d={`M${x(0)},${y(0)} L${x(0)},${y(h)} L${x(w)},${y(h)} L${x(w)},${y(0)}`} fill="none" stroke="#ff4d5a"
          stroke-width={Math.max(1.5, w / 40)} stroke-linecap="round" stroke-linejoin="round" />
        {placed.map((s) => {
          const c = COLOR[callClass(s.call)];
          const cx = x(s.netXIn!);
          const cy = y(h - s.netYIn!);
          return s.closeCall ? (
            <circle cx={cx} cy={cy} r={dot} fill="none" stroke={c} stroke-width={dot / 3} />
          ) : (
            <circle cx={cx} cy={cy} r={dot} fill={c} stroke="rgba(255,255,255,0.9)" stroke-width={dot / 5} />
          );
        })}
      </svg>
      <div class="legend">
        <span><i style={{ background: COLOR.goal }} />Goal</span>
        <span><i style={{ background: COLOR.iron }} />Post / bar</span>
        <span><i style={{ background: COLOR.miss }} />Miss</span>
        <span><i style={{ border: "2px solid var(--muted)", background: "transparent" }} />Close call</span>
        {target && <span><i style={{ border: "2px dashed #2fbf71", background: "transparent" }} />Target</span>}
      </div>
    </div>
  );
}

const clamp = (v: number) => Math.min(2, Math.max(0, v));
