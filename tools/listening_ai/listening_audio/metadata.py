"""Encoding for Android and metadata extraction (ffmpeg / ffprobe).

Formats:
- opus (default): Ogg Opus, mono, 24 kHz, 32 kb/s. Played by Media3 ExoPlayer on the app's minSdk 26
  (its own Ogg extractor + the platform Opus decoder, API 21+). Small files.
- m4a: AAC-LC in MP4, mono, 64 kb/s: supported by every Android player, the fallback.
- opus-speech: Ogg Opus, mono, 24 kHz, 24 kb/s, encoder tuned for speech (`-application voip`): about 25 % smaller
  than opus. Opt-in until a person has compared both on real voices (TTS speech, not the mock tones).
"""
from __future__ import annotations

import hashlib
import json
import subprocess
from pathlib import Path

FORMATS = {
    "opus": (".opus", ["-c:a", "libopus", "-b:a", "32k", "-ar", "24000", "-ac", "1", "-application", "audio"]),
    "opus-speech": (".opus", ["-c:a", "libopus", "-b:a", "24k", "-ar", "24000", "-ac", "1", "-application", "voip"]),
    "m4a": (".m4a", ["-c:a", "aac", "-b:a", "64k", "-ar", "24000", "-ac", "1", "-movflags", "+faststart"]),
}


def encode(wav: Path, out_base: Path, fmt: str = "opus") -> Path:
    suffix, args = FORMATS[fmt]
    out = out_base.with_suffix(suffix)
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(wav), *args, "-map_metadata", "-1", str(out)], check=True, capture_output=True)
    return out


def probe(path: Path) -> dict:
    """Duration, codec, sample rate, channels, bit rate, size and sha256 of an audio file."""
    p = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration,bit_rate,format_name:stream=codec_name,sample_rate,channels",
                        "-of", "json", str(path)], capture_output=True, check=True, text=True)
    data = json.loads(p.stdout)
    stream = (data.get("streams") or [{}])[0]
    fmt = data.get("format", {})
    raw = Path(path).read_bytes()
    return {
        "durationMs": int(round(float(fmt.get("duration", 0)) * 1000)),
        "codec": stream.get("codec_name"), "sampleRate": int(stream.get("sample_rate", 0) or 0),
        "channels": int(stream.get("channels", 0) or 0), "container": fmt.get("format_name"),
        "bitRate": int(fmt.get("bit_rate", 0) or 0), "bytes": len(raw), "sha256": hashlib.sha256(raw).hexdigest(),
    }


def decode_errors(path: Path) -> str:
    """Empty when the file decodes cleanly from start to end."""
    p = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-f", "null", "-"], capture_output=True, text=True)
    return (p.stderr or "").strip()


def loudness(path: Path) -> float | None:
    """Integrated loudness (LUFS, EBU R128) measured by ffmpeg's ebur128 filter."""
    p = subprocess.run(["ffmpeg", "-nostats", "-v", "info", "-i", str(path), "-af", "ebur128", "-f", "null", "-"], capture_output=True, text=True)
    value = None
    for line in p.stderr.splitlines():
        line = line.strip()
        if line.startswith("I:") and "LUFS" in line:
            try:
                value = float(line.split()[1])
            except (IndexError, ValueError):
                pass
    return value
