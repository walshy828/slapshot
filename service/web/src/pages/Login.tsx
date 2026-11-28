import { useState } from "preact/hooks";
import { api } from "../api";

export function Login({ onSignedIn }: { onSignedIn: () => void }) {
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: Event) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api.login(password);
      onSignedIn();
    } catch (err) {
      setError((err as Error).message);
      setBusy(false);
    }
  };

  return (
    <div class="shell">
      <div class="hero" style={{ marginTop: "12vh" }}>
        <div class="eyebrow">Off-ice shot tracker</div>
        <h2>
          SLAP<span style={{ color: "var(--ice)" }}>SHOT</span>
        </h2>
        <form onSubmit={submit}>
          <label class="field">
            <span>Password</span>
            <input
              type="password" autoComplete="current-password" value={password} autoFocus
              onInput={(e) => setPassword(e.currentTarget.value)}
            />
          </label>
          <button class="btn" disabled={busy || !password}>
            {busy ? "Signing in…" : "Sign in"}
          </button>
          {error && <p class="error">{error}</p>}
        </form>
      </div>
      <p class="hint center">The password is the server's SLAPSHOT_PASSWORD (or its API key if no password is set).</p>
    </div>
  );
}
