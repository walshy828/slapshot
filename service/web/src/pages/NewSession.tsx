import { useEffect, useRef, useState } from "preact/hooks";
import { api, type Player, type Settings, type ShotType, type Target } from "../api";
import { CornerEditor } from "../components/CornerEditor";
import { TopBar } from "../components/TopBar";
import { grabStill, type Still } from "../frame";
import { activePlayerId, fmtBytes, go, SHOT_TYPES, TARGETS } from "../lib";

/** Where the corners start when the net isn't found: a box in the middle, as in the app. */
const DEFAULT_CORNERS = [0.3, 0.3, 0.7, 0.3, 0.7, 0.62, 0.3, 0.62];

/** The last set's shot type and target, so a player repeating a drill doesn't pick them again. */
const AIM_KEY = "slapshot.aim";
function lastAim(): { shotType: ShotType | null; target: Target | null } {
  try {
    return { shotType: null, target: null, ...JSON.parse(localStorage.getItem(AIM_KEY) ?? "{}") };
  } catch {
    return { shotType: null, target: null };
  }
}

type Step =
  | { kind: "pick" }
  | { kind: "reading" }
  | { kind: "corners"; still: Still; found: boolean }
  | { kind: "noStill"; reason: string }
  | { kind: "uploading"; fraction: number };

export function NewSession() {
  const [player, setPlayer] = useState<Player | null>(null);
  const [settings, setSettings] = useState<Settings | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [step, setStep] = useState<Step>({ kind: "pick" });
  const [corners, setCorners] = useState<number[]>(DEFAULT_CORNERS);
  const [error, setError] = useState<string | null>(null);
  const [aim, setAim] = useState(lastAim);
  const input = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const id = activePlayerId();
    Promise.all([id ? api.player(id) : Promise.reject(new Error("Choose a player on the home screen first.")), api.settings()]).then(
      ([p, s]) => { setPlayer(p); setSettings(s); },
      (e) => setError(e.message),
    );
  }, []);

  const pick = async (f: File | undefined) => {
    if (!f || !settings) return;
    setFile(f);
    setError(null);
    setStep({ kind: "reading" });
    let still: Still;
    try {
      still = await grabStill(f);
    } catch (e) {
      setStep({ kind: "noStill", reason: (e as Error).message });
      return;
    }
    let found: number[] | null = null;
    try {
      found = await api.detectNet(still.blob, settings);
    } catch {
      /* the server can still look for the net during analysis */
    }
    setCorners(found ?? DEFAULT_CORNERS);
    setStep({ kind: "corners", still, found: !!found });
  };

  const upload = async (withCorners: boolean) => {
    if (!file || !player) return;
    setError(null);
    setStep({ kind: "uploading", fraction: 0 });
    try {
      localStorage.setItem(AIM_KEY, JSON.stringify(aim));
      const s = await api.uploadShooting(file, player.id, withCorners ? corners : null, aim, (fraction) => setStep({ kind: "uploading", fraction }));
      go(`/session/${s.id}`);
    } catch (e) {
      setError((e as Error).message);
      setStep(step.kind === "uploading" ? { kind: "pick" } : step);
    }
  };

  if (!player || !settings)
    return <><TopBar title="New session" back="#/" />{error ? <p class="error">{error}</p> : <div class="spinner" />}</>;

  const netText = `${settings.netWidthIn} × ${settings.netHeightIn} in net, ${settings.distanceFt} ft away`;

  return (
    <>
      <TopBar title="New session" back="#/" />
      {step.kind === "pick" && (
        <>
          <div class="card">
            <h3>Film it</h3>
            <ul class="tips">
              <li>Use the Camera app's <b>Slo-Mo</b> mode: the puck is only in the air for a split second.</li>
              <li>Phone on a tripod behind you, or beside you if the room is tight, at chest height. It mustn't move.</li>
              <li>The whole net in view, not hidden behind you.</li>
              <li>Light the room well. A black puck can't be seen against a black tarp: hang something light behind the net, or use a green or orange puck.</li>
              <li>No music or TV. Stickhandling between shots is fine; leave a couple of seconds between shots.</li>
            </ul>
          </div>
          <div class="card">
            <h3>What's this set for?</h3>
            <p class="hint" style={{ marginTop: 0, marginBottom: 10 }}>Shot type</p>
            <div class="chips">
              <button class={`chip ${aim.shotType == null ? "on" : ""}`} onClick={() => setAim({ ...aim, shotType: null })}>Mixed</button>
              {SHOT_TYPES.map((t) => (
                <button class={`chip ${aim.shotType === t.key ? "on" : ""}`} onClick={() => setAim({ ...aim, shotType: t.key })}>{t.label}</button>
              ))}
            </div>
            <p class="hint" style={{ marginBottom: 10 }}>Target, from where you stand</p>
            <div class="chips">
              <button class={`chip ${aim.target == null ? "on" : ""}`} onClick={() => setAim({ ...aim, target: null })}>No target</button>
              {TARGETS.map((t) => (
                <button class={`chip ${aim.target === t.key ? "on" : ""}`} onClick={() => setAim({ ...aim, target: t.key })}>{t.label}</button>
              ))}
            </div>
            <p class="hint">
              Pick a target and every shot is scored on whether it went there, with corners counting for more. Aim at the same spot
              for the whole clip.
            </p>
          </div>
          <div class="card">
            <h3>Upload the clip</h3>
            <p class="hint" style={{ marginTop: 0, marginBottom: 12 }}>
              For {player.name} · {netText}. <a href="#/settings">Change</a>
            </p>
            <input ref={input} type="file" accept="video/*" style={{ display: "none" }} onChange={(e) => pick(e.currentTarget.files?.[0])} />
            <button class="btn" onClick={() => input.current?.click()}>Choose a clip</button>
            <p class="hint">
              On iPhone, pick from Photos or from Files. If you saved the clip with Share → Save to Files, choosing it from Files
              sends the original slo-mo video.
            </p>
            {error && <p class="error">{error}</p>}
          </div>
        </>
      )}

      {step.kind === "reading" && (
        <div class="card center">
          <div class="spinner" />
          <p class="hint">Reading {file?.name} and looking for the net…</p>
        </div>
      )}

      {step.kind === "corners" && (
        <div class="card">
          <h3>{step.found ? "Check the net" : "Mark the net"}</h3>
          <p class="hint" style={{ marginTop: 0, marginBottom: 10 }}>
            {step.found
              ? "Check the red box sits on the inside of the posts and crossbar, and drag any corner that's off."
              : "Drag the four dots onto the inside corners of the net opening: both posts at the crossbar and at the floor."}
          </p>
          <CornerEditor src={step.still.url} width={step.still.width} height={step.still.height} corners={corners} onChange={setCorners} />
          <p class="hint">{file && `${file.name} · ${fmtBytes(file.size)}`}</p>
          <div class="stack" style={{ marginTop: 12 }}>
            <button class="btn" onClick={() => upload(true)}>Looks right, analyze</button>
            <button class="btn secondary" onClick={() => setStep({ kind: "pick" })}>Choose a different clip</button>
          </div>
          {error && <p class="error">{error}</p>}
        </div>
      )}

      {step.kind === "noStill" && (
        <div class="card">
          <h3>Can't show a preview</h3>
          <p class="hint" style={{ marginTop: 0 }}>
            This browser couldn't open the clip ({step.reason}), so the net corners can't be checked here. The server can still
            find a red net by itself.
          </p>
          <div class="stack" style={{ marginTop: 12 }}>
            <button class="btn" onClick={() => upload(false)}>Upload and let the server find the net</button>
            <button class="btn secondary" onClick={() => setStep({ kind: "pick" })}>Choose a different clip</button>
          </div>
          {error && <p class="error">{error}</p>}
        </div>
      )}

      {step.kind === "uploading" && (
        <div class="card">
          <h3>Uploading</h3>
          <div class="progress"><div style={{ width: `${Math.round(step.fraction * 100)}%` }} /></div>
          <p class="hint">
            {Math.round(step.fraction * 100)}% of {file ? fmtBytes(file.size) : ""}. Keep this page open until the upload finishes;
            after that you can leave and come back.
          </p>
        </div>
      )}
    </>
  );
}
