import type { ShotType } from "./api";

/** A YouTube video that walks through one shot. Each id was checked to exist and allow embedding. */
export interface GuideVideo {
  id: string;
  title: string;
  channel: string;
  /** One line on why it's in the rotation. */
  why: string;
}

export interface ShotGuide {
  /** When this shot is the right one, in a sentence. */
  when: string;
  /** The shot in order, as the player should picture it before filming. */
  phases: { name: string; cue: string }[];
  /** What to look for while watching the videos. */
  watchFor: string[];
  /** Quick drills that need nothing more than pucks and a net or pad. */
  drills: { name: string; reps: string; how: string }[];
  videos: GuideVideo[];
}

export const GUIDES: Record<ShotType, ShotGuide> = {
  WRIST: {
    when: "The most accurate shot, and the one that scores the most goals. Learn it first.",
    phases: [
      { name: "Set", cue: "Puck in the middle of the blade, beside your back foot. Knees bent, head up." },
      { name: "Load", cue: "Weight on the back leg. Bottom hand presses down so the shaft starts to bend." },
      { name: "Sweep", cue: "Pull the puck forward across your body while your weight rolls onto the front leg." },
      { name: "Roll and snap", cue: "Puck rolls heel to toe. Top hand pulls, bottom hand pushes, wrists turn over." },
      { name: "Finish", cue: "Blade points at the target. High finish for a high shot, low for low." },
    ],
    watchFor: [
      "How far back the puck starts: behind the back foot, not out in front",
      "When the weight moves: it travels with the puck, not before or after",
      "How the blade closes over the puck at release to steer it",
    ],
    drills: [
      { name: "Pull and release", reps: "3 × 10 each side", how: "Start the puck wide of your back foot, pull it in, shoot. Focus only on a long, smooth pull." },
      { name: "Front-leg finish", reps: "3 × 10", how: "Shoot and hold your finish for 2 seconds on your front leg. If you can't hold it, you weren't over the puck." },
      { name: "Target ladder", reps: "5 pucks per corner", how: "Low glove, low blocker, high blocker, high glove. Change only the follow-through height to change the height." },
    ],
    videos: [
      { id: "D5u5qGQ2JwI", title: "Ice Hockey Wrist-Shot Technique", channel: "USA Hockey", why: "The governing body's own breakdown of the basics." },
      { id: "OkzHHB9ZD1U", title: "Wrist Shot (ice hockey) – Instructional Video", channel: "Ryan Foll", why: "Splits the shot into five phases with common mistakes and fixes." },
      { id: "uKpMbJNBMAA", title: "Progression of the Wrist Shot", channel: "NSDA Hockey", why: "Builds from stationary up to adding speed and passes." },
      { id: "61lSQeg5HFI", title: "How to Wrist Shot | Hockey 101", channel: "Florida Panthers", why: "Short, beginner-friendly walkthrough from an NHL club." },
      { id: "stoBX8do_NU", title: "Wrist Shot Training Intensive", channel: "iTrain Hockey", why: "Longer session of reps if you want to shoot along." },
    ],
  },
  SNAP: {
    when: "A wrist shot with no wind-up: less load, much quicker off the stick. Use it when the goalie isn't set.",
    phases: [
      { name: "Set", cue: "Puck slightly in front of you, between your feet. Hands out from your body." },
      { name: "Short lift", cue: "Blade lifts just a few inches behind the puck. No big draw back." },
      { name: "Press", cue: "Snap the blade down into the ice just behind the puck so the shaft flexes." },
      { name: "Pop", cue: "Top hand pulls back hard while the bottom hand pushes. Puck is gone in a blink." },
      { name: "Short finish", cue: "Compact follow-through pointed at the target. Weight ends on the front foot." },
    ],
    watchFor: [
      "How little the blade leaves the puck: inches, not feet",
      "The top hand: it's the engine of the snap, pulling toward the body",
      "Shooting in stride or straight off a pass, with no extra stickhandle",
    ],
    drills: [
      { name: "Quick-release catch and shoot", reps: "3 × 10", how: "Pass off a wall or rebounder and shoot in one motion. Count 'one' between catch and release." },
      { name: "Top-hand pulls", reps: "3 × 10", how: "Shoot with an exaggerated top-hand pull and a bottom hand that only guides. Feel where the power comes from." },
      { name: "Stickhandle and snap", reps: "3 × 8", how: "Two quick side-to-side handles, then snap from wherever the puck is. Don't reset it first." },
    ],
    videos: [
      { id: "D4fipLCUEvE", title: "How To Take GREAT SNAP SHOTS!", channel: "Barrdown", why: "Clear, popular tutorial on the timing of the pop." },
      { id: "8_LVRt63t9g", title: "How to Shoot a \"Sneaky\" Snapshot (No Wind-Up)", channel: "Build Your Game Hockey", why: "All about releasing before the goalie is ready." },
      { id: "olBnzNqFsoY", title: "The Perfect Snap Shot", channel: "NSDA Hockey", why: "Pro-level training cues for the snap." },
      { id: "4f2SoVgB2s8", title: "5 Minutes To A Better Snapshot", channel: "Total Female Hockey", why: "Short and practical, and works off-ice." },
      { id: "C5gl160uqW4", title: "Wrist-Snap Shot Quick Breakdown", channel: "iTrain Hockey", why: "Shows how the snap differs from a wrist shot." },
    ],
  },
  SLAP: {
    when: "The hardest shot. Takes the longest to set up, so save it for open ice or the point.",
    phases: [
      { name: "Set", cue: "Puck off your front foot. Bottom hand lower on the shaft than for a wrist shot." },
      { name: "Wind-up", cue: "Shoulders turn and the stick comes back. Waist to shoulder height is plenty." },
      { name: "Strike the ice", cue: "Hit the ice a few inches behind the puck so the shaft bends. Weight drives onto the front leg." },
      { name: "Through the puck", cue: "Blade meets the puck near your front foot. Sweep through it, no stopping." },
      { name: "Follow through", cue: "Keep rotating. Blade finishes toward the target, low for a low shot." },
    ],
    watchFor: [
      "Where the blade hits the ice: just behind the puck, never on top of it",
      "The weight shift from back foot to front foot during the downswing",
      "Eyes on the puck through the whole wind-up",
    ],
    drills: [
      { name: "Half slapper", reps: "3 × 10", how: "Wind up only to your waist. Focus on hitting the ice behind the puck and feeling the stick bend." },
      { name: "Line drill", reps: "2 × 10", how: "Put a line of tape where the puck sits. Strike the ice just before the line every time without a puck, then add pucks." },
      { name: "Step-in slap", reps: "3 × 8", how: "One step into the shot from your back foot. Land on the front leg as you strike." },
    ],
    videos: [
      { id: "E7Z0cltKo10", title: "How to take a slapshot like a NHL player", channel: "Winnipeg Jets", why: "An NHL defenceman explains how he gets a heavy shot." },
      { id: "BCvElhQQIsI", title: "Easy slapshot video tutorial with Christian Ehrhoff", channel: "owayo", why: "A former NHL defenceman takes it step by step." },
      { id: "ypP3SCwHomk", title: "How to Take a Slapshot – Tips and Drills", channel: "Hockey Players Club", why: "Four-step method plus drills to practise it." },
      { id: "iuaK6HU7RzI", title: "How To Slap Shot Like An NHL Player (Full Tutorial)", channel: "Secret Sauce Hockey", why: "Five-phase breakdown in detail." },
      { id: "MyRjsWmPcaA", title: "Slap Shot Training Intensive", channel: "iTrain Hockey", why: "Basic and advanced reps to shoot along with." },
    ],
  },
};

/** Which video to feature today: rotates daily, so a return visit shows something new. */
export function todaysVideo(shotType: ShotType, now = new Date()): number {
  const day = Math.floor((now.getTime() - now.getTimezoneOffset() * 60_000) / 86_400_000);
  const offset = { WRIST: 0, SNAP: 1, SLAP: 2 }[shotType];
  return (day + offset) % GUIDES[shotType].videos.length;
}

export const thumbUrl = (id: string) => `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
export const embedUrl = (id: string) =>
  `https://www.youtube-nocookie.com/embed/${id}?autoplay=1&rel=0&playsinline=1&modestbranding=1`;
export const watchUrl = (id: string) => `https://www.youtube.com/watch?v=${id}`;
