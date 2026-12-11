"""TTS provider interface. Content never depends on the provider: a lesson draft says WHAT is said
(text, reading, speaker, style); the provider only decides HOW it sounds. Local and cloud engines are
interchangeable behind this interface, and the cache key includes the provider's configuration.

A provider returns the audio (any format ffmpeg reads) and, when the engine exposes it, `units`:
timed pieces of the input (characters, morae…) in order, used for exact chunk timestamps, and
`reading`: the kana the engine actually pronounced (VOICEVOX returns it), used to catch misreadings.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Protocol


class TTSError(Exception):
    pass


class TTSUnavailable(TTSError):
    """The engine is not installed / not running / not permitted (paid, large download)."""


@dataclass(frozen=True)
class Voice:
    id: str                    # stable id in data/voices.json (e.g. "f-young-1")
    gender: str                # FEMALE | MALE | NEUTRAL
    role: str                  # narrator | speaker
    params: dict               # provider-specific settings for this voice (speaker id, pitch…)


@dataclass(frozen=True)
class SynthesisRequest:
    text: str                  # what to pronounce (the reading in kana when the lesson gives one)
    voice: Voice
    speed: float = 1.0         # 1.0 = provider default
    pitch: float = 0.0         # semitone-like offset where supported
    intonation: float = 1.0    # expressiveness where supported


@dataclass
class Unit:
    text: str
    start_ms: int
    end_ms: int


@dataclass
class SynthesisResult:
    audio: bytes
    suffix: str = ".wav"
    units: list[Unit] | None = None
    reading: str | None = None
    meta: dict = field(default_factory=dict)


class TTSProvider(Protocol):
    name: str

    def fingerprint(self) -> dict:
        """Everything about the engine that changes the sound (version, model): part of the cache key."""
        ...

    def synthesize(self, request: SynthesisRequest) -> SynthesisResult: ...
