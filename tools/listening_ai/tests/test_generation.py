"""Generation pipeline: schema, specs, prompts, quality checks, providers, retries, resume, conversion.

No network and no paid call: the Claude provider is tested with a fake client.
"""
import copy
import json
import os
import stat
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from helpers import REPO

from listening_gen import config as C
from listening_gen import quality
from listening_gen.convert import pack_from_drafts
from listening_gen.draft_schema import api_schema, content_schema, question_type_rules, schema_errors
from listening_gen.pipeline import Pipeline
from listening_gen.prompts import TYPE_FILES, render
from listening_gen.providers.base import FatalProviderError, GenerationRequest, TransientProviderError
from listening_gen.providers.manual import ManualProvider
from listening_gen.providers.mock import MockProvider, build
from listening_gen.spec import QUESTION_TYPES, GenerationSpec, plan, validate_spec

sys.path.insert(0, str(REPO / "tools/content/listening"))
from pack_schema import rule_issues, schema_issues  # noqa: E402

DRAFTS = REPO / "tools/listening_ai/drafts/b001"
_KB = None


def kb():
    global _KB
    if _KB is None:
        from listening_kb import build as B
        _KB = [r.to_dict() for r in B.build(kanjidic=None).records]
    return _KB


def kb_by_id():
    return {r["id"]: r for r in kb()}


def spec_for(qt, n=1, seed=3):
    return plan(qt, 3, n, seed, kb(), batch="t01")


def mock_content(spec):
    return build(GenerationRequest(spec, render(spec, kb_by_id()), api_schema()), kb_by_id())


class SchemaTest(unittest.TestCase):
    def test_draft_schema_is_derived_from_the_pack_schema(self):
        s = content_schema()
        lesson = s["$defs"]["draftLesson"]
        self.assertNotIn("audio", lesson["properties"])
        self.assertNotIn("durationMs", lesson["properties"])
        self.assertIn("targetDurationSec", lesson["required"])
        self.assertIn("feedbackVi", s["$defs"]["option"]["required"])
        self.assertEqual(question_type_rules()["QUICK_RESPONSE"]["optionCount"], 3)
        self.assertEqual(["AI_GENERATED", "DRAFT"], lesson["properties"]["review"]["properties"]["status"]["enum"])

    def test_api_schema_has_only_supported_keywords_and_closed_objects(self):
        def walk(node):
            if isinstance(node, dict):
                for bad in ("minLength", "maxLength", "minimum", "maximum", "minItems", "maxItems", "uniqueItems", "pattern"):
                    self.assertNotIn(bad, node)
                self.assertFalse(any(k.startswith("x-") for k in node))
                if node.get("type") == "object":
                    self.assertIs(node.get("additionalProperties"), False, node)
                for v in node.values():
                    walk(v)
            elif isinstance(node, list):
                for v in node:
                    walk(v)
        walk(api_schema())

    def test_schema_errors_report_paths(self):
        errs = schema_errors({"lesson": {}})
        self.assertTrue(any("audioScript" in e for e in errs))


class SpecTest(unittest.TestCase):
    def test_planning_is_deterministic_and_seeded(self):
        a = [s.to_dict() for s in spec_for("TASK_BASED", 3, seed=11)]
        b = [s.to_dict() for s in spec_for("TASK_BASED", 3, seed=11)]
        c = [s.to_dict() for s in spec_for("TASK_BASED", 3, seed=12)]
        self.assertEqual(a, b)
        self.assertNotEqual(a, c)

    def test_specs_are_valid_and_use_only_usable_records(self):
        by = kb_by_id()
        for qt in QUESTION_TYPES:
            for s in spec_for(qt, 2):
                self.assertEqual([], validate_spec(s, by), s.specId)
                for gid in s.targetGrammar + s.targetVocabulary:
                    self.assertTrue(by[gid]["metadata"]["usableForGeneration"])
                self.assertTrue(s.lessonId.startswith("n3l-"))

    def test_validation_rejects_bad_specs(self):
        s = spec_for("POINT_COMPREHENSION")[0]
        unusable = next(r["id"] for r in kb() if r["kind"] == "vocabulary" and not r["metadata"]["usableForGeneration"])
        bad = GenerationSpec.from_dict({**s.to_dict(), "difficulty": 9, "topic": "topic-nope", "targetVocabulary": [unusable],
                                        "distractorTypes": ["dst-wrong-register"], "speechStyle": "shouting"})
        problems = " ".join(validate_spec(bad, kb_by_id()))
        for needle in ("difficulty", "topic-nope", "not usable", "does not apply", "speechStyle"):
            self.assertIn(needle, problems)

    def test_shared_used_set_spreads_grammar(self):
        used = set()
        specs = plan("TASK_BASED", 3, 5, 1, kb(), used=used) + plan("POINT_COMPREHENSION", 3, 5, 1, kb(), used=used)
        grammar = [g for s in specs for g in s.targetGrammar]
        self.assertEqual(len(grammar), len(set(grammar)))


class PromptTest(unittest.TestCase):
    def test_each_type_has_its_template_and_the_spec_is_rendered(self):
        by = kb_by_id()
        for qt in QUESTION_TYPES:
            s = spec_for(qt)[0]
            p = render(s, by)
            self.assertIn(s.lessonId, p.user)
            self.assertIn(f"options: {question_type_rules()[qt]['optionCount']}", p.user)
            self.assertIn(by[s.targetGrammar[0]]["text"], p.user)
            self.assertIn(qt, p.user)
            self.assertTrue((Path(__file__).resolve().parents[1] / "listening_gen/prompts" / TYPE_FILES[qt]).exists())
        self.assertIn("Never reproduce", p.system)
        self.assertIn("Exactly one best answer", p.system)

    def test_feedback_is_appended_for_regeneration(self):
        p = render(spec_for("EXPRESSION")[0], kb_by_id(), feedback=["3 options required"])
        self.assertIn("Fix these problems", p.user)
        self.assertIn("3 options required", p.user)


class QualityTest(unittest.TestCase):
    def check(self, content, spec, status="DRAFT"):
        return quality.check(content, spec, kb_by_id(), status)

    def test_mock_content_of_every_type_passes(self):
        for qt in QUESTION_TYPES:
            s = spec_for(qt)[0]
            errors, _ = self.check(mock_content(s), s)
            self.assertEqual([], errors, qt)

    def mutate(self, qt, change):
        s = spec_for(qt)[0]
        c = mock_content(s)
        change(c)
        return self.check(c, s)[0]

    def test_type_rules(self):
        q = lambda c: c["lesson"]["questions"][0]  # noqa: E731
        self.assertTrue(any("options required" in e for e in self.mutate("TASK_BASED", lambda c: q(c)["options"].pop())))
        self.assertTrue(any("correctOptionId" in e for e in self.mutate("TASK_BASED", lambda c: q(c).update(correctOptionId="9"))))
        self.assertTrue(any("distinct" in e for e in self.mutate("POINT_COMPREHENSION", lambda c: q(c)["options"][1].update(text=q(c)["options"][0]["text"]))))
        self.assertTrue(any("visualScene" in e for e in self.mutate("EXPRESSION", lambda c: c.update(visualScene=None))))
        self.assertTrue(any("no question prompt" in e for e in self.mutate("QUICK_RESPONSE", lambda c: q(c).update(prompt="何ですか。"))))
        self.assertTrue(any("printed options" in e for e in self.mutate("TASK_BASED", lambda c: c["audioScript"].append({"kind": "options", "utteranceIndex": None, "text": None}))))
        # TASK: the question is read before AND after the dialogue.
        self.assertTrue(any("before and again after" in e for e in self.mutate("TASK_BASED", lambda c: c["audioScript"].pop(0))))
        # SUMMARY: no question before the talk.
        self.assertTrue(any("only after the talk" in e for e in self.mutate("SUMMARY_COMPREHENSION", lambda c: c["audioScript"].insert(0, {"kind": "question", "utteranceIndex": None, "text": "何について？"}) or c["audioScript"].pop())))

    def test_evidence_quotes_chunks_and_status(self):
        self.assertTrue(any("is not in utterance" in e for e in self.mutate("TASK_BASED", lambda c: c["keyInformation"][0].update(quote="存在しない"))))
        self.assertTrue(any("not copied from the line" in e for e in self.mutate("TASK_BASED", lambda c: c["lesson"]["utterances"][1]["chunks"][0].update(text="ちがう"))))
        self.assertTrue(any("does not exist" in e for e in self.mutate("TASK_BASED", lambda c: c["lesson"]["questions"][0].update(evidenceUtterances=[99]))))
        self.assertTrue(any("not read" in e or "does not read" in e for e in self.mutate("TASK_BASED", lambda c: c["audioScript"].pop(1))))
        s = spec_for("TASK_BASED")[0]
        self.assertTrue(any("review.status" in e for e in self.check(mock_content(s), s, status="AI_GENERATED")[0]))

    def test_spec_conformance(self):
        self.assertTrue(any("difficulty" in e for e in self.mutate("TASK_BASED", lambda c: c["lesson"].update(difficulty=5))))
        self.assertTrue(any("non-narrator" in e for e in self.mutate("TASK_BASED", lambda c: c["lesson"]["speakers"].pop())))

    def test_stems_tolerate_conjugation(self):
        self.assertIn("ところ", quality.grammar_stems("〜ところだった"))
        self.assertTrue({"ちゃう", "とく", "なきゃ"} <= quality.grammar_stems("縮約形(〜ちゃう・〜とく・〜なきゃ など)"))
        self.assertIn("ところ", quality.grammar_stems("〜るところだ"))
        self.assertIn("遅れ", quality.word_stems("遅れる", "おくれる"))


class FakeClock:
    def __call__(self):
        from datetime import datetime, timezone
        return datetime(2026, 12, 10, tzinfo=timezone.utc)


class PipelineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name) / "batch"
        self.sleeps = []
        self.cfg = C.Config(provider="mock", max_regenerations=2, max_retries=2, backoff_base_sec=1, output_dir=self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def pipe(self, provider, cfg=None):
        return Pipeline(cfg or self.cfg, provider, kb(), self.dir, sleep=self.sleeps.append, clock=FakeClock())

    def test_batch_with_mock_is_accepted_and_logged(self):
        specs = [s for qt in QUESTION_TYPES for s in spec_for(qt)]
        report = self.pipe(MockProvider(kb_by_id=kb_by_id()), C.Config(provider="mock", concurrency=2)).run(specs)
        self.assertEqual({"accepted": 5, "skipped": 0, "failed": 0}, report["counts"])
        drafts = sorted((self.dir / "drafts").glob("*.json"))
        self.assertEqual(5, len(drafts))
        d = json.loads(drafts[0].read_text(encoding="utf-8"))
        self.assertEqual("UNREVIEWED", d["status"])
        self.assertEqual("n3sensei-listening-draft", d["draftFormat"])
        events = [json.loads(line) for line in (self.dir / "events.jsonl").read_text(encoding="utf-8").splitlines()]
        self.assertEqual(5, sum(e["event"] == "accepted" for e in events))
        self.assertTrue((self.dir / "generation.log").exists())

    def test_invalid_output_is_regenerated_with_feedback_up_to_the_limit(self):
        s = spec_for("TASK_BASED")[0]
        ok = self.pipe(MockProvider(fail_first=1, kb_by_id=kb_by_id())).process(s)
        self.assertEqual(("accepted", 2), (ok.status, ok.attempts))
        s2 = spec_for("TASK_BASED", seed=4)[0]
        bad = self.pipe(MockProvider(fail_first=9, kb_by_id=kb_by_id())).process(s2)
        self.assertEqual(("failed", 3), (bad.status, bad.attempts))  # 1 + max_regenerations
        failed = json.loads((self.dir / "failed" / f"{s2.specId}.json").read_text(encoding="utf-8"))
        self.assertTrue(failed["errors"])

    def test_transient_errors_are_retried_with_backoff_then_give_up(self):
        s = spec_for("QUICK_RESPONSE")[0]
        mock = MockProvider(kb_by_id=kb_by_id())
        mock.transient_failures = 2
        res = self.pipe(mock).process(s)
        self.assertEqual("accepted", res.status)
        self.assertEqual(2, len(self.sleeps))
        mock2 = MockProvider(kb_by_id=kb_by_id())
        mock2.transient_failures = 10
        res2 = self.pipe(mock2).process(spec_for("QUICK_RESPONSE", seed=9)[0])
        self.assertEqual("failed", res2.status)
        self.assertIn("gave up", res2.errors[0])

    def test_resume_skips_valid_drafts_and_force_regenerates(self):
        specs = spec_for("EXPRESSION", 2)
        mock = MockProvider(kb_by_id=kb_by_id())
        self.pipe(mock).run(specs)
        calls = mock.calls
        report = self.pipe(mock).run(specs)
        self.assertEqual(2, report["counts"]["skipped"])
        self.assertEqual(calls, mock.calls)
        self.pipe(mock).run(specs, force=True)
        self.assertEqual(calls + 2, mock.calls)
        # A broken draft on disk is regenerated.
        path = self.dir / "drafts" / f"{specs[0].specId}.json"
        path.write_text("{broken", encoding="utf-8")
        self.assertEqual("accepted", self.pipe(mock).process(specs[0]).status)

    def test_manual_provider_reads_files_and_never_regenerates(self):
        s = spec_for("POINT_COMPREHENSION")[0]
        manual_dir = Path(self.tmp.name) / "manual"
        manual_dir.mkdir()
        missing = self.pipe(ManualProvider(manual_dir)).process(s)
        self.assertEqual("failed", missing.status)
        self.assertIn("no manual file", missing.errors[0])
        content = mock_content(s)
        content["lesson"]["review"]["status"] = "AI_GENERATED"
        (manual_dir / f"{s.specId}.json").write_text(json.dumps({"content": content}, ensure_ascii=False), encoding="utf-8")
        self.assertEqual("accepted", self.pipe(ManualProvider(manual_dir)).process(s, force=True).status)
        content["lesson"]["questions"][0]["options"].pop()
        (manual_dir / f"{s.specId}.json").write_text(json.dumps(content, ensure_ascii=False), encoding="utf-8")
        res = self.pipe(ManualProvider(manual_dir)).process(s, force=True)
        self.assertEqual(("failed", 1), (res.status, res.attempts))

    def test_answer_position_bias_is_reported(self):
        specs = spec_for("QUICK_RESPONSE", 6)
        report = self.pipe(MockProvider(kb_by_id=kb_by_id())).run(specs)  # the mock always answers "1"
        self.assertEqual({"3 options": {"1": 6}}, report["answerPositions"])
        self.assertTrue(any("option 1 in 6 of 6" in w for w in report["batchWarnings"]))

    def test_export_prompts(self):
        specs = spec_for("SUMMARY_COMPREHENSION", 2)
        paths = self.pipe(MockProvider()).export_prompts(specs)
        self.assertEqual(2, len(paths))
        self.assertIn("# SYSTEM", paths[0].read_text(encoding="utf-8"))


class ConfigTest(unittest.TestCase):
    def test_defaults_file_and_overrides(self):
        with tempfile.TemporaryDirectory() as t:
            p = Path(t) / "c.toml"
            p.write_text('[generation]\nprovider = "manual"\nmanual_dir = "x"\nmax_regenerations = 1\n', encoding="utf-8")
            cfg = C.load(p, max_regenerations=3)
            self.assertEqual(("manual", 3), (cfg.provider, cfg.max_regenerations))
            p.write_text('[generation]\napi_key = "sk-nope"\n', encoding="utf-8")
            with self.assertRaises(C.ConfigError):
                C.load(p)
            p.write_text('[generation]\nmax_regenerations = 99\n', encoding="utf-8")
            with self.assertRaises(C.ConfigError):
                C.load(p)

    def test_example_config_loads(self):
        cfg = C.load(REPO / "tools/listening_ai/config/generation.example.toml")
        self.assertEqual("mock", cfg.provider)
        self.assertFalse(cfg.allow_paid_calls)

    def test_paid_provider_needs_permission_and_a_key(self):
        with tempfile.TemporaryDirectory() as t:
            cfg = C.Config(provider="anthropic", api_key_env="N3S_TEST_NO_SUCH_KEY", api_key_file=str(Path(t) / "none"))
            with self.assertRaises(C.ConfigError) as e:
                C.make_provider(cfg)
            self.assertIn("paid", str(e.exception))
            cfg.allow_paid_calls = True
            with self.assertRaises(C.ConfigError) as e:
                C.make_provider(cfg)
            self.assertIn("no API key", str(e.exception))

    def test_secret_file_must_be_private(self):
        with tempfile.TemporaryDirectory() as t:
            secret = Path(t) / "key"
            secret.write_text("sk-test\n", encoding="utf-8")
            os.chmod(secret, stat.S_IRUSR | stat.S_IWUSR | stat.S_IRGRP)
            cfg = C.Config(api_key_env="N3S_TEST_NO_SUCH_KEY", api_key_file=str(secret))
            with self.assertRaises(C.ConfigError):
                C.resolve_api_key(cfg)
            os.chmod(secret, stat.S_IRUSR | stat.S_IWUSR)
            key, source = C.resolve_api_key(cfg)
            self.assertEqual("sk-test", key)
            self.assertNotIn("sk-test", source)


class AnthropicProviderTest(unittest.TestCase):
    """Request shape and error mapping, with a fake client (no network)."""

    def setUp(self):
        try:
            import anthropic  # noqa: F401
            import httpx  # noqa: F401
        except ImportError:
            self.skipTest("anthropic SDK not installed")

    def provider(self, behaviour):
        from listening_gen.providers.anthropic_provider import AnthropicProvider

        calls = []

        class Messages:
            def create(self, **kw):
                calls.append(kw)
                return behaviour(kw)

        p = AnthropicProvider("claude-opus-5-5", 16000, "high", 300, client=SimpleNamespace(messages=Messages()))
        return p, calls

    def request(self):
        s = spec_for("QUICK_RESPONSE")[0]
        return GenerationRequest(s, render(s, kb_by_id()), api_schema())

    def response(self, text, stop="end_turn"):
        return SimpleNamespace(content=[SimpleNamespace(type="thinking", thinking=""), SimpleNamespace(type="text", text=text)],
                               stop_reason=stop, model="claude-opus-5-5", usage=SimpleNamespace(input_tokens=10, output_tokens=20), stop_details=None)

    def test_request_uses_structured_outputs_and_parses_text_blocks(self):
        content = {"lesson": {"id": "x"}}
        p, calls = self.provider(lambda kw: self.response(json.dumps(content)))
        res = p.generate(self.request())
        self.assertEqual(content, res.content)
        kw = calls[0]
        self.assertEqual("claude-opus-5-5", kw["model"])
        self.assertEqual("json_schema", kw["output_config"]["format"]["type"])
        self.assertEqual("high", kw["output_config"]["effort"])
        self.assertNotIn("thinking", kw)
        self.assertEqual("user", kw["messages"][0]["role"])
        self.assertEqual({"input_tokens": 10, "output_tokens": 20}, res.usage)

    def test_stop_reasons(self):
        p, _ = self.provider(lambda kw: self.response("", stop="refusal"))
        with self.assertRaises(FatalProviderError):
            p.generate(self.request())
        p, _ = self.provider(lambda kw: self.response('{"lesson": ', stop="max_tokens"))
        res = p.generate(self.request())
        self.assertIsNone(res.content)
        self.assertIn("max_tokens", res.problem)
        p, _ = self.provider(lambda kw: self.response("not json"))
        self.assertIn("invalid JSON", p.generate(self.request()).problem)

    def test_error_mapping(self):
        import anthropic
        import httpx

        req = httpx.Request("POST", "https://api.anthropic.com/v1/messages")

        def raising(exc):
            def f(kw):
                raise exc
            return f

        cases = [
            (anthropic.APIConnectionError(request=req), TransientProviderError),
            (anthropic.RateLimitError("slow down", response=httpx.Response(429, request=req, headers={"retry-after": "7"}), body=None), TransientProviderError),
            (anthropic.InternalServerError("boom", response=httpx.Response(529, request=req), body=None), TransientProviderError),
            (anthropic.BadRequestError("bad", response=httpx.Response(400, request=req), body=None), FatalProviderError),
            (anthropic.AuthenticationError("auth", response=httpx.Response(401, request=req), body=None), FatalProviderError),
        ]
        for exc, expected in cases:
            p, _ = self.provider(raising(exc))
            with self.subTest(exc=type(exc).__name__), self.assertRaises(expected) as ctx:
                p.generate(self.request())
            if isinstance(exc, anthropic.RateLimitError):
                self.assertEqual(7.0, ctx.exception.retry_after)


class BatchB001Test(unittest.TestCase):
    """The 25 trial drafts written by Claude Code (manual provider input)."""

    @classmethod
    def setUpClass(cls):
        cls.specs = [GenerationSpec.from_dict(d) for d in json.loads((DRAFTS / "specs.json").read_text(encoding="utf-8"))]
        cls.contents = {s.specId: json.loads((DRAFTS / f"{s.specId}.json").read_text(encoding="utf-8")) for s in cls.specs}

    def test_five_per_type(self):
        self.assertEqual(25, len(self.specs))
        for qt in QUESTION_TYPES:
            self.assertEqual(5, sum(s.questionType == qt for s in self.specs), qt)

    def test_specs_are_reproducible_from_the_seed(self):
        used, again = set(), []
        for qt in QUESTION_TYPES:
            again += plan(qt, 3, 5, 20261210, kb(), batch="b001", used=used)
        self.assertEqual([s.to_dict() for s in self.specs], [s.to_dict() for s in again])

    def test_every_draft_passes_the_checks(self):
        by = kb_by_id()
        for s in self.specs:
            errors, _ = quality.check(self.contents[s.specId], s, by, "AI_GENERATED")
            self.assertEqual([], errors, s.specId)

    def test_drafts_convert_to_a_valid_stage2_pack_that_is_not_approved(self):
        pack = pack_from_drafts(list(self.contents.values()), "draft-check-b001", "check")
        self.assertEqual([], schema_issues(pack))
        self.assertEqual([], rule_issues(pack))
        self.assertTrue(all(lesson["review"]["status"] == "AI_GENERATED" for lesson in pack["lessons"]))
        self.assertTrue(all("reviewedBy" not in lesson["review"] for lesson in pack["lessons"]))

    def test_answer_positions_are_balanced(self):
        from collections import Counter
        for n in (3, 4):
            c = Counter(q["correctOptionId"] for q in (d["lesson"]["questions"][0] for d in self.contents.values()) if len(q["options"]) == n)
            total = sum(c.values())
            self.assertLessEqual(max(c.values()), total / 2, (n, c))
            self.assertEqual(n, len(c), (n, c))

    def test_drafts_are_not_in_the_app(self):
        app = REPO / "app/src"
        hits = [p for p in app.rglob("*.json") if "n3l-task-b001" in p.read_text(encoding="utf-8", errors="ignore")]
        self.assertEqual([], hits)


if __name__ == "__main__":
    unittest.main()
