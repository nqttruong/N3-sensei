"""Text normalization for the Knowledge Base (stdlib only).

Two kinds of output:
- display text, cleaned but faithful (NFKC for ASCII and half-width forms, tildes unified, spaces trimmed);
- comparison keys, used only to find duplicates (katakana folded to hiragana, spaces and the
  pattern tilde removed). Keys are never shown and never replace the stored text.
"""
from __future__ import annotations

import hashlib
import re
import unicodedata

# 〜 (U+301C) is the form used across the app's packs; ～ (U+FF5E) and ~ appear in sources.
_TILDES = {"～": "〜", "~": "〜", "∼": "〜"}
_SPACES = re.compile(r"\s+")
_KANA_ONLY = re.compile(r"^[ぁ-ゖァ-ヺー・ゝゞヽヾ・ー（）()、。 ]+$")
_FURIGANA = re.compile(r"\{([^{}|]+)\|([^{}]+)\}")


def clean(text: str | None) -> str | None:
    """Display text: NFKC, unified tildes, collapsed spaces. None and blank stay None."""
    if text is None:
        return None
    s = unicodedata.normalize("NFKC", text)
    # NFKC turns 〜 into itself but ～ into ~: unify after it.
    s = "".join(_TILDES.get(ch, ch) for ch in s)
    s = _SPACES.sub(" ", s).strip()
    return s or None


def katakana_to_hiragana(text: str) -> str:
    out = []
    for ch in text:
        code = ord(ch)
        out.append(chr(code - 0x60) if 0x30A1 <= code <= 0x30F6 else ch)
    return "".join(out)


def is_kana(text: str) -> bool:
    """Kana (hiragana/katakana), long-vowel mark and light punctuation only."""
    return bool(_KANA_ONLY.match(text))


def strip_furigana(text: str) -> str:
    """'{漢字|かんじ}です' -> '漢字です' (the app's furigana markup)."""
    return _FURIGANA.sub(lambda m: m.group(1), text)


def reading_from_furigana(text: str) -> str:
    """'{漢字|かんじ}です' -> 'かんじです'."""
    return _FURIGANA.sub(lambda m: m.group(2), text)


def key(text: str | None) -> str:
    """Comparison key: clean, fold katakana, drop spaces, tildes and sentence punctuation."""
    s = clean(text) or ""
    s = katakana_to_hiragana(s)
    s = re.sub(r"[\s〜・。、！？!?「」『』（）()]", "", s)
    return s


def grammar_key(pattern: str | None) -> str:
    """Grammar patterns compare without the tilde, slashes or alternatives' spacing."""
    return key(pattern).replace("／", "/")


def stable_id(prefix: str, *parts: str) -> str:
    """Deterministic id from the comparison key: same entry, same id across builds."""
    digest = hashlib.sha1("\u001f".join(parts).encode("utf-8")).hexdigest()[:10]
    return f"{prefix}-{digest}"
