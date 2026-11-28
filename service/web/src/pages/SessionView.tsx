import { useEffect, useState } from "preact/hooks";
import { api, mediaUrl, type ShootingSession } from "../api";
import { NetChart } from "../components/NetChart";
import { TopBar } from "../components/TopBar";
import { callClass, CALL_LABEL, describe, fmtDate, go, mph } from "../lib";

export function SessionView({ id }: { id: number }) {
  const [s, setS] = useState<ShootingSession | null>(null);
  const [previous, setPrevious] = useState<ShootingSession | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let timer: number | undefined;
    const load = () =>
      api.session(id).then((x) => {
        setS(x);
        if (x.status === "processing") timer = window.setTimeout(load, 2000);
        else if (x.status === "done")
          api.sessions(x.playerId).then((all) => setPrevious(all.find((o) => o.status === "done" && o.createdAt < x.createdAt) ?? null));
      }, (e) => setError(e.message));
    load();
    return () => clearTimeout(timer);
  }, [id]);

  const remove = async () => {
    if (!confirm("Delete this session? This can't be undone.")) return;
    await api.deleteSession(id);
    go("/");
  };

  if (error) return <><TopBar title="Session" back="#/" /><p class="error">{error}</p></>;
  if (!s) return <><TopBar title="Session" back="#/" /><div class="spinner" /></>;

  const title = fmtDate(s.createdAt);

  if (s.status === "processing")
    return (
      <>
        <TopBar title={title} back="#/" />
        <div class="card center">
          <div class="spinner" />
          <p>{s.progress ?? "Analysing…"}</p>
          <p class="hint">
            Longer clips take a few minutes. You can leave this page; the session keeps going on the server and shows up on the
            home screen when it's done.
          </p>
        </div>
      </>
    );

  if (s.status === "failed")
    return (
      <>
        <TopBar title={title} back="#/" />
        <div class="card">
          <h3>Couldn't analyse this clip</h3>
          <p class="error">{s.error}</p>
          <div class="stack" style={{ marginTop: 12 }}>
            <button class="btn" onClick={() => go("/shoot")}>Try another clip</button>
            <button class="btn danger" onClick={remove}>Delete session</button>
          </div>
        </div>
      </>
    );

  const shots = s.result?.shots ?? [];
  const tracked = s.goals != null;
  const scored = tracked && s.shots ? Math.round((s.goals! * 100) / s.shots) : null;
  const notes = s.result?.audio.notes ?? [];
  const fps = s.result?.vision?.video.fps;
  const placed = shots.some((x) => x.netXIn != null);

  return (
    <>
      <TopBar title={title} back="#/" />
      <div class="tiles">
        <div class="tile"><div class="v">{s.shots ?? 0}</div><div class="k">Shots</div></div>
        {tracked ? (
          <>
            <div class="tile goal"><div class="v">{s.goals}</div><div class="k">Goals{scored != null ? ` · ${scored}%` : ""}</div></div>
            <div class="tile miss"><div class="v">{s.misses}</div><div class="k">Misses</div></div>
          </>
        ) : (
          <div class="tile iron"><div class="v">{s.posts ?? 0}</div><div class="k">Posts heard</div></div>
        )}
        {tracked && <div class="tile iron"><div class="v">{s.posts}</div><div class="k">Posts / bar</div></div>}
        <div class="tile"><div class="v">{mph(s.avgMph)}</div><div class="k">Avg mph</div></div>
        <div class="tile"><div class="v">{mph(s.maxMph)}</div><div class="k">Top mph</div></div>
      </div>

      {previous && (
        <div style={{ marginBottom: 14 }}>
          <a class="btn secondary" href={`#/compare/shooting/${previous.id}/${s.id}`}>Compare with the previous session</a>
        </div>
      )}

      {notes.map((n) => <div class="notice">{n}</div>)}
      {fps != null && fps < 100 && (
        <div class="notice">
          This clip came through at {Math.round(fps)} fps. Film in Slo-Mo and upload the original from Files for much better tracking.
        </div>
      )}

      {placed && (
        <div class="card">
          <h3>Where the shots went</h3>
          <NetChart shots={shots} widthIn={s.setup.net.width_in} heightIn={s.setup.net.height_in} />
          <p class="hint">Seen from the shooter's side. Numbers count the goals in each third of the net.</p>
        </div>
      )}

      {s.image && (
        <div class="card">
          <h3>Puck paths</h3>
          <div class="frame"><img src={mediaUrl(s.image)} alt="The net with each tracked shot's path drawn on" /></div>
        </div>
      )}

      <div class="card">
        <h3>Shots</h3>
        {shots.length === 0 ? (
          <p class="empty">No shots found.</p>
        ) : (
          <div class="list">
            {shots.map((x) => (
              <div class="item">
                <div class="shot-num">{x.number}</div>
                <div class="grow">
                  <div class="title">{describe(x)}</div>
                  <div class="sub">
                    {x.mph != null ? `${Math.round(x.mph)} mph${x.mphSource === "sound" ? " (from sound)" : ""}` : "Speed not measured"}
                    {x.closeCall ? " · close call" : ""}
                    {x.heardRing ? " · heard the iron" : ""}
                  </div>
                </div>
                <span class={`call ${callClass(x.call)}`}>{CALL_LABEL[x.call]}</span>
              </div>
            ))}
          </div>
        )}
      </div>

      <p class="hint center">
        {s.setup.net.width_in} × {s.setup.net.height_in} in net · {s.setup.fileName ?? "clip"}
        {fps ? ` · ${Math.round(fps)} fps` : ""}
      </p>
      <div style={{ marginTop: 14 }}><button class="btn danger" onClick={remove}>Delete session</button></div>
    </>
  );
}
