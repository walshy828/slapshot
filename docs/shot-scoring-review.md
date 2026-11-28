# Shot scoring review and research findings

_November 2026. Covers the technique scorer (`service/slapshot_vision/pose.py`, `coach.py`, and their Kotlin twins `LocalScorer.kt`, `PoseMath.kt`, `Rubric.kt`) and the shooting-accuracy side (`audio.py`, `fusion.py`, `insights.py`, `web/src/stats.ts`, `web/src/drills.ts`)._

## 1. What the app scores today

**Technique, on-device mode:** six pose metrics, each scored 0–10 against a hand-set target range:

| Metric | Measured at | Feeds category |
|---|---|---|
| Back knee bend (load) | lowest weight-position frame in the 1 s before release | weight_transfer |
| Front knee bend (release) | release frame | stance_balance |
| Forward lean | release frame | stance_balance |
| Stance width | release frame | stance_balance |
| Weight transfer | change in hip position from load to finish | weight_transfer |
| Shoulder turn | yaw change from load to finish, using depth (rough) | rotation |

Release is found from the bottom-hand speed peak. Only 3 of the 7 rubric categories can be scored this way.

**Technique, AI mode:** Gemini scores 7 categories (stance/balance, weight transfer, puck position, stick loading, rotation, release, follow-through), with weights for each shot type, and the pose medians are passed in as evidence.

**Shooting sessions:** sound and puck tracking give goal/post/miss, miss direction, where the puck crossed the net (inches), and mph. Insights point out miss patterns, a left/right bias in goals, no top-third goals, and misses that are harder than goals.

## 2. What the research says makes a great shot

The research base is small. Most studies have 5–24 players, many are McGill theses, and most are on slap shots. Treat the points below as solid ideas, not exact standards.

### Power
1. **Loading the stick and when the load happens matter more than raw swing speed.** Elite slap shooters start bending the stick at or just before puck contact, while recreational shooters bend it only after contact. Elite blade-puck contact also lasts longer (~38 ms against ~27 ms), and longer contact goes with higher puck speed. Preloading the stick against the surface beats simply hitting the puck. *(Woo/Loh; Lomond et al.; Villaseñor-Herrera.)*
2. **The body moves in order from the core outward.** Hips, then trunk, then shoulders, then arms, then stick. Elite players do this in a cleaner order. *(Elite vs recreational slap shot theses.)*
3. **Trunk rotation helps wrist-shot speed, but mostly for less-skilled players.** More trunk rotation went with faster wrist shots, and the link was stronger in recreational than elite players. Elite players get speed from other sources, such as the stick and the hands.
4. **Stick flex has a small effect, and the effect depends on the player.** Softer sticks gave about 2.7% more wrist-shot speed and stiffer sticks about 3.2% more slap-shot speed, but the best flex varied from player to player. Technique and strength matter far more than which stick is used.
5. **Bottom-hand position** lower on the shaft gives more bend and more speed in one collegiate study. A bench study disagreed.
6. **Off-ice strength:** upper-body power (r ≈ 0.6–0.86 with slap-shot speed in rink hockey) and rotational trunk strength go with shot speed. Off-ice strength, power and sprint tests predict on-ice performance in youth players. No trial has yet shown that the training itself makes shots faster.

### Accuracy
7. **A steady base, holding the body still, and trunk angle predict wrist-shot accuracy.** The trail leg acts as a counterweight to the rotation, and a **more active lead arm** (wrist and shoulder) goes with accuracy. *(Michaud-Paquette et al., 2011, 24 players, 4 targets.)*
8. **Low corners are much easier than high corners** (67% vs 45% hit rate). Accuracy should be scored against the target the player chose, with harder targets counting for more.
9. **Elite players repeat their stick motion more consistently.** Consistency is itself a sign of skill and is worth measuring.
10. **Better players hit the puck closer to the toe of the blade and draw the puck toward their feet before shooting.** This lets them change the shooting angle, which is the "toe drag / change the angle" deception that coaches now teach.

### Practice and getting better
11. **Implicit, game-like practice holds up better under pressure** than practice built on long explicit instruction lists (wrist-shot accuracy, 32 U18 players). Keep cues short (one at a time) and let results do the teaching.
12. Motor-learning ideas that fit (from general sports research, not specific to hockey): **mixing shots and targets beats repeating one** once the basics are in place; adjust difficulty so the player succeeds about 60–70% of the time; and measure **aim bias** (constant error) separately from **spread** (variable error), because they need different fixes.
13. **A quick release is the main skill coaches name now.** Hockey Canada lists quick release, shots off a pass and angle changes as core skills. Coaches agree release time matters as much as speed, though the often-quoted "70 mph at 0.3 s beats 90 mph at 0.7 s" comes with no data behind it.

## 3. Problems found in the current scoring

1. **Snap-shot weight guidance contradicts itself.** `coach.py:71/108` and `Rubric.kt:27` say snap weight goes "onto the leg nearest the blade", while `drills.ts:59` says "weight ends on the front foot". The pose target (`weight_shift` 0.2–1.0 for SNAP) assumes back-to-front. Pick one and use it in the rubric, the guide and the AI prompt. Coaching sources mostly describe a short front-foot transfer, so the guide's wording is the safer choice.
2. **Measurements the app already takes are thrown away.** `ShotPose` already stores `loadMs`, `releaseMs`, `finishMs` and the bottom-hand speed peak, but none of them are scored. Load-to-release time is a direct measure of release quickness. Peak hand speed, scaled to torso length, is a rough measure of power.
3. **The per-shot score and the overall score don't agree.** The per-shot score (`pose.py:549-551`) averages every metric equally, while the overall score uses category weights. Each shot's score should use the same weighting as the session score.
4. **The scoring curve undervalues in-range shots near the edges.** `metric_score` gives 10 only at the exact middle of the range and 8 at its edges. Since the ranges are rules of thumb, a plateau (10 across the middle 50%) avoids pushing players toward an arbitrary midpoint.
5. **Rotation can't be trusted from a side camera.** The score comes from one depth-based metric. Either weight it down in local mode or show it with a confidence badge.
6. **Consistency is never measured.** The app takes medians across shots but ignores spread, even though low variability marks elite players (finding 9).
7. **Accuracy is only goal or miss.** Shooting sessions don't record the shot type or the intended target, so a goal in the middle of the net counts the same as a top-corner snipe. `trend()` compares the first half with the second half using thresholds that ignore how many sessions there are, which is noisy for small samples.

## 4. Recommended scoring changes

### 4a. New technique metrics (pose, no new hardware)

| New metric | How to compute from current data | Why | Category |
|---|---|---|---|
| **Release time** | `releaseMs − loadMs` (s) | Quick release (13). Targets about: snap ≤0.35 s, wrist ≤0.6 s, slap ≤1.0 s (starting values, tune with data) | new **release_quickness** or into `release` |
| **Hand speed peak** | max of `hand_speeds` near release, in torso-lengths/s | Rough power measure; trend it per player rather than using a fixed target | `stick_loading` / power |
| **Sequencing** | time of hip-centre forward-velocity peak → shoulder-centre peak → bottom-wrist peak. Score is 1 if in order, partial if any pair is reversed | Proximal-to-distal chain (2) | `rotation` |
| **Finish balance** | hip-centre and nose movement in the 400 ms after release, scaled to torso length. Low movement means a held finish | Base stability and holding still (7) | `stance_balance` |
| **Head stability** | nose movement from load to release | "Head up, eyes on target"; ties to accuracy | `stance_balance` / `follow_through` |
| **Follow-through height** | bottom-wrist height at finish relative to the shoulder, in the image | Sets shot height. Link it to the "misses go high" insight | `follow_through` (first pose-scored measure here) |
| **Top-hand pull** | top-wrist travel toward the body, from release to finish, scaled to torso | Active lead arm (7); the snap's "engine" | `release` |
| **Consistency** | SD across shots of each metric and of release time. Score falls as SD rises | Elite players vary less (9) | shown as its own **Consistency** badge |

With these, local mode covers 5–6 of 7 categories instead of 3. Puck position and stick loading still need the AI, or puck and stick tracking (`puck.py` could later give blade-puck contact time from the frames where the puck leaves the blade).

### 4b. Weighting
- Add a **release_quickness** category with weight about .10 (wrist), .18 (snap), .04 (slap), taken proportionally from the others.
- For **SNAP**, release plus quickness should be the largest share (~40%). For **SLAP**, stick loading plus rotation (~40%). That matches the research on the slap shot.
- Bump `RUBRIC_VERSION` to 5 and keep v4 scores apart in trends, so the change doesn't show up as a sudden drop.

### 4c. Accuracy scoring for shooting sessions
1. **Record the intended target** for each set (a drill picks the target, e.g. the "Target ladder": low glove, low blocker, high blocker, high glove) and the **shot type**.
2. **Score each shot by where it went relative to the target.** Hit the target zone = 1.0, in the net but outside the zone = 0.4, post or bar = 0.2, miss = 0. Weight by difficulty (top corner ×1.3, low corner ×1.0, middle ×0.6), following finding 8.
3. **Keep aim bias and spread apart.** Average offset (bias) gets the tip "adjust your aim/blade face". Spread around that average (scatter) gets "fix the repeatable motion". `netXIn`/`netYIn` already make this possible.
4. **Speed versus accuracy:** chart hit rate by mph bands per player and report the "accurate speed", meaning the highest mph band still at ≥60% on target. This builds on the existing "misses are harder than goals" tip.
5. **Fatigue:** compare the first third of a session with the last third for accuracy and speed.
6. **Shot Quality Index (0–100)** for each session, combining on-target rate (difficulty-weighted), speed relative to the player's own best, and release time. One number that should rise over time and rewards the player for not trading accuracy for speed.
7. Replace the half-split `trend()` with a **regression slope over the last N sessions with a minimum count**, or an exponential moving average against the player's 30-day baseline.

## 5. Training-tool features worth building

**Drill programs (core):**
- **Structured drill sets with targets built in.** Each drill sets the shot type, target sequence, rep count and distance. The session then scores against that drill automatically. Start with the existing `drills.ts` drills (Target ladder, Quick-release catch & shoot, Half slapper), adding a known target to each.
- **Automatic difficulty (challenge point):** when on-target rate in a drill is above 70% for 2 sessions, suggest a smaller target, more distance, a faster release, or a mixed target order. Below 40%, step back. The current "move back a few feet" tip becomes an actual progression level.
- **Blocked → random progression:** beginners start with one target and one shot type at a time. Once a player is steady, the app calls out a random target just before each shot (spoken or flashed on screen). This trains reading and reacting, not just repetition.
- **Release-time challenge:** a beep starts the clock and the app times start-to-release from sound and pose. The player beats their best snap release.
- **Deception drill (U16+):** toe-drag or pull-and-shoot to a called corner, scored on release time plus accuracy.

**Feedback during practice:**
- **One cue per session**, the top recommendation only, shown before filming (finding 11). This is what `nextStep` already does, kept to a single cue.
- **Side-by-side replay with the player's own best shot** (best overall score) instead of only a pro, with sequencing peaks marked on the skeleton timeline.

**Tracking over time:**
- **Shot volume tracker:** total shots per week, with streaks for things like a 100-shots-a-day challenge, building on the existing `streak`/`weeklyGoal`.
- **Personal bests per metric:** fastest release, top mph, best target-ladder score, best consistency.
- **Charts for each metric** (release time, hand speed, finish balance) next to the overall score, so a player can see why the score moved.

**Off-ice strength (short, home-friendly, linked to weaknesses):**
- Weak rotation or sequencing: med-ball rotational throws and scoop tosses, cable or band anti-rotation holds.
- Weak finish balance: single-leg holds and RDLs, lateral bounds that end in a stuck landing.
- Weak release or hand speed: forearm and wrist work (wrist roller, stick wrist curls, grip), and plyo push-ups for upper-body power.
- Weak load: split squats and goblet squats for back-leg loading.
Label these as "supports power" rather than as proven ways to add mph (finding 6).

## 6. Suggested order
1. Fix the snap-shot weight contradiction and make per-shot scores weighted (small, no schema change).
2. Score release time, finish balance, follow-through height and consistency from data that already exists (pose.py + LocalScorer.kt kept in step, rubric v5).
3. Add intended target and shot type to shooting sessions, then target-based accuracy with bias and spread.
4. Drill programs with automatic difficulty and the Shot Quality Index.
5. Sequencing, top-hand pull, random-target calls, and off-ice plans.

## Sources
- [Woo & Loh – The ice hockey slap shot, elite vs recreational](https://www.semanticscholar.org/paper/THE-ICE-HOCKEY-SLAP-SHOT,-ELITE-VERSUS-RECREATIONAL-Woo-Loh/a0e6e77e57d306d930fcf50c397dd4aea9b7a1b1)
- [3D comparison of elite and recreational slap shots (McGill)](https://mcgill.scholaris.ca/items/6d753db9-0d78-4af5-b6bf-7058e4d49d36)
- [Blade contact in the slap shot vs skill (Lomond et al.)](https://www.researchgate.net/publication/227043638_Three-dimensional_analysis_of_blade_contact_in_an_ice_hockey_slap_shot_in_relation_to_player_skill)
- [Whole-body predictors of wrist shot accuracy (Michaud-Paquette et al.)](https://www.researchgate.net/publication/51115735_Whole-body_predictors_of_wrist_shot_accuracy_in_ice_hockey_A_kinematic_analysis)
- [Stick and puck predictors of wrist shot accuracy (McGill)](https://escholarship.mcgill.ca/downloads/fq977x69h.pdf)
- [Trunk rotation and wrist shot (McGill)](https://escholarship.mcgill.ca/downloads/zw12z996n)
- [Biomechanics of slap shots: which stick is best?](https://thesportjournal.org/article/biomechanics-of-ice-hockey-slap-shots-which-stick-is-best/)
- [Stick stiffness and puck velocity (U Calgary)](https://journalhosting.ucalgary.ca/index.php/jura/article/view/30152)
- [Implicit vs explicit wrist-shot practice (Jyväskylä)](https://jyx.jyu.fi/bitstream/handle/123456789/54497/1/URN%3ANBN%3Afi%3Ajyu-201706142870.pdf)
- [Hockey Canada shooting and scoring overview](https://cdn.hockeycanada.ca/hockey-canada/Hockey-Programs/Players/Downloads/2020/shooting-and-scoring-overview-e.pdf)
- [Off-ice testing vs on-ice performance in youth players](https://pubmed.ncbi.nlm.nih.gov/39211914/)
- [Physical parameters and shooting in rink hockey (Apunts)](https://apunts.org/en-relationship-between-physical-parameters-shooting-avance-S2666506925000203)
- [3D motion capture of shooting on ice (KTH)](https://kth.diva-portal.org/smash/record.jsf?pid=diva2:1422030)
- [Scientists reveal the secret to the wrist shot (Live Science)](https://www.livescience.com/5471-scientists-reveal-secret-hockeys-wrist-shot.html)
- [Changing the angle with toe deception (The Coaches Site)](https://members.thecoachessite.com/video/tcs-live-changing-the-angle-with-toe-deception-shooting-tyler-dittmer)
- [Quick release and deception (HockeyMonkey – claim unsourced)](https://www.hockeymonkey.com/learn/nhl-scorers-deception-quick-release)
