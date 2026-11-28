import { useEffect, useState } from "preact/hooks";
import { api, type PlayerIn, type Units } from "../api";
import { TopBar } from "../components/TopBar";
import { cmToFtIn, ftInToCm, go, kgToLb, lbToKg, POSITIONS, setActivePlayerId } from "../lib";
import { choosePlayer, reloadPlayers } from "../player";

// 5 ft and 100 lb, a typical 12-year-old.
const BLANK: PlayerIn = {
  name: "", birthYear: new Date().getFullYear() - 12, position: "FORWARD", shoots: "LEFT", heightCm: 152.4, weightKg: 45.4,
  level: "PEEWEE", yearsPlaying: 0, stickFlex: null, goal: "",
};

export function PlayerForm({ id }: { id?: number }) {
  const [p, setP] = useState<PlayerIn | null>(null);
  const [units, setUnits] = useState<Units>("IMPERIAL");
  // What's typed in the height and weight boxes, in the chosen units; converted to cm and kg on save.
  const [body, setBody] = useState({ ft: "", inches: "", lb: "", cm: "", kg: "" });
  const [levels, setLevels] = useState<{ key: string; label: string }[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    api.levels().then(setLevels, () => {});
    Promise.all([api.settings(), id ? api.player(id) : Promise.resolve({ id: 0, ...BLANK })]).then(([s, { id: _, ...player }]) => {
      const [ft, inches] = cmToFtIn(player.heightCm);
      setUnits(s.units);
      setBody({
        ft: String(ft), inches: String(inches), lb: String(kgToLb(player.weightKg)),
        cm: String(Math.round(player.heightCm)), kg: String(Math.round(player.weightKg)),
      });
      setP(player);
    }, (e) => setError(e.message));
  }, [id]);

  if (!p) return <><TopBar title="Player" back="#/" />{error ? <p class="error">{error}</p> : <div class="spinner" />}</>;

  const set = <K extends keyof PlayerIn>(k: K, v: PlayerIn[K]) => setP({ ...p, [k]: v });
  const num = (v: string) => (v === "" ? NaN : Number(v));

  const n = (v: string) => (v.trim() === "" ? NaN : Number(v));
  const heightCm = units === "IMPERIAL" ? ftInToCm(n(body.ft), n(body.inches) || 0) : n(body.cm);
  const weightKg = units === "IMPERIAL" ? lbToKg(n(body.lb)) : n(body.kg);
  const bodyOk = heightCm >= 80 && heightCm <= 230 && weightKg >= 15 && weightKg <= 200;
  const setBodyField = (k: keyof typeof body, v: string) => setBody({ ...body, [k]: v });

  const save = async (e: Event) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const out = { ...p, heightCm, weightKg };
      const saved = id ? await api.updatePlayer(id, out) : await api.createPlayer(out);
      setActivePlayerId(saved.id);
      await reloadPlayers();
      choosePlayer(saved.id);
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
    await reloadPlayers();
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
        {units === "IMPERIAL" ? (
          <div class="row">
            <label class="field">
              <span>Height (ft)</span>
              <input type="number" inputMode="numeric" min={2} max={7} value={body.ft} onInput={(e) => setBodyField("ft", e.currentTarget.value)} />
            </label>
            <label class="field">
              <span>(in)</span>
              <input type="number" inputMode="numeric" min={0} max={11} value={body.inches} onInput={(e) => setBodyField("inches", e.currentTarget.value)} />
            </label>
            <label class="field">
              <span>Weight (lb)</span>
              <input type="number" inputMode="numeric" value={body.lb} onInput={(e) => setBodyField("lb", e.currentTarget.value)} />
            </label>
          </div>
        ) : (
          <div class="row">
            <label class="field">
              <span>Height (cm)</span>
              <input type="number" inputMode="numeric" value={body.cm} onInput={(e) => setBodyField("cm", e.currentTarget.value)} />
            </label>
            <label class="field">
              <span>Weight (kg)</span>
              <input type="number" inputMode="numeric" value={body.kg} onInput={(e) => setBodyField("kg", e.currentTarget.value)} />
            </label>
          </div>
        )}
        {!bodyOk && <p class="error" style={{ marginTop: -4, marginBottom: 12 }}>Check the height and weight.</p>}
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
        <button class="btn" disabled={busy || !p.name.trim() || !bodyOk}>{busy ? "Saving…" : "Save"}</button>
        <p class="hint">Units are set in Settings.</p>
        {error && <p class="error">{error}</p>}
      </form>
      {id && <button class="btn danger" onClick={remove}>Delete player</button>}
    </>
  );
}
