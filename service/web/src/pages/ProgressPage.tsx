import { useEffect, useState } from "preact/hooks";
import { api, type Player, type Progress, type Reference, type ShotType } from "../api";
import { LineChart } from "../components/Charts";
import { NetChart } from "../components/NetChart";
import { TopBar } from "../components/TopBar";
import { activePlayerId, deltaClass, mph, shotLabel, SHOT_TYPES, signed, TREND_LABEL, trendClass, trendOf } from "../lib";

export function ProgressPage() {
  const [player, setPlayer] = useState<Player | null>(null);
  const [p, setP] = useState<Progress | null>(null);
  const [ref, setRef] = useState<Reference | null>(null);
  const [tab, setTab] = useState<"shooting" | "technique">(() => (sessionStorage.getItem("slapshot.progressTab") as any) || "shooting");
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const id = activePlayerId();
    if (!id) return setError("Choose a player on the home screen first.");
    api.player(id).then(setPlayer, (e) => setError(e.message));
    api.progress(id).then(setP, (e) => setError(e.message));
    api.reference().then(setRef, () => {});
  }, []);

  const choose = (t: "shooting" | "technique") => {
    sessionStorage.setItem("slapshot.progressTab", t);
    setTab(t);
  };

  const heading = player ? `${player.name}'s progress` : "Progress";
  if (error) return <><TopBar title="Progress" back="#/" /><p class="error">{error}</p></>;
  if (!p || !player) return <><TopBar title={heading} back="#/" /><div class="spinner" /></>;

  return (
    <>
      <TopBar title={heading} back="#/" />
      <div class="seg">
        <button class={tab === "shooting" ? "on" : ""} onClick={() => choose("shooting")}>Shooting</button>
        <button class={tab === "technique" ? "on" : ""} onClick={() => choose("technique")}>Technique</button>
      </div>
      {tab === "shooting" ? <Shooting p={p} /> : <Technique p={p} ref_={ref} />}
    </>
  );
}

function Shooting({ p }: { p: Progress }) {
  const s = p.shooting;
  if (s.sessions.length === 0)
    return <div class="card"><p class="empty">No shooting sessions yet. Start one from the home screen.</p></div>;
  const pct = s.sessions.filter((x) => x.scoredPct != null).map((x) => x.scoredPct!);
  const speeds = s.sessions.filter((x) => x.avgMph != null).map((x) => x.avgMph!);
  const fastest = Math.max(0, ...s.sessions.map((x) => x.maxMph ?? 0));
  const sum = s.summary;
  const targeted = s.sessions.filter((x) => x.targetScore != null);
  const ta = s.targetAccuracy;
  return (
    <>
      {targeted.length > 0 && (
        <div class="card">
          <h3>On target</h3>
          <div class={`tag ${trendClass(s.targetTrend)}`}>{TREND_LABEL[s.targetTrend]}</div>
          <LineChart values={targeted.map((x) => x.targetScore!)} max={100} color="var(--goal)" format={(v) => `${Math.round(v)}`} />
          <p class="hint">
            Accuracy score per session that had a target ({targeted.length}), where corners count for more · latest{" "}
            {Math.round(targeted[targeted.length - 1].targetScore!)} · best {Math.round(Math.max(...targeted.map((x) => x.targetScore!)))}.
          </p>
          {ta.hitPct != null && (
            <p class="hint">
              Last 10 targeted sessions: {ta.hits} of {ta.judged} shots on target ({ta.hitPct}%)
              {ta.biasSpread ? ` · aim off by ${Math.round(ta.biasSpread.biasIn)}″ · scatter ${Math.round(ta.biasSpread.spreadIn)}″` : ""}.
            </p>
          )}
          {ta.tips.length > 0 && <ul class="tips">{ta.tips.map((t) => <li>{t}</li>)}</ul>}
        </div>
      )}

      <div class="card">
        <h3>Accuracy</h3>
        {pct.length > 0 ? (
          <>
            <div class={`tag ${trendClass(s.accuracyTrend)}`}>{TREND_LABEL[s.accuracyTrend]}</div>
            <LineChart values={pct} max={100} color="var(--goal)" />
            <p class="hint">
              Share of shots that went in, per session ({pct.length} tracked) · latest {Math.round(pct[pct.length - 1])}% · best{" "}
              {Math.round(Math.max(...pct))}%. The top of the chart is 100%.
            </p>
          </>
        ) : (
          <p class="hint" style={{ marginTop: 0 }}>Goals and misses need the puck tracked; these sessions were timed from sound only.</p>
        )}
      </div>

      {speeds.length > 0 && (
        <div class="card">
          <h3>Shot speed</h3>
          <div class={`tag ${trendClass(s.speedTrend)}`}>{TREND_LABEL[s.speedTrend]}</div>
          {/* Starts 10 mph under the slowest session, so changes of a few mph show. */}
          <LineChart values={speeds} min={Math.max(0, Math.floor(Math.min(...speeds) / 10) * 10 - 10)} max={Math.ceil(Math.max(...speeds) / 10) * 10 + 5}
            format={(v) => `${Math.round(v)} mph`} />
          <p class="hint">Average per session · latest {mph(speeds[speeds.length - 1])} mph · fastest shot {mph(fastest)} mph.</p>
        </div>
      )}

      <div class="card">
        <h3>Patterns</h3>
        {sum.tracked < sum.minShots ? (
          <p class="hint" style={{ marginTop: 0 }}>Patterns show up after about {sum.minShots} tracked shots; {sum.tracked} so far.</p>
        ) : sum.tips.length === 0 ? (
          <p class="hint" style={{ marginTop: 0 }}>No clear pattern yet: misses are spread around and goals are spread across the net.</p>
        ) : (
          <ul class="tips">{sum.tips.map((t) => <li>{t}</li>)}</ul>
        )}
        {sum.scoringPct != null && <p class="hint">{sum.goals} goals from {sum.tracked} tracked shots ({sum.scoringPct}%).</p>}
      </div>

      {s.recentShots.some((x) => x.netXIn != null) && (
        <div class="card">
          <h3>Where the shots go</h3>
          <NetChart shots={s.recentShots} widthIn={s.net.width_in} heightIn={s.net.height_in} />
          <p class="hint">Your last {s.recentShots.length} shots, on your current net.</p>
        </div>
      )}

      <SessionPicker
        kind="shooting"
        options={[...s.sessions].reverse().map((x) => ({ id: x.id, createdAt: x.createdAt, label: `${x.shots ?? 0} shots${x.scoredPct != null ? ` · ${Math.round(x.scoredPct)}%` : ""}` }))}
      />
    </>
  );
}

function Technique({ p, ref_ }: { p: Progress; ref_: Reference | null }) {
  const all = p.technique.sessions;
  const [type, setType] = useState<ShotType>(() => all[all.length - 1]?.shotType ?? "WRIST");
  const [cat, setCat] = useState<string | null>(null);
  const chrono = all.filter((x) => x.shotType === type);
  const valueOf = (x: (typeof all)[number], key: string | null) => (key ? x.categories[key] : x.overall);
  const series = chrono.map((x) => valueOf(x, cat)).filter((v): v is number => v != null);

  return (
    <>
      <div class="chips" style={{ marginBottom: 12 }}>
        {SHOT_TYPES.map((t) => <button class={`chip ${type === t.key ? "on" : ""}`} onClick={() => setType(t.key)}>{t.label}</button>)}
      </div>
      {chrono.length === 0 ? (
        <div class="card"><p class="empty">No {shotLabel(type).toLowerCase()} shot checks yet.</p></div>
      ) : (
        <>
          <div class="card">
            <h3>{cat ? ref_?.categories.find((c) => c.key === cat)?.label : "Overall score"}</h3>
            <div class={`tag ${trendClass(trendOf(series))}`}>{TREND_LABEL[trendOf(series)]}</div>
            {series.length > 0 ? <LineChart values={series} max={10} /> : <p class="hint">Not scored in these checks.</p>}
            <div class="scroll-x" style={{ marginTop: 6 }}>
              <button class={`chip ${cat === null ? "on" : ""}`} onClick={() => setCat(null)}>Overall</button>
              {ref_?.categories.map((c) => <button class={`chip ${cat === c.key ? "on" : ""}`} onClick={() => setCat(c.key)}>{c.label}</button>)}
            </div>
            {series.length > 0 && (
              <p class="hint">
                {chrono.length} check(s) · latest {series[series.length - 1].toFixed(1)} · best {Math.max(...series).toFixed(1)} out of 10. Body-angles
                reviews only score stance, weight transfer and rotation.
              </p>
            )}
          </div>

          {chrono.length >= 2 && ref_ && (
            <div class="card">
              <h3>Change since the first check</h3>
              <div class="cmp">
                <span class="h" style={{ textAlign: "left" }} />
                <span class="h">First</span><span class="h">Latest</span><span class="h">Change</span>
                {ref_.categories.map((c) => {
                  const a = chrono[0].categories[c.key];
                  const b = chrono[chrono.length - 1].categories[c.key];
                  if (a == null || b == null) return null;
                  return (
                    <>
                      <span>{c.label}</span>
                      <span class="v">{a.toFixed(1)}</span>
                      <span class="v">{b.toFixed(1)}</span>
                      <span class={`d ${deltaClass(b - a)}`}>{signed(b - a)}</span>
                    </>
                  );
                })}
              </div>
            </div>
          )}

          <SessionPicker
            kind="technique"
            options={[...chrono].reverse().map((x) => ({ id: x.id, createdAt: x.createdAt, label: `${x.overall?.toFixed(1) ?? "–"} / 10` }))}
          />
        </>
      )}
    </>
  );
}

/** Pick any two sessions to compare side by side. */
function SessionPicker({ kind, options }: { kind: "shooting" | "technique"; options: { id: number; createdAt: number; label: string }[] }) {
  const [before, setBefore] = useState<number | null>(options[1]?.id ?? null);
  const [after, setAfter] = useState<number | null>(options[0]?.id ?? null);
  if (options.length < 2) return null;
  const fmt = (o: { createdAt: number; label: string }) =>
    `${new Date(o.createdAt * 1000).toLocaleDateString(undefined, { month: "short", day: "numeric" })} · ${o.label}`;
  return (
    <div class="card">
      <h3>Compare two sessions</h3>
      <div class="row">
        <label class="field"><span>Before</span>
          <select value={before ?? ""} onChange={(e) => setBefore(Number(e.currentTarget.value))}>
            {options.map((o) => <option value={o.id}>{fmt(o)}</option>)}
          </select>
        </label>
        <label class="field"><span>After</span>
          <select value={after ?? ""} onChange={(e) => setAfter(Number(e.currentTarget.value))}>
            {options.map((o) => <option value={o.id}>{fmt(o)}</option>)}
          </select>
        </label>
      </div>
      <a class="btn secondary" href={`#/compare/${kind}/${before}/${after}`} aria-disabled={before === after}>Compare</a>
    </div>
  );
}
