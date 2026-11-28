import { useEffect, useState } from "preact/hooks";
import { api, type Reference, type ShootingSession, type TechniqueSession } from "../api";
import { NetChart } from "../components/NetChart";
import { TopBar } from "../components/TopBar";
import { deltaClass, fmtDate, shotLabel, signed } from "../lib";

/** Two sessions side by side, older first, with the change between them. */
export function Compare({ kind, a, b }: { kind: "shooting" | "technique"; a: number; b: number }) {
  return kind === "shooting" ? <CompareShooting a={a} b={b} /> : <CompareTechnique a={a} b={b} />;
}

function useBoth<T extends { createdAt: number }>(load: (id: number) => Promise<T>, a: number, b: number) {
  const [pair, setPair] = useState<[T, T] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    Promise.all([load(a), load(b)]).then(([x, y]) => setPair(x.createdAt <= y.createdAt ? [x, y] : [y, x]), (e) => setError(e.message));
  }, [a, b]);
  return { pair, error };
}

function Row({ label, before, after, digits = 0, suffix = "", higherIsBetter = true, neutral = false }: {
  label: string;
  before: number | null | undefined;
  after: number | null | undefined;
  digits?: number;
  suffix?: string;
  higherIsBetter?: boolean;
  neutral?: boolean;
}) {
  if (before == null && after == null) return null;
  const f = (v: number | null | undefined) => (v == null ? "–" : `${v.toFixed(digits)}${suffix}`);
  const d = before != null && after != null ? after - before : null;
  const cls = d == null || neutral ? "" : deltaClass(higherIsBetter ? d : -d, digits ? 0.2 : 0.5);
  return (
    <>
      <span>{label}</span>
      <span class="v">{f(before)}</span>
      <span class="v">{f(after)}</span>
      <span class={`d ${cls}`}>{d == null ? "" : signed(d, digits)}</span>
    </>
  );
}

const Header = () => (
  <>
    <span />
    <span class="h">Before</span><span class="h">After</span><span class="h">Change</span>
  </>
);

function CompareShooting({ a, b }: { a: number; b: number }) {
  const { pair, error } = useBoth<ShootingSession>(api.session, a, b);
  if (error) return <><TopBar title="Compare" back="#/progress" /><p class="error">{error}</p></>;
  if (!pair) return <><TopBar title="Compare" back="#/progress" /><div class="spinner" /></>;
  const [x, y] = pair;
  const pct = (s: ShootingSession) => (s.goals != null && s.shots ? (s.goals * 100) / s.shots : null);
  return (
    <>
      <TopBar title="Compare sessions" back="#/progress" />
      <p class="hint" style={{ marginTop: 0, marginBottom: 12 }}>Before: {fmtDate(x.createdAt)} · After: {fmtDate(y.createdAt)}</p>
      <div class="card">
        <div class="cmp">
          <Header />
          <Row label="Scored" before={pct(x)} after={pct(y)} suffix="%" />
          <Row label="Shots" before={x.shots} after={y.shots} neutral />
          <Row label="Goals" before={x.goals} after={y.goals} />
          <Row label="Posts / bar" before={x.posts} after={y.posts} neutral />
          <Row label="Misses" before={x.misses} after={y.misses} higherIsBetter={false} />
          <Row label="Avg speed" before={x.avgMph} after={y.avgMph} suffix=" mph" />
          <Row label="Top speed" before={x.maxMph} after={y.maxMph} suffix=" mph" />
        </div>
      </div>
      {[x, y].some((s) => s.result?.shots.some((q) => q.netXIn != null)) && (
        <div class="card">
          <h3>Where the shots went</h3>
          <div class="tag">Before</div>
          <NetChart shots={x.result?.shots ?? []} widthIn={x.setup.net.width_in} heightIn={x.setup.net.height_in} />
          <div class="tag" style={{ marginTop: 14, color: "var(--ice)" }}>After</div>
          <NetChart shots={y.result?.shots ?? []} widthIn={y.setup.net.width_in} heightIn={y.setup.net.height_in} />
        </div>
      )}
      <div class="actions">
        <a class="btn secondary" href={`#/session/${x.id}`}>Open before</a>
        <a class="btn secondary" href={`#/session/${y.id}`}>Open after</a>
      </div>
    </>
  );
}

function CompareTechnique({ a, b }: { a: number; b: number }) {
  const { pair, error } = useBoth<TechniqueSession>(api.technique, a, b);
  const [ref, setRef] = useState<Reference | null>(null);
  useEffect(() => { api.reference().then(setRef, () => {}); }, []);
  if (error) return <><TopBar title="Compare" back="#/progress" /><p class="error">{error}</p></>;
  if (!pair || !ref) return <><TopBar title="Compare" back="#/progress" /><div class="spinner" /></>;
  const [x, y] = pair;
  return (
    <>
      <TopBar title="Compare checks" back="#/progress" />
      <p class="hint" style={{ marginTop: 0, marginBottom: 12 }}>
        Before: {fmtDate(x.createdAt)} ({shotLabel(x.shotType)}) · After: {fmtDate(y.createdAt)} ({shotLabel(y.shotType)})
      </p>
      {x.shotType !== y.shotType && <div class="notice">These are different shot types, so scores aren't directly comparable.</div>}
      {x.mode !== y.mode && <div class="notice">One check used the AI coach and the other body angles only, which score differently.</div>}
      <div class="card">
        <div class="cmp">
          <Header />
          <Row label="Overall" before={x.overall} after={y.overall} digits={1} />
          {ref.categories.map((c) => <Row label={c.label} before={x.categories[c.key]} after={y.categories[c.key]} digits={1} />)}
        </div>
      </div>
      <div class="card">
        <h3>Body angles</h3>
        <div class="cmp">
          <Header />
          {ref.metrics.map((m) => {
            const v1 = x.result?.pose?.metrics[m.key];
            const v2 = y.result?.pose?.metrics[m.key];
            const pctMetric = m.key === "weight_shift";
            return (
              <Row label={m.label} before={v1 == null ? v1 : pctMetric ? v1 * 100 : v1} after={v2 == null ? v2 : pctMetric ? v2 * 100 : v2}
                digits={m.key === "stance_width" ? 1 : 0} suffix={pctMetric ? "%" : m.key === "stance_width" ? "×" : "°"} neutral />
            );
          })}
        </div>
        <p class="hint">Whether a change in angle is good depends on the target range; open each check to see it.</p>
      </div>
      <div class="actions">
        <a class="btn secondary" href={`#/technique/${x.id}`}>Open before</a>
        <a class="btn secondary" href={`#/technique/${y.id}`}>Open after</a>
      </div>
    </>
  );
}
