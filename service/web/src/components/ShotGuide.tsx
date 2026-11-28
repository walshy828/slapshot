import { useEffect, useState } from "preact/hooks";
import type { ShotType } from "../api";
import { embedUrl, GUIDES, thumbUrl, todaysVideo, watchUrl } from "../drills";

/**
 * One video at a time from a shot's rotation, starting on today's pick. Shows a thumbnail until tapped, so nothing
 * loads from YouTube until the player asks for it.
 */
export function VideoCarousel({ shotType }: { shotType: ShotType }) {
  const videos = GUIDES[shotType].videos;
  const [index, setIndex] = useState(() => todaysVideo(shotType));
  const [playing, setPlaying] = useState(false);

  useEffect(() => {
    setIndex(todaysVideo(shotType));
    setPlaying(false);
  }, [shotType]);

  const v = videos[index];
  const step = (by: number) => {
    setIndex((i) => (i + by + videos.length) % videos.length);
    setPlaying(false);
  };

  return (
    <div>
      <div class="video">
        {playing ? (
          <iframe
            src={embedUrl(v.id)}
            title={v.title}
            allow="autoplay; encrypted-media; picture-in-picture; fullscreen"
            allowFullScreen
            referrerpolicy="strict-origin-when-cross-origin"
          />
        ) : (
          <button class="poster" onClick={() => setPlaying(true)} aria-label={`Play ${v.title}`}>
            <img src={thumbUrl(v.id)} alt="" loading="lazy" />
            <span class="play">▶</span>
          </button>
        )}
      </div>
      <div class="video-meta">
        <button class="icon-btn" onClick={() => step(-1)} aria-label="Previous video">‹</button>
        <div class="grow">
          <div class="title">{v.title}</div>
          <div class="sub">{v.channel} · {v.why}</div>
        </div>
        <button class="icon-btn" onClick={() => step(1)} aria-label="Next video">›</button>
      </div>
      <div class="dots">
        {videos.map((x, i) => (
          <button class={i === index ? "on" : ""} onClick={() => { setIndex(i); setPlaying(false); }} aria-label={x.title} />
        ))}
      </div>
      <div class="hint center" style={{ marginTop: 4 }}>
        {index === todaysVideo(shotType) ? "Today's pick · " : ""}{index + 1} of {videos.length} ·{" "}
        <a href={watchUrl(v.id)} target="_blank" rel="noopener noreferrer">Open in YouTube ↗</a>
      </div>
    </div>
  );
}

/** The shot in order: what to picture before filming it. */
export function Phases({ shotType }: { shotType: ShotType }) {
  return (
    <ol class="phases">
      {GUIDES[shotType].phases.map((p) => (
        <li>
          <b>{p.name}.</b> {p.cue}
        </li>
      ))}
    </ol>
  );
}

export function Drills({ shotType }: { shotType: ShotType }) {
  return (
    <div class="list">
      {GUIDES[shotType].drills.map((d) => (
        <div class="item" style={{ alignItems: "flex-start" }}>
          <div class="grow">
            <div class="row" style={{ justifyContent: "space-between" }}>
              <span class="title" style={{ flex: "none" }}>{d.name}</span>
              <span class="tag" style={{ flex: "none" }}>{d.reps}</span>
            </div>
            <div class="sub">{d.how}</div>
          </div>
        </div>
      ))}
    </div>
  );
}

export function WatchFor({ shotType }: { shotType: ShotType }) {
  return <ul class="tips">{GUIDES[shotType].watchFor.map((x) => <li>{x}</li>)}</ul>;
}
