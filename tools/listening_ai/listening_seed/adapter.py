"""Source bank (listening_seed.json, schema n3-sensei-seed-1.0) -> native pack lessons (docs/listening/listening-pack.schema.json).

The source schema is not renamed into the native one: each record is transformed, and nothing is invented.
- ids: the source ids hold "_" (n3-task_based-01), the native pattern does not; "_" becomes "-", always the
  same way, so a lesson keeps its id (and its learner history) from one build to the next.
- the five JLPT types map 1:1 to lessons of that questionType; their question, options (feedback included),
  transcript, translations and tags come from the record.
- CHUNK_LISTENING and DICTATION are not JLPT question types: they become practice lessons (`practice`), with no
  JLPT question. A chunk record gives one drill (its chunks, its check question, its groups of two or more
  chunks, and its transfer sentence as a second utterance with its own question); a dictation record gives one
  dictation item, whose kana reading is split over the kanji of the line (furigana) so a kana answer is accepted.
- audio: every range (line, question, option, chunk) is measured on the assembled file by the synthesis step.

Lesson titles: the source has none. The title says the type's number and the topic (never the content, which a
dictation must not show before listening).
"""
from __future__ import annotations

import re
import unicodedata

PRACTICE_TYPES = {"CHUNK_LISTENING", "DICTATION"}
JLPT_TYPES = {"TASK_BASED", "POINT_COMPREHENSION", "SUMMARY_COMPREHENSION", "EXPRESSION", "QUICK_RESPONSE"}
OPTION_PRESENTATION = {"TASK_BASED": "PRINTED", "POINT_COMPREHENSION": "PRINTED", "SUMMARY_COMPREHENSION": "SPOKEN",
                       "EXPRESSION": "SPOKEN", "QUICK_RESPONSE": "SPOKEN"}
SKILLS = {"vocabulary_recognition", "grammar_recognition", "long_sentence_comprehension", "processing_speed",
          "information_retention", "main_idea_comprehension", "conversational_response", "reduced_speech_recognition"}
GENDER = {"male": "MALE", "female": "FEMALE"}
LABEL = {"MALE": "男の人", "FEMALE": "女の人"}
TOPICS = {
    "work": "Công việc", "appointment": "Lịch hẹn", "study": "Học tập", "home": "Ở nhà", "daily_life": "Đời sống",
    "shopping": "Mua sắm", "school": "Trường học", "travel": "Đi lại", "leisure": "Giải trí", "environment": "Môi trường",
    "health_habits": "Thói quen sức khỏe", "transport": "Giao thông", "library": "Thư viện", "public_place": "Nơi công cộng",
    "restaurant": "Nhà hàng",
}
TYPE_TITLE = {"TASK_BASED": "課題理解", "POINT_COMPREHENSION": "ポイント理解", "SUMMARY_COMPREHENSION": "概要理解",
              "EXPRESSION": "発話表現", "QUICK_RESPONSE": "即時応答", "CHUNK_LISTENING": "Luyện cụm", "DICTATION": "Chép chính tả"}


class SeedError(ValueError):
    pass


def native_id(source_id: str) -> str:
    out = source_id.replace("_", "-")
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{1,79}", out):
        raise SeedError(f"{source_id}: no valid native id")
    return out


def option_id(source_option_id: str) -> str:
    m = re.search(r"-o(\d+)$", source_option_id)
    if not m:
        raise SeedError(f"{source_option_id}: option id does not end in -o<n>")
    return m.group(1)


def number(source_id: str) -> str:
    m = re.search(r"-(\d+)$", source_id)
    return m.group(1) if m else source_id


def title(rec: dict) -> str:
    topic = TOPICS.get(rec["topic"], rec["topic"].replace("_", " "))
    return f"{TYPE_TITLE[rec['type']]} {number(rec['id'])} · {topic}"


# ---- kana reading over the kanji of a line ----

_KANJI = r"[一-鿿々〆ヶ]"
_SEP = re.compile(r"[\s、。，．！？!?「」『』（）()…・〜～]")


def _hira(s: str) -> str:
    return "".join(chr(ord(c) - 0x60) if 0x30A1 <= ord(c) <= 0x30F6 else c for c in unicodedata.normalize("NFKC", s))


def furigana(text: str, reading: str) -> str | None:
    """`{漢字|かな}` markup of `text` from the kana `reading` of the whole line: every kana and punctuation mark of the
    line is an anchor, every kanji run takes the kana between its anchors. None when the reading does not fit."""
    parts = re.findall(rf"{_KANJI}+|[^一-鿿々〆ヶ]", text)
    pattern, runs = "", []
    for p in parts:
        if re.fullmatch(rf"{_KANJI}+", p):
            pattern += "(.+?)"
            runs.append(p)
        elif _SEP.fullmatch(unicodedata.normalize("NFKC", p)) or _SEP.fullmatch(p):
            continue  # punctuation is matched nowhere: the reading's own is dropped too
        else:
            pattern += re.escape(_hira(p))
    plain = _SEP.sub("", _hira(reading))
    m = re.fullmatch(pattern, plain)
    if m is None:
        return None
    if any(not re.fullmatch(r"[ぁ-ゖー]+", g) for g in m.groups()):
        return None
    out, k = "", 0
    for p in parts:
        if re.fullmatch(rf"{_KANJI}+", p):
            out += "{" + p + "|" + m.group(k + 1) + "}"
            k += 1
        else:
            out += p
    return out


# ---- one record -> one native lesson ----

def _range(timeline: dict, audio_id: str) -> dict | None:
    r = timeline.get(audio_id)
    return None if r is None else {"audioId": r["file"], "startMs": r["startMs"], "endMs": r["endMs"]}


def _speakers(rec: dict) -> tuple[list[dict], dict[str, str]]:
    genders = [GENDER[p["voice_role"]] for p in rec["speaker_profiles"]]
    out, ids = [], {}
    for p, g in zip(rec["speaker_profiles"], genders):
        label = LABEL[g]
        if genders.count(g) > 1:
            label += p["speaker"]
        sid = p["speaker"].lower()
        out.append({"id": sid, "label": label, "gender": g})
        ids[p["speaker"]] = sid
    return out, ids


def _skills(tags: list[str]) -> list[str]:
    bad = [t for t in tags if t not in SKILLS]
    if bad:
        raise SeedError(f"unknown skill tags {bad}")
    return [t.upper() for t in tags]


def _tags(rec: dict) -> dict:
    return {"grammar": list(dict.fromkeys(rec.get("grammar_tags", []))), "vocabulary": list(dict.fromkeys(rec.get("vocabulary_tags", []))),
            "skills": _skills(rec["skill_tags"])}


def _drill_question(q: dict, qid: str) -> dict:
    out = {"id": qid, "prompt": q["text_ja"], "options": [], "correctOptionId": option_id(q["correct_option_id"]),
           "explanationVi": q["explanation_vi"]}
    if q.get("translation_vi"):
        out["promptTranslationVi"] = q["translation_vi"]
    for o in q["options"]:
        opt = {"id": option_id(o["id"]), "text": o["text_ja"]}
        if o.get("translation_vi"):
            opt["translationVi"] = o["translation_vi"]
        out["options"].append(opt)
    return out


def to_lesson(rec: dict, timeline: dict, audio: list[dict], images: list[dict] | None = None) -> dict:
    """The native lesson of one source record. `timeline`: source audio id -> {file, startMs, endMs} on the
    assembled files; `audio`: the lesson's files (main first)."""
    kind = rec["type"]
    if kind not in JLPT_TYPES | PRACTICE_TYPES:
        raise SeedError(f"{rec['id']}: unknown type {kind}")
    lid = native_id(rec["id"])
    speakers, sid = _speakers(rec)
    utterances = []
    for u in rec["utterances"]:
        nu = {"speakerId": sid[u["speaker"]], "text": u["text_ja"], "translationVi": u["translation_vi"]}
        r = _range(timeline, u["audio_id"])
        if r is None:
            raise SeedError(f"{rec['id']}: line {u['id']} has no audio")
        nu["audio"] = r
        utterances.append(nu)
    lesson = {
        "id": lid, "revision": 1, "jlptLevel": rec["level"], "difficulty": rec["difficulty"], "topic": rec["topic"].replace("_", "-"),
        "title": title(rec), "durationMs": audio[0]["durationMs"], "speakers": speakers, "audio": audio,
        "utterances": utterances, "questions": [], "tags": _tags(rec), "review": {"status": "IN_REVIEW"},
    }
    if images:
        lesson["images"] = images
    if kind in JLPT_TYPES:
        q = rec["question"]
        lesson["questionType"] = kind
        lesson["optionPresentation"] = OPTION_PRESENTATION[kind]
        if (q["option_delivery"] == "audio") != (OPTION_PRESENTATION[kind] == "SPOKEN"):
            raise SeedError(f"{rec['id']}: option_delivery {q['option_delivery']} does not fit {kind}")
        question = {"id": f"{lid}-q", "prompt": q["text_ja"], "options": [], "correctOptionId": option_id(q["correct_option_id"]),
                    "explanationVi": q["explanation_vi"], "skillTags": _skills(rec["skill_tags"])}
        if q.get("translation_vi"):
            question["promptTranslationVi"] = q["translation_vi"]
        prompt = _range(timeline, q["audio_id"])
        if prompt is not None and q["audio_id"] in rec["full_audio_assembly"]["sequence"]:
            question["promptAudio"] = prompt
        for o in q["options"]:
            opt = {"id": option_id(o["id"]), "text": o["text_ja"]}
            if o.get("translation_vi"):
                opt["translationVi"] = o["translation_vi"]
            if o.get("explanation_vi"):
                opt["feedbackVi"] = o["explanation_vi"]
            if OPTION_PRESENTATION[kind] == "SPOKEN":
                r = _range(timeline, o["audio_id"])
                if r is None:
                    raise SeedError(f"{rec['id']}: spoken option {o['id']} has no audio")
                opt["audio"] = r
            question["options"].append(opt)
        lesson["questions"] = [question]
    elif kind == "CHUNK_LISTENING":
        lesson["practice"] = "CHUNK_LISTENING"
        main = utterances[0]
        chunks = sorted(rec["chunks"], key=lambda c: c["order"])
        if "".join(c["text_ja"] for c in chunks) != main["text"]:
            raise SeedError(f"{rec['id']}: the chunks do not spell the line")
        main["chunks"] = []
        for c in chunks:
            r = timeline.get(f"chunk:{c['id']}")
            if r is None:
                raise SeedError(f"{rec['id']}: chunk {c['id']} has no timing")
            main["chunks"].append({"text": c["text_ja"], "meaningVi": c["translation_vi"],
                                   "audio": {"audioId": r["file"], "startMs": r["startMs"], "endMs": r["endMs"]}})
        index = {c["id"]: i for i, c in enumerate(chunks)}
        groups = []
        for g in rec.get("chunk_groups", []):
            ks = [index[c] for c in g["chunk_ids"]]
            if len(ks) >= 2 and ks == list(range(ks[0], ks[-1] + 1)):  # a group of one chunk is that chunk
                groups.append([ks[0], ks[-1]])
        t = rec["transfer"]
        tr = _range(timeline, t["audio_id"])
        if tr is None:
            raise SeedError(f"{rec['id']}: transfer sentence has no audio")
        utterances.append({"speakerId": main["speakerId"], "text": t["text_ja"], "translationVi": t["translation_vi"], "audio": tr})
        drill = {"id": "c1", "utteranceIndex": 0, "check": _drill_question(rec["question"], "check"),
                 "transfer": {"utteranceIndex": 1, "question": _drill_question(t["question"], "transfer")}}
        if groups:
            drill["groups"] = groups
        lesson["chunkDrills"] = [drill]
    else:  # DICTATION
        lesson["practice"] = "DICTATION"
        d = rec["dictation"]
        line = utterances[0]
        if unicodedata.normalize("NFKC", d["reference_text_ja"]) != unicodedata.normalize("NFKC", line["text"]):
            raise SeedError(f"{rec['id']}: the reference text is not the line")
        f = furigana(line["text"], d["reference_reading_kana"])
        if f is None:
            raise SeedError(f"{rec['id']}: the kana reading does not fit the line")
        line["furigana"] = f
        item = {"id": "d1", "utteranceIndex": 0}
        lesson["dictations"] = [item]
    return lesson
