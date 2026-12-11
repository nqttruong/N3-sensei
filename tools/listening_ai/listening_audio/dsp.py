"""Audio signal helpers: WAV I/O through ffmpeg, levels, trimming, normalization, boundary analysis.

Internal format everywhere: mono, 16-bit, SAMPLE_RATE Hz, as a float32 numpy array in [-1, 1].
Every provider's output is converted to it with ffmpeg, so providers may return any rate or format.
"""
from __future__ import annotations

import subprocess
import tempfile
import wave
from pathlib import Path

import numpy as np

SAMPLE_RATE = 24000
SILENCE_DBFS = -50.0       # below this (20 ms RMS) a frame counts as silence
FRAME_MS = 20


def db(x: float) -> float:
    return -120.0 if x <= 1e-6 else 20 * float(np.log10(x))


def rms(a: np.ndarray) -> float:
    return float(np.sqrt(np.mean(np.square(a, dtype=np.float64)))) if len(a) else 0.0


def peak(a: np.ndarray) -> float:
    return float(np.max(np.abs(a))) if len(a) else 0.0


def ms_to_samples(ms: float) -> int:
    return int(round(ms * SAMPLE_RATE / 1000))


def samples_to_ms(n: int) -> int:
    return int(round(n * 1000 / SAMPLE_RATE))


def silence(ms: float) -> np.ndarray:
    return np.zeros(ms_to_samples(ms), dtype=np.float32)


def write_wav(path: Path, a: np.ndarray) -> None:
    pcm = np.clip(np.round(a * 32767), -32768, 32767).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SAMPLE_RATE)
        w.writeframes(pcm.tobytes())


def read_wav(path: Path) -> np.ndarray:
    """Any audio file -> internal format (converted with ffmpeg when it is not already 24 kHz mono s16)."""
    with wave.open(str(path), "rb") as w:
        ok = w.getnchannels() == 1 and w.getsampwidth() == 2 and w.getframerate() == SAMPLE_RATE
        if ok:
            return np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(np.float32) / 32768.0
    return decode_any(path)


def decode_any(path: Path) -> np.ndarray:
    out = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "s16le", "-ac", "1", "-ar", str(SAMPLE_RATE), "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(out, dtype="<i2").astype(np.float32) / 32768.0


def from_bytes(data: bytes, suffix: str = ".wav") -> np.ndarray:
    with tempfile.NamedTemporaryFile(suffix=suffix) as f:
        f.write(data)
        f.flush()
        return decode_any(Path(f.name))


def frame_db(a: np.ndarray, frame_ms: int = FRAME_MS) -> np.ndarray:
    n = ms_to_samples(frame_ms)
    if len(a) < n:
        return np.array([db(rms(a))])
    frames = a[: len(a) // n * n].reshape(-1, n)
    return np.array([db(x) for x in np.sqrt(np.mean(frames.astype(np.float64) ** 2, axis=1))])


def trim(a: np.ndarray, keep_ms: int = 30) -> tuple[np.ndarray, int]:
    """Cut leading/trailing silence, keeping `keep_ms` of it; returns (audio, samples cut at the start)."""
    levels = frame_db(a)
    voiced = np.where(levels > SILENCE_DBFS)[0]
    if len(voiced) == 0:
        return a[:0], 0
    n = ms_to_samples(FRAME_MS)
    keep = ms_to_samples(keep_ms)
    start = max(0, voiced[0] * n - keep)
    end = min(len(a), (voiced[-1] + 1) * n + keep)
    return a[start:end], start


def normalize_rms(a: np.ndarray, target_dbfs: float) -> np.ndarray:
    level = rms(a)
    if level <= 1e-6:
        return a
    return (a * (10 ** (target_dbfs / 20) / level)).astype(np.float32)


def limit_peak(a: np.ndarray, ceiling_dbfs: float = -1.0) -> np.ndarray:
    """Scale down (never up) so the peak stays under the ceiling: no clipping."""
    p = peak(a)
    ceiling = 10 ** (ceiling_dbfs / 20)
    return (a * (ceiling / p)).astype(np.float32) if p > ceiling else a


def longest_silence_ms(a: np.ndarray) -> int:
    levels = frame_db(a)
    best = run = 0
    for v in levels:
        run = run + 1 if v <= SILENCE_DBFS else 0
        best = max(best, run)
    return best * FRAME_MS


def edge_silence_ms(a: np.ndarray) -> tuple[int, int]:
    levels = frame_db(a)
    voiced = np.where(levels > SILENCE_DBFS)[0]
    if len(voiced) == 0:
        return len(levels) * FRAME_MS, len(levels) * FRAME_MS
    return int(voiced[0] * FRAME_MS), int((len(levels) - 1 - voiced[-1]) * FRAME_MS)


def clipped_ratio(a: np.ndarray) -> float:
    return float(np.mean(np.abs(a) >= 0.999)) if len(a) else 0.0


def snap_to_quiet(a: np.ndarray, at: int, search_ms: int = 80, window_ms: int = 10) -> tuple[int, float]:
    """Move a cut point to the quietest window within ±search_ms; returns (sample, level dBFS there)."""
    w = ms_to_samples(window_ms)
    radius = ms_to_samples(search_ms)
    best, best_db = at, 1e9
    for pos in range(max(0, at - radius), min(len(a), at + radius) + 1, max(1, w // 2)):
        seg = a[max(0, pos - w // 2): pos + w // 2]
        level = db(rms(seg))
        if level < best_db - 0.5 or (abs(level - best_db) <= 0.5 and abs(pos - at) < abs(best - at)):
            best, best_db = pos, level
    return best, best_db
