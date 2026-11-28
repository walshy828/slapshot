import { render } from "preact";
import { useEffect, useState } from "preact/hooks";
import { api, type Me, whenSignedOut } from "./api";
import { useRoute } from "./lib";
import { Login } from "./pages/Login";
import { Home } from "./pages/Home";
import { PlayerForm } from "./pages/PlayerForm";
import { SettingsPage } from "./pages/Settings";
import { NewSession } from "./pages/NewSession";
import { SessionView } from "./pages/SessionView";
import { NewTechnique } from "./pages/NewTechnique";
import { TechniqueView } from "./pages/TechniqueView";
import { ProgressPage } from "./pages/ProgressPage";
import { Compare } from "./pages/Compare";
import { Guide } from "./pages/Guide";
import "./styles.css";

function App() {
  const [me, setMe] = useState<Me | null>(null);
  const [error, setError] = useState<string | null>(null);
  const route = useRoute();

  const load = () =>
    api.me().then(setMe, (e) => setError(e.message));

  useEffect(() => {
    load();
    whenSignedOut(() => setMe((m) => (m ? { ...m, signedIn: false } : m)));
  }, []);

  if (error) return <div class="shell"><div class="card"><p class="error">{error}</p><button class="btn" onClick={() => { setError(null); load(); }}>Try again</button></div></div>;
  if (!me) return <div class="shell"><div class="spinner" /></div>;
  if (!me.signedIn) return <Login onSignedIn={load} />;

  const [page, id] = route;
  const num = id ? Number(id) : undefined;
  let view;
  if (page === "players" && id === "new") view = <PlayerForm />;
  else if (page === "players" && num) view = <PlayerForm id={num} />;
  else if (page === "settings") view = <SettingsPage me={me} onSignedOut={load} />;
  else if (page === "shoot") view = <NewSession />;
  else if (page === "session" && num) view = <SessionView id={num} />;
  else if (page === "technique" && id === "new") view = <NewTechnique me={me} initial={route[2]} />;
  else if (page === "technique" && num) view = <TechniqueView id={num} />;
  else if (page === "guide") view = <Guide type={id} />;
  else if (page === "progress") view = <ProgressPage />;
  else if (page === "compare" && (id === "shooting" || id === "technique") && route[2] && route[3])
    view = <Compare kind={id} a={Number(route[2])} b={Number(route[3])} />;
  else view = <Home />;
  return <div class="shell">{view}</div>;
}

render(<App />, document.getElementById("app")!);

if ("serviceWorker" in navigator && import.meta.env.PROD) {
  addEventListener("load", () => navigator.serviceWorker.register("/sw.js").catch(() => {}));
}
