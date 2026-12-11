"""Audio cache keyed by everything that changes the sound.

key = sha256(cache version, provider name, provider fingerprint (engine, version, model), voice id and
its provider parameters, the exact text sent, speed, pitch, intonation, sample rate). The audio is
stored already converted to the internal format (24 kHz mono 16-bit WAV) with its units and reading.
Default location: local-content/listening-audio-cache/ (git-ignored).
"""
from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path

import numpy as np

from . import dsp
from .tts import SynthesisRequest, TTSProvider, Unit

CACHE_VERSION = 1
REPO = Path(__file__).resolve().parents[3]
DEFAULT_DIR = REPO / "local-content/listening-audio-cache"


def cache_key(provider: TTSProvider, request: SynthesisRequest) -> str:
    material = {
        "v": CACHE_VERSION, "provider": provider.name, "engine": provider.fingerprint(),
        "voice": request.voice.id, "voiceParams": request.voice.params, "text": request.text,
        "speed": round(request.speed, 4), "pitch": round(request.pitch, 4), "intonation": round(request.intonation, 4),
        "sampleRate": dsp.SAMPLE_RATE,
    }
    return hashlib.sha256(json.dumps(material, ensure_ascii=False, sort_keys=True).encode("utf-8")).hexdigest()


@dataclass
class Synth:
    audio: np.ndarray
    units: list[Unit] | None
    reading: str | None
    key: str
    cached: bool


class AudioCache:
    def __init__(self, provider: TTSProvider, directory: Path = DEFAULT_DIR):
        self.provider = provider
        self.dir = Path(directory) / provider.name
        self.hits = self.misses = 0

    def get(self, request: SynthesisRequest) -> Synth:
        key = cache_key(self.provider, request)
        wav = self.dir / key[:2] / f"{key}.wav"
        meta = wav.with_suffix(".json")
        if wav.exists() and meta.exists():
            self.hits += 1
            m = json.loads(meta.read_text(encoding="utf-8"))
            units = [Unit(**u) for u in m["units"]] if m["units"] is not None else None
            return Synth(dsp.read_wav(wav), units, m["reading"], key, True)
        self.misses += 1
        result = self.provider.synthesize(request)
        audio = dsp.from_bytes(result.audio, result.suffix)
        wav.parent.mkdir(parents=True, exist_ok=True)
        dsp.write_wav(wav, audio)
        meta.write_text(json.dumps({"text": request.text, "voice": request.voice.id, "units": None if result.units is None else [u.__dict__ for u in result.units],
                                    "reading": result.reading, "meta": result.meta}, ensure_ascii=False), encoding="utf-8")
        return Synth(audio, result.units, result.reading, key, False)
