import { useEffect, useState } from "preact/hooks";
import { api, type Player } from "./api";
import { activePlayerId, setActivePlayerId } from "./lib";

/** The roster and the active player, shared by the header, the tabs and every page. */
type State = { players: Player[] | null; activeId: number | null; error: string | null };
let state: State = { players: null, activeId: activePlayerId(), error: null };
const listeners = new Set<() => void>();
const emit = () => listeners.forEach((l) => l());

export function choosePlayer(id: number | null) {
  setActivePlayerId(id);
  state = { ...state, activeId: id };
  emit();
}

export async function reloadPlayers() {
  try {
    const players = await api.players();
    const keep = players.find((p) => p.id === activePlayerId()) ?? players[0];
    setActivePlayerId(keep?.id ?? null);
    state = { players, activeId: keep?.id ?? null, error: null };
  } catch (e) {
    state = { ...state, error: (e as Error).message };
  }
  emit();
}

export function usePlayers() {
  const [, tick] = useState(0);
  useEffect(() => {
    const l = () => tick((n) => n + 1);
    listeners.add(l);
    if (state.players === null) reloadPlayers();
    return () => { listeners.delete(l); };
  }, []);
  const active = state.players?.find((p) => p.id === state.activeId) ?? null;
  return { players: state.players, active, error: state.error };
}
