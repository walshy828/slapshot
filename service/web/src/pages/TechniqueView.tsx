import { useEffect, useState } from "preact/hooks";
import { api, mediaUrl, type Player, type Reference, type ShotType, type TechniqueSession } from "../api";
import { ScoreRing } from "../components/Charts";
import { PoseReplay } from "../components/PoseReplay";
import { TopBar } from "../components/TopBar";
import { deltaClass, fmtDate, fmtMetric, go, ONE_SIDED, scoreColor, shotLabel, signed, verdict } from "../lib";

export function TechniqueView({ id }: { id: number }) {
  const [t, setT] = useState<TechniqueSession | null>(null);
  const [previous, setPrevious] = useState<TechniqueSession | null>(null);
  const [ref, setRef] = useState<Reference | null>(null);
  const [player, setPlayer] = useState<Player | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let timer: number | undefined;
    const load = () =>
      api.technique(id).then((x) => {
        setT(x);
        if (x.status === "processing") timer = window.setTimeout(load, 2000);
        else if (x.status === "done") {
          api.player(x.playerId).then(setPlayer, () => {});
          api.techniqueSessions(x.playerId).then((all) =>
            setPrevious(all.find((o) => o.shotType === x.shotType && o.status === "done" && o.overall != null && o.createdAt < x.createdAt) ?? null),
          );
        }
      }, (e) => setError(e.message));
    load();
    api.reference().then(setRef, () => {});
    return () => clearTimeout(timer);
  }, [id]);

  const remove = async () => {
    if (!confirm("Delete this technique check? This can't be undone.")) return;
    await api.deleteTechnique(id);
    go("/");
  };

  if (error) return <><TopBar title="Technique" back="#/" /><p class="error">{error}</p></>;
  if (!t) return <><TopBar title="Technique" back="#/" /><div class="spinner" /></>;
  const title = `${shotLabel(t.shotType)} shot`;

  if (t.status === "processing")
    return (
      <>
        <TopBar title={title} back="#/" />
        <div class="card center">
          <div class="spinner" />
          <p>{t.progress ?? "Analysing…"}</p>
          <p class="hint">This usually takes a minute or two. You can leave this page; it shows up on the home screen when it's done.</p>
        </div>
      </>
    );

  if (t.status === "failed" || !t.result)
    return (
      <>
        <TopBar title={title} back="#/" />
        <div class="card">
          <h3>Couldn't review this clip</h3>
          <p class="error">{t.error}</p>
          <div class="stack" style={{ marginTop: 12 }}>
            <button class="btn" onClick={() => go("/technique/new")}>Try another clip</button>
            <button class="btn danger" onClick={remove}>Delete</button>
          </div>
        </div>
      </>
    );

  const a = t.result.analysis;
  const label = (key: string) => ref?.categories.find((c) => c.key === key)?.label ?? key;
  const order = (key: string) => ref?.categories.findIndex((c) => c.key === key) ?? 0;

  if (!a.videoUsable)
    return (
      <>
        <TopBar title={title} back="#/" />
        <div class="card">
          <h3>This clip couldn't be scored</h3>
          <p>{a.videoIssue || "The player, stick or shots weren't clear enough."}</p>
          {t.result.notes.map((n) => <div class="notice">{n}</div>)}
          {t.video && t.result.track && player && (
            <>
              <p class="hint">The replay shows what body tracking saw, which can help you reframe the next clip.</p>
              <PoseReplay src={mediaUrl(t.video)} track={t.result.track} shoots={player.shoots} shotType={t.shotType} ref_={ref} />
            </>
          )}
          <div class="stack" style={{ marginTop: 12 }}>
            <button class="btn" onClick={() => go("/technique/new")}>Try another clip</button>
            <button class="btn danger" onClick={remove}>Delete</button>
          </div>
        </div>
      </>
    );

  const score = t.overall ?? 0;
  const delta = previous?.overall != null ? score - previous.overall : null;
  const covered = new Set(a.recommendations.map((r) => r.categoryKey));

  return (
    <>
      <TopBar title={title} back="#/" />
      <div class="card">
        <div class="score-head">
          <ScoreRing score={score} color={scoreColor(score)} />
          <div class="grow">
            <div class="eyebrow">{title}</div>
            <h2>{verdict(score)}</h2>
            <div class="hint" style={{ marginTop: 0 }}>{fmtDate(t.createdAt)}{a.shotsDetected ? ` · ${a.shotsDetected} shots` : ""}</div>
            {delta != null && <span class={`pill ${deltaClass(delta)}`}>{signed(delta)} vs last {shotLabel(t.shotType).toLowerCase()}</span>}
          </div>
        </div>
        <p style={{ marginBottom: 0 }}>{a.summary}</p>
        {previous && (
          <div style={{ marginTop: 12 }}>
            <a class="btn secondary" href={`#/compare/technique/${previous.id}/${t.id}`}>Compare with the previous check</a>
          </div>
        )}
      </div>

      {t.result.notes.map((n) => <div class="notice">{n}</div>)}

      {t.video && t.result.track && player && (
        <div class="card">
          <h3>Replay</h3>
          <PoseReplay src={mediaUrl(t.video)} track={t.result.track} shoots={player.shoots} shotType={t.shotType} ref_={ref} />
        </div>
      )}

      {a.recommendations.length > 0 && (
        <div class="card">
          <h3>What to work on</h3>
          {[...a.recommendations].sort((x, y) => x.priority - y.priority).map((r) => (
            <div class="rec">
              <div class="shot-num">{r.priority}</div>
              <div class="grow">
                <div class="title">{r.text}</div>
                {r.drill && <p class="hint" style={{ color: "var(--text)" }}>Drill: {r.drill}</p>}
                {r.categoryKey && <Checkpoints ref_={ref} keyName={r.categoryKey} shotType={t.shotType} open={r.priority === 1} />}
              </div>
            </div>
          ))}
        </div>
      )}

      <div class="card">
        <h3>Scores</h3>
        {[...a.categories].sort((x, y) => order(x.key) - order(y.key)).map((c) => (
          <div class="bar-row">
            <div class="top"><span>{label(c.key)}</span><b style={{ color: scoreColor(c.score) }}>{c.score.toFixed(1)}</b></div>
            <div class="bar"><div style={{ left: 0, width: `${c.score * 10}%`, background: scoreColor(c.score) }} /></div>
            {c.note && <div class="hint" style={{ marginTop: 2 }}>{c.note}</div>}
            {c.score < 5.5 && !covered.has(c.key) && <Checkpoints ref_={ref} keyName={c.key} shotType={t.shotType} />}
          </div>
        ))}
        {t.mode === "local" && <p class="hint">Body-angles review: release, stick loading, puck position and follow-through need the AI coach.</p>}
      </div>

      {t.result.pose && <BodyAngles pose={t.result.pose} shotType={t.shotType} ref_={ref} />}

      {(a.strengths.length > 0 || a.weaknesses.length > 0) && (
        <div class="card">
          {a.strengths.length > 0 && (
            <>
              <h3 class="good">Doing well</h3>
              <ul class="tips">{a.strengths.map((x) => <li>{x}</li>)}</ul>
            </>
          )}
          {a.weaknesses.length > 0 && (
            <>
              <h3 style={{ color: "var(--iron)", marginTop: 12 }}>Needs work</h3>
              <ul class="tips">{a.weaknesses.map((x) => <li>{x}</li>)}</ul>
            </>
          )}
        </div>
      )}

      {a.shots.length > 1 && (
        <div class="card">
          <h3>Each shot</h3>
          <div class="list">
            {a.shots.map((s) => (
              <div class="item">
                <div class="shot-num">{s.index}</div>
                <div class="grow"><div class="sub" style={{ marginTop: 0, color: "var(--text)" }}>{s.note || "—"}</div></div>
                <b style={{ color: scoreColor(s.score) }}>{s.score.toFixed(1)}</b>
              </div>
            ))}
          </div>
        </div>
      )}

      <p class="hint center">Scored by {t.model} · rubric v{t.result.rubricVersion}</p>
      <div style={{ marginTop: 14 }}><button class="btn danger" onClick={remove}>Delete</button></div>
    </>
  );
}

/** What good looks like for one part of the shot, with a link to example videos. */
function Checkpoints({ ref_, keyName, shotType, open = false }: { ref_: Reference | null; keyName: string; shotType: ShotType; open?: boolean }) {
  const [shown, setShown] = useState(open);
  const c = ref_?.categories.find((x) => x.key === keyName);
  if (!c) return null;
  return (
    <div>
      <button class="linkish" onClick={() => setShown(!shown)}>{shown ? "Hide" : "Show"} what good {c.label.toLowerCase()} looks like</button>
      {shown && (
        <div style={{ marginTop: 6 }}>
          <ul class="tips">{c.checkpoints[shotType].map((x) => <li>{x}</li>)}</ul>
          <div class="row" style={{ gap: 16, fontSize: 13 }}>
            <a href={`#/guide/${shotType.toLowerCase()}`} style={{ flex: "none" }}>{shotLabel(shotType)} shot guide and drills ›</a>
            <a href={c.watch[shotType]} target="_blank" rel="noopener noreferrer" style={{ flex: "none" }}>Search YouTube ↗</a>
          </div>
        </div>
      )}
    </div>
  );
}

function BodyAngles({ pose, shotType, ref_ }: { pose: NonNullable<TechniqueSession["result"]>["pose"] & {}; shotType: ShotType; ref_: Reference | null }) {
  if (!ref_) return null;
  return (
    <div class="card">
      <h3>Body angles</h3>
      {pose.shots.length === 0 ? (
        <p class="hint" style={{ marginTop: 0 }}>
          The player was tracked in {pose.framesWithPlayer} of {pose.framesAnalyzed} frames, but no shot release was found. Film
          from the side with the whole body and stick in frame.
        </p>
      ) : (
        <>
          <p class="hint" style={{ marginTop: 0, marginBottom: 12 }}>
            Median of {pose.shots.length} shot(s). Target ranges are starting rules of thumb; your own best shots are the better
            reference over time.
          </p>
          {ref_.metrics.map((m) => {
            const v = pose.metrics[m.key];
            if (v == null) return null;
            const [lo, hi] = m.ranges[shotType];
            // Show the target band in the middle of the bar, with room either side.
            const span = hi - lo;
            const from = lo - span * 0.6;
            const to = hi + span * 0.6;
            const pos = (x: number) => `${Math.max(0, Math.min(100, ((x - from) / (to - from)) * 100))}%`;
            const oneSided = ONE_SIDED.has(m.key);
            const inRange = (oneSided || v >= lo) && v <= hi;
            return (
              <div class="bar-row">
                <div class="top"><span>{m.label}</span><b class={inRange ? "good" : "bad"}>{fmtMetric(m.key, v)}</b></div>
                <div class="bar">
                  <div class="band" style={{ left: pos(lo), width: `calc(${pos(hi)} - ${pos(lo)})` }} />
                  <div class="mark" style={{ left: pos(v) }} />
                </div>
                <div class="hint" style={{ marginTop: 2 }}>
                  {inRange ? "In range" : v > hi ? "Above target" : "Below target"} · target {oneSided ? `≤${fmtMetric(m.key, hi)}` : `${fmtMetric(m.key, lo)}–${fmtMetric(m.key, hi)}`} · {m.explain}
                </div>
              </div>
            );
          })}
        </>
      )}
    </div>
  );
}
