import { useEffect, useRef, useState } from "preact/hooks";
import { api, type Me, type Player, type ShotType } from "../api";
import { Phases, VideoCarousel } from "../components/ShotGuide";
import { TopBar } from "../components/TopBar";
import { activePlayerId, fmtBytes, go, SHOT_TYPES } from "../lib";

const GUIDE_HIDDEN = "slapshot.guideHidden";

export function NewTechnique({ me, initial }: { me: Me; initial?: string }) {
  const [player, setPlayer] = useState<Player | null>(null);
  const [shotType, setShotType] = useState<ShotType>(SHOT_TYPES.find((t) => t.key.toLowerCase() === initial)?.key ?? "WRIST");
  const [guide, setGuide] = useState(localStorage.getItem(GUIDE_HIDDEN) !== "1");
  const [mode, setMode] = useState<"ai" | "local">(me.ai ? "ai" : "local");
  const [upload, setUpload] = useState<{ file: File; fraction: number } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const input = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const id = activePlayerId();
    if (!id) return setError("Choose a player on the home screen first.");
    api.player(id).then(setPlayer, (e) => setError(e.message));
  }, []);

  const toggleGuide = (on: boolean) => {
    setGuide(on);
    localStorage.setItem(GUIDE_HIDDEN, on ? "0" : "1");
  };

  const send = async (file: File | undefined) => {
    if (!file || !player) return;
    setError(null);
    setUpload({ file, fraction: 0 });
    try {
      const t = await api.uploadTechnique(file, player.id, shotType, mode, (fraction) => setUpload({ file, fraction }));
      go(`/technique/${t.id}`);
    } catch (e) {
      setError((e as Error).message);
      setUpload(null);
    }
  };

  if (!player) return <><TopBar title="Technique check" back="#/" />{error ? <p class="error">{error}</p> : <div class="spinner" />}</>;

  if (upload)
    return (
      <>
        <TopBar title="Technique check" back="#/" />
        <div class="card">
          <h3>Uploading</h3>
          <div class="progress"><div style={{ width: `${Math.round(upload.fraction * 100)}%` }} /></div>
          <p class="hint">
            {Math.round(upload.fraction * 100)}% of {fmtBytes(upload.file.size)}. Keep this page open until the upload finishes.
          </p>
        </div>
      </>
    );

  const handed = player.shoots === "LEFT" ? "left" : "right";
  return (
    <>
      <TopBar title="Technique check" back="#/" />
      <div class="card">
        <h3>Shot type</h3>
        <div class="chips">
          {SHOT_TYPES.map((t) => (
            <button class={`chip ${shotType === t.key ? "on" : ""}`} onClick={() => setShotType(t.key)}>{t.label}</button>
          ))}
        </div>
      </div>

      <div class="card">
        <div class="row" style={{ justifyContent: "space-between", marginBottom: guide ? 10 : 0 }}>
          <h3 style={{ margin: 0, flex: "none" }}>Watch it first</h3>
          <button class="linkish" style={{ flex: "none", padding: 0 }} onClick={() => toggleGuide(!guide)}>{guide ? "Hide" : "Show"}</button>
        </div>
        {guide && (
          <>
            <VideoCarousel shotType={shotType} />
            <h3 style={{ marginTop: 14 }}>Picture it</h3>
            <Phases shotType={shotType} />
            <a class="linkish" href={`#/guide/${shotType.toLowerCase()}`}>Drills and more videos ›</a>
          </>
        )}
      </div>

      <div class="card">
        <h3>Film it</h3>
        <ul class="tips">
          <li>From the side, about 10–15 ft away, with {player.name}'s whole body, stick and the puck in frame.</li>
          <li>Phone on a tripod or a steady surface at hip height. Normal video is fine; Slo-Mo isn't needed.</li>
          <li>Take about 3 shots, a couple of seconds apart, all the same type.</li>
          <li>Good light, and nothing busy moving behind {player.name}.</li>
        </ul>
        <p class="hint">Scored for a {handed}-handed {SHOT_TYPES.find((t) => t.key === shotType)!.label.toLowerCase()} shot.</p>
      </div>

      <div class="card">
        <h3>Review</h3>
        <div class="chips">
          <button class={`chip ${mode === "ai" ? "on" : ""}`} disabled={!me.ai} onClick={() => setMode("ai")}>AI coach</button>
          <button class={`chip ${mode === "local" ? "on" : ""}`} onClick={() => setMode("local")}>Body angles only</button>
        </div>
        <p class="hint">
          {mode === "ai"
            ? "Scores all seven parts of the shot with written notes and drills, helped by the body angles measured on the server. The clip goes to Google's Gemini."
            : "Scores stance, weight transfer and rotation from measured body angles. Nothing leaves your server; release, stick and puck aren't scored."}
          {!me.ai && " AI review needs a GEMINI_API_KEY on the server."}
        </p>
      </div>

      <input ref={input} type="file" accept="video/*" style={{ display: "none" }} onChange={(e) => send(e.currentTarget.files?.[0])} />
      <button class="btn" onClick={() => input.current?.click()}>Choose a clip and analyze</button>
      {error && <p class="error">{error}</p>}
    </>
  );
}
