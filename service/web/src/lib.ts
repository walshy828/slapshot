import { useEffect, useState } from "preact/hooks";
import type { Call, Shot, Surface, Units } from "./api";

/** Hash routes (#/session/4) so the server only ever serves index.html. */
export function useRoute(): string[] {
  const read = () => (location.hash.replace(/^#\/?/, "") || "").split("/").filter(Boolean);
  const [parts, setParts] = useState(read);
  useEffect(() => {
    const on = () => {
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
