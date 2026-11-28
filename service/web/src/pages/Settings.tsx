import { useEffect, useState } from "preact/hooks";
import { api, type Me, type Settings } from "../api";
import { TopBar } from "../components/TopBar";
import { NET_PRESETS, SURFACES, UNITS } from "../lib";

export function SettingsPage({ me, onSignedOut }: { me: Me; onSignedOut: () => void }) {
  const [s, setS] = useState<Settings | null>(null);
  const [saved, setSaved] = useState<Settings | null>(null);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState<{ ok: boolean; text: string } | null>(null);

  useEffect(() => {
    api.settings().then((x) => {
      setS(x);
      setSaved(x);
    }, (e) => setMsg({ ok: false, text: e.message }));
  }, []);

  if (!s) return <><TopBar title="Settings" back="#/" />{msg ? <p class="error">{msg.text}</p> : <div class="spinner" />}</>;

  const set = <K extends keyof Settings>(k: K, v: Settings[K]) => {
    setS({ ...s, [k]: v });
    setMsg(null);
  };
  const dirty = JSON.stringify(s) !== JSON.stringify(saved);
  const netValid = s.netWidthIn >= 24 && s.netWidthIn <= 96 && s.netHeightIn >= 18 && s.netHeightIn <= 72 && s.postIn >= 0.25 && s.postIn <= 4;
  const num = (v: string) => (v === "" ? NaN : Number(v));

  const save = async () => {
    setBusy(true);
    try {
      const x = await api.saveSettings(s);
      setS(x);
      setSaved(x);
      setMsg({ ok: true, text: "Saved." });
    } catch (e) {
      setMsg({ ok: false, text: (e as Error).message });
    }
    setBusy(false);
  };

  const signOut = async () => {
    await api.logout();
    onSignedOut();
  };

  return (
    <>
      <TopBar title="Settings" back="#/" />
      <div class="card">
        <h3>Where you shoot</h3>
        <div class="chips">
          {SURFACES.map((x) => (
            <button class={`chip ${s.surface === x.key ? "on" : ""}`} onClick={() => set("surface", x.key)}>{x.label}</button>
          ))}
        </div>
        <p class="hint">{SURFACES.find((x) => x.key === s.surface)?.detail}</p>
      </div>

      <div class="card">
        <h3>Units</h3>
        <div class="chips">
          {UNITS.map((u) => (
            <button class={`chip ${s.units === u.key ? "on" : ""}`} onClick={() => set("units", u.key)}>{u.label}</button>
          ))}
        </div>
        <p class="hint">{UNITS.find((u) => u.key === s.units)?.detail} Distances stay in feet and the net in inches.</p>
      </div>

      <div class="card">
        <h3>Your net</h3>
        <div class="chips" style={{ marginBottom: 12 }}>
          {NET_PRESETS.map((n) => (
            <button
              class={`chip ${s.netWidthIn === n.w && s.netHeightIn === n.h && s.postIn === n.post ? "on" : ""}`}
              onClick={() => setS({ ...s, netWidthIn: n.w, netHeightIn: n.h, postIn: n.post })}
            >
              {n.label}
            </button>
          ))}
        </div>
        <div class="row">
          <label class="field"><span>Width (in)</span>
            <input type="number" inputMode="decimal" step="any" value={s.netWidthIn} onInput={(e) => set("netWidthIn", num(e.currentTarget.value))} />
          </label>
          <label class="field"><span>Height (in)</span>
            <input type="number" inputMode="decimal" step="any" value={s.netHeightIn} onInput={(e) => set("netHeightIn", num(e.currentTarget.value))} />
          </label>
          <label class="field"><span>Posts (in)</span>
            <input type="number" inputMode="decimal" step="any" value={s.postIn} onInput={(e) => set("postIn", num(e.currentTarget.value))} />
          </label>
        </div>
        <p class="hint">
          Measure the inside of the opening, post to post and floor to crossbar. Distance, speed and placement are all worked
          out from this size, so a wrong size throws them off.
        </p>
        {!netValid && <p class="error">Nets must be 24–96 in wide, 18–72 in high, with 0.25–4 in posts.</p>}
      </div>

      <div class="card">
        <h3>Distances</h3>
        <div class="row">
          <label class="field"><span>To goal line (ft)</span>
            <input type="number" inputMode="decimal" step="any" value={s.distanceFt} onInput={(e) => set("distanceFt", num(e.currentTarget.value))} />
          </label>
          <label class="field"><span>Phone behind (ft)</span>
            <input type="number" inputMode="decimal" step="any" value={s.cameraBehindFt} onInput={(e) => set("cameraBehindFt", num(e.currentTarget.value))} />
          </label>
        </div>
        <p class="hint">From where you shoot to the goal line, and how far the phone is behind you. Used to time shots from sound when a puck can't be tracked. Tracked shots measure their own distance from the net.</p>
      </div>

      <button class="btn" disabled={!dirty || busy || !netValid} onClick={save}>{busy ? "Saving…" : "Save settings"}</button>
      {msg && <p class={msg.ok ? "hint center" : "error"}>{msg.text}</p>}

      <div class="card" style={{ marginTop: 18 }}>
        <h3>Server</h3>
        <p class="hint" style={{ marginTop: 0 }}>
          Tracker {me.version} · body tracking {me.pose ? "on" : "off"} · AI review {me.ai ? "on" : "off (no Gemini key)"}
        </p>
        {me.passwordRequired && <div style={{ marginTop: 12 }}><button class="btn secondary" onClick={signOut}>Sign out</button></div>}
      </div>
    </>
  );
}
