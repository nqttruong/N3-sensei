"""Optional ASR cross-check: transcribe each synthesized line and compare with its script.

A high character error rate points at a misread word, a skipped phrase or a glitch. A low one does NOT
prove the pronunciation or accent is right (ASR models correct towards likely text). No ASR engine is
installed here; `ASRProvider` is the slot for one (e.g. a local Whisper model, once approved).
"""
from __future__ import annotations

import re
import unicodedata
from typing import Protocol

import numpy as np


class ASRProvider(Protocol):
    name: str

    def transcribe(self, audio: np.ndarray, sample_rate: int) -> str: ...


def _norm(s: str) -> str:
    s = unicodedata.normalize("NFKC", s)
    s = "".join(chr(ord(c) - 0x60) if 0x30A1 <= ord(c) <= 0x30F6 else c for c in s)
    return re.sub(r"[\s、。，．！？!?「」…・ー〜]", "", s)


def cer(reference: str, hypothesis: str) -> float:
    """Character error rate (Levenshtein distance / reference length) after normalization."""
    r, h = _norm(reference), _norm(hypothesis)
    if not r:
        return 0.0 if not h else 1.0
    prev = list(range(len(h) + 1))
    for i, rc in enumerate(r, 1):
        cur = [i]
        for j, hc in enumerate(h, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (rc != hc)))
        prev = cur
    return prev[-1] / len(r)
