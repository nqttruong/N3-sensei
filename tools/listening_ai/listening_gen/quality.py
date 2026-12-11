"""Checks of a generated draft against its spec: ERRORS make the pipeline regenerate (or fail the
item); WARNINGS are kept in the draft for the human reviewer.

Beyond the JSON schema: the item matches its spec (id, type, difficulty, topic, speakers, duration
target), follows its question type (option count and presentation, narrator use, where the question
and the spoken options are read), has one correct option among distinct options, evidence and key
information that point to real lines and quote them exactly, chunks copied from their lines, a
picture description for EXPRESSION, and the review status of unreviewed content.
"""
from __future__ import annotations

import re
import unicodedata

from .draft_schema import question_type_rules, schema_errors
from .spec import GenerationSpec

NARRATOR = "n"
_JA = re.compile(r"[぀-ヿ一-鿿]")
_KANA = re.compile(r"[぀-ヿ]")
_KANJI = re.compile(r"[一-鿿々]")
_PRINTED_TYPES = {"TASK_BASED", "POINT_COMPREHENSION"}


def topic_slug(topic_id: str) -> str:
    return topic_id.removeprefix("topic-")


def estimate_seconds(content: dict, speech_rate: float = 7.0) -> float:
    """Rough audio length: morae (kana 1, kanji about 1.8) over the speech rate, plus a pause per segment."""
    lesson = content["lesson"]
    texts = []
    for entry in content["audioScript"]:
        if entry["kind"] == "options":
            texts += [o["text"] for o in lesson["questions"][0]["options"]]
        elif entry["kind"] == "pause":
            texts.append(None)
        elif entry.get("utteranceIndex") is not None and 0 <= entry["utteranceIndex"] < len(lesson["utterances"]):
            u = lesson["utterances"][entry["utteranceIndex"]]
            texts.append(u.get("reading") or u["text"])
        elif entry.get("text"):
            texts.append(entry["text"])
    seconds = 0.0
    for t in texts:
        if t is None:
            seconds += 4.0  # thinking pause; real tests leave more, we count a short one
            continue
        morae = len(_KANA.findall(t)) + 1.8 * len(_KANJI.findall(t))
        seconds += morae / speech_rate + 0.8
    return seconds


def grammar_stems(pattern: str) -> set[str]:
    """Short stems of a pattern and of its alternatives / listed forms, tolerant of conjugation.

    "〜ところだった" -> {"ところ"}; "〜にかわって/〜にかわり" -> {"にかわ"}; "縮約形(〜ちゃう・〜とく・〜なきゃ など)"
    -> {"ちゃ", "とく", "なきゃ", …}.
    """
    parts = re.split(r"[／/・、()（）〜～]|など|\.\.\.|…", pattern)
    stems = set()
    for p in parts:
        p = p.strip("〜～ ")
        if not p or not _JA.search(p):
            continue
        p = re.sub(r"(だった|でした|です|だ|ます|る)$", "", p) or p
        stems.add(p[: max(2, min(3, len(p)))])
        if p[0] in "てでる" and len(p) > 3:  # 心配でしかたがない; 行くところだ for 〜るところだ
            stems.add(p[1:4])
    return stems


def word_stems(word: str, reading: str | None) -> set[str]:
    """The word, its reading, and for words ending in okurigana the part before the last kana (遅れる -> 遅れ)."""
    out = {word}
    if reading:
        out.add(reading)
    if len(word) >= 2 and re.match(r"[\u3040-\u309f]", word[-1]) and _KANJI.search(word):
        out.add(word[:-1])
    return out


def _norm(s: str) -> str:
    return re.sub(r"[\s。、！？!?「」]", "", unicodedata.normalize("NFKC", s))


def check(content: dict, spec: GenerationSpec, kb_by_id: dict[str, dict] | None = None, expected_status: str = "AI_GENERATED") -> tuple[list[str], list[str]]:
    errors = schema_errors(content)
    warnings: list[str] = []
    if errors:
        return errors, warnings  # the rest assumes the shape is right

    lesson = content["lesson"]
    utts = lesson["utterances"]
    q = lesson["questions"]
    rule = question_type_rules()[spec.questionType]
    qt = spec.questionType
    e = errors.append
    w = warnings.append

    # Spec conformance
    if lesson["id"] != spec.lessonId:
        e(f"lesson.id must be {spec.lessonId}")
    if lesson["questionType"] != qt:
        e(f"questionType must be {qt}")
    if lesson["difficulty"] != spec.difficulty:
        e(f"difficulty must be {spec.difficulty}")
    if lesson["topic"] != topic_slug(spec.topic):
        e(f"topic must be {topic_slug(spec.topic)!r}")
    if lesson["jlptLevel"] != "N3":
        e("jlptLevel must be N3")
    if lesson["targetDurationSec"] != spec.targetDurationSec:
        e(f"targetDurationSec must be {spec.targetDurationSec}")
    if lesson["optionPresentation"] != rule["optionPresentation"]:
        e(f"optionPresentation must be {rule['optionPresentation']}")
    if lesson["review"]["status"] != expected_status:
        e(f"review.status must be {expected_status}")
    if lesson["revision"] != 1:
        e("revision of a new draft must be 1")

    # Speakers and lines
    speaker_ids = [s["id"] for s in lesson["speakers"]]
    if len(set(speaker_ids)) != len(speaker_ids):
        e("speaker ids must be unique")
    talkers = [s for s in speaker_ids if s != NARRATOR]
    if len(talkers) != spec.speakerCount:
        e(f"{spec.speakerCount} non-narrator speaker(s) expected, got {len(talkers)}")
    for i, u in enumerate(utts):
        if u["speakerId"] not in speaker_ids:
            e(f"utterances[{i}].speakerId {u['speakerId']!r} is not a speaker")
        if not _JA.search(u["text"]):
            e(f"utterances[{i}].text is not Japanese")
    narrator_lines = [i for i, u in enumerate(utts) if u["speakerId"] == NARRATOR]
    if qt == "QUICK_RESPONSE":
        if narrator_lines:
            e("QUICK_RESPONSE has no narrator line")
        if len({u["speakerId"] for u in utts}) != 1 or not 1 <= len(utts) <= 2:
            e("QUICK_RESPONSE is one short line (1–2 utterances) by one speaker")
    else:
        if NARRATOR not in speaker_ids or not narrator_lines:
            e("a narrator ('n') line is required")
    if qt == "EXPRESSION":
        if any(u["speakerId"] != NARRATOR for u in utts):
            w("EXPRESSION: the arrowed speaker's words are the options; other lines are unusual")
        if not lesson.get("situationVi"):
            e("EXPRESSION needs situationVi")
        if content["visualScene"] is None:
            e("EXPRESSION needs visualScene")

    # Question and options
    if len(q) != 1:
        e("exactly one question expected")
    else:
        question = q[0]
        if question["id"] != f"{spec.lessonId}-q1":
            e(f"question id must be {spec.lessonId}-q1")
        if qt == "QUICK_RESPONSE":
            if question.get("prompt"):
                e("QUICK_RESPONSE has no question prompt")
        elif not question.get("prompt"):
            e("question prompt required")
        opts = question["options"]
        if len(opts) != rule["optionCount"]:
            e(f"{rule['optionCount']} options required")
        if [o["id"] for o in opts] != [str(n) for n in range(1, len(opts) + 1)]:
            e("option ids must be '1', '2', ... in order")
        if question["correctOptionId"] not in {o["id"] for o in opts}:
            e("correctOptionId is not an option")
        if len({_norm(o["text"]) for o in opts}) != len(opts):
            e("options must be distinct")
        for o in opts:
            if not _JA.search(o["text"]):
                e(f"option {o['id']} is not Japanese")
        for ev in question["evidenceUtterances"]:
            if not 0 <= ev < len(utts):
                e(f"evidence utterance {ev} does not exist")
        if qt not in ("EXPRESSION",) and question["evidenceUtterances"] and all(
            0 <= ev < len(utts) and utts[ev]["speakerId"] == NARRATOR for ev in question["evidenceUtterances"]
        ):
            e("evidence must include a dialogue line, not only narrator lines")
        lengths = {o["id"]: len(_norm(o["text"])) for o in opts}
        correct = question["correctOptionId"]
        if correct in lengths and len(opts) > 1:
            others = [v for k, v in lengths.items() if k != correct]
            if lengths[correct] > 1.5 * max(others):
                w("the correct option is much longer than the others (a test-wise cue)")
        if not set(question["skillTags"]) <= set(lesson["tags"]["skills"]):
            w("question skillTags should also be in tags.skills")

    # Chunks
    n_chunks = 0
    for i, u in enumerate(utts):
        for c in u.get("chunks", []):
            n_chunks += 1
            if c["text"] not in u["text"]:
                e(f"utterances[{i}] chunk {c['text']!r} is not copied from the line")
    if n_chunks < (1 if qt in ("EXPRESSION", "QUICK_RESPONSE") else 2):
        e("too few chunks for Chunk Listening")

    # Key information
    roles = set()
    evidence = set(q[0]["evidenceUtterances"]) if q else set()
    for k in content["keyInformation"]:
        i = k["utteranceIndex"]
        roles.add(k["role"])
        if not 0 <= i < len(utts):
            e(f"keyInformation utterance {i} does not exist")
        elif k["quote"] not in utts[i]["text"]:
            e(f"keyInformation quote {k['quote']!r} is not in utterance {i}")
        if k["role"] == "answer" and i not in evidence:
            e(f"keyInformation answer line {i} is not an evidence utterance")
    if "answer" not in roles:
        e("keyInformation needs an 'answer' entry")
    if spec.distractorTypes and "distractor" not in roles and qt in _PRINTED_TYPES | {"SUMMARY_COMPREHENSION"}:
        w("no keyInformation marks where a distractor is planted")

    # Audio script
    script = content["audioScript"]
    referenced = set()
    for j, s in enumerate(script):
        i = s["utteranceIndex"]
        if i is not None:
            if not 0 <= i < len(utts):
                e(f"audioScript[{j}] points to missing utterance {i}")
            else:
                referenced.add(i)
        if s["kind"] in ("dialogue",) and i is None:
            e(f"audioScript[{j}] dialogue needs utteranceIndex")
        if s["kind"] in ("instruction", "question") and i is None and not s["text"]:
            e(f"audioScript[{j}] {s['kind']} needs text or utteranceIndex")
    missing = set(range(len(utts))) - referenced
    if missing:
        e(f"audioScript does not read utterances {sorted(missing)}")
    kinds = [s["kind"] for s in script]
    talk_pos = [j for j, s in enumerate(script) if s["kind"] == "dialogue" and s["utteranceIndex"] is not None
                and 0 <= s["utteranceIndex"] < len(utts) and utts[s["utteranceIndex"]]["speakerId"] != NARRATOR]
    q_pos = [j for j, k in enumerate(kinds) if k == "question"]
    o_pos = [j for j, k in enumerate(kinds) if k == "options"]
    if rule["optionPresentation"] == "PRINTED" and o_pos:
        e("printed options are not read aloud")
    if rule["optionPresentation"] == "SPOKEN" and len(o_pos) != 1:
        e("spoken options must be read exactly once ('options' entry)")
    if qt in _PRINTED_TYPES:
        if not talk_pos or not q_pos or q_pos[0] > talk_pos[0] or q_pos[-1] < talk_pos[-1]:
            e(f"{qt}: the question is read before and again after the dialogue")
    elif qt == "SUMMARY_COMPREHENSION":
        if not talk_pos or not q_pos or q_pos[0] < talk_pos[-1]:
            e("SUMMARY_COMPREHENSION: the question is read only after the talk")
        if o_pos and q_pos and o_pos[0] < q_pos[-1]:
            e("options come after the question")
    elif qt == "EXPRESSION":
        if not q_pos or (o_pos and o_pos[0] < q_pos[-1]):
            e("EXPRESSION: question, then the spoken options")
    elif qt == "QUICK_RESPONSE":
        if q_pos:
            e("QUICK_RESPONSE has no question")
        if not talk_pos or (o_pos and o_pos[0] < talk_pos[-1]):
            e("QUICK_RESPONSE: the line, then the spoken options")

    for g in content["focusGrammar"]:
        if not 0 <= g["utteranceIndex"] < len(utts):
            e(f"focusGrammar {g['pattern']!r} points to missing utterance")

    # Target coverage (warnings: conjugation and synonyms make exact checks unreliable)
    all_text = _norm("".join(u["text"] for u in utts) + "".join(o["text"] for qq in q for o in qq["options"]))
    if kb_by_id:
        for gid in spec.targetGrammar:
            pattern = kb_by_id[gid]["text"]
            if not any(stem in all_text for stem in grammar_stems(pattern)):
                w(f"target grammar {pattern} not found in the text")
        for vid in spec.targetVocabulary:
            word = kb_by_id[vid]["text"]
            if not any(stem in all_text for stem in word_stems(word, kb_by_id[vid].get("reading"))):
                w(f"target vocabulary {word} not found in the text")
    for s in spec.targetSkills:
        if s not in lesson["tags"]["skills"]:
            w(f"target skill {s} missing from tags.skills")
    est = estimate_seconds(content)
    if not 0.5 * spec.targetDurationSec <= est <= 1.5 * spec.targetDurationSec:
        w(f"estimated audio {est:.0f}s is far from the {spec.targetDurationSec}s target")
    return errors, warnings
