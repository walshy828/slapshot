import { useEffect, useState } from "preact/hooks";
import type { Call, Shot, Surface } from "./api";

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
