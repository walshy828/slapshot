import { useEffect, useState } from "preact/hooks";
import type { Call, Shot, ShotType, Surface, Target, Trend, Units } from "./api";

/** Hash routes (#/session/4) so the server only ever serves index.html. */
export function useRoute(): string[] {
  const read = () => (location.hash.replace(/^#\/?/, "") || "").split("/").filter(Boolean);
  const [parts, setParts] = useState(read);
  useEffect(() => {
    const on = () => {
      // Lets back buttons use the browser history once the player has moved around inside the app.
      sessionStorage.setItem("slapshot.nav", "1");
      setParts(read());
      window.scrollTo(0, 0);
    };
    addEventListener("hashchange", on);
    return () => removeEventListener("hashchange", on);
  }, []);
  return parts;
}

export const go = (path: string) => {
  location.hash = path.startsWith("#") ? path : `#${path}`;
};

/** Moves on without leaving the current page in the history, e.g. from an upload to its result. */
export const replaceRoute = (path: string) => {
  location.replace(path.startsWith("#") ? path : `#${path}`);
};

const ACTIVE_PLAYER = "slapshot.player";
export const activePlayerId = () => Number(localStorage.getItem(ACTIVE_PLAYER)) || null;
export const setActivePlayerId = (id: number | null) =>
  id ? localStorage.setItem(ACTIVE_PLAYER, String(id)) : localStorage.removeItem(ACTIVE_PLAYER);

export const CALL_LABEL: Record<Call, string> = {
  GOAL: "Goal",
  POST: "Post",
  CROSSBAR: "Crossbar",
  MISS: "Miss",
  UNKNOWN: "Not tracked",
};

export const callClass = (c: Call) =>
  c === "GOAL" ? "goal" : c === "POST" || c === "CROSSBAR" ? "iron" : c === "MISS" ? "miss" : "unknown";

/** "Goal · top right", "Miss · wide left", "Post". */
export function describe(s: Shot): string {
  const where = s.call === "MISS" ? s.miss : s.call === "UNKNOWN" ? null : s.zone;
  const text = where?.toLowerCase().replace(/[-_]/g, " ");
  return CALL_LABEL[s.call] + (text ? ` · ${text}` : "");
}

export const SURFACES: { key: Surface; label: string; detail: string }[] = [
  { key: "SYNTHETIC", label: "Synthetic ice or shooting pad", detail: "Off-ice at home, in shoes." },
  { key: "HARD_FLOOR", label: "Concrete, wood or garage floor", detail: "Off-ice at home, in shoes." },
  { key: "ICE", label: "Real ice", detail: "On skates." },
];

export const NET_PRESETS = [
  { label: "Regulation 72 × 48", w: 72, h: 48, post: 2.375 },
  { label: "60 × 48", w: 60, h: 48, post: 2 },
  { label: "54 × 44", w: 54, h: 44, post: 1.5 },
  { label: "Mini 36 × 24", w: 36, h: 24, post: 1 },
];

export const POSITIONS = [
  { key: "FORWARD", label: "Forward" },
  { key: "DEFENSE", label: "Defense" },
  { key: "GOALIE", label: "Goalie" },
];

export const fmtDate = (epochS: number) =>
  new Date(epochS * 1000).toLocaleString(undefined, { weekday: "short", month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });

export const mph = (v: number | null | undefined) => (v == null ? "–" : `${Math.round(v)}`);

export const fmtBytes = (n: number) =>
  n > 1e9 ? `${(n / 1e9).toFixed(1)} GB` : n > 1e6 ? `${Math.round(n / 1e6)} MB` : `${Math.round(n / 1e3)} KB`;

export const UNITS: { key: Units; label: string; detail: string }[] = [
  { key: "IMPERIAL", label: "Imperial", detail: "Heights in feet and inches, weights in pounds." },
  { key: "METRIC", label: "Metric", detail: "Heights in centimetres, weights in kilograms." },
];

const CM_PER_IN = 2.54;
const KG_PER_LB = 0.45359237;

/** 157.5 cm → [5, 2] (feet, inches). */
export function cmToFtIn(cm: number): [number, number] {
  const total = Math.round(cm / CM_PER_IN);
  return [Math.floor(total / 12), total % 12];
}
export const ftInToCm = (ft: number, inches: number) => (ft * 12 + inches) * CM_PER_IN;
export const kgToLb = (kg: number) => Math.round(kg / KG_PER_LB);
export const lbToKg = (lb: number) => lb * KG_PER_LB;

export const SHOT_TYPES: { key: ShotType; label: string }[] = [
  { key: "WRIST", label: "Wrist" },
  { key: "SNAP", label: "Snap" },
  { key: "SLAP", label: "Slap" },
];

/** Targets a shooting set can aim at, named from the shooter's view. Harder targets count for more. */
export const TARGETS: { key: Target; label: string }[] = [
  { key: "ANY", label: "Anywhere" },
  { key: "TOP_LEFT", label: "Top left" },
  { key: "TOP_RIGHT", label: "Top right" },
  { key: "BOTTOM_LEFT", label: "Bottom left" },
  { key: "BOTTOM_RIGHT", label: "Bottom right" },
  { key: "FIVE_HOLE", label: "Five hole" },
];
export const targetLabel = (t: Target | null | undefined) => TARGETS.find((x) => x.key === t)?.label ?? "No target";

export const shotLabel = (t: ShotType) => SHOT_TYPES.find((x) => x.key === t)?.label ?? t;

export const TREND_LABEL: Record<Trend, string> = {
  IMPROVING: "Improving",
  FLAT: "Holding steady",
  DECLINING: "Declining",
  NOT_ENOUGH_DATA: "Need more sessions",
};
export const trendClass = (t: Trend) => (t === "IMPROVING" ? "good" : t === "DECLINING" ? "bad" : "");

/** Same words the Android app uses for an overall technique score. */
export function verdict(score: number): string {
  if (score >= 8.5) return "Top shelf";
  if (score >= 7.5) return "Game ready";
  if (score >= 6.0) return "Solid base";
  if (score >= 4.5) return "Getting there";
  return "Back to basics";
}
export const scoreColor = (score: number) => (score >= 7.5 ? "var(--goal)" : score >= 5 ? "var(--iron)" : "var(--miss)");

/** A body measurement as the app shows it: 52°, 1.5×, 75%, 0.42 s, 0.12×, +0.3×. */
export function fmtMetric(key: string, v: number): string {
  if (key === "stance_width") return `${v.toFixed(1)}×`;
  if (key === "weight_shift") return `${Math.round(v * 100)}%`;
  if (key === "release_time") return `${v.toFixed(2)} s`;
  if (key === "finish_balance") return `${v.toFixed(2)}×`;
  if (key === "follow_through_height") return `${v >= 0 ? "+" : "−"}${Math.abs(v).toFixed(1)}×`;
  return `${Math.round(v)}°`;
}

/** Metrics where less is always better; their target is shown as a ceiling, e.g. "≤0.60 s". */
export const ONE_SIDED = new Set(["release_time", "finish_balance"]);

/** How a metric reads in a before/after table: value scale, decimals and suffix. */
export function metricDisplay(key: string): { scale: number; digits: number; suffix: string } {
  if (key === "weight_shift") return { scale: 100, digits: 0, suffix: "%" };
  if (key === "stance_width" || key === "follow_through_height") return { scale: 1, digits: 1, suffix: "×" };
  if (key === "finish_balance") return { scale: 1, digits: 2, suffix: "×" };
  if (key === "release_time") return { scale: 1, digits: 2, suffix: " s" };
  return { scale: 1, digits: 0, suffix: "°" };
}

/** "+0.6", "−2", or "±0.0" when the change rounds to nothing. */
export function signed(v: number, digits = 1): string {
  const text = Math.abs(v).toFixed(digits);
  if (Number(text) === 0) return `±${text}`;
  return `${v > 0 ? "+" : "−"}${text}`;
}
export const deltaClass = (v: number, threshold = 0.2) => (v > threshold ? "good" : v < -threshold ? "bad" : "");

/** The app's trend rule: the later half's average against the earlier half's, needing at least 3 sessions. */
export function trendOf(values: number[], threshold = 0.3): Trend {
  if (values.length < 3) return "NOT_ENOUGH_DATA";
  const half = Math.floor(values.length / 2);
  const avg = (xs: number[]) => xs.reduce((a, b) => a + b, 0) / xs.length;
  const delta = avg(values.slice(-half)) - avg(values.slice(0, half));
  return delta > threshold ? "IMPROVING" : delta < -threshold ? "DECLINING" : "FLAT";
}
