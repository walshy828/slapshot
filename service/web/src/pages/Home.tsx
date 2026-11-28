import { useEffect, useMemo, useState } from "preact/hooks";
import { api, type Player, type Progress, type Reference, type ShotType } from "../api";
import { EntryRow } from "../components/EntryRow";
import { openSheet } from "../components/Shell";
import { TopBar } from "../components/TopBar";
import { Icon, Jersey } from "../icons";
import { POSITIONS, mph, shotLabel, SHOT_TYPES } from "../lib";
import { usePlayers } from "../player";
import {
  badges, bests, dayDate, type Entry, greeting, heatmap, nextStep, scouting, setWeeklyGoal, streak, week, weeklyGoal,
} from "../stats";
import { useEntries } from "../useEntries";

/** The Rink: where the player stands, the one thing to do next, and how the week is going. */
export function Home() {
  const { active: player } = usePlayers();
  const { entries, error } = useEntries(player?.id);
  const [progress, setProgress] = useState<Progress | null>(null);
  const [ref, setRef] = useState<Reference | null>(null);
  const [focus, setFocus] = useState<{ text: string; drill: string; type: ShotType } | null>(null);

  useEffect(() => {
    if (!player) return;
    api.progress(player.id).then(setProgress, () => {});
    api.reference().then(setRef, () => {});
  }, [player?.id]);

  // The top recommendation from the latest scored technique check is the current focus.
  const latestTech = entries?.find((e) => e.kind === "technique" && e.s.status === "done" && e.s.overall != null);
  useEffect(() => {
    if (!latestTech) return setFocus(null);
    api.technique(latestTech.s.id).then((t) => {
      const r = [...(t.result?.analysis.recommendations ?? [])].sort((a, b) => a.priority - b.priority)[0];
      setFocus(r ? { text: r.text, drill: r.drill, type: t.shotType } : null);
    }, () => {});
  }, [latestTech?.s.id]);

  const settings = <a class="icon-btn" href="#/settings" aria-label="Settings"><Icon name="settings" /></a>;
  if (!player) return null;
  if (error) return <><TopBar action={settings} /><p class="error">{error}</p></>;
  if (!entries) return <><TopBar action={settings} /><Hero player={player} entries={[]} loading /><div class="spinner" /></>;

  return (
    <>
      <TopBar action={settings} />
      <Hero player={player} entries={entries} />
      <NextUp entries={entries} focus={focus} />
      <div class="grid">
        <ThisWeek player={player} entries={entries} />
        {progress && <Scouting progress={progress} ref_={ref} />}
        <Bests entries={entries} />
        <IceTime entries={entries} />
        <Badges entries={entries} />
        <Latest entries={entries} />
      </div>
    </>
  );
}

function Hero({ player, entries, loading = false }: { player: Player; entries: Entry[]; loading?: boolean }) {
  const s = streak(entries);
  const shooting = entries.filter((e) => e.kind === "shooting" && e.s.status === "done").map((e) => e.s) as Extract<Entry, { kind: "shooting" }>["s"][];
  const tech = entries.find((e) => e.kind === "technique" && e.s.status === "done" && e.s.overall != null);
  const acc = shooting.find((x) => x.goals != null && x.shots);
  const top = Math.max(0, ...shooting.map((x) => x.maxMph ?? 0));
  const pos = POSITIONS.find((x) => x.key === player.position)?.label ?? player.position;
  return (
    <section class="hero rink">
      <div class="hero-top">
        <Jersey name={player.name} id={player.id} size={64} />
        <div class="grow">
          <div class="eyebrow muted">{greeting()}</div>
          <h2 class="display">{player.name}</h2>
          <div class="hero-sub">{pos} · shoots {player.shoots.toLowerCase()}</div>
        </div>
        {!loading && (
          <div class={`streak ${s.current ? "lit" : ""} ${s.atRisk ? "risk" : ""}`} title={`Longest streak: ${s.longest} days`}>
            <Icon name="flame" size={26} />
            <b class="board">{s.current}</b>
            <span>day{s.current === 1 ? "" : "s"}</span>
          </div>
        )}
      </div>
      <div class="scoreboard">
        <Stat v={tech && tech.kind === "technique" ? tech.s.overall!.toFixed(1) : "–"} k="Last score" />
        <Stat v={acc ? `${Math.round((acc.goals! * 100) / acc.shots!)}%` : "–"} k="Accuracy" />
        <Stat v={top ? mph(top) : "–"} k="Top mph" />
        <Stat v={loading ? "–" : String(entries.filter((e) => e.s.status !== "failed").length)} k="Sessions" />
      </div>
      {player.goal && (
        <div class="hero-goal"><Icon name="target" size={16} /><span>Goal: {player.goal}</span></div>
      )}
    </section>
  );
}

const Stat = ({ v, k }: { v: string; k: string }) => (
  <div class="stat"><b class="board">{v}</b><span>{k}</span></div>
);

function NextUp({ entries, focus }: { entries: Entry[]; focus: { text: string; drill: string; type: ShotType } | null }) {
  const n = nextStep(entries, streak(entries), focus);
  return (
    <section class={`next ${n.tone}`}>
      <div class="eyebrow">{n.eyebrow}</div>
      <h3>{n.title}</h3>
      <p>{n.body}</p>
      {n.steps && (
        <ol class="mini-steps">{n.steps.map((s) => <li>{s}</li>)}</ol>
      )}
      <div class="next-actions">
        <a class={`btn ${n.tone === "red" ? "red" : n.tone === "gold" ? "gold" : ""}`} href={n.action.href}>
          <Icon name={n.action.icon} size={18} />{n.action.label}
        </a>
        {n.secondary && <a class="btn ghost" href={n.secondary.href}>{n.secondary.label}</a>}
      </div>
    </section>
  );
}

function ThisWeek({ player, entries }: { player: Player; entries: Entry[] }) {
  const [goal, setGoal] = useState(() => weeklyGoal(player.id));
  const w = week(entries, goal);
  const change = (by: number) => {
    const g = Math.max(1, Math.min(7, goal + by));
    setWeeklyGoal(player.id, g);
    setGoal(g);
  };
  const left = Math.max(0, goal - w.trained);
  return (
    <section class="card">
      <div class="card-head">
        <h3><Icon name="calendar" size={18} />This week</h3>
        <div class="stepper" aria-label="Weekly goal">
          <button onClick={() => change(-1)} aria-label="Lower the weekly goal">−</button>
          <span>{goal} days</span>
          <button onClick={() => change(1)} aria-label="Raise the weekly goal">+</button>
        </div>
      </div>
      <div class="week">
        {w.days.map((d) => (
          <div class={`day ${d.count == null ? "future" : d.count > 0 ? "done" : ""} ${d.today ? "today" : ""}`}>
            <span class="dot">{d.count ? <Icon name="check" size={16} /> : null}</span>
            <span class="lbl">{d.label}</span>
          </div>
        ))}
      </div>
      <div class="meter"><div style={{ width: `${Math.min(100, (w.trained / goal) * 100)}%` }} /></div>
      <p class="hint">
        {left === 0
          ? <><b class="good">Weekly goal hit.</b> {w.weekStreak > 1 ? `${w.weekStreak} weeks in a row.` : "Keep it rolling into next week."}</>
          : <>{w.trained} of {goal} days. {left} more to hit your goal{w.weekStreak > 0 ? ` and make it ${w.weekStreak + 1} weeks in a row` : ""}.</>}
      </p>
    </section>
  );
}

function Scouting({ progress, ref_ }: { progress: Progress; ref_: Reference | null }) {
  const { better, work } = useMemo(() => scouting(progress, ref_), [progress, ref_]);
  return (
    <section class="card">
      <div class="card-head">
        <h3><Icon name="progress" size={18} />Scouting report</h3>
        <a class="linkish" href="#/progress">All trends ›</a>
      </div>
      {better.length === 0 && work.length === 0 ? (
        <p class="hint" style={{ marginTop: 0 }}>Trends show up after three sessions of a kind. Keep logging and this fills in.</p>
      ) : (
        <div class="scout">
          {better.length > 0 && <div class="scout-col"><div class="tag good">Getting better</div>{better.map((i) => <ScoutRow i={i} />)}</div>}
          {work.length > 0 && <div class="scout-col"><div class="tag warn">Work on</div>{work.map((i) => <ScoutRow i={i} />)}</div>}
        </div>
      )}
    </section>
  );
}

const ScoutRow = ({ i }: { i: ReturnType<typeof scouting>["better"][number] }) => (
  <a class={`scout-row ${i.tone}`} href={i.href ?? "#/progress"}>
    <span class="scout-ic"><Icon name={i.tone === "up" ? "up" : "target"} size={16} /></span>
    <span class="grow"><b>{i.title}</b><small>{i.detail}</small></span>
  </a>
);

function Bests({ entries }: { entries: Entry[] }) {
  const b = bests(entries);
  return (
    <section class="card">
      <div class="card-head"><h3><Icon name="trophy" size={18} />Personal bests</h3></div>
      <div class="pb-grid">
        <div class="pb"><Icon name="bolt" size={18} /><b class="board">{b.topMph ? Math.round(b.topMph) : "–"}<small>mph</small></b><span>Hardest shot</span></div>
        <div class="pb"><Icon name="target" size={18} /><b class="board">{b.bestAccuracy != null ? Math.round(b.bestAccuracy) : "–"}<small>%</small></b><span>Best accuracy</span></div>
        <div class="pb"><Icon name="net" size={18} /><b class="board">{b.shotsTracked}</b><span>Shots tracked</span></div>
        {SHOT_TYPES.map((t) => (
          <div class="pb"><Icon name="stick" size={18} /><b class="board">{b.bestScore[t.key]?.toFixed(1) ?? "–"}</b><span>Best {shotLabel(t.key).toLowerCase()}</span></div>
        ))}
      </div>
    </section>
  );
}

function IceTime({ entries }: { entries: Entry[] }) {
  const h = heatmap(entries, 16);
  const level = (n: number) => (n < 0 ? "f" : n === 0 ? "0" : n === 1 ? "1" : n === 2 ? "2" : "3");
  const month = (day: number) => dayDate(day).toLocaleDateString(undefined, { month: "short" });
  return (
    <section class="card">
      <div class="card-head">
        <h3><Icon name="rink" size={18} />Ice time</h3>
        <span class="tag">{h.active} days in 16 weeks</span>
      </div>
      <div class="heat" role="img" aria-label={`Trained on ${h.active} days in the last 16 weeks`}>
        {h.cols.map((col, i) => (
          <div class="heat-col">
            <span class="heat-m">{i % 4 === 0 ? month(col[0].day) : ""}</span>
            {col.map((c) => <i class={`l${level(c.count)}`} title={c.count >= 0 ? `${dayDate(c.day).toLocaleDateString()}: ${c.count} session${c.count === 1 ? "" : "s"}` : ""} />)}
          </div>
        ))}
      </div>
      <div class="heat-legend"><span>Less</span><i class="l0" /><i class="l1" /><i class="l2" /><i class="l3" /><span>More</span></div>
    </section>
  );
}

function Badges({ entries }: { entries: Entry[] }) {
  const s = streak(entries);
  const all = badges(entries, s, bests(entries));
  const earned = all.filter((b) => b.earned).length;
  const next = all.filter((b) => !b.earned).sort((a, b) => b.progress - a.progress)[0];
  return (
    <section class="card">
      <div class="card-head">
        <h3><Icon name="shield" size={18} />Trophy case</h3>
        <span class="tag">{earned} of {all.length}</span>
      </div>
      {next && (
        <div class="next-badge">
          <span class="badge-ic"><Icon name={next.icon} size={20} /></span>
          <div class="grow">
            <div class="row-between"><b>Next: {next.name}</b><small class="muted">{next.left}</small></div>
            <div class="meter gold"><div style={{ width: `${next.progress * 100}%` }} /></div>
            <small class="muted">{next.detail}</small>
          </div>
        </div>
      )}
      <div class="badges">
        {all.map((b) => (
          <div class={`badge ${b.earned ? "earned" : ""}`} title={`${b.name}: ${b.detail}${b.earned ? "" : ` (${b.left})`}`}>
            <span class="badge-ic"><Icon name={b.earned ? b.icon : "lock"} size={18} /></span>
            <span>{b.name}</span>
          </div>
        ))}
      </div>
    </section>
  );
}

function Latest({ entries }: { entries: Entry[] }) {
  return (
    <section class="card span-2">
      <div class="card-head">
        <h3><Icon name="history" size={18} />Latest</h3>
        {entries.length > 3 && <a class="linkish" href="#/history">See all {entries.length} ›</a>}
      </div>
      {entries.length === 0 ? (
        <div class="empty">
          <Icon name="puck" size={32} />
          <p>No sessions yet. Your first one shows up here.</p>
          <button class="btn small" onClick={() => openSheet("start")}>Start a session</button>
        </div>
      ) : (
        <div class="list">{entries.slice(0, 3).map((e) => <EntryRow e={e} />)}</div>
      )}
    </section>
  );
}
