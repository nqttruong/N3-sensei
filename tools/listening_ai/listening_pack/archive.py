"""Listening content pack archive (.n3lpack): the file the Android app imports.

  manifest.json   first entry: format, archiveVersion, packFormatVersion, packId, contentVersion,
                  production, files[] = {path, bytes, sha256} of every other entry
  pack.json       docs/listening/listening-pack.schema.json
  audio/*         lesson audio (Opus / M4A ...)
  images/*        pictures, when a lesson has them

Production packs (the default) contain only APPROVED lessons with a named reviewer and real-voice audio
(the audio stage's report says mock: false). `test_only=True` makes a test pack: mock audio and
unreviewed lessons are allowed, every lesson's review becomes IN_REVIEW (a test pack never claims an
approval) and the manifest says production: false, which release builds refuse.

The zip is reproducible: entries in a fixed order, fixed timestamps and permissions, so the same input
gives the same bytes (and the same checksum).
"""
from __future__ import annotations

import copy
import hashlib
import json
import sys
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(REPO / "tools/content/listening"))

from pack_schema import FORMAT, FORMAT_VERSION, rule_issues, schema_issues  # noqa: E402

ARCHIVE_FORMAT = "n3sensei-listening-archive"
ARCHIVE_VERSION = 1
ARCHIVE_SCHEMA = REPO / "docs/listening/listening-archive.schema.json"
SUFFIX = ".n3lpack"
ZIP_DATE = (1980, 1, 1, 0, 0, 0)
MAX_FILE_BYTES = 64 * 1024 * 1024  # the app refuses bigger entries


class PackError(Exception):
    def __init__(self, problems: list[str]):
        super().__init__("; ".join(problems[:10]) + (f" (+{len(problems) - 10})" if len(problems) > 10 else ""))
        self.problems = problems


@dataclass
class PackSpec:
    pack_id: str
    title: str
    content_version: int
    license_text: str
    license_verified: bool = False
    description: str | None = None
    jlpt_level: str = "N3"
    ai_generated: bool = True


@dataclass
class Built:
    path: Path
    manifest: dict
    pack: dict
    sha256: str
    warnings: list[str] = field(default_factory=list)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def canonical(obj) -> bytes:
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def lesson_fingerprint(lesson: dict) -> str:
    """What the learner sees or hears (review and order excluded): a change needs a new revision."""
    les = {k: v for k, v in lesson.items() if k not in ("review", "revision")}
    return sha256_bytes(canonical(les))


def collect(audio_dirs: list[Path]) -> tuple[list[dict], dict[str, Path], list[str], bool]:
    """Lessons, audio file paths and the TTS provenance from audio-stage outputs (audio.py build)."""
    lessons, files, problems, mock = [], {}, [], False
    for d in audio_dirs:
        d = Path(d)
        report = d / "audio-report.json"
        if not report.exists():
            problems.append(f"{d}: no audio-report.json (not an audio.py output)")
            continue
        rep = json.loads(report.read_text(encoding="utf-8"))
        mock = mock or bool(rep.get("mock"))
        for p in sorted((d / "lessons").glob("*.json")):
            lesson = json.loads(p.read_text(encoding="utf-8"))
            lessons.append(lesson)
            for a in lesson.get("audio", []):
                files[a["path"]] = d / a["path"]
            for im in lesson.get("images", []):
                files[im["path"]] = d / im["path"]
    return lessons, files, problems, mock


def check_previous(lessons: list[dict], previous: dict, content_version: int) -> list[str]:
    """Stable ids and revisions against the previous version of the same pack."""
    out = []
    if content_version <= previous["pack"]["contentVersion"]:
        out.append(f"contentVersion {content_version} must be greater than the previous {previous['pack']['contentVersion']}")
    now = {les["id"]: les for les in lessons}
    for old in previous["lessons"]:
        new = now.get(old["id"])
        if new is None:
            out.append(f"lesson {old['id']} of the previous version is missing (ids are stable: keep it, or remove it on purpose with --allow-removal)")
            continue
        if lesson_fingerprint(new) != lesson_fingerprint(old) and new["revision"] <= old["revision"]:
            out.append(f"lesson {old['id']} changed but its revision is still {new['revision']}")
        old_q = {q["id"] for q in old["questions"]}
        new_q = {q["id"] for q in new["questions"]}
        if old_q - new_q:
            out.append(f"lesson {old['id']}: question ids {sorted(old_q - new_q)} disappeared (question ids are stable)")
    return out


def read_archive(path: Path) -> tuple[dict, dict]:
    """(manifest, pack) of an existing archive, after checking every listed file."""
    with zipfile.ZipFile(path) as z:
        manifest = json.loads(z.read("manifest.json"))
        for f in manifest["files"]:
            data = z.read(f["path"])
            if len(data) != f["bytes"] or sha256_bytes(data) != f["sha256"]:
                raise PackError([f"{path}: {f['path']} does not match its manifest entry"])
        return manifest, json.loads(z.read("pack.json"))


def build(spec: PackSpec, audio_dirs: list[Path], out_dir: Path, test_only: bool = False,
          previous: Path | None = None, allow_removal: bool = False, generator: dict | None = None,
          reviewers: dict | None = None, qa_practice: bool = False, id_suffix: str | None = None) -> Built:
    """reviewers: id -> Reviewer (default: local-content/listening-reviewers.json). A production pack only takes
    lessons approved by a registered reviewer who may approve: the review fields come from the approved export,
    which is a plain file, so a name alone (or a test export) must not be enough."""
    lessons, files, problems, mock = collect(audio_dirs)
    if not test_only and reviewers is None:
        from listening_review.states import load_reviewers
        reviewers = load_reviewers()
    warnings: list[str] = []
    if not lessons and not problems:
        problems.append("no lessons")
    seen = set()
    for les in lessons:
        if les["id"] in seen:
            problems.append(f"lesson {les['id']} appears twice")
        seen.add(les["id"])
    if mock and not test_only:
        problems.append("audio is MOCK (synthetic tones, not speech): only a --test-only pack may contain it")
    if qa_practice and not test_only:
        problems.append("--qa-practice adds unreviewed practice items: only a --test-only pack may have them")
    if id_suffix and not test_only:
        problems.append("--id-suffix renames lessons (their history would not follow): only a --test-only pack may use it")
    # JLPT lessons by type, then practice lessons (no questionType) by their kind.
    lessons = copy.deepcopy(sorted(lessons, key=lambda les: (les.get("questionType") or "~" + les.get("practice", ""), les["id"])))
    if qa_practice and test_only:
        for les in lessons:
            add_qa_practice(les)
    if id_suffix and test_only:
        suffix_ids(lessons, id_suffix)
    for les in lessons:
        review = les.get("review", {})
        if test_only:
            les["review"] = {"status": "IN_REVIEW"}
        elif review.get("status") != "APPROVED" or not review.get("reviewedBy") or not review.get("approvedAt"):
            problems.append(f"lesson {les['id']} is not APPROVED by a named reviewer (status {review.get('status')})")
        else:
            who = reviewers.get(review["reviewedBy"]) if reviewers else None
            if who is None or not who.canApprove:
                problems.append(f"lesson {les['id']}: approver {review['reviewedBy']!r} is not a registered reviewer allowed to approve "
                                f"(local-content/listening-reviewers.json)")
    # Files: present, matching what pack.json declares, small enough.
    blobs: dict[str, bytes] = {}
    for les in lessons:
        for entry in les.get("audio", []) + les.get("images", []):
            src = files.get(entry["path"])
            if src is None or not src.exists():
                problems.append(f"{les['id']}: {entry['path']} not found")
                continue
            data = src.read_bytes()
            if len(data) > MAX_FILE_BYTES:
                problems.append(f"{entry['path']}: {len(data)} bytes, over the {MAX_FILE_BYTES} limit")
            if sha256_bytes(data) != entry["sha256"] or ("bytes" in entry and len(data) != entry["bytes"]):
                problems.append(f"{entry['path']}: file differs from the lesson's sha256/bytes")
            if entry["path"] in blobs and blobs[entry["path"]] != data:
                problems.append(f"{entry['path']}: two different files under one path")
            blobs[entry["path"]] = data
    pack_info = {"id": spec.pack_id, "title": spec.title + (" (thử nghiệm)" if test_only and "thử nghiệm" not in spec.title else ""),
                 "jlptLevel": spec.jlpt_level, "contentVersion": spec.content_version,
                 "license": {"text": spec.license_text, "verified": spec.license_verified}, "aiGenerated": spec.ai_generated}
    if spec.description:
        pack_info["description"] = spec.description
    if generator:
        pack_info["generator"] = generator
    pack = {"format": FORMAT, "formatVersion": FORMAT_VERSION, "pack": pack_info, "lessons": lessons}
    problems += [f"pack.json {p}" for p in schema_issues(pack) + rule_issues(pack)]
    if previous is not None:
        prev_manifest, prev_pack = read_archive(Path(previous))
        if prev_pack["pack"]["id"] != spec.pack_id:
            problems.append(f"--previous is pack {prev_pack['pack']['id']}, not {spec.pack_id}")
        else:
            found = check_previous(lessons, prev_pack, spec.content_version)
            removed = [p for p in found if "is missing" in p]
            if allow_removal:
                warnings += removed
                found = [p for p in found if p not in removed]
            problems += found
    if problems:
        raise PackError(problems)

    pack_bytes = (json.dumps(pack, ensure_ascii=False, indent=1) + "\n").encode("utf-8")
    entries = [("pack.json", pack_bytes)] + sorted(blobs.items())
    manifest = {
        "format": ARCHIVE_FORMAT, "archiveVersion": ARCHIVE_VERSION, "packFormatVersion": FORMAT_VERSION,
        "packId": spec.pack_id, "contentVersion": spec.content_version, "production": not test_only,
        "createdBy": "tools/listening_ai/pack.py",
        "files": [{"path": p, "bytes": len(b), "sha256": sha256_bytes(b)} for p, b in entries],
    }
    issues = manifest_issues(manifest)
    if issues:
        raise PackError(issues)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    out = out_dir / f"{spec.pack_id}-v{spec.content_version}{SUFFIX}"
    write_zip(out, [("manifest.json", (json.dumps(manifest, ensure_ascii=False, indent=1) + "\n").encode("utf-8"))] + entries)
    return Built(out, manifest, pack, sha256_bytes(out.read_bytes()), warnings)


def write_zip(path: Path, entries: list[tuple[str, bytes]]) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    with zipfile.ZipFile(tmp, "w") as z:
        for name, data in entries:
            info = zipfile.ZipInfo(name, ZIP_DATE)
            info.external_attr = 0o644 << 16
            # Audio and pictures are compressed already: stored. JSON: deflated.
            info.compress_type = zipfile.ZIP_DEFLATED if name.endswith(".json") else zipfile.ZIP_STORED
            z.writestr(info, data, compresslevel=9 if name.endswith(".json") else None)
    tmp.replace(path)


def suffix_ids(lessons: list[dict], suffix: str) -> None:
    """Test packs only: lesson and question ids + suffix (and the references to them), so a test pack built from
    the same drafts as another one installed on the device (a mock-audio sample) does not collide with it: the app
    refuses a pack whose ids belong to another pack."""
    renamed = {les["id"]: les["id"] + suffix for les in lessons}
    for les in lessons:
        les["id"] = renamed[les["id"]]
        for q in les.get("questions", []):
            q["id"] = q["id"] + suffix
        for d in les.get("dictations", []):
            if d.get("similarLessonId") in renamed:
                d["similarLessonId"] = renamed[d["similarLessonId"]]
        for c in les.get("chunkDrills", []):
            t = c.get("transfer") or {}
            if t.get("lessonId") in renamed:
                t["lessonId"] = renamed[t["lessonId"]]


def add_qa_practice(lesson: dict) -> None:
    """QA only (test packs): a dictation item for every line with audio and a Chunk Listening drill for every line
    whose chunks all have audio, with nothing but the ids (no words, relations, questions or new sentence), so the
    Dictation and Chunk Listening screens can be tried with the lesson's real audio. Never in a production pack:
    these items were not written or reviewed by anyone."""
    utts = lesson.get("utterances", [])
    if not lesson.get("dictations"):
        lesson["dictations"] = [{"id": f"qa-d{i}", "utteranceIndex": i} for i, u in enumerate(utts) if u.get("audio")]
    if not lesson.get("chunkDrills"):
        lesson["chunkDrills"] = [{"id": f"qa-c{i}", "utteranceIndex": i} for i, u in enumerate(utts)
                                 if u.get("audio") and len(u.get("chunks", [])) >= 2 and all(c.get("audio") for c in u["chunks"])]
    for key in ("dictations", "chunkDrills"):
        if not lesson[key]:
            del lesson[key]


def manifest_issues(manifest: dict) -> list[str]:
    import jsonschema

    schema = json.loads(ARCHIVE_SCHEMA.read_text(encoding="utf-8"))
    out = [f"manifest {'/'.join(map(str, e.absolute_path))}: {e.message}" for e in jsonschema.Draft202012Validator(schema).iter_errors(manifest)]
    paths = [f["path"] for f in manifest.get("files", [])]
    if len(paths) != len(set(paths)):
        out.append("manifest: a path is listed twice")
    if "pack.json" not in paths:
        out.append("manifest: pack.json is not listed")
    return out


def verify(path: Path, production: bool = True) -> list[str]:
    """What the app checks, from the Python side (same rules): for CI and before publishing a pack."""
    problems = []
    try:
        z = zipfile.ZipFile(path)
    except (zipfile.BadZipFile, OSError) as e:
        return [f"not a zip: {e}"]
    with z:
        names = [i.filename for i in z.infolist() if not i.is_dir()]
        if not names or names[0] != "manifest.json":
            problems.append("manifest.json must be the first entry")
        if len(names) != len(set(names)):
            problems.append("an entry name repeats")
        try:
            manifest = json.loads(z.read("manifest.json"))
        except (KeyError, ValueError) as e:
            return problems + [f"manifest.json unreadable: {e}"]
        problems += manifest_issues(manifest)
        listed = {f["path"]: f for f in manifest.get("files", [])}
        for n in names:
            if n != "manifest.json" and n not in listed:
                problems.append(f"{n}: in the zip but not in the manifest")
        for p, f in listed.items():
            if p not in names:
                problems.append(f"{p}: listed but missing")
                continue
            data = z.read(p)
            if len(data) != f["bytes"] or sha256_bytes(data) != f["sha256"]:
                problems.append(f"{p}: size or sha256 differs from the manifest")
        if production and not manifest.get("production"):
            problems.append("not a production pack (production: false)")
        if "pack.json" in names:
            pack = json.loads(z.read("pack.json"))
            problems += [f"pack.json {p}" for p in schema_issues(pack) + rule_issues(pack)]
            if pack.get("pack", {}).get("id") != manifest.get("packId") or pack.get("pack", {}).get("contentVersion") != manifest.get("contentVersion"):
                problems.append("manifest packId/contentVersion differ from pack.json")
            for les in pack.get("lessons", []):
                for a in les.get("audio", []):
                    if a["path"] not in listed or listed[a["path"]]["sha256"] != a["sha256"]:
                        problems.append(f"{les['id']}: audio {a['path']} missing or different")
                if production and les.get("review", {}).get("status") != "APPROVED":
                    problems.append(f"{les['id']}: not APPROVED")
    return problems
