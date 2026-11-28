import { useEffect, useState } from "preact/hooks";
import { api, type PlayerIn } from "../api";
import { TopBar } from "../components/TopBar";
import { go, POSITIONS, setActivePlayerId } from "../lib";

const BLANK: PlayerIn = {
  name: "", birthYear: new Date().getFullYear() - 12, position: "FORWARD", shoots: "LEFT", heightCm: 150, weightKg: 45,
  level: "PEEWEE", yearsPlaying: 0, stickFlex: null, goal: "",
};

export function PlayerForm({ id }: { id?: number }) {
  const [p, setP] = useState<PlayerIn | null>(id ? null : BLANK);
  const [levels, setLevels] = useState<{ key: string; label: string }[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api.levels().then(setLevels, () => {});
    if (id) api.player(id).then(({ id: _, ...rest }) => setP(rest), (e) => setError(e.message));
  }, [id]);

  if (!p) return <><TopBar title="Player" back="#/" />{error ? <p class="error">{error}</p> : <div class="spinner" />}</>;

  const set = <K extends keyof PlayerIn>(k: K, v: PlayerIn[K]) => setP({ ...p, [k]: v });
  const num = (v: string) => (v === "" ? NaN : Number(v));

  const save = async (e: Event) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const saved = id ? await api.updatePlayer(id, p) : await api.createPlayer(p);
      setActivePlayerId(saved.id);
      go("/");
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  };

  const remove = async () => {
    if (!id || !confirm(`Delete ${p.name} and all of their sessions? This can't be undone.`)) return;
    await api.deletePlayer(id);
    setActivePlayerId(null);
    go("/");
  };

  return (
    <>
      <TopBar title={id ? "Edit player" : "New player"} back="#/" />
      <form class="card" onSubmit={save}>
        <label class="field">
          <span>Name</span>
          <input value={p.name} maxLength={60} onInput={(e) => set("name", e.currentTarget.value)} required />
        </label>
        <label class="field">
          <span>Shoots</span>
          <div class="chips">
            {(["LEFT", "RIGHT"] as const).map((s) => (
              <button type="button" class={`chip ${p.shoots === s ? "on" : ""}`} onClick={() => set("shoots", s)}>
                {s === "LEFT" ? "Left" : "Right"}
              </button>
            ))}
          </div>
        </label>
        <div class="row">
          <label class="field">
            <span>Birth year</span>
            <input type="number" inputMode="numeric" value={p.birthYear} onInput={(e) => set("birthYear", num(e.currentTarget.value))} />
          </label>
          <label class="field">
            <span>Years playing</span>
            <input type="number" inputMode="numeric" value={p.yearsPlaying} onInput={(e) => set("yearsPlaying", num(e.currentTarget.value) || 0)} />
          </label>
        </div>
        <div class="row">
          <label class="field">
            <span>Height (cm)</span>
            <input type="number" inputMode="numeric" value={p.heightCm} onInput={(e) => set("heightCm", num(e.currentTarget.value))} />
          </label>
          <label class="field">
            <span>Weight (kg)</span>
            <input type="number" inputMode="numeric" value={p.weightKg} onInput={(e) => set("weightKg", num(e.currentTarget.value))} />
          </label>
        </div>
        <div class="row">
          <label class="field">
            <span>Position</span>
            <select value={p.position} onChange={(e) => set("position", e.currentTarget.value)}>
              {POSITIONS.map((x) => <option value={x.key}>{x.label}</option>)}
            </select>
          </label>
          <label class="field">
            <span>Level</span>
            <select value={p.level} onChange={(e) => set("level", e.currentTarget.value)}>
              {levels.map((x) => <option value={x.key}>{x.label}</option>)}
            </select>
          </label>
        </div>
        <label class="field">
          <span>Stick flex (optional)</span>
          <input
            type="number" inputMode="numeric" value={p.stickFlex ?? ""}
            onInput={(e) => set("stickFlex", e.currentTarget.value === "" ? null : num(e.currentTarget.value))}
          />
        </label>
        <label class="field">
          <span>Goal (optional)</span>
          <input value={p.goal} maxLength={300} placeholder="e.g. a quicker release" onInput={(e) => set("goal", e.currentTarget.value)} />
        </label>
        <button class="btn" disabled={busy || !p.name.trim()}>{busy ? "Saving…" : "Save"}</button>
        {error && <p class="error">{error}</p>}
      </form>
      {id && <button class="btn danger" onClick={remove}>Delete player</button>}
    </>
  );
}
