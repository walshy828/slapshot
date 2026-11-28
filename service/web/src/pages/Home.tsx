import { useEffect, useState } from "preact/hooks";
import { api, type Player, type ShootingSession } from "../api";
import { TopBar } from "../components/TopBar";
import { activePlayerId, fmtDate, go, mph, setActivePlayerId } from "../lib";

export function Home() {
  const [players, setPlayers] = useState<Player[] | null>(null);
  const [playerId, setPlayerId] = useState<number | null>(activePlayerId());
  const [sessions, setSessions] = useState<ShootingSession[] | null>(null);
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
      api.sessions(playerId).then((s) => {
        setSessions(s);
        // Keep the list fresh while anything is still being analysed.
        if (s.some((x) => x.status === "processing")) timer = window.setTimeout(load, 4000);
      }, (e) => setError(e.message));
    setSessions(null);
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
        <div class="eyebrow">Shooting session</div>
        <h2>Where did every shot go?</h2>
        <p class="hint" style={{ marginBottom: 14 }}>
          Film from behind in Slo-Mo, then upload the clip. Each shot is called goal, post or miss, with placement and speed.
        </p>
        <button class="btn" onClick={() => go("/shoot")}>New shooting session</button>
        {player && (
          <p class="hint" style={{ marginTop: 10 }}>
            For {player.name}. <a href={`#/players/${player.id}`}>Edit player</a>
          </p>
        )}
      </div>

      <div class="card">
        <h3>Sessions</h3>
        {!sessions ? (
          <div class="spinner" />
        ) : sessions.length === 0 ? (
          <p class="empty">No sessions yet.</p>
        ) : (
          <div class="list">
            {sessions.map((s) => <SessionRow s={s} />)}
          </div>
        )}
      </div>
    </>
  );
}

function SessionRow({ s }: { s: ShootingSession }) {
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
        <div class="title">{fmtDate(s.createdAt)}</div>
        <div class="sub" style={s.status === "failed" ? { color: "#ff9aa1" } : undefined}>{sub}</div>
      </div>
      {s.status === "processing" ? <div class="spinner" style={{ width: 20, height: 20, borderWidth: 3, margin: 0 }} /> : <span class="chev">›</span>}
    </a>
  );
}
