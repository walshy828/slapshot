import { BrandMark } from "../components/TopBar";
import { Icon, type IconName } from "../icons";

/** First run: what the app does and one button to get going. */
export function Welcome() {
  const steps: { icon: IconName; title: string; body: string }[] = [
    { icon: "stick", title: "Build your roster", body: "Age, level and handedness shape how every shot is judged." },
    { icon: "video", title: "Film a session", body: "From behind for goals, placement and speed. From the side for a technique score." },
    { icon: "progress", title: "Watch yourself improve", body: "Streaks, personal bests and a scouting report on what to work on next." },
  ];
  return (
    <>
      <div class="hero rink welcome">
        <BrandMark size={56} />
        <div class="eyebrow" style={{ marginTop: 16 }}>Off-ice shot tracker</div>
        <h2 class="display">SLAP<span style={{ color: "var(--ice)" }}>SHOT</span></h2>
        <p class="lede">Track every shot, see where you're getting better, and get the drills that fix the rest.</p>
        <a class="btn red" href="#/players/new"><Icon name="add" size={18} />Add your first player</a>
      </div>
      <div class="steps">
        {steps.map((s, i) => (
          <div class="step-card">
            <div class="step-num">{i + 1}</div>
            <Icon name={s.icon} />
            <b>{s.title}</b>
            <p class="hint">{s.body}</p>
          </div>
        ))}
      </div>
    </>
  );
}
