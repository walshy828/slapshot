/** Training stats worked out in the browser from the session lists: streaks, weekly goal, badges and what to do next. */
import type { Progress, Reference, ShootingSession, ShotType, TechniqueSession, Trend } from "./api";
import type { IconName } from "./icons";
import { shotLabel, SHOT_TYPES } from "./lib";

export type Entry = { kind: "shooting"; s: ShootingSession } | { kind: "technique"; s: TechniqueSession };

const DAY_MS = 86_400_000;
/** Local calendar day as a number, so streaks follow the player's own midnight. */
export const dayNumber = (epochS: number) => {
  const d = new Date(epochS * 1000);
  return Math.floor((Date.UTC(d.getFullYear(), d.getMonth(), d.getDate())) / DAY_MS);
};
const today = () => dayNumber(Date.now() / 1000);
/** Monday-start weeks. 1970-01-01 was a Thursday. */
export const weekNumber = (day: number) => Math.floor((day + 3) / 7);

/** Sessions that count as training: anything uploaded, except clips that failed. */
const counted = (entries: Entry[]) => entries.filter((e) => e.s.status !== "failed");

export interface Streak {
  current: number;
  longest: number;
  /** Trained yesterday but not yet today: one session keeps the streak alive. */
  atRisk: boolean;
  trainedToday: boolean;
}

export function streak(entries: Entry[]): Streak {
  const days = new Set(counted(entries).map((e) => dayNumber(e.s.createdAt)));
  const t = today();
  const trainedToday = days.has(t);
  let start = trainedToday ? t : days.has(t - 1) ? t - 1 : null;
  let current = 0;
  if (start !== null) while (days.has(start - current)) current++;
  const sorted = [...days].sort((a, b) => a - b);
  let longest = 0;
  let run = 0;
  sorted.forEach((d, i) => {
    run = i > 0 && sorted[i - 1] === d - 1 ? run + 1 : 1;
    longest = Math.max(longest, run);
  });
  return { current, longest, atRisk: !trainedToday && current > 0, trainedToday };
}

const GOAL_KEY = (playerId: number) => `slapshot.weeklyGoal.${playerId}`;
export const weeklyGoal = (playerId: number) => Number(localStorage.getItem(GOAL_KEY(playerId))) || 3;
export const setWeeklyGoal = (playerId: number, n: number) => localStorage.setItem(GOAL_KEY(playerId), String(n));

export interface Week {
  /** Monday to Sunday of this week: sessions on each day, null for days still to come. */
  days: { label: string; count: number | null; today: boolean }[];
  /** Days trained this week (the goal counts days, so three clips in one evening is one day). */
  trained: number;
  goal: number;
  /** Weeks in a row the goal was met, counting this week once it's met. */
  weekStreak: number;
}

export function week(entries: Entry[], goal: number): Week {
  const byDay = new Map<number, number>();
  counted(entries).forEach((e) => {
    const d = dayNumber(e.s.createdAt);
    byDay.set(d, (byDay.get(d) ?? 0) + 1);
  });
  const t = today();
  const monday = t - ((t + 3) % 7);
  const days = ["M", "T", "W", "T", "F", "S", "S"].map((label, i) => {
    const d = monday + i;
    return { label, count: d > t ? null : byDay.get(d) ?? 0, today: d === t };
  });
  const trained = days.filter((d) => (d.count ?? 0) > 0).length;
  const daysInWeek = (w: number) => [...byDay.keys()].filter((d) => weekNumber(d) === w).length;
  const thisWeek = weekNumber(t);
  let weekStreak = trained >= goal ? 1 : 0;
  for (let w = thisWeek - 1; daysInWeek(w) >= goal; w--) weekStreak++;
  return { days, trained, goal, weekStreak };
}

/** The last `weeks` weeks as columns of 7 days (Monday first), with sessions per day. */
export function heatmap(entries: Entry[], weeks = 16) {
  const byDay = new Map<number, number>();
  counted(entries).forEach((e) => {
    const d = dayNumber(e.s.createdAt);
    byDay.set(d, (byDay.get(d) ?? 0) + 1);
  });
  const t = today();
  const firstMonday = t - ((t + 3) % 7) - (weeks - 1) * 7;
  const cols = Array.from({ length: weeks }, (_, w) =>
    Array.from({ length: 7 }, (_, i) => {
      const d = firstMonday + w * 7 + i;
      return { day: d, count: d > t ? -1 : byDay.get(d) ?? 0 };
    }),
  );
  const active = [...byDay.keys()].filter((d) => d >= firstMonday).length;
  return { cols, active, firstMonday };
}

export const dayDate = (day: number) => new Date(day * DAY_MS + new Date().getTimezoneOffset() * 60_000);

export interface Bests {
  topMph: number | null;
  bestAccuracy: number | null;
  bestScore: Partial<Record<ShotType, number>>;
  shotsTracked: number;
  sessions: number;
}

export function bests(entries: Entry[]): Bests {
  const shooting = entries.filter((e): e is Extract<Entry, { kind: "shooting" }> => e.kind === "shooting" && e.s.status === "done");
  const technique = entries.filter((e): e is Extract<Entry, { kind: "technique" }> => e.kind === "technique" && e.s.status === "done");
  const max = (xs: (number | null | undefined)[]) => {
    const v = xs.filter((x): x is number => x != null);
    return v.length ? Math.max(...v) : null;
  };
  const bestScore: Partial<Record<ShotType, number>> = {};
  technique.forEach(({ s }) => {
    if (s.overall != null) bestScore[s.shotType] = Math.max(bestScore[s.shotType] ?? 0, s.overall);
  });
  return {
    topMph: max(shooting.map((e) => e.s.maxMph)),
    bestAccuracy: max(shooting.map((e) => (e.s.goals != null && (e.s.shots ?? 0) >= 10 ? (e.s.goals * 100) / e.s.shots! : null))),
    bestScore,
    shotsTracked: shooting.reduce((n, e) => n + (e.s.shots ?? 0), 0),
    sessions: counted(entries).length,
  };
}

export interface Badge {
  key: string;
  name: string;
  detail: string;
  icon: IconName;
  /** 0-1 towards earning it. */
  progress: number;
  earned: boolean;
  /** What's left, e.g. "38 more shots". */
  left: string;
}

export function badges(entries: Entry[], s: Streak, b: Bests): Badge[] {
  const technique = entries.filter((e) => e.kind === "technique" && e.s.status === "done").map((e) => e.s as TechniqueSession);
  const types = new Set(technique.map((t) => t.shotType)).size;
  const bestOverall = Math.max(0, ...technique.map((t) => t.overall ?? 0));
  const mk = (key: string, name: string, detail: string, icon: IconName, have: number, need: number, unit: (n: number) => string): Badge => ({
    key, name, detail, icon, progress: Math.min(1, have / need), earned: have >= need, left: have >= need ? "Earned" : unit(Math.max(0, need - have)),
  });
  const plural = (n: number, w: string) => `${Math.ceil(n * 10) / 10} more ${w}${n === 1 ? "" : "s"}`;
  return [
    mk("first", "First puck", "Log your first session", "puck", b.sessions, 1, () => "1 session to go"),
    mk("hat", "Hat trick", "Train 3 days in a row", "flame", s.longest, 3, (n) => plural(n, "day")),
    mk("century", "Century", "100 shots tracked", "net", b.shotsTracked, 100, (n) => plural(n, "shot")),
    mk("sniper", "Sniper", "Score 50% in a session (10+ shots)", "target", b.bestAccuracy ?? 0, 50, (n) => `${Math.round(n)}% more`),
    mk("heavy", "Heavy shot", "Hit 50 mph", "bolt", b.topMph ?? 0, 50, (n) => `${Math.ceil(n)} mph faster`),
    mk("week", "Full week", "Train 7 days in a row", "calendar", s.longest, 7, (n) => plural(n, "day")),
    mk("triple", "Triple threat", "Technique-check a wrist, snap and slap shot", "stick", types, 3, (n) => plural(n, "shot type")),
    mk("ready", "Game ready", "Score 7.5 on a technique check", "shield", bestOverall, 7.5, (n) => `${n.toFixed(1)} points to go`),
    mk("500", "500 club", "500 shots tracked", "trophy", b.shotsTracked, 500, (n) => plural(n, "shot")),
    mk("rocket", "Rocket", "Hit 65 mph", "bolt", b.topMph ?? 0, 65, (n) => `${Math.ceil(n)} mph faster`),
    mk("top", "Top shelf", "Score 8.5 on a technique check", "trophy", bestOverall, 8.5, (n) => `${n.toFixed(1)} points to go`),
  ];
}

/** One line in the scouting report: something getting better, or something to work on. */
export interface Insight {
  tone: "up" | "work" | "flat";
  title: string;
  detail: string;
  href?: string;
}

const pct = (v: number) => `${Math.round(v)}%`;

/** What's improving and what needs work, from the progress trends and the change in each part of the shot. */
export function scouting(p: Progress, ref: Reference | null): { better: Insight[]; work: Insight[] } {
  const better: Insight[] = [];
  const work: Insight[] = [];
  const sh = p.shooting.sessions;
  const acc = sh.filter((x) => x.scoredPct != null).map((x) => x.scoredPct!);
  const spd = sh.filter((x) => x.avgMph != null).map((x) => x.avgMph!);
  const half = <T,>(xs: T[]) => [xs.slice(0, Math.floor(xs.length / 2)), xs.slice(-Math.floor(xs.length / 2))];
  const avg = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / Math.max(1, xs.length);

  const push = (t: Trend, up: Insight, down: Insight) => (t === "IMPROVING" ? better.push(up) : t === "DECLINING" ? work.push(down) : null);
  if (acc.length >= 3) {
    const [a, b] = half(acc);
    push(p.shooting.accuracyTrend,
      { tone: "up", title: "Accuracy", detail: `Up from ${pct(avg(a))} to ${pct(avg(b))} of shots scored`, href: "#/progress" },
      { tone: "work", title: "Accuracy", detail: `Down from ${pct(avg(a))} to ${pct(avg(b))}. Slow down and pick a corner each shot`, href: "#/progress" });
  }
  if (spd.length >= 3) {
    const [a, b] = half(spd);
    push(p.shooting.speedTrend,
      { tone: "up", title: "Shot speed", detail: `Averaging ${Math.round(avg(b))} mph, up ${Math.round(avg(b) - avg(a))} mph`, href: "#/progress" },
      { tone: "work", title: "Shot speed", detail: `Down to ${Math.round(avg(b))} mph. Focus on loading the stick`, href: "#/progress" });
  }

  // Each part of the shot, first check against latest, per shot type.
  const label = (k: string) => ref?.categories.find((c) => c.key === k)?.label ?? k.replace(/_/g, " ");
  const changes: { type: ShotType; key: string; from: number; to: number }[] = [];
  const lows: { type: ShotType; key: string; score: number }[] = [];
  for (const { key: type } of SHOT_TYPES) {
    const chrono = p.technique.sessions.filter((x) => x.shotType === type && x.overall != null);
    if (!chrono.length) continue;
    const first = chrono[0];
    const last = chrono[chrono.length - 1];
    for (const [k, v] of Object.entries(last.categories)) {
      if (chrono.length >= 2 && first.categories[k] != null) changes.push({ type, key: k, from: first.categories[k], to: v });
      lows.push({ type, key: k, score: v });
    }
  }
  changes.sort((a, b) => b.to - b.from - (a.to - a.from));
  changes.filter((c) => c.to - c.from >= 0.8).slice(0, 2).forEach((c) =>
    better.push({ tone: "up", title: `${label(c.key)} · ${shotLabel(c.type)}`, detail: `${c.from.toFixed(1)} → ${c.to.toFixed(1)} since your first check`, href: "#/progress" }));
  lows.sort((a, b) => a.score - b.score);
  lows.filter((c) => c.score < 6).slice(0, 2).forEach((c) =>
    work.push({ tone: "work", title: `${label(c.key)} · ${shotLabel(c.type)}`, detail: `Scored ${c.score.toFixed(1)} on your latest check`, href: `#/guide/${c.type.toLowerCase()}` }));

  return { better: better.slice(0, 3), work: work.slice(0, 3) };
}

/** The one thing to do next, with the button that does it. */
export interface NextStep {
  eyebrow: string;
  title: string;
  body: string;
  action: { label: string; href: string; icon: IconName };
  secondary?: { label: string; href: string };
  steps?: string[];
  tone: "ice" | "red" | "gold";
}

export function nextStep(entries: Entry[], s: Streak, focus: { text: string; drill: string; type: ShotType } | null): NextStep {
  const processing = entries.find((e) => e.s.status === "processing");
  if (entries.length === 0)
    return {
      eyebrow: "Your first shift", title: "Film a shooting session", tone: "red",
      body: "It takes about five minutes and shows where every shot went and how fast.",
      steps: ["Prop your phone behind you and film in Slo-Mo", "Take 15–30 shots, a couple of seconds apart", "Upload the clip here and check the net corners"],
      action: { label: "Start a shooting session", href: "#/shoot", icon: "net" },
      secondary: { label: "Or check your technique", href: "#/technique/new" },
    };
  if (processing)
    return {
      eyebrow: "In the video room", title: "Your clip is being analysed", tone: "ice",
      body: processing.s.progress ?? "This takes a minute or two. You can keep going and come back.",
      action: { label: "View progress", href: processing.kind === "shooting" ? `#/session/${processing.s.id}` : `#/technique/${processing.s.id}`, icon: "video" },
    };
  if (s.atRisk)
    return {
      eyebrow: `${s.current}-day streak on the line`, title: "Get a session in today", tone: "gold",
      body: focus ? `Today's focus: ${focus.text.charAt(0).toLowerCase()}${focus.text.slice(1)}.` : "Even 10 shots keeps the streak alive.",
      action: { label: "Start shooting", href: "#/shoot", icon: "net" },
      secondary: focus ? { label: `Re-check your ${shotLabel(focus.type).toLowerCase()} shot`, href: `#/technique/new/${focus.type.toLowerCase()}` } : undefined,
    };
  const lastTech = entries.find((e) => e.kind === "technique" && e.s.status === "done");
  const daysSinceTech = lastTech ? dayNumber(Date.now() / 1000) - dayNumber(lastTech.s.createdAt) : Infinity;
  if (focus && daysSinceTech < 14)
    return {
      eyebrow: "Current focus", title: focus.text, tone: "ice",
      body: focus.drill ? `Drill: ${focus.drill}` : "Work on it in your next session, then film a re-check.",
      action: { label: `Re-check ${shotLabel(focus.type).toLowerCase()} shot`, href: `#/technique/new/${focus.type.toLowerCase()}`, icon: "video" },
      secondary: { label: "See the drills", href: `#/guide/${focus.type.toLowerCase()}` },
    };
  return {
    eyebrow: daysSinceTech === Infinity ? "Level up" : "Time for a check-up", tone: "ice",
    title: daysSinceTech === Infinity ? "Get your technique scored" : `${daysSinceTech} days since your last technique check`,
    body: "Film three shots from the side and get every part of the shot scored, with drills for what to fix.",
    action: { label: "Start a technique check", href: "#/technique/new", icon: "video" },
    secondary: { label: "Or a shooting session", href: "#/shoot" },
  };
}

export function greeting(): string {
  const h = new Date().getHours();
  return h >= 5 && h < 12 ? "Morning skate" : h >= 12 && h < 17 ? "Afternoon session" : "Evening ice time";
}

/** "Today", "Yesterday", "Tue, Nov 25". */
export function relDay(epochS: number): string {
  const d = today() - dayNumber(epochS);
  if (d === 0) return "Today";
  if (d === 1) return "Yesterday";
  return new Date(epochS * 1000).toLocaleDateString(undefined, { weekday: "short", month: "short", day: "numeric" });
}
export const timeOf = (epochS: number) => new Date(epochS * 1000).toLocaleTimeString(undefined, { hour: "numeric", minute: "2-digit" });
