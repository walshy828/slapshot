import type { ShotType } from "../api";
import { Drills, Phases, VideoCarousel, WatchFor } from "../components/ShotGuide";
import { TopBar } from "../components/TopBar";
import { GUIDES } from "../drills";
import { go, SHOT_TYPES } from "../lib";

/** Shot guides: a rotating video, what to picture, and quick drills for each shot type. */
export function Guide({ type }: { type?: string }) {
  const shotType = (SHOT_TYPES.find((t) => t.key.toLowerCase() === type)?.key ?? "WRIST") as ShotType;
  const label = SHOT_TYPES.find((t) => t.key === shotType)!.label;
  return (
    <>
      <TopBar title="Shot guides" back="#/" />
      <div class="seg">
        {SHOT_TYPES.map((t) => (
          <button class={t.key === shotType ? "on" : ""} onClick={() => go(`/guide/${t.key.toLowerCase()}`)}>{t.label}</button>
        ))}
      </div>

      <div class="card">
        <div class="eyebrow">{label} shot</div>
        <p style={{ margin: "4px 0 12px" }}>{GUIDES[shotType].when}</p>
        <VideoCarousel shotType={shotType} />
      </div>

      <div class="card">
        <h3>Watch for</h3>
        <WatchFor shotType={shotType} />
      </div>

      <div class="card">
        <h3>Picture it</h3>
        <p class="hint" style={{ marginTop: 0, marginBottom: 10 }}>Run through these in your head before each shot. Slowly first, then at full speed.</p>
        <Phases shotType={shotType} />
      </div>

      <div class="card">
        <h3>Quick drills</h3>
        <Drills shotType={shotType} />
      </div>

      <button class="btn" onClick={() => go(`/technique/new/${shotType.toLowerCase()}`)}>Film a {label.toLowerCase()} shot for a technique check</button>
      <p class="hint center" style={{ marginTop: 10 }}>Videos are from their creators on YouTube and play there.</p>
    </>
  );
}
