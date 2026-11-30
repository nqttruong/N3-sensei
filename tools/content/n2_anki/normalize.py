"""Pure normalization rules for the user's Anki export "N2" (Từ Vựng N2, Ngữ Pháp N2).

Nothing here reads or writes files; build_dataset.py does. Every rule only reorganizes what the
card already says: no meaning, reading, example, translation or answer is made up. A field the
rule cannot read is reported (issue with a code) and left out of the content pack, never guessed.

Issue severities:
  error    the record is NOT put in the pack (would be wrong or rejected by the app's validator)
  warning  the record is in the pack but needs a human look
  info     fact worth knowing (e.g. the same word also exists in N3)
"""
from __future__ import annotations

import html
import re
import unicodedata

TOOL_VERSION = "n2-anki/1"
DATASET_SCHEMA = "n3sensei-n2-dataset/1"
LEVEL = "N2"

VOCAB_DECK = "N2::Từ Vựng N2::"
GRAMMAR_DECK = "N2::Ngữ Pháp N2::"
KANJI_DECK = "N2::Kanji N2::"

VOCAB_PACK = "n2-vocab"
GRAMMAR_PACK = "n2-grammar"
# Id prefixes: unused by every N3 pack (mimikara-n3-*, n3g-*, n3k-*, illus-*) and by Kanji N2 (n2k-*).
VOCAB_PREFIX = "n2v"
GRAMMAR_PREFIX = "n2g"

IMG = re.compile(r"<img[^>]*src=\"([^\"]+)\"[^>]*>", re.I)
SOUND = re.compile(r"\[sound:([^\]]+)\]")
KANJI = re.compile(r"[一-鿿々〆]")
TILDE = "〜"


# ---- text ----------------------------------------------------------------------------------------

def nfc(s: str) -> str:
    return unicodedata.normalize("NFC", s)


def lines(value: str) -> list[str]:
    """Text lines of an HTML field: tags removed, entities decoded, NFC, runs of spaces collapsed.
    Images and sounds are dropped here (they are read with media_refs)."""
    s = IMG.sub("\n", value or "")
    s = SOUND.sub("\n", s)
    s = re.sub(r"<br\s*/?>|</div>|<div[^>]*>|</p>|<p[^>]*>|</li>|<li[^>]*>", "\n", s, flags=re.I)
    s = html.unescape(re.sub(r"<[^>]+>", "", s)).replace("\xa0", " ")
    out = []
    for line in nfc(s).split("\n"):
        line = re.sub(r"[ \t　]+", " ", line).strip()
        if line:
            out.append(line)
    return out


def text(value: str) -> str:
    return " ".join(lines(value))


def media_refs(value: str) -> list[str]:
    return IMG.findall(value or "") + SOUND.findall(value or "")


MOJIBAKE = re.compile(r"Ã[\u0080-¿]|Â[\u0080-¿]|á»|Ä‘|â€")


def encoding_issues(raw: str) -> list[str]:
    """Problems in a raw field value (before any normalization)."""
    out = []
    if "�" in raw:
        out.append("replacement-character")
    if re.search(r"[\x00-\x08\x0b\x0c\x0e-\x1e]", raw.replace("\x1f", "")):
        out.append("control-character")
    if MOJIBAKE.search(raw):
        out.append("mojibake")
    if unicodedata.normalize("NFC", raw) != raw:
        out.append("not-nfc")
    return out


# ---- decks and ids -------------------------------------------------------------------------------

def category_of(deck: str) -> str:
    if deck.startswith(VOCAB_DECK):
        return "vocabulary"
    if deck.startswith(GRAMMAR_DECK):
        return "grammar"
    if deck.startswith(KANJI_DECK):
        return "kanji"
    return "other"


LESSON_NUMBER = re.compile(r"^(?:Bài|Chương)\s*0*(\d+)")


def lesson_of(deck: str) -> tuple[int, str] | None:
    """("N2::Từ Vựng N2::Bài 03 - Tính từ đuôi い (3章)") -> (3, "Bài 03 - Tính từ đuôi い (3章)")."""
    tail = deck.split("::")[-1].strip()
    m = LESSON_NUMBER.match(tail)
    return (int(m.group(1)), tail) if m else None


def vocab_id(note_id: int) -> str:
    return f"{VOCAB_PREFIX}-v{note_id}"


def vocab_example_id(note_id: int, n: int) -> str:
    return f"{VOCAB_PREFIX}-x-{note_id}-{n}"


def grammar_id(note_id: int) -> str:
    return f"{GRAMMAR_PREFIX}-g{note_id}"


def grammar_example_id(note_id: int, n: int) -> str:
    return f"{GRAMMAR_PREFIX}-x-{note_id}-{n}"


def lesson_id(prefix: str, number: int) -> str:
    return f"{prefix}-l{number:02d}"


# ---- furigana ------------------------------------------------------------------------------------

def to_hiragana(s: str) -> str:
    return "".join(chr(ord(c) - 0x60) if "ァ" <= c <= "ヶ" else c for c in s)


def word_furigana(expression: str, reading: str) -> str | None:
    """{漢字|かんじ} markup over each non-kana run, the kana of the spelling matched in the reading
    (same rule as tools/content/n3_kanji/furigana.py). None when there is no kanji or no alignment."""
    if not KANJI.search(expression):
        return None
    runs = re.findall(r"[぀-ヿー]+|[^぀-ヿー]+", expression)
    if any(not re.fullmatch(r"[぀-ヿー]+", r) and not re.fullmatch(r"[一-鿿々〆]+", r) for r in runs):
        return None  # punctuation, latin or annotations in the spelling: no safe alignment
    pattern = "".join(re.escape(to_hiragana(r)) if re.match(r"[぀-ヿー]", r) else "(.+?)" for r in runs)
    m = re.fullmatch(pattern, to_hiragana(reading))
    if not m:
        return None
    groups = iter(m.groups())
    return "".join(r if re.match(r"[぀-ヿー]", r) else "{%s|%s}" % (r, next(groups)) for r in runs)


INLINE_READING = re.compile(r"([一-鿿々〆]+)[（(]([぀-ゖー]+)[）)]")


def sentence_furigana(sentence: str) -> tuple[str, str | None]:
    """Sentence with readings written in brackets after kanji ("髪（かみ）") -> (plain text, markup).
    The reading covers the run of kanji right before the bracket. No bracket: (sentence, None)."""
    if not INLINE_READING.search(sentence):
        return sentence, None
    plain = INLINE_READING.sub(lambda m: m.group(1), sentence)
    ruby = INLINE_READING.sub(lambda m: "{%s|%s}" % (m.group(1), m.group(2)), sentence)
    return plain, ruby


# ---- vocabulary ----------------------------------------------------------------------------------

READING_EN = re.compile(r"^(?P<reading>.*?)\s*•\s*EN:\s*(?P<english>.+)$")
READING_BRACKET = re.compile(r"^(?P<reading>.*?)\s*【(?P<bracket>[^】]*)】\s*$")


def split_reading(raw: str) -> dict:
    """The deck's reading field also carries an English gloss ("あんてな • EN: antenna") or the
    Hán Việt in brackets ("おかす 【PHẠM】", "なかみ 【TRUNG THÂN - Bên trong】")."""
    out = {"reading": raw, "english": None, "hanViet": None, "readingNote": None, "whitespaceRemoved": False}
    m = READING_EN.match(raw)
    if m:
        out["reading"], out["english"] = m.group("reading"), m.group("english").strip()
    m = READING_BRACKET.match(out["reading"])
    if m:
        out["reading"] = m.group("reading")
        han, _, note = m.group("bracket").partition(" - ")
        out["hanViet"], out["readingNote"] = han.strip() or None, note.strip() or None
    squeezed = re.sub(r"\s+", "", out["reading"])
    if squeezed != out["reading"].strip():
        out["whitespaceRemoved"] = True
    out["reading"] = squeezed
    return out


def parse_vocabulary(card: dict) -> dict:
    """One note of TuVungN2_Model / TuVungN2_Visual_Model -> normalized record with issues."""
    f = card["fields"]
    issues: list[dict] = []

    def issue(severity: str, code: str, detail: str = "") -> None:
        issues.append({"severity": severity, "code": code, "detail": detail})

    for name, value in f.items():
        for e in encoding_issues(value):
            issue("warning" if e == "not-nfc" else "error", f"encoding-{e}", name)
    expression_lines = lines(f.get("TuVung", ""))
    expression = " ".join(expression_lines)
    if len(expression_lines) > 1:
        issue("warning", "expression-several-lines", " | ".join(expression_lines))
    reading_raw = text(f.get("Hiragana", ""))
    r = split_reading(reading_raw)
    meaning_lines = lines(f.get("YNghia", ""))
    meaning = "; ".join(meaning_lines)
    sentences = [s.lstrip("・･").strip() for s in lines(f.get("CauViDu", ""))]
    sentences = [s for s in sentences if s]
    translations = lines(f.get("DichViDu", ""))
    section = text(f.get("BaiMuc", ""))
    images = media_refs(f.get("HinhMinhHoa", "")) + [m for k, v in f.items() if k != "HinhMinhHoa" for m in media_refs(v)]

    if not expression:
        issue("error", "missing-expression")
    if not r["reading"]:
        issue("error", "missing-reading")
    if not meaning:
        issue("error", "missing-meaning")
    if r["whitespaceRemoved"]:
        issue("info", "reading-whitespace-removed", reading_raw)
    if re.search(r"[A-Za-zÀ-ỹ]", expression) or re.search(r"[（(][^）)]*[A-Za-zÀ-ỹ①-⑩][^）)]*[）)]", expression):
        issue("warning", "expression-has-annotation", expression)
    if KANJI.search(r["reading"]):
        issue("warning", "kanji-in-reading", r["reading"])
    if not re.fullmatch(r"[぀-ヿー〜～~・（）()]+", r["reading"] or "-"):
        issue("warning", "reading-not-kana", r["reading"])
    furigana = word_furigana(expression, r["reading"]) if expression and r["reading"] else None
    if KANJI.search(expression) and furigana is None:
        issue("info", "no-furigana-alignment", f"{expression} / {r['reading']}")

    examples: list[dict] = []
    if not sentences and not translations:
        issue("warning", "no-example")
    elif not translations:
        issue("warning", "example-without-translation", f"{len(sentences)} câu, 0 bản dịch")
    elif not sentences:
        issue("warning", "translation-without-example", f"0 câu, {len(translations)} bản dịch")
    elif len(sentences) != len(translations):
        issue("warning", "example-translation-count-mismatch", f"{len(sentences)} câu, {len(translations)} bản dịch")
    else:
        for n, (ja, vi) in enumerate(zip(sentences, translations), 1):
            plain, ruby = sentence_furigana(ja)
            examples.append({"id": vocab_example_id(card["note_id"], n), "japanese": plain, "furigana": ruby, "translationVi": vi})

    return {
        "id": vocab_id(card["note_id"]),
        "noteId": card["note_id"], "guid": card["guid"], "deck": card["deck"], "noteType": card["note_type"],
        "expression": expression, "reading": r["reading"], "furigana": furigana, "meaningVi": meaning,
        "english": r["english"], "hanViet": r["hanViet"], "readingNote": r["readingNote"],
        "section": section, "tags": sorted(card["tags"]), "images": images,
        "examples": examples,
        "raw": {k: v for k, v in f.items()},
        "issues": issues,
    }


# ---- grammar -------------------------------------------------------------------------------------

# Labels the deck uses (two styles: "Ý nghĩa:" … and emoji lines "🎯 …", "🔗 Cách nối: …"), mapped to one key.
LABELS = {
    "Ý nghĩa": "meaning", "Nghĩa": "meaning", "Cách chia": "structure", "Cấu trúc": "structure",
    "Cách nối": "structure", "Nối": "structure", "Mẹo nhớ": "mnemonic", "Mẹo": "mnemonic", "Dịch": "translation",
    "Bối cảnh": "context", "Sắc thái": "context", "Lưu ý": "context", "Ví dụ khác": "example", "Ví dụ": "example",
}
LABEL_RE = re.compile(r"(?<![0-9A-Za-zÀ-ỹ])(" + "|".join(map(re.escape, sorted(LABELS, key=len, reverse=True))) + r")(?:\s*(\d+))?\s*:")
EMOJI_KEYS = {"🎯": "meaning", "🇻🇳": "translation", "👉": "translation"}
EMOJI_PREFIX = re.compile(r"^(?:🎯|🇻🇳|🔗|🧠|🎬|🔄|💡|📌|👉)\s*")
BLANK = re.compile(r"\(\s*[.…]*\s*\)|（\s*[.…]*\s*）|\[\s*\.{2,}\s*\]|\(\.+\)")
PATTERN_LEAD = re.compile(r"^\s*([〜～~][^\s/]+(?:\s*/\s*[〜～~][^\s/]+)*)\s*(.*)$", re.S)
STRUCTURE_LEAD = re.compile(r"^\s*((?:[A-Za-zＡ-Ｚ一-鿿][^\s+＋]*)(?:\s*/\s*[^\s+＋]+)*\s*[+＋]\s*([぀-ヿ一-鿿〜～][^\s]*))\s*(.*)$", re.S)
PATTERN_LINE = re.compile(r"^[〜～~][^\s/]+(?:\s*/\s*[〜～~][^\s/]+)*$")
STRUCTURE_TAIL = re.compile(r"[+＋]\s*([぀-ヿ一-鿿〜～][^\s/（(、。]*)\s*$")
# An unlabeled line that is a conjugation rule: word-class markers, then "+ <Japanese>".
STRUCTURE_LINE = re.compile(r"^(?:[VNA]|普通形|名詞|動詞|い形|な形|Aい|Aな)[^。！？]*[+＋]\s*[぀-ヿ一-鿿〜～]")
NUMBERED = re.compile(r"(?:^|\s)(\d+)[.)]\s+")


def sections(back: str) -> tuple[str, dict[str, list[str]], list[str]]:
    """Back of a grammar card -> (lead text before any label, {key: [one text per labelled entry]},
    notes on how it was read). A label starts an entry; following unlabeled lines continue it.
    Numbered labels ("Ý nghĩa 1:") keep their number in the text ("1. …")."""
    lead: list[str] = []
    entries: dict[str, list[list[str]]] = {}
    notes: list[str] = []
    current: list[str] | None = None

    def start(key: str, first: str) -> list[str]:
        entry = [first] if first else []
        entries.setdefault(key, []).append(entry)
        return entry

    for line in lines(back):
        emoji = next((e for e in EMOJI_KEYS if line.startswith(e)), None)
        body = EMOJI_PREFIX.sub("", line)
        pieces = LABEL_RE.split(body)
        head, rest = pieces[0].strip(), pieces[1:]
        if emoji and not rest:
            current = start(EMOJI_KEYS[emoji], head)
            continue
        if head:
            if current is None:
                lead.append(head)
            elif STRUCTURE_LINE.match(head) and "structure" not in entries:
                current = start("structure", head)
                notes.append("structure-unlabeled")
            elif head.startswith(("=>", "⇒")) and "translation" not in entries:
                current = start("translation", head.lstrip("=>⇒ ").strip())
                notes.append("translation-unlabeled")
            else:
                current.append(head)
        for i in range(0, len(rest), 3):
            label, number, text_ = rest[i], rest[i + 1], rest[i + 2].strip()
            current = start(LABELS[label], (f"{number}. " if number else "") + text_ if text_ or number else "")
            if number and not text_:
                current[:] = [f"{number}."]
    joined = {}
    for key, items in entries.items():
        texts = [" ".join(" ".join(parts).split()) for parts in items]
        texts = [re.sub(r"^(\d+)\.$", "", t).strip() if t.endswith(".") and re.fullmatch(r"\d+\.", t) else t for t in texts]
        joined[key] = [t for t in texts if t]
    return " ".join(lead).strip(), joined, notes


def norm_tilde(s: str) -> str:
    return re.sub(r"(^|\s|/)[～~]", lambda m: m.group(1) + TILDE, s.strip())


def split_numbered(s: str) -> list[str]:
    """"1. A 2. B" -> ["A", "B"]; anything else -> [s]."""
    parts = NUMBERED.split(" " + s)
    if len(parts) >= 5 and parts[1] == "1":
        return [parts[i + 1].strip() for i in range(1, len(parts), 2)]
    return [s]


def parse_grammar(card: dict) -> dict:
    """One "Cơ bản" note of Ngữ Pháp N2 -> normalized record. Layouts found in the deck: the front
    starts with the pattern ("〜にしても 忙しい にしても…"), the back starts with it (the front is a
    sentence with a blank), a structure "Vる + ことはない" stands first, the pattern is a line of its
    own on the back, or only the structure field names it. Anything else: no pattern, the record is
    left out of the pack and listed for a manual look."""
    values = card["values"]
    issues: list[dict] = []

    def issue(severity: str, code: str, detail: str = "") -> None:
        issues.append({"severity": severity, "code": code, "detail": detail})

    for name, value in card["fields"].items():
        for e in encoding_issues(value):
            issue("warning" if e == "not-nfc" else "error", f"encoding-{e}", name)
    front_raw = values[0] if values else ""
    back_raw = values[1] if len(values) > 1 else ""
    front_lines = lines(front_raw)
    hint = " ".join(EMOJI_PREFIX.sub("", l) for l in front_lines if l.startswith("💡")) or None
    front = " ".join(l for l in front_lines if not l.startswith("💡"))
    if "💡" in front:
        front, _, extra = front.partition("💡")
        hint = (hint + " " if hint else "") + extra.strip()
        front = front.strip()
    lead, sec, notes = sections(back_raw)
    for n in notes:
        issue("warning", n, "")
    for key, texts in sec.items():
        if len(texts) > 1 and not all(re.match(r"^\d+\. ", t) for t in texts):
            issue("info", "label-repeated", f"{key} ×{len(texts)}")

    def joined(key: str) -> str | None:
        texts = sec.get(key, [])
        if not texts:
            return None
        if all(re.match(r"^\d+\. ", t) for t in texts):
            return " ".join(texts)
        return texts[0]

    layout, pattern, structure_lead, sentence = None, None, None, None
    back_lines = lines(back_raw)
    if (m := PATTERN_LEAD.match(front)):
        layout, pattern, sentence = "front-pattern", norm_tilde(m.group(1)), m.group(2).strip()
    elif (m := STRUCTURE_LEAD.match(front)):
        layout, structure_lead, pattern, sentence = "front-structure", m.group(1).strip(), TILDE + m.group(2), m.group(3).strip()
    elif (m := PATTERN_LEAD.match(lead)):
        layout, pattern, sentence = "back-pattern", norm_tilde(m.group(1)), front
    elif (m := STRUCTURE_LEAD.match(lead)):
        layout, structure_lead, pattern, sentence = "back-structure", m.group(1).strip(), TILDE + m.group(2), front
    elif (line := next((l for l in back_lines if PATTERN_LINE.match(l)), None)):
        layout, pattern, sentence = "back-pattern-line", norm_tilde(line), front
    elif (line := next((t for t in sec.get("structure", []) if STRUCTURE_TAIL.search(t)), None)):
        # Only the structure field names it ("Vる＋ものではない"): taken from there, to be checked.
        layout, pattern, sentence = "structure-field", TILDE + STRUCTURE_TAIL.search(line).group(1), front
        issue("warning", "pattern-from-structure", line[:80])
    else:
        layout, sentence = "unrecognized", front
        issue("error", "pattern-not-found", (front[:80] + " ‖ " + lead[:80]).strip())
    if pattern and "~" in pattern.replace(TILDE, ""):
        issue("info", "ascii-tilde", pattern)

    meaning = joined("meaning")
    structure = joined("structure") or structure_lead
    translation = joined("translation")
    if structure and "👉" in structure:
        structure, _, pointer = (p.strip() for p in structure.partition("👉"))
        translation = translation or pointer or None
    context = " ".join(sec.get("context", [])) or None
    mnemonic = joined("mnemonic")
    extra_examples = sec.get("example", [])
    if not meaning:
        issue("error", "missing-meaning")
    if not structure:
        issue("error", "missing-structure")

    cloze = bool(BLANK.search(sentence or ""))
    examples: list[dict] = []
    if sentence and not cloze and translation:
        ja_parts, vi_parts = split_numbered(sentence), split_numbered(translation)
        if len(ja_parts) != len(vi_parts):
            ja_parts, vi_parts = [sentence], [translation]
        for ja, vi in zip(ja_parts, vi_parts):
            plain, ruby = sentence_furigana(ja)
            examples.append({"japanese": plain, "furigana": ruby, "translationVi": vi})
    elif cloze:
        issue("info", "cloze-sentence", "câu có chỗ trống: không đưa làm câu ví dụ, không tự điền đáp án")
    elif sentence and not translation:
        issue("warning", "example-without-translation", sentence[:80])
    elif not sentence:
        issue("warning", "no-example")
    for text_ in extra_examples:
        ja, arrow, vi = (p.strip() for p in re.split(r"(→|=>)", text_, maxsplit=1)) if re.search(r"→|=>", text_) else (text_, "", "")
        if ja and vi and re.search(r"[぀-ヿ一-鿿]", ja) and not BLANK.search(ja):
            plain, ruby = sentence_furigana(ja)
            examples.append({"japanese": plain, "furigana": ruby, "translationVi": vi})
        else:
            issue("warning", "extra-example-unreadable", text_[:80])
    for n, e in enumerate(examples, 1):
        e["id"] = grammar_example_id(card["note_id"], n)

    usage = "\n".join(([context] if context else []) + ([f"Mẹo nhớ: {mnemonic}"] if mnemonic else []))
    return {
        "id": grammar_id(card["note_id"]),
        "noteId": card["note_id"], "guid": card["guid"], "deck": card["deck"], "noteType": card["note_type"],
        "layout": layout, "pattern": pattern, "structure": structure, "meaningVi": meaning, "usage": usage,
        "mnemonic": mnemonic, "context": context, "hint": hint, "translationVi": translation, "sentence": sentence,
        "cloze": cloze, "examples": [{"id": e["id"], "japanese": e["japanese"], "furigana": e["furigana"], "translationVi": e["translationVi"]} for e in examples],
        "raw": {"front": front_raw, "back": back_raw},
        "issues": issues,
    }


def has_error(record: dict) -> bool:
    return any(i["severity"] == "error" for i in record["issues"])
