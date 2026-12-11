"""Audio for a whole approved export (local-content/listening-approved/<batch>.json).

Output directory (default local-content/listening-audio/<batch>/, git-ignored):
  audio/<lessonId>.opus     encoded lesson audio (Android)
  wav/<lessonId>.wav        assembled 24 kHz mono master (for listening checks)
  lessons/<lessonId>.json   the stage-2 pack lesson: audio entry, line / chunk / option / prompt ranges
  manifest/<lessonId>.json  voices, timeline, cache keys, engine, checks
  pack.json                 a pack of the lessons without audio ERROR, validated against the pack schema
  audio-report.{json,md}    per-lesson findings, what a person must listen to, credits and license

Only lessons of an approved export are read, and each one's content must still match its approval hash.
"""
from __future__ import annotations

import json
import sys
from dataclasses import asdict
from pathlib import Path

from .build import ERROR, INFO, REVIEW, LessonBuilder
from .cache import AudioCache
from .voices import VoiceConfig

REPO = Path(__file__).resolve().parents[3]
APPROVED_FORMAT = "n3sensei-listening-approved"
MOCK_NOTE = "MOCK AUDIO: synthetic tones, NOT speech. For pipeline tests only; never release."


def _write(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


def load_approved(path: Path) -> dict:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if data.get("format") != APPROVED_FORMAT:
        raise ValueError(f"{path} is not an approved export ({APPROVED_FORMAT}): only APPROVED lessons get audio")
    return data


def run(approved: dict, provider, cfg: VoiceConfig, out_dir: Path, cache_dir: Path, fmt: str = "opus",
        pack_id: str | None = None, asr=None, only: set[str] | None = None) -> dict:
    out_dir = Path(out_dir)
    cache = AudioCache(provider, cache_dir)
    builder = LessonBuilder(cache, cfg, asr, fmt)
    results = []
    for item in approved["lessons"]:
        if only and item["lessonId"] not in only:
            continue
        res = builder.build(item, out_dir)
        results.append(res)
        if res.pack_lesson:
            _write(out_dir / "lessons" / f"{res.lessonId}.json", res.pack_lesson)
        _write(out_dir / "manifest" / f"{res.lessonId}.json", {
            "lessonId": res.lessonId, "provider": provider.name, "engine": provider.fingerprint(), "voices": res.voices,
            "files": res.files, "metrics": res.metrics,
            "timeline": [{k: v for k, v in asdict(s).items() if k != "units"} for s in res.segments],
            "findings": [asdict(f) for f in res.findings],
        })
    used_voices = sorted({v for r in results for v in r.voices.values()})
    credits = sorted({cfg.voices[v].params.get("credit") for v in used_voices if cfg.voices[v].params.get("credit")}) if provider.name == "voicevox" else []
    is_mock = provider.name == "mock"
    pack = None
    ok = [r for r in results if r.ok]
    if ok:
        pid = pack_id or f"audio-check-{approved.get('batch', 'batch')}" + ("-mock" if is_mock else "")
        pack = {
            "format": "n3sensei-listening-pack", "formatVersion": 1,
            "pack": {"id": pid, "title": f"Bài nghe {approved.get('batch', '')}" + (" (audio mock)" if is_mock else ""), "jlptLevel": "N3",
                     "contentVersion": 1,
                     "license": {"text": MOCK_NOTE if is_mock else "Text: N3 Sensei (AI-assisted, human-approved). Audio: " + (", ".join(credits) or provider.name), "verified": False},
                     "aiGenerated": True,
                     "generator": {"tts": {"provider": provider.name, "engine": provider.fingerprint(), "voices": used_voices, "credits": credits}}},
            "lessons": [r.pack_lesson for r in ok],
        }
        _write(out_dir / "pack.json", pack)
    report = report_data(approved, provider, results, credits, is_mock, pack, out_dir)
    _write(out_dir / "audio-report.json", report)
    (out_dir / "audio-report.md").write_text(report_markdown(report), encoding="utf-8")
    return report


def report_data(approved, provider, results, credits, is_mock, pack, out_dir) -> dict:
    schema_issues = []
    if pack:
        sys.path.insert(0, str(REPO / "tools/content/listening"))
        from pack_schema import rule_issues, schema_issues as si

        schema_issues = si(pack) + rule_issues(pack)
    return {
        "batch": approved.get("batch"), "provider": provider.name, "engine": provider.fingerprint(),
        "mock": is_mock, "note": MOCK_NOTE if is_mock else None, "credits": credits,
        "counts": {"lessons": len(results), "ok": sum(r.ok for r in results),
                   "withErrors": sum(any(f.severity == ERROR for f in r.findings) for r in results),
                   "toListen": sum(any(f.severity == REVIEW for f in r.findings) for r in results)},
        "packSchemaIssues": schema_issues,
        "lessons": [{"lessonId": r.lessonId, "ok": r.ok, "voices": r.voices, "metrics": r.metrics, "file": r.files.get("audio"),
                     "findings": [asdict(f) for f in r.findings]} for r in results],
    }


def report_markdown(rep: dict) -> str:
    c = rep["counts"]
    lines = [f"# Báo cáo audio — batch {rep['batch']}", ""]
    if rep["mock"]:
        lines += [f"> **{rep['note']}**", ""]
    lines += [f"Engine: `{rep['provider']}` {json.dumps(rep['engine'], ensure_ascii=False)}",
              f"Bài: {c['lessons']} · dùng được: {c['ok']} · có lỗi: {c['withErrors']} · cần người nghe kiểm: {c['toListen']}",
              f"Gói kiểm tra theo schema: {len(rep['packSchemaIssues'])} lỗi", ""]
    if rep["credits"]:
        lines += ["Credit phải ghi trong app: " + ", ".join(rep["credits"]), ""]
    for les in rep["lessons"]:
        m = les["metrics"]
        lines.append(f"## {les['lessonId']} — {'OK' if les['ok'] else 'KHÔNG DÙNG'}")
        lines.append(f"- File: {les['file']} · {m.get('durationMs', 0) / 1000:.1f} s · loudness {m.get('loudnessLufs')} LUFS · peak {m.get('peakDbfs')} dBFS")
        lines.append(f"- Giọng: " + ", ".join(f"{k}→{v}" for k, v in les["voices"].items()))
        by = {ERROR: [], REVIEW: [], INFO: []}
        for f in les["findings"]:
            by[f["severity"]].append(f)
        for sev, label in ((ERROR, "Lỗi"), (REVIEW, "Cần nghe kiểm"), (INFO, "Ghi chú")):
            for f in by[sev][:20]:
                lines.append(f"- {label} {f['code']} @ {f['where']}: {f['message']}")
            if len(by[sev]) > 20:
                lines.append(f"- … và {len(by[sev]) - 20} mục {label.lower()} khác")
        lines.append("")
    return "\n".join(lines)
