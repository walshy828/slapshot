# SlapShot vision service

Server-side analysis for SlapShot, built mainly for off-ice shooting at home (a shooting pad or synthetic tiles and a
home net), but it works on a rink too, so any client (the Android app, a web app) can upload a clip and get the
same results the Android app computes on the phone:

- **Shooting** (behind-the-shooter clips): shot timing and posts from the sound, puck and net tracking for goal /
  post / crossbar / miss, where it crossed the goal line, speed, launch angles and the path to draw.
- **Technique** (side-view clips): MediaPipe body tracking, body angles per shot, then either an AI review with
  Gemini or scoring from the angles alone.

Everything runs on this machine except AI review, which sends the clip to Gemini. Uploaded clips are deleted after
analysis.

## Web app

The server also hosts the SlapShot web app at its own address (for example `https://slapshot.example.com/`). Sign
in with `SLAPSHOT_PASSWORD`, add players, set the net size and where you shoot, then upload a slo-mo clip: the app
grabs a frame so you can confirm the net corners, uploads with a progress bar, and shows each shot's call, placement
and speed with a net chart and the puck paths.

Technique checks take a side-view clip of a wrist, snap or slap shot and give a scored report: an overall score,
what to work on with drills and checkpoints, each part of the shot scored, body angles against target ranges, and a
replay of the clip with the tracked skeleton and live knee-bend bars. The replay copy (H.264, up to 720p, no sound)
is kept in the media folder (`SLAPSHOT_MEDIA_PATH`); the original upload is deleted. Progress shows accuracy, speed and technique trends, shooting
patterns, and any two sessions side by side.

Players, settings and sessions are kept in `slapshot.db` on the data volume. On iPhone, use Share → Add to Home
Screen to open it full screen like an app.

The source is in `web/` (Vite, Preact, TypeScript). The Docker build compiles it; to work on it, run the stack on
port 8011 and `npm run dev` in `web/`, which proxies API calls to it.

## Run

```bash
docker compose up --build
```

This starts three containers: `vision` (the HTTP API), `worker` (runs analysis jobs) and `redis` (the job queue).
Set `SLAPSHOT_WORKERS` to analyse several clips at once.

### Dockhand

Deploy it as a Git stack so Dockhand can build the image from the repository:

1. Add the repository (with a GitHub token as the credential if it is private).
2. Create a stack from it: branch `main`, compose file `service/docker-compose.yml`.
3. Add the stack variables below, with `SLAPSHOT_PASSWORD`, `SLAPSHOT_API_KEY` and `GEMINI_API_KEY` marked secret.
4. Deploy, then check `http://<server>:<port>/health`.

Behind a reverse proxy, raise its upload limit (nginx defaults to 1 MB; slo-mo clips are hundreds of MB).

| Variable | Meaning |
|---|---|
| `SLAPSHOT_PASSWORD` | The web app's sign-in password. Falls back to `SLAPSHOT_API_KEY`. |
| `SLAPSHOT_API_KEY` | `X-API-Key` header for the Android app and scripts. With a password or key set, every request except `/health` needs the key or a signed-in browser. |
| `GEMINI_API_KEY` | Enables AI technique review. The key stays on the server; clients never see it. |
| `GEMINI_MODEL` | Gemini model, default `gemini-3.8-flash` (same as the app). |
| `SLAPSHOT_PORT` | Host port for the API, default 8000. |
| `SLAPSHOT_WORKERS` | Clips analysed at once, default 1. Each worker uses about one CPU core. |
| `SLAPSHOT_MEDIA_PATH` | Host folder for kept videos and pictures (technique replays, shooting stills), for example a NAS share like `/mnt/nas/slapshot`. Default: a Docker volume named `slapshot-media`. Uploads waiting for analysis stay on the data volume and are deleted once analysed. |

| Endpoint | Purpose |
|---|---|
| `GET /health` | Liveness, version, and whether body tracking (`pose`) and AI review (`ai`) are available. |
| `POST /jobs/shooting` | Queue a behind-view clip. Returns `202` with a job id straight away. |
| `POST /jobs/technique` | Queue a side-view clip. Returns `202` with a job id straight away. |
| `GET /jobs/{id}` | `status` is `queued`, `running`, `done` or `failed`, with a `progress` message, then `result` or `error`. Kept for 24 hours. |
| `DELETE /jobs/{id}` | Cancel a job and delete its upload and result. |
| `POST /net/detect` | Proposes the four net corners from an `image` (one still) or a `video`, in the app's `NetCorners` encoding. |
| `POST /analyze` | Puck tracking only, answered in the same request. Fine for testing, but phones drop long requests, so clients should use jobs. |

### Jobs

Upload once, then poll:

```bash
curl -F video=@behind.mp4 -F distance_ft=20 -F fov_long_deg=66 http://localhost:8000/jobs/shooting
```

```bash
curl http://localhost:8000/jobs/<id>
```

`/jobs/shooting` fields, all optional except `video`:

| Field | Meaning |
|---|---|
| `distance_ft` / `camera_behind_ft` | Shooter to goal line and phone to shooter, for sound timing. Default 20 and 8. |
| `net_width_in` / `net_height_in` / `post_in` | The net's opening and post thickness. Default regulation (72 × 48, 2⅜ in posts). Home nets vary, and the size scales every distance, speed and placement, so send the real one. Also accepted by `/analyze` and `/net/detect`. |
| `corners` | Confirmed net corners. Auto-detected if omitted. |
| `fov_long_deg` / `focal_px` | Lens. Leave out when unknown: tracked speed may then be off 10-15%, so the sound-timed speed is used where there is one. |
| `capture_fps` | Real capture rate, for slow-motion files saved at a lower playback rate. |
| `track_puck` | `false` for sound-only timing. |
| `annotate` | Also return a PNG with the net, paths and impact points drawn. |

The result has `audio` (what was heard), `vision` (what was tracked, as from `/analyze`) and `shots` (both combined,
one entry per shot). When tracking found the net, a shot only one of the two noticed is left out (posts excepted)
and counted in the notes: on a hard floor, stray sounds and the shooter's own movement are common.

`/jobs/technique` fields:

| Field | Meaning |
|---|---|
| `video` | The clip. Required. |
| `player` | The app's `Player` as JSON. Required: `name`, `birthYear`, `position`, `shoots` (`LEFT`/`RIGHT`), `heightCm`, `weightKg`, `level` (e.g. `PEEWEE`). Optional: `yearsPlaying`, `stickFlex`, `goal`. |
| `shot_type` | `WRIST`, `SNAP` or `SLAP`. Default `WRIST`. |
| `mode` | `ai` (Gemini review, the default) or `local` (scores from body angles, no AI). |
| `ai_fps` | Frames per second Gemini samples. Default 4; cost scales with it. |
| `ai_clip` | `shots` (send only around the shots body tracking found, the default) or `whole`. |
| `surface` | Where the player shoots: `SYNTHETIC` (tiles or a shooting pad, the default), `HARD_FLOOR` or `ICE`. Off-ice, the AI judges stance and weight transfer as shooting in shoes and suggests drills that fit at home. |

The result has `analysis`, `pose` and `track` in the Android app's own JSON shapes (`ShotAnalysis`, `PoseSummary`,
`SavedTrack`), plus `overallScore`, `model` and `rubricVersion`.

### Keeping the server and the app in step

`audio.py`, `pose.py`, `coach.py` and `fusion.py` are ports of the app's `AudioAnalyzer.kt`, `PoseMath.kt` +
`LocalScorer.kt` + `SavedTrack.kt`, `Rubric.kt` + `GeminiProvider.kt` and `ShotFusion`. `tests/test_jobs.py` repeats
the app's test cases. Change both sides together, and bump `RUBRIC_VERSION` in `coach.py` along with `Rubric.VERSION`.

`/analyze` form fields, all optional except `video`:

| Field | Meaning |
|---|---|
| `corners` | Confirmed net corners. Auto-detected from the red frame if omitted. |
| `focal_px` / `fov_long_deg` | Lens. Speed scales directly with this, so send the phone's real value. Placement does not depend on it. |
| `capture_fps` | Real capture rate, for slow-motion files saved at a lower playback rate. |
| `impacts_ms` | JSON list of times impact sounds were heard. Sharpens placement and speed a lot. |
| `windows_ms` | JSON `[[start,end],...]` to limit the search to known shot times. |
| `annotate` | Also return a PNG with the net, paths and impact points drawn. |

## Without Docker

```bash
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt pytest fakeredis
```

```bash
.venv/bin/python -m pytest
```

Shooting jobs need `ffmpeg` and `ffprobe` on the path. Body tracking needs the pose model; point `SLAPSHOT_POSE_MODEL`
at a downloaded `pose_landmarker_full.task` (the Dockerfile has the URL). Workers need Redis: start one with
`rq worker --url redis://localhost:6379/0 slapshot`.

```bash
PYTHONPATH=. .venv/bin/python -m slapshot_vision.cli analyze clip.mp4 --out out/
```

`cli synth demo.mp4` renders the five-shot test clip the tests use.

## How it works

1. **Net**: threshold the red frame in a median of sampled frames, fit lines to both posts and the crossbar, and
   convert their centre lines to the inside corners of the 72 × 48 in opening.
2. **Camera**: those four corners and the known net size give the camera's position, so distances are measured.
3. **Puck sightings**: keep small blobs that differ from the frames just before *and* just after, which ignores
   pucks already lying around and slow lighting changes.
4. **Paths**: chain sightings that step steadily across the image, then solve a 3D path for each chain: free flight
   under gravity, or sliding flat on the ice. Gravity is what gives one camera its depth scale.
5. **Result**: intersect the path with the goal plane and classify with puck and post sizes. Uncertainty is
   propagated from the fit; `close_call` marks calls that could flip.

## Filming requirements

- Tripod; the camera must not move. Behind the shooter or beside them both work.
- Whole net visible and not hidden behind the shooter. Red frames are found automatically; other colours need the
  corners marked by hand.
- 120 fps or more with a fast shutter. 30 fps works only when impact sounds are supplied.
- Enough contrast for the puck. Frames are compared in colour, so a green or orange training puck shows up on grey
  tiles, but a black puck in front of a black tarp is close to invisible: hang something light behind the net.
  Brightness contrast is the most reliable: colour alone survives the iPhone's high slo-mo bitrate but not heavy
  re-compression (for example a clip shared through a messaging app).
- Flickering LED or fluorescent lights are handled: broad bands of brightness are removed before frames are compared.

## Off-ice and at home

Most sessions are in a basement or garage, so:

- **Net size** is a setting, not an assumption (see above). Measure the inside of the opening.
- **Stickhandling** on tiles is nearly as loud as a shot. Runs of four or more evenly spaced, equally loud taps
  (`audio.mark_handling`) are not treated as shots. A shot released in time with the taps and no louder than them
  would be missed; real recordings should be used to tune `AudioTuning`.
- **Posts on cheaper nets** may not ring. Tracking still calls them; the sound then just counts as a hit.
- **Sliding shots** use a no-friction model. On tiles a puck slows a few percent over a basement-length shot, so
  sliding speeds read slightly low.
