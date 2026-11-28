"""Shot timing from a clip's sound. A port of the Android app's AudioAnalyzer.kt; keep the two in step.

Output field names follow the app's Kotlin serializers (camelCase), so the app can decode them unchanged.
"""
from __future__ import annotations

import json
import math
import subprocess
from dataclasses import asdict, dataclass, field

import numpy as np

SPEED_OF_SOUND = 343.0
MPS_TO_MPH = 2.236936
FT_TO_M = 0.3048
FRAME = 1024
HOP = 256
MIN_GAP_MS = 50.0
_WINDOW = np.hanning(FRAME)  # 0.5 - 0.5 cos(2 pi n / (N - 1)), as in the app


@dataclass
class Onset:
    timeMs: float
    peakDb: float
    #: How long a steady tone keeps ringing after the hit; posts ring, net and mat hits don't.
    ringMs: float
    toneHz: float
    isRing: bool
    #: Part of a steady run of similar taps: stickhandling, which is loud on tiles and hard floors.
    isHandling: bool = False


@dataclass
class ShotEvent:
    index: int
    #: Release sound on the video timeline, or None when only the impact was heard.
    releaseMs: float | None
    impactMs: float | None
    outcome: str  # POST, HIT or NO_IMPACT
    flightMs: float | None = None
    mph: float | None = None


@dataclass
class ShootingResult:
    events: list[ShotEvent]
    onsets: list[Onset]
    #: Loudness every 10 ms, 0-100, for the timeline view.
    envelope: list[int]
    notes: list[str] = field(default_factory=list)
    cameraToNetFt: float | None = None
    #: The net this session was shot at, for drawing it.
    netWidthIn: float = 72.0
    netHeightIn: float = 48.0

    def to_json(self) -> dict:
        return asdict(self)


@dataclass
class ShotGeometry:
    """Shooter-to-net distance and how far the phone sits behind the shooter, in metres."""

    distance_m: float
    camera_behind_m: float

    @classmethod
    def feet(cls, distance_ft: float, camera_behind_ft: float) -> "ShotGeometry":
        return cls(distance_ft * FT_TO_M, camera_behind_ft * FT_TO_M)


@dataclass
class AudioTuning:
    #: Ignore sounds this many dB quieter than the loudest one (stickhandling, footsteps).
    min_relative_db: float = -24.0
    #: A tone has to stand this far above the rest of the 1-8 kHz band to count as ringing.
    tone_ratio: float = 6.0
    #: Ringing longer than this is called a post.
    post_ring_ms: float = 60.0
    min_mph: float = 10.0
    max_mph: float = 120.0
    #: After an impact, ignore the puck dropping or rattling for this long.
    settle_ms: float = 700.0
    #: Stickhandling: at least this many taps in a row, each gap within these bounds and within this ratio of the
    #: others, all within this many dB of each other. A shot breaks the run by being louder or off the beat.
    handling_min_taps: int = 4
    handling_gap_ms: tuple[float, float] = (80.0, 500.0)
    handling_gap_ratio: float = 1.6
    handling_spread_db: float = 6.0
    #: A sound this much louder than the "release" before it, and not ringing, is the real release: the quieter
    #: sound was a stray tap. Pucks into a net or tarp are softer than the stick striking the floor.
    louder_release_db: float = 9.0


# --- decoding -----------------------------------------------------------------------------------------------

@dataclass
class DecodedAudio:
    samples: np.ndarray  # mono float32
    sample_rate: int
    #: Where the first sample sits on the video timeline.
    start_offset_ms: float


def _probe(path: str) -> dict:
    out = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "stream=codec_type,sample_rate,start_time", "-of", "json", path],
        capture_output=True, check=True, text=True,
    ).stdout
    return json.loads(out)


def decode(path: str) -> DecodedAudio | None:
    """The clip's first audio track as mono floats at its own sample rate, or None if it has none."""
    streams = _probe(path).get("streams", [])
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    if audio is None:
        return None
    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    rate = int(audio["sample_rate"])

    def start(s: dict | None) -> float:
        try:
            return float(s["start_time"]) if s else 0.0
        except (KeyError, TypeError, ValueError):
            return 0.0

    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-i", path, "-map", "0:a:0", "-ac", "1", "-f", "f32le", "-acodec", "pcm_f32le", "-"],
        capture_output=True, check=True,
    ).stdout
    samples = np.frombuffer(raw, dtype="<f4").astype(np.float32)
    return DecodedAudio(samples, rate, max(0.0, start(audio) - start(video)) * 1000)


# --- analysis -----------------------------------------------------------------------------------------------

def analyze(samples: np.ndarray, sample_rate: int, start_offset_ms: float, geometry: ShotGeometry,
            tuning: AudioTuning = AudioTuning()) -> ShootingResult:
    samples = np.asarray(samples, dtype=np.float32)
    onsets = mark_handling(detect_onsets(samples, sample_rate, start_offset_ms, tuning), tuning)
    return ShootingResult(pair_shots(onsets, geometry, tuning), onsets, envelope(samples, sample_rate, start_offset_ms))


def _spectrum(samples: np.ndarray, start: int) -> np.ndarray:
    """Magnitude spectrum of one windowed frame (FRAME/2 bins), zero-padded past the end."""
    seg = samples[start:start + FRAME].astype(np.float64)
    if len(seg) < FRAME:
        seg = np.pad(seg, (0, FRAME - len(seg)))
    return np.abs(np.fft.rfft(seg * _WINDOW))[: FRAME // 2]


def _spectra(samples: np.ndarray, frames: int, chunk: int = 2048):
    """Yields (first frame index, magnitudes) in chunks, so long clips don't need one huge array."""
    view = np.lib.stride_tricks.sliding_window_view(samples, FRAME)[::HOP]
    for f0 in range(0, frames, chunk):
        block = view[f0:f0 + chunk].astype(np.float64) * _WINDOW
        yield f0, np.abs(np.fft.rfft(block, axis=1))[:, : FRAME // 2]


def detect_onsets(samples: np.ndarray, sample_rate: int, start_offset_ms: float,
                  tuning: AudioTuning = AudioTuning()) -> list[Onset]:
    """Finds sudden sounds with spectral flux, then measures each one's loudness and ringing."""
    samples = np.asarray(samples, dtype=np.float32)
    if len(samples) < FRAME * 2:
        return []
    frames = (len(samples) - FRAME) // HOP + 1
    hop_ms = HOP * 1000.0 / sample_rate
    flux = np.empty(frames)
    prev = np.zeros(FRAME // 2)
    for f0, mags in _spectra(samples, frames):
        logs = np.log1p(mags)
        before = np.vstack([np.log1p(prev)[None, :], logs[:-1]])
        flux[f0:f0 + len(mags)] = np.clip(logs - before, 0, None).sum(axis=1)
        prev = mags[-1]
    max_flux = float(flux.max())
    if max_flux <= 0:
        return []

    # Peak picking against a local median so steady background noise doesn't trigger.
    w = max(1, math.floor(250 / hop_ms + 0.5))
    peaks: list[int] = []
    for f in range(1, frames - 1):
        if flux[f] < 0.05 * max_flux:
            continue
        if np.any(flux[max(0, f - 2): min(frames - 1, f + 2) + 1] > flux[f]):
            continue
        local = np.sort(flux[max(0, f - w): min(frames, f + w + 1)])
        if flux[f] < local[len(local) // 2] * 3 + 0.02 * max_flux:
            continue
        if peaks and (f - peaks[-1]) * hop_ms < MIN_GAP_MS:
            if flux[f] > flux[peaks[-1]]:
                peaks[-1] = f
        else:
            peaks.append(f)

    raw = [_measure(samples, sample_rate, start_offset_ms, f * HOP, tuning) for f in peaks]
    if not raw:
        return []
    loudest = max(o.peakDb for o in raw)
    return [o for o in raw if o.peakDb >= loudest + tuning.min_relative_db]


def _measure(samples: np.ndarray, sr: int, offset_ms: float, frame_start: int, t: AudioTuning) -> Onset:
    # Find the peak just after the flux jump, then the first sample that gets near it: the true start of the hit.
    search_end = min(len(samples), frame_start + FRAME + sr * 30 // 1000)
    peak = float(np.abs(samples[frame_start:search_end]).max()) if search_end > frame_start else 0.0
    start = frame_start
    lo_i = max(0, frame_start - HOP)
    near = np.nonzero(np.abs(samples[lo_i:search_end]) >= np.float32(0.25) * np.float32(peak))[0]
    if len(near):
        start = lo_i + int(near[0])

    # Ringing: from 20 ms after the hit, count consecutive frames with one steady, dominant tone.
    hop_ms = HOP * 1000.0 / sr
    bin_hz = sr / FRAME
    lo = int(1000 / bin_hz)
    hi = min(FRAME // 2 - 1, int(8000 / bin_hz))
    ring_frames = 0
    tone_bin = -1
    pos = start + sr * 20 // 1000
    stop = min(len(samples) - FRAME, start + sr * 600 // 1000)
    while pos <= stop:
        band = _spectrum(samples, pos)[lo:hi + 1]
        dom = lo + int(np.argmax(band))
        mean = float(band.mean())
        tonal = mean > 0 and band[dom - lo] / mean >= t.tone_ratio and (tone_bin < 0 or abs(dom - tone_bin) <= 3)
        if not tonal:
            break
        if tone_bin < 0:
            tone_bin = dom
        ring_frames += 1
        pos += HOP
    ring_ms = ring_frames * hop_ms
    if tone_bin >= 0 and start - FRAME - HOP >= 0:
        # The same tone already sounding just before: an earlier post still ringing, not this sound.
        before = _spectrum(samples, start - FRAME - HOP)[lo:hi + 1]
        mean = float(before.mean())
        dom = lo + int(np.argmax(before))
        if mean > 0 and before[dom - lo] / mean >= t.tone_ratio and abs(dom - tone_bin) <= 3:
            ring_ms, tone_bin = 0.0, -1
    return Onset(
        timeMs=offset_ms + start * 1000.0 / sr,
        peakDb=20 * math.log10(peak) if peak > 0 else -120.0,
        ringMs=ring_ms,
        toneHz=tone_bin * bin_hz if tone_bin >= 0 else 0.0,
        isRing=ring_ms >= t.post_ring_ms,
    )


def mark_handling(onsets: list[Onset], t: AudioTuning = AudioTuning()) -> list[Onset]:
    """
    Flags runs of evenly spaced, equally loud taps as stickhandling so they aren't taken for shots. Each run follows
    its own beat, so sounds off the beat in between (a previous shot hitting the net while the next puck is being
    handled) neither join it nor break it.
    """
    srt = sorted(onsets, key=lambda o: o.timeMs)
    lo, hi = t.handling_gap_ms
    tol = t.handling_gap_ratio - 1.0  # how far off the beat a tap may land, as a fraction of the beat
    for i, a in enumerate(srt):
        if a.isRing:
            continue
        for b in srt[i + 1:]:
            beat = b.timeMs - a.timeMs
            if beat > hi:
                break
            if b.isRing or beat < lo or abs(b.peakDb - a.peakDb) > t.handling_spread_db:
                continue
            chain = [a, b]
            while True:
                last = chain[-1]
                levels = [c.peakDb for c in chain]
                near = [o for o in srt if not o.isRing and abs(o.timeMs - (last.timeMs + beat)) <= tol * beat
                        and o.timeMs > last.timeMs
                        and max(levels + [o.peakDb]) - min(levels + [o.peakDb]) <= t.handling_spread_db]
                if not near:
                    break
                nxt = min(near, key=lambda o: abs(o.timeMs - (last.timeMs + beat)))
                beat = 0.5 * beat + 0.5 * (nxt.timeMs - last.timeMs)
                chain.append(nxt)
            if len(chain) >= t.handling_min_taps:
                for o in chain:
                    o.isHandling = True
    return srt


def pair_shots(onsets: list[Onset], g: ShotGeometry, t: AudioTuning = AudioTuning()) -> list[ShotEvent]:
    """
    Groups sounds into shots. Stickhandling taps are left out. A release is followed by an impact after a delay that fits a puck between
    min_mph and max_mph over the shooting distance. The impact sound travels the shooting distance further back
    to the phone than the release sound, so that time is taken off the flight.
    """
    sound_extra_ms = g.distance_m / SPEED_OF_SOUND * 1000
    min_gap = g.distance_m / (t.max_mph / MPS_TO_MPH) * 1000 + sound_extra_ms
    max_gap = g.distance_m / (t.min_mph / MPS_TO_MPH) * 1000 + sound_extra_ms
    srt = sorted((o for o in onsets if not o.isHandling), key=lambda o: o.timeMs)
    events: list[ShotEvent] = []

    def add(release: float | None, impact: Onset | None) -> None:
        flight = impact.timeMs - release - sound_extra_ms if release is not None and impact is not None else None
        events.append(ShotEvent(
            index=len(events) + 1,
            releaseMs=release,
            impactMs=impact.timeMs if impact else None,
            outcome="NO_IMPACT" if impact is None else ("POST" if impact.isRing else "HIT"),
            flightMs=flight,
            mph=g.distance_m / (flight / 1000) * MPS_TO_MPH if flight is not None and flight > 0 else None,
        ))

    def skip_until(start: int, until_ms: float) -> int:
        k = start
        while k < len(srt) and srt[k].timeMs < until_ms:
            k += 1
        return k

    i = 0
    while i < len(srt):
        first = srt[i]
        if first.isRing:
            # A ringing post can't be a release: the release itself wasn't heard.
            add(None, first)
            i = skip_until(i + 1, first.timeMs + t.settle_ms)
            continue
        j = i + 1
        while j < len(srt) and srt[j].timeMs - first.timeMs < min_gap:
            j += 1  # stick/mat noise of the same release
        impact = srt[j] if j < len(srt) and srt[j].timeMs - first.timeMs <= max_gap else None
        if impact is not None and not impact.isRing and impact.peakDb - first.peakDb >= t.louder_release_db:
            i = j  # the louder sound is the release; start the shot there
            continue
        add(first.timeMs, impact)
        i = skip_until(j + 1, impact.timeMs + t.settle_ms) if impact else j
    return events


def envelope(samples: np.ndarray, sample_rate: int, start_offset_ms: float) -> list[int]:
    """RMS loudness per 10 ms, scaled 0-100 over a 60 dB range below the loudest block."""
    block = max(1, sample_rate // 100)
    lead = max(0, math.floor(start_offset_ms / 10 + 0.5))
    n = len(samples) // block
    if n == 0:
        return []
    blocks = np.asarray(samples[: n * block], dtype=np.float64).reshape(n, block)
    rms = np.sqrt((blocks ** 2).mean(axis=1))
    with np.errstate(divide="ignore"):
        db = np.where(rms > 0, 20 * np.log10(rms), -120.0)
    top = db.max()
    scaled = np.clip(np.floor((db - top + 60) / 60 * 100 + 0.5), 0, 100).astype(int)  # Kotlin roundToInt
    return [0] * lead + scaled.tolist()
