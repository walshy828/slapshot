/** A score out of 10 as the big report ring: a 270° gauge, as on the Android app. */
export function ScoreRing({ score, color, size = 112 }: { score: number; color: string; size?: number }) {
  return <Ring value={score / 10} label={score.toFixed(1)} caption="/ 10" color={color} size={size} stroke={9} />;
}

/** 270° gauge with a label in the middle, open at the bottom like a speedometer. `stroke` is in 0-100 viewBox units. */
export function Ring({ value, label, caption, color, size = 56, stroke = 10 }: {
  value: number; label: string; caption?: string; color: string; size?: number; stroke?: number;
}) {
  const r = 50 - stroke / 2 - 1;
  const c = 2 * Math.PI * r;
  const arc = c * 0.75;
  const f = Math.max(0, Math.min(1, value));
  return (
    <svg class="ring" width={size} height={size} viewBox="0 0 100 100" role="img" aria-label={caption ? `${label} ${caption}` : label}>
      <circle cx="50" cy="50" r={r} fill="none" stroke="var(--track)" stroke-width={stroke}
        stroke-dasharray={`${arc} ${c}`} transform="rotate(135 50 50)" stroke-linecap="round" />
      <circle cx="50" cy="50" r={r} fill="none" stroke={color} stroke-width={stroke}
        stroke-dasharray={`${arc * f} ${c}`} transform="rotate(135 50 50)" stroke-linecap="round" class="ring-fill" />
      <text x="50" y={caption ? 47 : 52} text-anchor="middle" dominant-baseline="central" fill="var(--text)"
        font-size={label.length > 3 ? 27 : 32} font-weight="800" class="board">{label}</text>
      {caption && <text x="50" y="71" text-anchor="middle" fill="var(--muted)" font-size="12" font-weight="600">{caption}</text>}
    </svg>
  );
}

/** One series over sessions, oldest on the left, with a soft fill and the latest value called out. */
export function LineChart({ values, max, min = 0, color = "var(--ice)", format = (v: number) => v.toFixed(1), best }: {
  values: number[];
  max?: number;
  min?: number;
  color?: string;
  format?: (v: number) => string;
  /** Draw a dashed line at the best value. */
  best?: boolean;
}) {
  if (values.length === 0) return null;
  const W = 320;
  const H = 130;
  const padX = 12;
  const padTop = 22;
  const padBottom = 10;
  const top = max ?? Math.max(...values) * 1.1;
  const span = Math.max(1e-6, top - min);
  const x = (i: number) => (values.length === 1 ? W / 2 : padX + (i * (W - 2 * padX)) / (values.length - 1));
  const y = (v: number) => H - padBottom - ((v - min) / span) * (H - padTop - padBottom);
  const pts = values.map((v, i) => `${x(i)},${y(v)}`).join(" ");
  const last = values[values.length - 1];
  const hi = Math.max(...values);
  const id = `g${Math.round(Math.random() * 1e9)}`;
  return (
    <svg viewBox={`0 0 ${W} ${H}`} class="linechart" role="img" aria-label={`Latest ${format(last)}, over ${values.length} sessions`}>
      <defs>
        <linearGradient id={id} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color={color} stop-opacity="0.32" />
          <stop offset="1" stop-color={color} stop-opacity="0" />
        </linearGradient>
      </defs>
      {[0.25, 0.5, 0.75].map((f) => {
        const yy = padTop + f * (H - padTop - padBottom);
        return <line x1={0} x2={W} y1={yy} y2={yy} stroke="var(--line)" stroke-width="1" stroke-dasharray="2 4" />;
      })}
      {best && values.length > 1 && <line x1={padX} x2={W - padX} y1={y(hi)} y2={y(hi)} stroke="var(--gold)" stroke-width="1" stroke-dasharray="5 4" opacity="0.7" />}
      {values.length > 1 && <polygon points={`${x(0)},${H - padBottom} ${pts} ${x(values.length - 1)},${H - padBottom}`} fill={`url(#${id})`} />}
      <polyline points={pts} fill="none" stroke={color} stroke-width="3" stroke-linejoin="round" stroke-linecap="round" />
      {values.map((v, i) => <circle cx={x(i)} cy={y(v)} r={i === values.length - 1 ? 5.5 : 3} fill={i === values.length - 1 ? color : "var(--card)"} stroke={color} stroke-width="2" />)}
      <text x={Math.min(W - 4, Math.max(4, x(values.length - 1)))} y={y(last) - 11} text-anchor={values.length === 1 ? "middle" : "end"} fill="var(--text)" font-size="13" font-weight="800" class="board">
        {format(last)}
      </text>
    </svg>
  );
}

/** Small inline trend for stat tiles. */
export function Spark({ values, color = "var(--ice)" }: { values: number[]; color?: string }) {
  if (values.length < 2) return null;
  const W = 80;
  const H = 24;
  const lo = Math.min(...values);
  const hi = Math.max(...values);
  const span = Math.max(1e-6, hi - lo);
  const pts = values.map((v, i) => `${(i * W) / (values.length - 1)},${H - 3 - ((v - lo) / span) * (H - 6)}`).join(" ");
  return (
    <svg viewBox={`0 0 ${W} ${H}`} class="spark" aria-hidden="true">
      <polyline points={pts} fill="none" stroke={color} stroke-width="2" stroke-linejoin="round" stroke-linecap="round" />
    </svg>
  );
}
