import { useEffect, useState } from "preact/hooks";
import { api, type Player, type ShootingSession, type TechniqueSession } from "../api";
import { TopBar } from "../components/TopBar";
import { activePlayerId, fmtDate, go, mph, scoreColor, setActivePlayerId, shotLabel, verdict } from "../lib";

type Entry = { kind: "shooting"; s: ShootingSession } | { kind: "technique"; s: TechniqueSession };

export function Home() {
  const [players, setPlayers] = useState<Player[] | null>(null);
  const [playerId, setPlayerId] = useState<number | null>(activePlayerId());
  const [entries, setEntries] = useState<Entry[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api.players().then((ps) => {
      setPlayers(ps);
      const keep = ps.find((p) => p.id === playerId) ?? ps[0];
      choose(keep?.id ?? null);
    }, (e) => setError(e.message));
  }, []);

  useEffect(() => {
    if (!playerId) return;
    let timer: number | undefined;
    const load = () =>
      Promise.all([api.sessions(playerId), api.techniqueSessions(playerId)]).then(([sh, te]) => {
        const all: Entry[] = [
          ...sh.map((s) => ({ kind: "shooting" as const, s })),
          ...te.map((s) => ({ kind: "technique" as const, s })),
        ].sort((x, y) => y.s.createdAt - x.s.createdAt);
        setEntries(all);
        // Keep the list fresh while anything is still being analysed.
        if (all.some((e) => e.s.status === "processing")) timer = window.setTimeout(load, 4000);
      }, (e) => setError(e.message));
    setEntries(null);
    load();
    return () => clearTimeout(timer);
  }, [playerId]);

  const choose = (id: number | null) => {
    setActivePlayerId(id);
    setPlayerId(id);
  };

  const settingsBtn = (
    <a class="icon-btn" href="#/settings" aria-label="Settings">
      ⚙
    </a>
  );

  if (error) return <><TopBar action={settingsBtn} /><p class="error">{error}</p></>;
  if (!players) return <><TopBar action={settingsBtn} /><div class="spinner" /></>;

  if (players.length === 0)
    return (
      <>
        <TopBar action={settingsBtn} />
        <div class="hero">
          <div class="eyebrow">Welcome</div>
          <h2>Add a player to start</h2>
          <p class="hint">Their age, level and handedness shape how shots and technique are judged.</p>
          <div style={{ marginTop: 14 }}>
            <button class="btn" onClick={() => go("/players/new")}>Add a player</button>
          </div>
        </div>
      </>
    );

  const player = players.find((p) => p.id === playerId);
  return (
    <>
      <TopBar action={settingsBtn} />
      <div class="chips" style={{ marginBottom: 12 }}>
        {players.map((p) => (
          <button class={`chip ${p.id === playerId ? "on" : ""}`} onClick={() => choose(p.id)}>
            {p.name}
          </button>
        ))}
        <button class="chip" onClick={() => go("/players/new")}>+ Player</button>
      </div>

      <div class="hero">
        <div class="eyebrow">{player ? `${player.name} · ` : ""}Hit the net</div>
        <h2>What are we working on?</h2>
        <div class="stack">
          <button class="btn" onClick={() => go("/shoot")}>Shooting session</button>
          <button class="btn secondary" onClick={() => go("/technique/new")}>Technique check</button>
        </div>
        <p class="hint" style={{ marginTop: 10 }}>
          Shooting: film from behind in Slo-Mo to see where every shot went and how fast. Technique: film from the side for a
          scored review with drills.
        </p>
      </div>

      <div class="actions" style={{ marginBottom: 14 }}>
        <a class="btn secondary" href="#/progress">Progress</a>
        <a class="btn secondary" href="#/guide">Shot guides</a>
        {player && <a class="btn secondary" href={`#/players/${player.id}`}>Edit player</a>}
      </div>

      <div class="card">
        <h3>Sessions</h3>
        {!entries ? (
          <div class="spinner" />
        ) : entries.length === 0 ? (
          <p class="empty">No sessions yet.</p>
        ) : (
          <div class="list">{entries.map((e) => (e.kind === "shooting" ? <ShootingRow s={e.s} /> : <TechniqueRow s={e.s} />))}</div>
        )}
      </div>
    </>
  );
}

function Status({ status }: { status: string }) {
  return status === "processing" ? <div class="spinner" style={{ width: 20, height: 20, borderWidth: 3, margin: 0 }} /> : <span class="chev">›</span>;
}

function ShootingRow({ s }: { s: ShootingSession }) {
  let sub: string;
  if (s.status === "processing") sub = s.progress ?? "Analysing…";
  else if (s.status === "failed") sub = s.error ?? "Analysis failed";
  else {
    const scored = s.goals != null && s.shots ? ` · ${Math.round((s.goals * 100) / s.shots)}% scored` : "";
    sub = `${s.shots ?? 0} shots${scored} · ${mph(s.avgMph)} mph avg`;
  }
  return (
    <a class="item" href={`#/session/${s.id}`}>
      <div class="grow">
        <div class="tag">Shooting</div>
        <div class="title">{fmtDate(s.createdAt)}</div>
        <div class="sub" style={s.status === "failed" ? { color: "#ff9aa1" } : undefined}>{sub}</div>
      </div>
      <Status status={s.status} />
    </a>
  );
}

function TechniqueRow({ s }: { s: TechniqueSession }) {
  let sub: string;
  if (s.status === "processing") sub = s.progress ?? "Analysing…";
  else if (s.status === "failed") sub = s.error ?? "Analysis failed";
  else if (s.overall == null) sub = "Couldn't be scored";
  else sub = `${s.overall.toFixed(1)} / 10 · ${verdict(s.overall)}`;
  return (
    <a class="item" href={`#/technique/${s.id}`}>
      <div class="grow">
        <div class="tag">Technique · {shotLabel(s.shotType)}</div>
        <div class="title">{fmtDate(s.createdAt)}</div>
        <div class="sub" style={s.status === "failed" ? { color: "#ff9aa1" } : s.overall != null ? { color: scoreColor(s.overall) } : undefined}>{sub}</div>
      </div>
      <Status status={s.status} />
    </a>
  );
}
