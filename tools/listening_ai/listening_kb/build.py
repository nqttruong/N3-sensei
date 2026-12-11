"""Build of the Knowledge Base: extract → normalize → deduplicate → link → validate → write.

Inputs are only read. Output (default local-content/listening-kb/, not committed because it embeds
third-party data whose reuse is not verified):
- knowledge_base.json: sources and records (format n3sensei-listening-kb v1), sorted, no timestamp,
  so the same inputs always give the same bytes;
- report.json and report.md: counts, rights, warnings, and the data still missing.
"""
from __future__ import annotations

import hashlib
import json
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path

from . import curated, extract, importers
from . import normalize as N
from .dedupe import dedupe
from .records import KB_FORMAT, KB_FORMAT_VERSION, LEVELS, Record
from .sources import Registry
from .validate import Findings, validate

REPO = extract.REPO
DEFAULT_OUT = REPO / "local-content/listening-kb"
DEFAULT_KANJIDIC = REPO / "local-content/n2-kanji/kanjidic2.xml.gz"
DEFAULT_IMPORTS = REPO / "local-content/listening-kb/imports"


@dataclass
class BuildResult:
    records: list[Record]
    registry: Registry
    findings: Findings
    report: dict
    inputs: dict[str, str] = field(default_factory=dict)

    @property
    def ok(self) -> bool:
        return not self.findings.errors


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _rel(path: Path) -> str:
    try:
        return str(path.resolve().relative_to(REPO))
    except ValueError:
        return path.name


def _link_topics(records: list[Record]) -> dict[str, list[str]]:
    """topic.metadata.keyVocabularyIds from keyVocabulary words; returns words found nowhere."""
    vocab_by_key: dict[str, list[str]] = {}
    for r in records:
        if r.kind == "vocabulary":
            vocab_by_key.setdefault(N.key(r.text), []).append(r.id)
    missing: dict[str, list[str]] = {}
    for r in records:
        if r.kind != "topic":
            continue
        ids, absent = [], []
        for word in r.metadata.get("keyVocabulary", []):
            hits = vocab_by_key.get(N.key(word))
            if hits:
                ids.extend(h for h in hits if h not in ids)
            else:
                absent.append(word)
        r.metadata["keyVocabularyIds"] = ids
        if absent:
            missing[r.id] = absent
    return missing


def build(
    packs_dir: Path = extract.APP_PACKS,
    kanjidic: Path | None = DEFAULT_KANJIDIC,
    imports: list[Path] | None = None,
    curated_dir: Path = curated.CURATED_DIR,
) -> BuildResult:
    registry = Registry()
    inputs: dict[str, str] = {}
    records: list[Record] = []

    for p in sorted(packs_dir.glob("*.json")):
        inputs[_rel(p)] = _sha256(p)
    records += extract.extract_app_packs(registry, packs_dir)

    for p in sorted(curated_dir.glob("*.json")):
        inputs[_rel(p)] = _sha256(p)
    records += curated.load_all(registry, curated_dir)

    if kanjidic is not None and kanjidic.exists():
        inputs[_rel(kanjidic)] = _sha256(kanjidic)
        records += extract.extract_kanjidic(kanjidic, registry)

    import_warnings: list[str] = []
    for manifest in imports or []:
        inputs[_rel(manifest)] = _sha256(manifest)
        recs, warns = importers.load_manifest(manifest, registry)
        records += recs
        import_warnings += [f"{manifest.name}: {w}" for w in warns]

    extracted = len(records)
    merged, removed = dedupe(records, usable=registry.usable)
    for r in merged:
        r.metadata["usableForGeneration"] = any(registry.usable(s["sourceId"]) for s in r.sources)
    missing_topic_words = _link_topics(merged)

    findings = validate(merged, set(registry.sources))
    findings.warnings += import_warnings
    report = _report(merged, registry, findings, extracted, removed, missing_topic_words, kanjidic)
    return BuildResult(merged, registry, findings, report, inputs)


def _source_group(source_id: str) -> str:
    """The per-card sources of the N3 grammar pack are counted as two groups."""
    for prefix in ("n3pdf-g-", "vnjp-np-"):
        if source_id.startswith(prefix):
            return prefix + "*"
    return source_id


def _report(records, registry, findings, extracted, removed, missing_topic_words, kanjidic) -> dict:
    by_kind = Counter(r.kind for r in records)
    by_kind_level = Counter(f"{r.kind}:{r.level or 'unknown'}" for r in records)
    usable_by_kind = Counter(r.kind for r in records if r.metadata.get("usableForGeneration"))
    by_source = Counter(_source_group(s["sourceId"]) for r in records for s in r.sources)

    def count(kind: str, level: str) -> int:
        return by_kind_level.get(f"{kind}:{level}", 0)

    missing = []
    for kind in ("vocabulary", "grammar"):
        for level in ("N5", "N4"):
            if count(kind, level) == 0:
                missing.append(f"{kind} {level}: không có dữ liệu trong repository (cần nguồn có quyền dùng, nhập qua importers)")
    if count("vocabulary", "N3") and not any(
        r.kind == "vocabulary" and r.level == "N3" and r.metadata.get("usableForGeneration") for r in records
    ):
        missing.append("vocabulary N3: chỉ có từ nguồn chưa xác minh quyền (Mimikara)")
    if not any(r.kind == "kanji" and r.level in ("N5", "N4") for r in records):
        missing.append("kanji N5/N4: không có (KANJIDIC2 cục bộ không có hoặc bị tắt)")
    missing += [
        "trọng âm (pitch accent): không có nguồn; các cặp trọng âm trong confusable chỉ mô tả",
        "tần suất từ trong văn nói: không có nguồn",
        "từ vựng theo chủ đề có nhãn chủ đề: chỉ có keyVocabulary của 7 chủ đề biên soạn",
        "câu hội thoại thật có audio (corpus nghe): không có",
    ]
    return {
        "format": KB_FORMAT,
        "formatVersion": KB_FORMAT_VERSION,
        "note": "Cấp độ là ƯỚC LƯỢNG (level.official luôn false). JLPT không công bố danh sách từ vựng/ngữ pháp chính thức từ 2010.",
        "records": len(records),
        "extractedBeforeDedupe": extracted,
        "mergedDuplicates": removed,
        "byKind": dict(sorted(by_kind.items())),
        "byKindAndLevel": dict(sorted(by_kind_level.items())),
        "usableForGenerationByKind": dict(sorted(usable_by_kind.items())),
        "recordsPerSource": dict(sorted(by_source.items())),
        "sources": [registry.sources[k].to_dict() for k in sorted(registry.sources)],
        "unclassifiedSources": sorted(registry.unclassified),
        "kanjidic2": "used" if kanjidic is not None and kanjidic.exists() else "not used (file absent or disabled)",
        "topicWordsNotInKb": missing_topic_words,
        "errors": findings.errors,
        "warningsCount": len(findings.warnings),
        "warningsByType": dict(sorted(Counter(w.split(": ", 1)[1] if ": " in w else w for w in findings.warnings).most_common(20))),
        "warningsSample": findings.warnings[:50],
        "missingData": missing,
    }


def report_markdown(report: dict) -> str:
    lines = [
        "# Knowledge Base nghe — báo cáo build",
        "",
        f"> {report['note']}",
        "",
        f"- Bản ghi: **{report['records']}** (trước khi gộp trùng: {report['extractedBeforeDedupe']}, đã gộp: {report['mergedDuplicates']})",
        f"- KANJIDIC2: {report['kanjidic2']}",
        f"- Lỗi: {len(report['errors'])} · Cảnh báo: {report['warningsCount']}",
        "",
        "## Theo loại và cấp ước lượng",
        "",
        "| Loại | " + " | ".join(LEVELS) + " | không rõ | dùng được để sinh bài |",
        "|---|" + "---|" * (len(LEVELS) + 2),
    ]
    for kind in sorted(report["byKind"]):
        cells = [str(report["byKindAndLevel"].get(f"{kind}:{lv}", 0)) for lv in LEVELS]
        cells.append(str(report["byKindAndLevel"].get(f"{kind}:unknown", 0)))
        cells.append(str(report["usableForGenerationByKind"].get(kind, 0)))
        lines.append(f"| {kind} | " + " | ".join(cells) + " |")
    lines += ["", "## Nguồn", "", "| Nguồn | Quyền | Dùng để sinh bài | Bản ghi |", "|---|---|---|---|"]
    seen = set()
    for s in report["sources"]:
        group = _source_group(s["id"])
        if group in seen:
            continue
        seen.add(group)
        lines.append(f"| {group} | {s['rights']} | {'có' if s['usableForGeneration'] else 'không'} | {report['recordsPerSource'].get(group, 0)} |")
    lines += ["", "(Các nguồn con `n3pdf-g-*` và `vnjp-np-*` của ngữ pháp N3 được gộp lại ở bảng trên.)", ""]
    lines += ["## Dữ liệu còn thiếu", ""] + [f"- {m}" for m in report["missingData"]]
    if report["topicWordsNotInKb"]:
        lines += ["", "## Từ then chốt của chủ đề chưa có trong KB", ""]
        lines += [f"- {k}: {', '.join(v)}" for k, v in sorted(report["topicWordsNotInKb"].items())]
    if report["errors"]:
        lines += ["", "## Lỗi", ""] + [f"- {e}" for e in report["errors"]]
    lines += ["", "## Cảnh báo (theo loại)", ""] + [f"- {k}: {v}" for k, v in report["warningsByType"].items()]
    return "\n".join(lines) + "\n"


def write(result: BuildResult, out_dir: Path) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    kb = {
        "format": KB_FORMAT,
        "formatVersion": KB_FORMAT_VERSION,
        "note": result.report["note"],
        "inputs": dict(sorted(result.inputs.items())),
        "sources": [result.registry.sources[k].to_dict() for k in sorted(result.registry.sources)],
        "records": [r.to_dict() for r in result.records],
    }
    (out_dir / "knowledge_base.json").write_text(json.dumps(kb, ensure_ascii=False, indent=1, sort_keys=False) + "\n", encoding="utf-8")
    (out_dir / "report.json").write_text(json.dumps(result.report, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    (out_dir / "report.md").write_text(report_markdown(result.report), encoding="utf-8")


def load_kb(path: Path) -> dict:
    """Reads a written knowledge_base.json (for the generation pipeline)."""
    data = json.loads(path.read_text(encoding="utf-8"))
    if data.get("format") != KB_FORMAT or data.get("formatVersion") != KB_FORMAT_VERSION:
        raise ValueError(f"{path}: not a {KB_FORMAT} v{KB_FORMAT_VERSION} file")
    return data
