"""Mock provider for tests and dry runs: deterministic, structurally valid drafts, no network.

The content is a fixed skeleton per question type, marked "[MOCK]" with review status DRAFT. It is
not teaching material and must never be released. `fail_first` makes the first attempts invalid (to
exercise regeneration); `transient_failures` raises transient errors first (to exercise retries).
"""
from __future__ import annotations

import json

from ..draft_schema import question_type_rules
from ..quality import topic_slug
from .base import GenerationRequest, ProviderResult, TransientProviderError

LABELS = {"m": "男の人", "f": "女の人", "s": "学生", "t": "先生"}


class MockProvider:
    name = "mock"
    supports_regeneration = True
    review_status = "DRAFT"

    def __init__(self, fail_first: int = 0, transient_failures: int = 0, kb_by_id: dict | None = None):
        self.fail_first = fail_first
        self.transient_failures = transient_failures
        self.kb_by_id = kb_by_id or {}
        self.calls = 0

    def generate(self, request: GenerationRequest) -> ProviderResult:
        self.calls += 1
        if self.transient_failures > 0:
            self.transient_failures -= 1
            raise TransientProviderError("mock transient failure", retry_after=0.0)
        content = build(request, self.kb_by_id)
        if request.attempt <= self.fail_first:
            content["lesson"]["questions"][0]["options"] = content["lesson"]["questions"][0]["options"][:1]
        return ProviderResult(content, json.dumps(content, ensure_ascii=False), "mock", {"input_tokens": 0, "output_tokens": 0}, "end_turn")


def build(request: GenerationRequest, kb_by_id: dict) -> dict:
    spec = request.spec
    qt = spec.questionType
    rule = question_type_rules()[qt]
    word = kb_by_id.get(spec.targetVocabulary[0], {}).get("text", "資料") if spec.targetVocabulary else "資料"
    talkers = ["m", "f", "s", "t"][: spec.speakerCount]
    speakers = ([] if qt == "QUICK_RESPONSE" else [{"id": "n", "label": "ナレーター"}]) + [
        {"id": t, "label": LABELS[t], "gender": "MALE" if t == "m" else "FEMALE"} for t in talkers
    ]
    u = lambda sp, text, vi, chunks=None: {"speakerId": sp, "text": text, "translationVi": vi, **({"chunks": chunks} if chunks else {})}  # noqa: E731
    ch = lambda text, vi: {"text": text, "meaningVi": vi}  # noqa: E731
    a, b = talkers[0], talkers[-1]

    if qt in ("TASK_BASED", "POINT_COMPREHENSION"):
        utts = [
            u("n", "［MOCK］会社で二人が話しています。男の人はこのあとまず何をしますか。", "[MOCK] Hai người đang nói chuyện ở công ty. Sau đây người đàn ông làm gì trước?"),
            u(b, f"{word}のことなんですが、メールで送ってもらえますか。", f"Về {word}, anh gửi qua mail giúp được không?", [ch(f"{word}のことなんですが", f"về {word}"), ch("メールで送ってもらえますか", "gửi qua mail giúp được không")]),
            u(a, "はい。でも、その前に会議室を予約します。", "Vâng. Nhưng trước đó tôi đặt phòng họp.", [ch("その前に", "trước đó"), ch("会議室を予約します", "đặt phòng họp")]),
            u("n", "男の人はこのあとまず何をしますか。", "Sau đây người đàn ông làm gì trước?"),
        ]
        prompt = "男の人はこのあとまず何をしますか。"
        options = ["会議室を予約する", "メールを送る", "部長に電話する", "資料をコピーする"]
        evidence, answer_line = [2], 2
        script = [{"kind": "question", "utteranceIndex": 0, "text": None}, {"kind": "dialogue", "utteranceIndex": 1, "text": None},
                  {"kind": "dialogue", "utteranceIndex": 2, "text": None}, {"kind": "question", "utteranceIndex": 3, "text": None},
                  {"kind": "pause", "utteranceIndex": None, "text": None}]
        key = [{"utteranceIndex": 2, "quote": "会議室を予約します", "role": "answer"}, {"utteranceIndex": 1, "quote": "メールで送って", "role": "distractor"}]
    elif qt == "SUMMARY_COMPREHENSION":
        utts = [u("n", "［MOCK］ラジオで話しています。", "[MOCK] Đang nói trên radio.")]
        lines = [(f"今日は{word}についてお話しします。", f"Hôm nay tôi nói về {word}."), ("毎日少しずつ続けることが大切です。", "Điều quan trọng là duy trì mỗi ngày một chút.")]
        for k, (ja, vi) in enumerate(lines):
            utts.append(u(talkers[k % len(talkers)], ja, vi, [ch(ja[:4], vi)] if k == 1 else [ch(ja[:3], vi)]))
        utts.append(u("n", "話している人が一番言いたいことは何ですか。", "Điều người nói muốn nói nhất là gì?"))
        prompt = "話している人が一番言いたいことは何ですか。"
        options = ["毎日続けることが大切だ", "今日は休んだほうがいい", "ラジオを聞くべきだ", "一度にたくさんやるといい"]
        evidence, answer_line = [2], 2
        script = [{"kind": "instruction", "utteranceIndex": 0, "text": None}] + [{"kind": "dialogue", "utteranceIndex": i, "text": None} for i in (1, 2)] + [
            {"kind": "question", "utteranceIndex": 3, "text": None}, {"kind": "options", "utteranceIndex": None, "text": None}, {"kind": "pause", "utteranceIndex": None, "text": None}]
        key = [{"utteranceIndex": 2, "quote": "続けることが大切です", "role": "answer"}, {"utteranceIndex": 1, "quote": "についてお話しします", "role": "distractor"}]
    elif qt == "EXPRESSION":
        utts = [u("n", f"［MOCK］{word}を借りたいです。何と言いますか。", f"[MOCK] Bạn muốn mượn {word}. Bạn nói gì?", [ch(f"{word}を借りたいです", f"muốn mượn {word}")])]
        prompt = "何と言いますか。"
        options = ["貸してもらえませんか。", "借りてもらえませんか。", "貸してあげましょうか。"]
        evidence, answer_line = [0], 0
        script = [{"kind": "instruction", "utteranceIndex": 0, "text": None}, {"kind": "question", "utteranceIndex": None, "text": "何と言いますか。"},
                  {"kind": "options", "utteranceIndex": None, "text": None}, {"kind": "pause", "utteranceIndex": None, "text": None}]
        key = [{"utteranceIndex": 0, "quote": "借りたいです", "role": "answer"}]
    else:  # QUICK_RESPONSE
        utts = [u(a, "［MOCK］ちょっとこれ、手伝ってもらえる？", "[MOCK] Giúp tớ cái này chút được không?", [ch("手伝ってもらえる？", "giúp được không?")])]
        prompt = None
        options = ["うん、いいよ。", "うん、手伝ってもらったよ。", "ううん、どういたしまして。"]
        evidence, answer_line = [0], 0
        script = [{"kind": "dialogue", "utteranceIndex": 0, "text": None}, {"kind": "options", "utteranceIndex": None, "text": None}, {"kind": "pause", "utteranceIndex": None, "text": None}]
        key = [{"utteranceIndex": 0, "quote": "手伝ってもらえる", "role": "answer"}]

    question = {
        "id": f"{spec.lessonId}-q1",
        "options": [{"id": str(i + 1), "text": t, "translationVi": f"[MOCK] phương án {i + 1}",
                     "feedbackVi": "[MOCK] Đúng theo câu bằng chứng." if i == 0 else "[MOCK] Sai so với câu bằng chứng."}
                    for i, t in enumerate(options[: rule["optionCount"]])],
        "correctOptionId": "1",
        "explanationVi": "[MOCK] Phương án 1 khớp với câu bằng chứng.",
        "evidenceUtterances": evidence,
        "skillTags": list(spec.targetSkills),
    }
    if prompt:
        question["prompt"] = prompt
    lesson = {
        "id": spec.lessonId, "revision": 1, "questionType": qt, "jlptLevel": "N3", "difficulty": spec.difficulty,
        "topic": topic_slug(spec.topic), "title": f"[MOCK] {qt} {spec.specId}", "optionPresentation": rule["optionPresentation"],
        "targetDurationSec": spec.targetDurationSec, "speakers": speakers, "utterances": utts, "questions": [question],
        "tags": {"grammar": [], "vocabulary": [word], "skills": list(spec.targetSkills)},
        "review": {"status": "DRAFT"},
    }
    if qt == "EXPRESSION":
        lesson["situationVi"] = f"[MOCK] Bạn muốn mượn {word}."
    return {
        "lesson": lesson,
        "audioScript": script,
        "focusVocabulary": [{"text": word, "reading": "もっく", "meaningVi": "[MOCK]"}],
        "focusGrammar": [],
        "keyInformation": key,
        "visualScene": {"descriptionVi": "[MOCK] Hình minh họa.", "elements": ["người nói"], "speakerHint": "mũi tên chỉ người nói"} if qt == "EXPRESSION" else None,
    }
