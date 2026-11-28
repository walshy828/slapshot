import { useEffect, useState } from "preact/hooks";
import { api } from "./api";
import type { Entry } from "./stats";

/** Every shooting session and technique check for a player, newest first, refreshed while any is analysing. */
export function useEntries(playerId: number | null | undefined) {
  const [entries, setEntries] = useState<Entry[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (!playerId) return;
    let timer: number | undefined;
    let live = true;
    const load = () =>
      Promise.all([api.sessions(playerId), api.techniqueSessions(playerId)]).then(([sh, te]) => {
        if (!live) return;
        const all: Entry[] = [
          ...sh.map((s) => ({ kind: "shooting" as const, s })),
          ...te.map((s) => ({ kind: "technique" as const, s })),
        ].sort((x, y) => y.s.createdAt - x.s.createdAt);
        setEntries(all);
        if (all.some((e) => e.s.status === "processing")) timer = window.setTimeout(load, 4000);
      }, (e) => live && setError(e.message));
    setEntries(null);
    load();
    return () => { live = false; clearTimeout(timer); };
  }, [playerId]);
  return { entries, error };
}
