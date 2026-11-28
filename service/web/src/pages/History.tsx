import { useState } from "preact/hooks";
import { EntryRow } from "../components/EntryRow";
import { openSheet } from "../components/Shell";
import { TopBar } from "../components/TopBar";
import { Icon } from "../icons";
import { usePlayers } from "../player";
import { dayNumber, type Entry, relDay, weekNumber } from "../stats";
import { useEntries } from "../useEntries";

type Filter = "all" | "shooting" | "technique";

/** Every session, grouped by week then day, with a filter by kind. */
export function History() {
  const { active } = usePlayers();
  const { entries, error } = useEntries(active?.id);
  const [filter, setFilter] = useState<Filter>(() => (sessionStorage.getItem("slapshot.historyFilter") as Filter) || "all");
  const choose = (f: Filter) => { sessionStorage.setItem("slapshot.historyFilter", f); setFilter(f); };

  if (error) return <><TopBar title="History" /><p class="error">{error}</p></>;
  if (!entries) return <><TopBar title="History" /><div class="spinner" /></>;

  const shown = entries.filter((e) => filter === "all" || e.kind === filter);
  const thisWeek = weekNumber(dayNumber(Date.now() / 1000));
  const groups: { title: string; days: { title: string; items: Entry[] }[] }[] = [];
  for (const e of shown) {
    const d = dayNumber(e.s.createdAt);
    const w = weekNumber(d);
    const title = w === thisWeek ? "This week" : w === thisWeek - 1 ? "Last week" : `Week of ${new Date(e.s.createdAt * 1000 - ((d + 3) % 7) * 86_400_000).toLocaleDateString(undefined, { month: "short", day: "numeric" })}`;
    let g = groups[groups.length - 1];
    if (!g || g.title !== title) groups.push((g = { title, days: [] }));
    const dt = relDay(e.s.createdAt);
    let day = g.days[g.days.length - 1];
    if (!day || day.title !== dt) g.days.push((day = { title: dt, items: [] }));
    day.items.push(e);
  }
  const count = (k: Filter) => entries.filter((e) => k === "all" || e.kind === k).length;

  return (
    <>
      <TopBar title="History" sub={`${entries.length} session${entries.length === 1 ? "" : "s"}`} />
      <div class="seg">
        {(["all", "shooting", "technique"] as Filter[]).map((f) => (
          <button class={filter === f ? "on" : ""} onClick={() => choose(f)}>
            {f === "all" ? "All" : f === "shooting" ? "Shooting" : "Technique"} <span class="count">{count(f)}</span>
          </button>
        ))}
      </div>
      {shown.length === 0 ? (
        <div class="card empty">
          <Icon name="history" size={32} />
          <p>Nothing here yet.</p>
          <button class="btn small" onClick={() => openSheet("start")}>Start a session</button>
        </div>
      ) : (
        groups.map((g) => (
          <section class="history-week">
            <h2 class="section-title">{g.title}<span>{g.days.reduce((n, d) => n + d.items.length, 0)}</span></h2>
            {g.days.map((d) => (
              <div class="history-day">
                <div class="day-label">{d.title}</div>
                <div class="list">{d.items.map((e) => <EntryRow e={e} showDay={false} />)}</div>
              </div>
            ))}
          </section>
        ))
      )}
    </>
  );
}
