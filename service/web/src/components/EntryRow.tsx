import type { ShootingSession, TechniqueSession } from "../api";
import { Icon } from "../icons";
import { mph, scoreColor, shotLabel, verdict } from "../lib";
import { type Entry, relDay, timeOf } from "../stats";
import { Ring } from "./Charts";

/** One session in a list: a ring with its headline number, what it was, and when. */
export function EntryRow({ e, showDay = true }: { e: Entry; showDay?: boolean }) {
  return e.kind === "shooting" ? <ShootingRow s={e.s} showDay={showDay} /> : <TechniqueRow s={e.s} showDay={showDay} />;
}

const when = (t: number, showDay: boolean) => (showDay ? `${relDay(t)} · ${timeOf(t)}` : timeOf(t));

function Lead({ status, children }: { status: string; children: any }) {
  if (status === "processing") return <div class="lead"><div class="spinner small" /></div>;
  if (status === "failed") return <div class="lead failed"><Icon name="close" /></div>;
  return <div class="lead">{children}</div>;
}

function ShootingRow({ s, showDay }: { s: ShootingSession; showDay: boolean }) {
  const acc = s.goals != null && s.shots ? (s.goals * 100) / s.shots : null;
  let title: string;
  let sub: string;
  if (s.status === "processing") { title = "Analysing…"; sub = s.progress ?? "Tracking each shot"; }
  else if (s.status === "failed") { title = "Couldn't analyse"; sub = s.error ?? "Analysis failed"; }
  else {
    title = acc != null ? `${s.goals} goals on ${s.shots} shots` : `${s.shots ?? 0} shots`;
    sub = `${mph(s.avgMph)} mph avg · ${mph(s.maxMph)} top`;
  }
  return (
    <a class="entry" href={`#/session/${s.id}`}>
      <Lead status={s.status}>
        {acc != null ? <Ring value={acc / 100} label={`${Math.round(acc)}%`} color="var(--goal)" size={50} /> : <div class="lead-ic red"><Icon name="net" /></div>}
      </Lead>
      <div class="grow">
        <div class="tag red">Shooting · {when(s.createdAt, showDay)}</div>
        <div class="title">{title}</div>
        <div class={`sub ${s.status === "failed" ? "error-text" : ""}`}>{sub}</div>
      </div>
      <Icon name="chevron" class="chev" size={18} />
    </a>
  );
}

function TechniqueRow({ s, showDay }: { s: TechniqueSession; showDay: boolean }) {
  let title: string;
  let sub: string;
  if (s.status === "processing") { title = "Analysing…"; sub = s.progress ?? "Reviewing the clip"; }
  else if (s.status === "failed") { title = "Couldn't review"; sub = s.error ?? "Analysis failed"; }
  else if (s.overall == null) { title = "Couldn't be scored"; sub = "Open it to see why and reframe the next clip"; }
  else { title = verdict(s.overall); sub = `${s.shotsDetected ?? 0} shots · ${s.mode === "ai" ? "AI coach" : "body angles"}`; }
  return (
    <a class="entry" href={`#/technique/${s.id}`}>
      <Lead status={s.status}>
        {s.overall != null ? <Ring value={s.overall / 10} label={s.overall.toFixed(1)} color={scoreColor(s.overall)} size={50} /> : <div class="lead-ic"><Icon name="video" /></div>}
      </Lead>
      <div class="grow">
        <div class="tag ice">{shotLabel(s.shotType)} technique · {when(s.createdAt, showDay)}</div>
        <div class="title">{title}</div>
        <div class={`sub ${s.status === "failed" ? "error-text" : ""}`}>{sub}</div>
      </div>
      <Icon name="chevron" class="chev" size={18} />
    </a>
  );
}
