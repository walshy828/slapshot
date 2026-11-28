import { useEffect, useState } from "preact/hooks";
import { Icon, type IconName, Jersey } from "../icons";
import { go, POSITIONS, SHOT_TYPES } from "../lib";
import { choosePlayer, usePlayers } from "../player";

type Sheet = "start" | "roster" | null;
const OPEN = "slapshot:sheet";
export const openSheet = (s: Sheet) => dispatchEvent(new CustomEvent(OPEN, { detail: s }));

/** Header chip with the active player; opens the roster. */
export function PlayerSwitcher() {
  const { active } = usePlayers();
  if (!active) return null;
  return (
    <button class="switcher" onClick={() => openSheet("roster")} aria-label={`Player: ${active.name}. Switch player`}>
      <Jersey name={active.name} id={active.id} size={28} />
      <span>{active.name.split(" ")[0]}</span>
      <Icon name="down" size={16} />
    </button>
  );
}

const TABS: { route: string; label: string; icon: IconName }[] = [
  { route: "", label: "Rink", icon: "rink" },
  { route: "history", label: "History", icon: "history" },
  { route: "progress", label: "Progress", icon: "progress" },
  { route: "guide", label: "Guides", icon: "book" },
];

/** Bottom tab bar on phones, a side rail on wide screens, with the start button in the middle. */
export function Nav({ page }: { page: string }) {
  const current = page === "players" || page === "settings" ? page : TABS.find((t) => t.route === page)?.route ?? null;
  const tab = (t: (typeof TABS)[number]) => (
    <a class={`tab ${current === t.route ? "on" : ""}`} href={`#/${t.route}`} aria-current={current === t.route ? "page" : undefined}>
      <Icon name={t.icon} />
      <span>{t.label}</span>
    </a>
  );
  return (
    <nav class="nav" aria-label="Main">
      <a class="nav-brand" href="#/">SLAP<span>SHOT</span></a>
      {tab(TABS[0])}
      {tab(TABS[1])}
      <button class="fab" onClick={() => openSheet("start")} aria-label="Start a session">
        <span class="fab-puck"><Icon name="add" size={26} /></span>
        <span class="fab-label">Start session</span>
      </button>
      {tab(TABS[2])}
      {tab(TABS[3])}
      <a class={`tab rail-only ${current === "settings" ? "on" : ""}`} href="#/settings"><Icon name="settings" /><span>Settings</span></a>
    </nav>
  );
}

/** Bottom sheets: start a session, switch player. */
export function Sheets() {
  const [sheet, setSheet] = useState<Sheet>(null);
  useEffect(() => {
    const on = (e: Event) => setSheet((e as CustomEvent<Sheet>).detail);
    const close = () => setSheet(null);
    const esc = (e: KeyboardEvent) => e.key === "Escape" && close();
    addEventListener(OPEN, on);
    addEventListener("hashchange", close);
    addEventListener("keydown", esc);
    return () => { removeEventListener(OPEN, on); removeEventListener("hashchange", close); removeEventListener("keydown", esc); };
  }, []);
  if (!sheet) return null;
  return (
    <div class="sheet-scrim" onClick={(e) => e.target === e.currentTarget && setSheet(null)}>
      <div class="sheet" role="dialog" aria-modal="true" aria-label={sheet === "start" ? "Start a session" : "Roster"}>
        <div class="sheet-grip" />
        {sheet === "start" ? <StartSheet /> : <RosterSheet close={() => setSheet(null)} />}
      </div>
    </div>
  );
}

function StartSheet() {
  const { active } = usePlayers();
  return (
    <>
      <div class="sheet-head">
        <div class="eyebrow">{active ? `${active.name.split(" ")[0]} · ` : ""}Hit the ice</div>
        <h2>What are we working on?</h2>
      </div>
      <a class="start-opt red" href="#/shoot">
        <span class="start-ic"><Icon name="net" size={26} /></span>
        <span class="grow">
          <b>Shooting session</b>
          <small>Film from behind in Slo-Mo. Every shot called goal, post or miss, with placement and speed.</small>
        </span>
        <Icon name="chevron" class="chev" />
      </a>
      <div class="start-opt ice static">
        <span class="start-ic"><Icon name="video" size={26} /></span>
        <span class="grow">
          <b>Technique check</b>
          <small>Film three shots from the side. Every part of the shot scored, with drills to fix it.</small>
          <span class="seg tight" style={{ marginTop: 10, marginBottom: 0 }}>
            {SHOT_TYPES.map((t) => (
              <button onClick={() => go(`/technique/new/${t.key.toLowerCase()}`)}>{t.label}</button>
            ))}
          </span>
        </span>
      </div>
      <a class="start-opt" href="#/guide">
        <span class="start-ic"><Icon name="book" size={24} /></span>
        <span class="grow">
          <b>Warm up with a shot guide</b>
          <small>Videos, the shot step by step, and quick drills.</small>
        </span>
        <Icon name="chevron" class="chev" />
      </a>
    </>
  );
}

function RosterSheet({ close }: { close: () => void }) {
  const { players, active } = usePlayers();
  return (
    <>
      <div class="sheet-head"><h2>Roster</h2></div>
      <div class="list">
        {players?.map((p) => (
          <div class={`roster-row ${p.id === active?.id ? "on" : ""}`}>
            <button class="grow roster-pick" onClick={() => { choosePlayer(p.id); close(); }}>
              <Jersey name={p.name} id={p.id} size={44} />
              <span class="grow">
                <b>{p.name}</b>
                <small>{POSITIONS.find((x) => x.key === p.position)?.label ?? p.position} · shoots {p.shoots.toLowerCase()}</small>
              </span>
              {p.id === active?.id && <Icon name="check" class="good" />}
            </button>
            <a class="icon-btn" href={`#/players/${p.id}`} aria-label={`Edit ${p.name}`}><Icon name="edit" size={18} /></a>
          </div>
        ))}
      </div>
      <a class="btn secondary" href="#/players/new" style={{ marginTop: 12 }}><Icon name="add" size={18} />Add player</a>
    </>
  );
}
