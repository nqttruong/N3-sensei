"""TTS adapters. Each one is independent; add a cloud engine by writing one more class.

- MockTTS: deterministic synthetic tones (NOT speech) shaped like Japanese timing: one "syllable"
  per estimated mora, silences at punctuation, exact per-character units. For tests and for checking
  the whole audio pipeline (assembly, timestamps, loudness, encoding) without any engine.
- VoicevoxTTS: VOICEVOX engine over its local HTTP API (default http://127.0.0.1:50021): free,
  offline, natural Japanese voices; audio_query returns the morae (kana) with their lengths, used
  for exact timestamps and to check what was pronounced. The same API serves VOICEVOX Nemo (the
  character-less voices used by data/voices.json); the engine's product name is part of the cache key.
  Run it with Docker, bound to localhost only (see AUDIO.md).
- OpenJTalkTTS: the `open_jtalk` command with an HTS voice: small and fully local, robotic quality,
  no timing units in this adapter. Not installed here.

A provider that is missing raises TTSUnavailable; nothing is installed or downloaded automatically.
"""
from __future__ import annotations

import hashlib
import io
import json
import math
import shutil
import time
import subprocess
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import wave
from pathlib import Path

import numpy as np

from . import dsp
from .tts import SynthesisRequest, SynthesisResult, TTSError, TTSUnavailable, Unit

_PUNCT = set("、。，．！？!?…・「」『』（）() 　")


def _kana_weight(ch: str) -> float:
    o = ord(ch)
    if ch in _PUNCT:
        return 0.0
    if 0x3041 <= o <= 0x30FF:
        return 0.35 if ch in "ゃゅょャュョぁぃぅぇぉァィゥェォ" else 1.0
    if 0x4E00 <= o <= 0x9FFF or ch == "々":
        return 1.8
    return 0.8


class MockTTS:
    name = "mock"

    def __init__(self, mora_ms: int = 140):
        self.mora_ms = mora_ms

    def fingerprint(self) -> dict:
        return {"engine": "mock-tones", "version": 2, "moraMs": self.mora_ms}

    def synthesize(self, request: SynthesisRequest) -> SynthesisResult:
        sr = dsp.SAMPLE_RATE
        base = float(request.voice.params.get("mockHz", 180.0)) * (2 ** (request.pitch / 12))
        mora = self.mora_ms / max(0.5, request.speed)
        seed = int(hashlib.sha1(request.voice.id.encode()).hexdigest()[:6], 16)
        pieces, units, t = [], [], 0.0
        for i, ch in enumerate(request.text):
            w = _kana_weight(ch)
            if w == 0.0:
                dur = 160.0 if ch in "、，" else 260.0 if ch in "。！？!?" else 40.0
                pieces.append(np.zeros(int(sr * dur / 1000), dtype=np.float32))
            else:
                dur = mora * w
                n = int(sr * dur / 1000)
                x = np.arange(n) / sr
                f = base * (1 + 0.06 * np.sin(i + seed % 7))
                tone = 0.6 * np.sin(2 * np.pi * f * x) + 0.25 * np.sin(2 * np.pi * 2 * f * x)
                env = np.minimum(1.0, np.minimum(x / 0.012, (dur / 1000 - x) / 0.02))
                env = np.clip(env, 0, 1) * (0.55 + 0.1 * request.intonation)
                pieces.append((tone * env).astype(np.float32))
            units.append(Unit(ch, int(round(t)), int(round(t + dur))))
            t += dur
        audio = np.concatenate(pieces) if pieces else np.zeros(1, dtype=np.float32)
        buf = io.BytesIO()
        with wave.open(buf, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(sr)
            w.writeframes(np.clip(np.round(audio * 32767), -32768, 32767).astype("<i2").tobytes())
        return SynthesisResult(buf.getvalue(), ".wav", units, None, {"engine": "mock-tones"})


class VoicevoxTTS:
    """VOICEVOX engine HTTP API: POST /audio_query, then POST /synthesis with the (edited) query."""

    name = "voicevox"

    SEMITONE = math.log(2) / 12  # pitchScale is added to log F0

    def __init__(self, base_url: str = "http://127.0.0.1:50021", timeout: float = 120.0, retries: int = 2):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.retries = retries
        self._fingerprint: dict | None = None

    def _request(self, method: str, path: str, params: dict | None = None, body: bytes | None = None) -> bytes:
        url = f"{self.base_url}{path}" + (f"?{urllib.parse.urlencode(params)}" if params else "")
        for attempt in range(self.retries + 1):
            req = urllib.request.Request(url, data=body, method=method, headers={"Content-Type": "application/json"} if body else {})
            try:
                with urllib.request.urlopen(req, timeout=self.timeout) as r:
                    return r.read()
            except urllib.error.HTTPError as e:
                if e.code < 500 or attempt == self.retries:
                    raise TTSError(f"VOICEVOX HTTP {e.code} on {path}") from e
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                if attempt == self.retries:
                    reason = getattr(e, "reason", e)
                    raise TTSUnavailable(f"VOICEVOX engine not reachable at {self.base_url} ({reason})") from e
            time.sleep(1.0 * (attempt + 1))  # engine busy or restarting: retry, then fail clearly
        raise AssertionError("unreachable")

    def fingerprint(self) -> dict:
        """Product (VOICEVOX / VOICEVOX Nemo) and version: a different engine never reuses cached audio.
        The URL is not part of it, so moving the engine to another local port keeps the cache."""
        if self._fingerprint is None:
            version = str(json.loads(self._request("GET", "/version")))
            try:
                product = json.loads(self._request("GET", "/engine_manifest")).get("name", "VOICEVOX")
            except TTSError:
                product = "VOICEVOX"
            self._fingerprint = {"engine": "voicevox", "product": product, "version": version}
        return self._fingerprint

    def check_speakers(self, style_ids: set[int]) -> list[int]:
        """Style ids missing from this engine (ids differ between VOICEVOX versions: verify before use)."""
        known = {s["id"] for sp in json.loads(self._request("GET", "/speakers")) for s in sp.get("styles", [])}
        return sorted(style_ids - known)

    def morae(self, text: str, voice) -> list[str]:
        """The morae the engine would say for `text` (no synthesis): used to place chunk boundaries."""
        speaker = voice.params.get("voicevoxSpeaker")
        query = json.loads(self._request("POST", "/audio_query", {"text": text, "speaker": speaker}))
        return [m["text"] for phrase in query.get("accent_phrases", []) for m in phrase.get("moras", [])]

    def synthesize(self, request: SynthesisRequest) -> SynthesisResult:
        speaker = request.voice.params.get("voicevoxSpeaker")
        if speaker is None:
            raise TTSError(f"voice {request.voice.id} has no voicevoxSpeaker")
        query = json.loads(self._request("POST", "/audio_query", {"text": request.text, "speaker": speaker}))
        p = request.voice.params
        query.update({
            # per-voice factors even out voices that speak faster / pause longer than the others
            "speedScale": request.speed * float(p.get("voicevoxSpeedFactor", 1.0)),
            "pitchScale": request.pitch * self.SEMITONE, "intonationScale": request.intonation,
            "prePhonemeLength": 0.1, "postPhonemeLength": 0.1, "outputSamplingRate": dsp.SAMPLE_RATE, "outputStereo": False,
        })
        if "pauseLengthScale" in query:  # engine 0.14+: pauses at 、 inside a line
            query["pauseLengthScale"] = float(p.get("voicevoxPauseScale", 1.0))
        audio = self._request("POST", "/synthesis", {"speaker": speaker}, json.dumps(query).encode("utf-8"))
        units, reading = mora_units(query)
        return SynthesisResult(audio, ".wav", units, reading, {"engine": "voicevox", "speaker": speaker})


def mora_units(query: dict) -> tuple[list[Unit], str]:
    """Timed morae from a VOICEVOX audio query (lengths in seconds, divided by speedScale)."""
    speed = query.get("speedScale", 1.0) or 1.0
    t = query.get("prePhonemeLength", 0.1) / speed
    units, reading = [], []
    for phrase in query.get("accent_phrases", []):
        for m in phrase.get("moras", []):
            d = ((m.get("consonant_length") or 0.0) + (m.get("vowel_length") or 0.0)) / speed
            units.append(Unit(m["text"], int(round(t * 1000)), int(round((t + d) * 1000))))
            reading.append(m["text"])
            t += d
        pause = phrase.get("pause_mora")
        if pause:
            d = ((pause.get("vowel_length") or 0.0)) / speed
            units.append(Unit("、", int(round(t * 1000)), int(round((t + d) * 1000))))
            t += d
    return units, "".join(reading)


class OpenJTalkTTS:
    """open_jtalk -x <dic> -m <voice.htsvoice> -ow <out.wav> -r <speed>; text on stdin."""

    name = "openjtalk"

    def __init__(self, dic_dir: str, binary: str = "open_jtalk"):
        self.binary = shutil.which(binary)
        self.dic_dir = dic_dir

    def fingerprint(self) -> dict:
        return {"engine": "open_jtalk", "dic": self.dic_dir}

    def synthesize(self, request: SynthesisRequest) -> SynthesisResult:
        if not self.binary:
            raise TTSUnavailable("open_jtalk is not installed")
        voice_file = request.voice.params.get("htsVoice")
        if not voice_file or not Path(voice_file).exists():
            raise TTSUnavailable(f"HTS voice for {request.voice.id} not found")
        with tempfile.TemporaryDirectory() as t:
            out = Path(t) / "out.wav"
            cmd = [self.binary, "-x", self.dic_dir, "-m", voice_file, "-ow", str(out), "-r", f"{request.speed:.2f}",
                   "-fm", f"{request.pitch:.1f}"]
            p = subprocess.run(cmd, input=request.text.encode("utf-8"), capture_output=True, timeout=120)
            if p.returncode != 0 or not out.exists():
                raise TTSError(f"open_jtalk failed: {p.stderr.decode(errors='replace')[:200]}")
            return SynthesisResult(out.read_bytes(), ".wav", None, None, {"engine": "open_jtalk"})


def make_provider(name: str, **opts):
    if name == "mock":
        return MockTTS()
    if name == "voicevox":
        return VoicevoxTTS(opts.get("url", "http://127.0.0.1:50021"))
    if name == "openjtalk":
        return OpenJTalkTTS(opts.get("dic", "/var/lib/mecab/dic/open-jtalk/naist-jdic"))
    raise TTSUnavailable(f"unknown TTS provider {name!r} (mock, voicevox, openjtalk)")
