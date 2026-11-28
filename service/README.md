# SlapShot vision service

Local puck and net tracking for behind-the-shooter clips. No cloud calls; uploaded clips are deleted after analysis.

For each shot it returns: goal / post / crossbar / miss, where it crossed the goal line (inches, plus a 3 × 3 zone),
speed, launch angles, release point, the path to draw, and how sure it is.

## Run

```bash
docker compose up --build
```

```bash
curl -F video=@clip.mp4 -F annotate=true http://localhost:8000/analyze
```

Set `SLAPSHOT_API_KEY` to require an `X-API-Key` header.

| Endpoint | Purpose |
|---|---|
| `GET /health` | Liveness and version. |
| `POST /net/detect` | Proposes the four net corners from an `image` (one still) or a `video`, in the app's `NetCorners` encoding. |
| `POST /analyze` | Full shot analysis. |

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
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt pytest httpx
```

```bash
.venv/bin/python -m pytest
```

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

- Tripod; the camera must not move.
- Whole red frame visible and not hidden behind the shooter.
- 120 fps or more with a fast shutter. 30 fps works only when impact sounds are supplied.
