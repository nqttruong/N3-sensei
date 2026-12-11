"""Two-layer validation: deliberately broken drafts, similarity, the AI reviewer protocol, decisions,
states and ledger, human sampling, the production gate, the CLI, and the whole generate -> review flow."""
import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from helpers import REPO

from listening_gen import config as C
from listening_gen.pipeline import Pipeline
from listening_gen.providers.base import FatalProviderError
from listening_gen.providers.mock import MockProvider
from listening_gen.spec import QUESTION_TYPES, plan
from listening_review import ai_review, rules, sampling, similarity
from listening_review.decision import decide
from listening_review.rules import ERROR, INFO, REVIEW, LessonReport
from listening_review.states import APPROVED, DRAFT, NEEDS_REVIEW, REJECTED, VALIDATING, Ledger, Reviewer, TransitionError, content_hash
from listening_review.workflow import ReviewBatch, WorkflowError

DRAFTS = REPO / "tools/listening_ai/drafts/b001"
SPECS = {s["specId"]: s for s in json.loads((DRAFTS / "specs.json").read_text(encoding="utf-8"))}
_KB = None


def kb():
    global _KB
    if _KB is None:
        from listening_kb import build as B
        _KB = [r.to_dict() for r in B.build(kanjidic=None).records]
    return _KB


def wrapper(spec_id: str) -> dict:
    """A b001 draft as the pipeline writes it."""
    content = json.loads((DRAFTS / f"{spec_id}.json").read_text(encoding="utf-8"))
    return {"draftFormat": "n3sensei-listening-draft", "draftVersion": 1, "status": "UNREVIEWED", "spec": copy.deepcopy(SPECS[spec_id]),
            "generation": {"provider": "manual", "model": "claude-code-manual", "promptVersion": "lg-p1"}, "warnings": [], "content": content}


def codes(report: LessonReport, severity=ERROR) -> set[str]:
    return {f.code for f in report.findings if f.severity == severity}


def good_blind(answer="1", conf=0.95):
    return {"chosenOptionId": answer, "confidence": conf, "evidenceUtterances": [0], "otherDefensibleOptions": [],
            "unanswerable": False, "reasoningVi": "…"}


def good_critique(score=5, verdict="approve", issues=()):
    return {"scores": {c: score for c in ai_review.CRITERIA}, "issues": list(issues), "verdict": verdict, "summaryVi": "…"}


class RulesTest(unittest.TestCase):
    """Layer 1 on deliberately broken copies of real drafts."""

    def lesson(self, spec_id="b001-task-001", change=None):
        d = wrapper(spec_id)
        if change:
            change(d)
        return rules.check_lesson(d)

    def test_the_real_batch_is_clean(self):
        reports = rules.check_batch([wrapper(s) for s in SPECS])
        for k, r in reports.items():
            self.assertEqual(set(), codes(r) | codes(r, REVIEW), k)

    def test_schema_and_required_fields(self):
        self.assertIn("SCHEMA", codes(self.lesson(change=lambda d: d["content"]["lesson"].pop("title"))))
        self.assertIn("REQUIRED_FIELD", codes(self.lesson(change=lambda d: d.pop("spec"))))
        self.assertIn("SCHEMA", codes(self.lesson(change=lambda d: d["content"]["lesson"].update(questionType="LISTENING"))))
        self.assertIn("SCHEMA", codes(self.lesson(change=lambda d: d["content"]["lesson"].update(difficulty=7))))

    def test_options_answer_speakers_transcript(self):
        q = lambda d: d["content"]["lesson"]["questions"][0]  # noqa: E731
        self.assertIn("OPTION_COUNT", codes(self.lesson(change=lambda d: q(d)["options"].pop())))
        self.assertIn("ANSWER_MISSING", codes(self.lesson(change=lambda d: q(d).update(correctOptionId="9"))))
        self.assertIn("SPEAKER_ID", codes(self.lesson(change=lambda d: d["content"]["lesson"]["utterances"][1].update(speakerId="x"))))
        self.assertIn("EMPTY_TRANSCRIPT", codes(self.lesson(change=lambda d: d["content"]["lesson"]["utterances"][1].update(text="hello"))))
        self.assertIn("CHUNK_UNMAPPED", codes(self.lesson(change=lambda d: d["content"]["lesson"]["utterances"][2]["chunks"][0].update(text="存在しない句"))))
        self.assertIn("QUOTE_UNMAPPED", codes(self.lesson(change=lambda d: d["content"]["keyInformation"][0].update(quote="存在しない"))))
        dup_option = lambda d: q(d)["options"][1].update(id=q(d)["options"][0]["id"])  # noqa: E731
        self.assertIn("DUPLICATE_ID", codes(self.lesson(change=dup_option)))

    def test_unsafe_paths(self):
        for bad in ("../../etc/passwd", "/etc/shadow", "C:\\Windows\\x", "file:///etc/hosts", "ok\x07bell", "..\\..\\x"):
            r = self.lesson(change=lambda d, bad=bad: d["content"]["lesson"]["speakers"][1].update(voice=bad))
            self.assertIn("UNSAFE_PATH", codes(r), bad)
        self.assertEqual([], rules.unsafe_paths({"lesson": {"text": "audio/n3l-x.opus は安全"}}))
        self.assertTrue(rules.unsafe_paths({"path": "music/x.opus"}))

    def test_metadata_conflicts(self):
        les = lambda d: d["content"]["lesson"]  # noqa: E731
        self.assertIn("METADATA_CONFLICT", codes(self.lesson("b001-task-002", lambda d: les(d)["speakers"][2].update(gender="FEMALE", label="男の人"))))
        self.assertIn("METADATA_CONFLICT", codes(self.lesson(change=lambda d: d.update(status="APPROVED"))))
        self.assertIn("METADATA_CONFLICT", codes(self.lesson(change=lambda d: les(d).update(jlptLevel="N2"))))
        self.assertIn("METADATA_CONFLICT", codes(self.lesson("b001-summary-001", lambda d: les(d).update(optionPresentation="PRINTED"))))
        self.assertIn("METADATA_CONFLICT", codes(self.lesson(change=lambda d: d["spec"].update(difficulty=4))))
        def wrong_slug(d):
            les(d)["id"] = "n3l-point-b001-099"
            d["spec"]["lessonId"] = "n3l-point-b001-099"
        self.assertIn("METADATA_CONFLICT", codes(self.lesson(change=wrong_slug)))
        # A draft may not claim to be approved (the draft schema only allows AI_GENERATED / DRAFT).
        self.assertTrue(codes(self.lesson(change=lambda d: les(d)["review"].update(status="APPROVED"))))

    def test_translation_language_is_flagged_for_review(self):
        r = self.lesson(change=lambda d: d["content"]["lesson"]["utterances"][1].update(translationVi="あ、田中さん、ちょうどよかった。"))
        self.assertIn("TRANSLATION_LANGUAGE", codes(r, REVIEW))

    def test_duplicate_ids_and_content_in_a_batch(self):
        a = wrapper("b001-task-001")
        same_id = copy.deepcopy(a)
        reps = rules.check_batch([a, same_id])
        self.assertTrue(any("DUPLICATE_ID" in codes(r) for r in reps.values()))
        # Same content under new ids: the copy is rejected, the original flagged.
        copy_ = copy.deepcopy(a)
        copy_["content"]["lesson"]["id"] = copy_["spec"]["lessonId"] = "n3l-task-b001-090"
        copy_["content"]["lesson"]["questions"][0]["id"] = "n3l-task-b001-090-q1"
        reps = rules.check_batch([a, copy_])
        self.assertIn("DUPLICATE_CONTENT", codes(reps["n3l-task-b001-090"]))
        self.assertIn("DUPLICATE_CONTENT", codes(reps["n3l-task-b001-001"], REVIEW))
        # Reusing a question id of another lesson.
        other = wrapper("b001-task-002")
        other["content"]["lesson"]["questions"][0]["id"] = "n3l-task-b001-001-q1"
        reps = rules.check_batch([a, other])
        self.assertIn("DUPLICATE_ID", codes(reps["n3l-task-b001-002"]))

    def test_near_duplicate_and_approved_corpus(self):
        a = wrapper("b001-task-004")
        near = copy.deepcopy(a)
        near["content"]["lesson"]["id"] = near["spec"]["lessonId"] = "n3l-task-b001-091"
        near["content"]["lesson"]["questions"][0]["id"] = "n3l-task-b001-091-q1"
        for u in near["content"]["lesson"]["utterances"][1:4]:
            u["text"] = u["text"].replace("発表", "説明会").replace("資料", "書類")
        for k in near["content"]["keyInformation"]:
            k["quote"] = k["quote"].replace("資料", "書類")
        for u in near["content"]["lesson"]["utterances"]:
            for ch in u.get("chunks", []):
                ch["text"] = ch["text"].replace("発表", "説明会").replace("資料", "書類")
        reps = rules.check_batch([a, near])
        self.assertTrue({"NEAR_DUPLICATE", "DUPLICATE_CONTENT"} & codes(reps["n3l-task-b001-091"], REVIEW) | codes(reps["n3l-task-b001-091"]))
        corpus = {"n3l-task-old-001": wrapper("b001-task-004")["content"]}
        reps = rules.check_batch([near], approved_corpus=corpus)
        self.assertTrue({"NEAR_DUPLICATE", "DUPLICATE_CONTENT"} & (codes(reps["n3l-task-b001-091"]) | codes(reps["n3l-task-b001-091"], REVIEW)))


class SimilarityTest(unittest.TestCase):
    def test_scores(self):
        t = similarity.lesson_text(wrapper("b001-task-001")["content"])
        s = similarity.shingles
        self.assertEqual(1.0, similarity.jaccard(s(t), s(t)))
        edited = t.replace("駅前のレストラン", "近くの喫茶店").replace("九時", "十時")
        self.assertGreaterEqual(max(similarity.jaccard(s(t), s(edited)), 0.9 * similarity.containment(s(t), s(edited))), similarity.NEAR)
        self.assertEqual(similarity.normalize("コピー、する。"), similarity.normalize("こぴーする"))

    def test_distinct_lessons_of_b001_are_below_the_near_threshold(self):
        items = {k: similarity.lesson_text(wrapper(k)["content"]) for k in SPECS}
        self.assertEqual([], similarity.find_similar(items))

    def test_narrator_lines_are_ignored(self):
        a = wrapper("b001-point-002")["content"]
        b = copy.deepcopy(a)
        b["lesson"]["utterances"][0]["text"] = "全然ちがう説明の文です。"
        self.assertEqual(similarity.lesson_text(a), similarity.lesson_text(b))

    def test_embedder_hook(self):
        calls = []
        def emb(text):
            calls.append(text)
            return [1.0, float(len(text) % 3)]
        similarity.find_similar({"a": "あいう", "b": "かきく"}, embedder=emb, threshold=0.0)
        self.assertEqual(2, len(calls))


class AIReviewTest(unittest.TestCase):
    def test_blind_prompt_hides_everything_about_the_answer(self):
        content = wrapper("b001-point-005")["content"]
        system, user = ai_review.blind_prompt(content)
        q = content["lesson"]["questions"][0]
        self.assertNotIn("correctOptionId", user)
        self.assertNotIn(q["explanationVi"], user)
        self.assertNotIn(content["lesson"]["title"], user)
        for o in q["options"]:
            self.assertNotIn(o["feedbackVi"], user)
            self.assertNotIn(o["translationVi"], user)
            self.assertIn(o["text"], user)
        for u in content["lesson"]["utterances"]:
            self.assertNotIn(u["translationVi"], user)
            self.assertIn(u["text"], user)
        self.assertNotIn("evidence", user.lower().replace("evidenceutterances (indexes", ""))
        self.assertEqual({"questionType", "optionsAre", "script", "question", "options"}, set(ai_review.blind_view(content)))
        self.assertIn("picture", ai_review.blind_view(wrapper("b001-expression-001")["content"]))

    def test_critique_comes_after_the_blind_answer_and_sees_it(self):
        d = wrapper("b001-task-001")
        key = d["content"]["lesson"]["questions"][0]["correctOptionId"]
        r = ai_review.ScriptedReviewer({"n3l-task-b001-001": good_blind(key)}, {"n3l-task-b001-001": good_critique()}, model="claude-opus-5-5")
        result = ai_review.review(d, r)
        self.assertEqual(["solve", "critique"], [c[0] for c in r.calls])
        self.assertNotIn("Author's answer", r.calls[0][2])
        self.assertIn(f"Author's answer: {key}", r.calls[1][2])
        self.assertIn('"chosenOptionId"', r.calls[1][2])
        # Generator (Claude Code) and reviewer (Claude) are the same family: recorded with its limitation.
        self.assertTrue(result.sameModelFamily)
        self.assertEqual([ai_review.SAME_MODEL_LIMITATION], result.limitations)
        other = ai_review.ScriptedReviewer({"n3l-task-b001-001": good_blind(key)}, {"n3l-task-b001-001": good_critique()}, model="other-reviewer")
        self.assertFalse(ai_review.review(d, other).sameModelFamily)

    def test_malformed_reviewer_output_is_refused(self):
        d = wrapper("b001-task-001")
        bad = ai_review.ScriptedReviewer({"n3l-task-b001-001": {"chosenOptionId": "1"}}, {})
        with self.assertRaises(FatalProviderError):
            ai_review.review(d, bad)

    def test_manual_reviewer_requires_the_blind_answer_first(self):
        with tempfile.TemporaryDirectory() as t:
            m = ai_review.ManualReviewer(Path(t))
            (Path(t) / "x.critique.json").write_text(json.dumps(good_critique()), encoding="utf-8")
            with self.assertRaises(FatalProviderError):
                m.critique("x", "", "")

    def test_anthropic_reviewer_uses_two_fresh_requests(self):
        try:
            import anthropic  # noqa: F401
        except ImportError:
            self.skipTest("anthropic SDK not installed")
        d = wrapper("b001-response-002")
        key = d["content"]["lesson"]["questions"][0]["correctOptionId"]
        answers = [good_blind(key), good_critique()]
        calls = []

        class Messages:
            def create(self, **kw):
                calls.append(kw)
                body = json.dumps(answers[len(calls) - 1])
                return SimpleNamespace(content=[SimpleNamespace(type="text", text=body)], stop_reason="end_turn",
                                       model="claude-opus-5-5", usage=SimpleNamespace(input_tokens=1, output_tokens=1), stop_details=None)

        r = ai_review.AnthropicReviewer("claude-opus-5-5", 8000, "high", 60, client=SimpleNamespace(messages=Messages()))
        res = ai_review.review(d, r)
        self.assertEqual(2, len(calls))
        self.assertTrue(all(len(c["messages"]) == 1 for c in calls))  # no shared history
        self.assertNotIn("Author's answer", calls[0]["messages"][0]["content"])
        self.assertEqual(ai_review.BLIND_SCHEMA, calls[0]["output_config"]["format"]["schema"])
        self.assertEqual(ai_review.CRITIQUE_SCHEMA, calls[1]["output_config"]["format"]["schema"])
        self.assertTrue(res.sameModelFamily)


class DecisionTest(unittest.TestCase):
    def ai(self, blind=None, critique=None):
        return ai_review.AIReview("x", "scripted", "m", None, False, blind or good_blind(), critique or good_critique())

    def test_matrix(self):
        clean = LessonReport("x")
        broken = LessonReport("x")
        broken.add("OPTION_COUNT", ERROR, "p", "m")
        flagged = LessonReport("x")
        flagged.add("NEAR_DUPLICATE", REVIEW, "p", "m")
        info = LessonReport("x")
        info.add("FORMAT", INFO, "p", "m")
        self.assertEqual(REJECTED, decide(broken, self.ai(), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, None, "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai(good_blind("2")), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai({**good_blind(), "otherDefensibleOptions": ["3"]}), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai(good_blind(conf=0.5)), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai({**good_blind(), "unanswerable": True}), "1").state)
        crit = decide(clean, self.ai(critique=good_critique(issues=[{"criterion": "grammar", "severity": "critical", "location": "u2", "descriptionVi": "sai", "suggestion": ""}])), "1")
        self.assertEqual((NEEDS_REVIEW, True), (crit.state, crit.aiRecommendsReject))
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai(critique=good_critique(score=3)), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(clean, self.ai(critique=good_critique(verdict="revise")), "1").state)
        self.assertEqual(NEEDS_REVIEW, decide(flagged, self.ai(), "1").state)
        ok = decide(info, self.ai(), "1")
        self.assertEqual((VALIDATING, "awaiting-signoff"), (ok.state, ok.stage))


class StatesTest(unittest.TestCase):
    def test_transitions_and_ledger(self):
        with tempfile.TemporaryDirectory() as t:
            led = Ledger(Path(t) / "ledger.jsonl")
            with self.assertRaises(TransitionError):
                led.transition("a", VALIDATING, "rules", "x", "h")  # first state must be DRAFT
            led.transition("a", DRAFT, "system", "in", "h")
            with self.assertRaises(TransitionError):
                led.transition("a", APPROVED, "human:r1", "x", "h")  # DRAFT -> APPROVED skips validation
            led.transition("a", VALIDATING, "rules", "x", "h")
            for actor in ("rules", "ai-reviewer", "system", "r1"):
                with self.assertRaises(TransitionError):
                    led.transition("a", APPROVED, actor, "x", "h")  # only a person approves
            led.transition("a", APPROVED, "human:r1", "ok", "h", {"note": "ok"})
            self.assertEqual(APPROVED, led.state("a")[0])
            self.assertEqual([DRAFT, VALIDATING, APPROVED], [e.toState for e in led.events("a")])
            lines = (Path(t) / "ledger.jsonl").read_text(encoding="utf-8").splitlines()
            self.assertEqual(3, len(lines))

    def test_content_hash_is_canonical(self):
        a = {"b": 1, "a": [1, 2]}
        self.assertEqual(content_hash(a), content_hash({"a": [1, 2], "b": 1}))
        self.assertNotEqual(content_hash(a), content_hash({"a": [2, 1], "b": 1}))


class SamplingTest(unittest.TestCase):
    def cands(self):
        return [sampling.Candidate(f"{t[:4]}-{i}", t, 0.95, 5) for t in QUESTION_TYPES for i in range(4)]

    def test_size_strata_borderline_and_determinism(self):
        c = self.cands()
        c[3] = sampling.Candidate(c[3].lessonId, c[3].questionType, 0.8, 5)    # borderline confidence
        c[10] = sampling.Candidate(c[10].lessonId, c[10].questionType, 0.99, 3)  # borderline score
        s = sampling.plan_sample(c, seed=7)
        self.assertEqual(s, sampling.plan_sample(c, seed=7))
        self.assertEqual(6, len(s))  # ceil(0.3 x 20)
        self.assertIn(c[3].lessonId, s)
        self.assertIn(c[10].lessonId, s)
        types = {x.questionType for x in c if x.lessonId in s}
        self.assertEqual(set(QUESTION_TYPES), types)
        self.assertEqual(3, len(sampling.plan_sample(c[:3], seed=1)))  # never more than eligible


REG = {"r-native": Reviewer("r-native", "native speaker", True), "r-helper": Reviewer("r-helper", "assistant", False)}


class WorkflowTest(unittest.TestCase):
    """10 real drafts (2 per type) through validation, sampling, sign-off and export."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name) / "b001"
        (self.dir / "drafts").mkdir(parents=True)
        self.ids = []
        for spec_id in SPECS:
            if spec_id.endswith(("-001", "-002")):
                d = wrapper(spec_id)
                (self.dir / "drafts" / f"{spec_id}.json").write_text(json.dumps(d, ensure_ascii=False), encoding="utf-8")
                self.ids.append(d["content"]["lesson"]["id"])
        self.batch = ReviewBatch(self.dir)

    def tearDown(self):
        self.tmp.cleanup()

    def reviewer(self, disagree=(), critical=()):
        drafts = self.batch.drafts()
        blind, crit = {}, {}
        for lid, d in drafts.items():
            key = d["content"]["lesson"]["questions"][0]["correctOptionId"]
            other = next(o["id"] for o in d["content"]["lesson"]["questions"][0]["options"] if o["id"] != key)
            blind[lid] = good_blind(other if lid in disagree else key)
            issues = [{"criterion": "naturalness", "severity": "critical", "location": "u1", "descriptionVi": "không tự nhiên", "suggestion": ""}] if lid in critical else []
            crit[lid] = good_critique(issues=issues)
        return ai_review.ScriptedReviewer(blind, crit, model="claude-opus-5-5")

    def states(self):
        return {k: e.toState for k, e in self.batch.ledger.states().items()}

    def test_full_review_cycle(self):
        r = self.reviewer(disagree={"n3l-task-b001-001"}, critical={"n3l-point-b001-002"})
        self.batch.validate(r)
        st = self.states()
        self.assertEqual(NEEDS_REVIEW, st["n3l-task-b001-001"])
        self.assertEqual(NEEDS_REVIEW, st["n3l-point-b001-002"])
        self.assertEqual(8, sum(v == VALIDATING for v in st.values()))
        self.assertEqual(0, len(self.batch.approved_lessons()))  # nothing automatic reaches production

        plan = self.batch.plan_sample(seed=3)
        self.assertEqual(5, len(plan["sample"]))
        with self.assertRaises(WorkflowError):
            self.batch.approve_batch(REG["r-native"])  # sample not decided
        with self.assertRaises(WorkflowError):
            self.batch.record(plan["sample"][0], REG["r-helper"], "approve", "")  # may not approve
        with self.assertRaises(WorkflowError):
            self.batch.record("n3l-task-b001-001", REG["r-native"], "approve", "")  # flagged: note required
        for lid in plan["sample"]:
            self.batch.record(lid, REG["r-native"], "approve", "nghe tự nhiên, đáp án đúng")
        self.batch.record("n3l-task-b001-001", REG["r-native"], "approve", "Solver nhầm; đáp án 2 đúng theo câu 5–6.")
        self.batch.record("n3l-point-b001-002", REG["r-native"], "reject", "câu 6 không tự nhiên")
        result = self.batch.approve_batch(REG["r-native"])
        self.assertEqual(3, len(result["approved"]))
        st = self.states()
        self.assertEqual(9, sum(v == APPROVED for v in st.values()))
        self.assertEqual(REJECTED, st["n3l-point-b001-002"])

        out = Path(self.tmp.name) / "approved.json"
        self.assertEqual(9, self.batch.export_approved(out))
        exported = json.loads(out.read_text(encoding="utf-8"))
        self.assertNotIn("n3l-point-b001-002", {x["lessonId"] for x in exported["lessons"]})
        hist = next(x for x in exported["lessons"] if x["lessonId"] == "n3l-task-b001-001")["approval"]["history"]
        self.assertEqual([DRAFT, VALIDATING, NEEDS_REVIEW, APPROVED], [e["toState"] for e in hist])
        self.assertEqual("human:r-native", hist[-1]["actor"])
        self.assertEqual("native speaker", hist[-1]["details"]["qualification"])

        # Changing approved content voids the approval and takes it out of production.
        path = self.dir / "drafts" / "b001-task-002.json"
        d = json.loads(path.read_text(encoding="utf-8"))
        d["content"]["lesson"]["title"] += " (sửa)"
        path.write_text(json.dumps(d, ensure_ascii=False), encoding="utf-8")
        self.assertEqual(8, len(self.batch.approved_lessons()))
        self.batch.validate(r)
        self.assertEqual(VALIDATING, self.states()["n3l-task-b001-002"])

        rep = self.batch.report()
        self.assertEqual(8, rep["productionReady"])
        self.assertIn(ai_review.SAME_MODEL_LIMITATION, rep["limitations"])
        self.assertTrue((self.dir / "review" / "validation-report.md").exists())

    def test_a_failed_sample_escalates_the_rest(self):
        self.batch.validate(self.reviewer())
        plan = self.batch.plan_sample(seed=5)
        self.batch.record(plan["sample"][0], REG["r-native"], "revise", "đáp án 3 cũng hợp lý")
        for lid in plan["sample"][1:]:
            self.batch.record(lid, REG["r-native"], "approve", "ok")
        result = self.batch.approve_batch(REG["r-native"])
        self.assertEqual([], result["approved"])
        self.assertEqual(5, len(result["escalated"]))
        self.assertTrue(all(self.states()[x] == NEEDS_REVIEW for x in result["escalated"]))

    def test_rule_errors_are_rejected_without_calling_the_ai(self):
        path = self.dir / "drafts" / "b001-task-001.json"
        d = json.loads(path.read_text(encoding="utf-8"))
        d["content"]["lesson"]["speakers"][1]["voice"] = "../../etc/passwd"
        path.write_text(json.dumps(d, ensure_ascii=False), encoding="utf-8")
        r = self.reviewer()
        self.batch.validate(r)
        self.assertEqual(REJECTED, self.states()["n3l-task-b001-001"])
        self.assertNotIn("n3l-task-b001-001", {c[1] for c in r.calls})

    def test_revalidation_skips_decided_lessons_unless_forced(self):
        r = self.reviewer()
        self.assertEqual(10, self.batch.validate(r)["validated"])
        self.assertEqual(10, self.batch.validate(r)["skipped"])
        self.assertEqual(10, self.batch.validate(r, force=True)["validated"])

    def test_a_failed_ai_review_needs_a_person(self):
        broken = ai_review.ScriptedReviewer({lid: {"bad": 1} for lid in self.ids}, {})
        self.batch.validate(broken)
        self.assertTrue(all(v == NEEDS_REVIEW for v in self.states().values()))
        self.assertIn("AI review failed", self.batch.ledger.states()[self.ids[0]].reason)


class CliTest(unittest.TestCase):
    def test_cli_validate_record_export(self):
        sys.path.insert(0, str(REPO / "tools/listening_ai"))
        import review as cli

        with tempfile.TemporaryDirectory() as t:
            batch = Path(t) / "b001"
            (batch / "drafts").mkdir(parents=True)
            d = wrapper("b001-response-001")
            (batch / "drafts" / "x.json").write_text(json.dumps(d, ensure_ascii=False), encoding="utf-8")
            reg = Path(t) / "reviewers.json"
            reg.write_text(json.dumps({"reviewers": [{"id": "r1", "qualification": "N1", "canApprove": True}]}), encoding="utf-8")
            self.assertEqual(0, cli.main(["validate", "--batch-dir", str(batch)]))
            self.assertEqual(0, cli.main(["prompts", "--batch-dir", str(batch), "--phase", "blind"]))
            self.assertTrue((batch / "review" / "prompts" / "blind" / "n3l-response-b001-001.md").exists())
            self.assertEqual(2, cli.main(["record", "--batch-dir", str(batch), "--lesson", "n3l-response-b001-001", "--reviewer", "nobody",
                                          "--registry", str(reg), "--decision", "approve", "--note", "x"]))
            self.assertEqual(0, cli.main(["record", "--batch-dir", str(batch), "--lesson", "n3l-response-b001-001", "--reviewer", "r1",
                                          "--registry", str(reg), "--decision", "approve", "--note", "đã nghe lại, đúng"]))
            out = Path(t) / "approved.json"
            self.assertEqual(0, cli.main(["export", "--batch-dir", str(batch), "--out", str(out)]))
            self.assertEqual(1, len(json.loads(out.read_text(encoding="utf-8"))["lessons"]))
            self.assertEqual(2, cli.main(["validate", "--batch-dir", str(batch), "--reviewer", "anthropic", "--config",
                                          str(REPO / "tools/listening_ai/config/generation.example.toml")]))  # paid: refused


class EndToEndTest(unittest.TestCase):
    """generate (mock) -> rules + AI review (scripted) -> sample -> sign-off -> export."""

    def run_pipeline(self, t, per_type):
        batch_dir = Path(t) / "e2e"
        used = set()
        specs = [s for qt in QUESTION_TYPES for s in plan(qt, 3, per_type, 99, kb(), batch="e2e", used=used)]
        kb_by_id = {r["id"]: r for r in kb()}
        report = Pipeline(C.Config(provider="mock"), MockProvider(kb_by_id=kb_by_id), kb(), batch_dir, sleep=lambda s: None).run(specs)
        self.assertEqual(5 * per_type, report["counts"]["accepted"])
        batch = ReviewBatch(batch_dir)
        drafts = batch.drafts()
        blind = {k: good_blind(d["content"]["lesson"]["questions"][0]["correctOptionId"]) for k, d in drafts.items()}
        batch.validate(ai_review.ScriptedReviewer(blind, {k: good_critique() for k in drafts}, model="scripted"), kb_by_id=kb_by_id)
        return batch, {k: e.toState for k, e in batch.ledger.states().items()}

    def test_generate_then_review(self):
        with tempfile.TemporaryDirectory() as t:
            batch, states = self.run_pipeline(t, 1)
            # The mock uses one skeleton for TASK and POINT: the later file (task) is the copy.
            self.assertEqual(REJECTED, states["n3l-task-e2e-001"])
            self.assertEqual(NEEDS_REVIEW, states["n3l-point-e2e-001"])
            eligible = [k for k, v in states.items() if v == VALIDATING]
            self.assertEqual(3, len(eligible), states)
            self.assertEqual(0, batch.export_approved(Path(t) / "none.json"))
            plan_ = batch.plan_sample(seed=1)
            self.assertEqual(sorted(eligible), plan_["sample"])  # small batch: everything is sampled
            for lid in plan_["sample"]:
                batch.record(lid, REG["r-native"], "approve", "ok")
            batch.approve_batch(REG["r-native"])
            self.assertEqual(3, batch.export_approved(Path(t) / "out.json"))
            self.assertEqual(3, batch.report()["productionReady"])

    def test_identical_mock_items_are_caught_as_duplicates(self):
        # The mock writes the same skeleton for every lesson of a type: the second copy must be rejected.
        with tempfile.TemporaryDirectory() as t:
            batch, states = self.run_pipeline(t, 2)
            rejected = [k for k, v in states.items() if v == REJECTED]
            self.assertEqual(5, len(rejected), states)
            for k in rejected:
                self.assertIn("DUPLICATE_CONTENT", batch.ledger.states()[k].reason)
            self.assertTrue(all(v == NEEDS_REVIEW for k, v in states.items() if k not in rejected))


if __name__ == "__main__":
    unittest.main()
