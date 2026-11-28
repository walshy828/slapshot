/** A score out of 10 as a ring, as on the Android app's report. */
export function ScoreRing({ score, color, size = 104 }: { score: number; color: string; size?: number }) {
  const r = 42;
  const c = 2 * Math.PI * r;
  const f = Math.max(0, Math.min(1, score / 10));
  return (
    <svg width={size} height={size} viewBox="0 0 100 100" role="img" aria-label={`${score.toFixed(1)} out of 10`}>
      <circle cx="50" cy="50" r={r} fill="none" stroke="var(--card-2)" stroke-width="9" />
      <circle cx="50" cy="50" r={r} fill="none" stroke={color} stroke-width="9" stroke-linecap="round"
        stroke-dasharray={`${c * f} ${c}`} transform="rotate(-90 50 50)" />
      <text x="50" y="48" text-anchor="middle" dominant-baseline="central" fill="var(--text)" font-size="26" font-weight="800">{score.toFixed(1)}</text>
      <text x="50" y="70" text-anchor="middle" fill="var(--muted)" font-size="11">/ 10</text>
    </svg>
  );
}

/** One series over sessions, oldest on the left. `max` fixes the top of the scale. */
export function LineChart({ values, max, min = 0, color = "var(--ice)", format = (v: number) => v.toFixed(1) }: {
  values: number[];
  max?: number;
  min?: number;
  color?: string;
  format?: (v: number) => string;
}) {
  if (values.length === 0) return null;
  const W = 320;
  const H = 120;
  const pad = 10;
  const top = max ?? Math.max(...values) * 1.1;
  const span = Math.max(1e-6, top - min);
  const x = (i: number) => (values.length === 1 ? W / 2 : pad + (i * (W - 2 * pad)) / (values.length - 1));
  const y = (v: number) => H - pad - ((v - min) / span) * (H - 2 * pad);
  const pts = values.map((v, i) => `${x(i)},${y(v)}`).join(" ");
  const last = values[values.length - 1];
  return (
    <svg viewBox={`0 0 ${W} ${H}`} style={{ width: "100%", display: "block", margin: "6px 0" }} role="img"
      aria-label={`Latest ${format(last)}, over ${values.length} sessions`}>
      {[0.25, 0.5, 0.75].map((f) => <line x1={0} x2={W} y1={pad + f * (H - 2 * pad)} y2={pad + f * (H - 2 * pad)} stroke="var(--line)" stroke-width="1" />)}
      <polyline points={pts} fill="none" stroke={color} stroke-width="3" stroke-linejoin="round" stroke-linecap="round" />
      {values.map((v, i) => <circle cx={x(i)} cy={y(v)} r={i === values.length - 1 ? 5 : 3.5} fill={color} />)}
    </svg>
  );
}
