"""Shared test helpers: import path, a tiny content pack, file hashing."""
import hashlib
import json
import sys
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))

REPO = TOOLS.parents[1]


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def tiny_pack(level="N3", pack_id="tiny-pack", source_id="n3sensei-illustration-source") -> dict:
    """A minimal content pack in the app's format: 2 words (one in katakana), 1 grammar point, 1 kanji."""
    return {
        "format": "n3sensei-content-pack", "formatVersion": 1,
        "pack": {"id": pack_id, "title": "Tiny", "version": 1, "jlptLevel": level, "defaultSourceId": source_id},
        "sources": [{"id": source_id, "name": "Tiny source", "license": "test", "licenseVerified": False}],
        "examples": [
            {"id": "ex1", "japanese": "日本で働いた経験があります。", "furigana": "{日本|にほん}で{働|はたら}いた{経験|けいけん}があります。", "translationVi": "Tôi có kinh nghiệm làm việc ở Nhật."},
            {"id": "ex2", "japanese": "注意", "furigana": "{注意|ちゅうい}", "translationVi": "Chú ý", "origin": {"reading": "ちゅうい"}},
            {"id": "ex3", "japanese": "死亡", "furigana": "{死亡|しぼう}", "translationVi": "Tử vong"},
        ],
        "lessons": [{
            "id": "l1", "number": 1, "title": "L1",
            "vocabulary": [
                {"id": "v1", "expression": "経験", "reading": "けいけん", "meaningVi": "kinh nghiệm", "tags": ["topic:work"], "examples": ["ex1"]},
                {"id": "v2", "expression": "コピー", "reading": "コピー", "meaningVi": "bản sao", "examples": []},
            ],
            "grammar": [{"id": "g1", "pattern": "～ことにしている", "structure": "Vる＋ことにしている", "meaningVi": "có thói quen", "examples": ["ex1"]}],
            "kanji": [{"id": "k1", "character": "意", "onReadings": ["イ"], "kunReadings": [], "hanViet": "Ý", "meaningVi": "ý", "strokeCount": 13, "examples": ["ex2", "ex3"]}],
        }],
    }


def write_pack(directory: Path, pack: dict, name="tiny.json") -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    path = directory / name
    path.write_text(json.dumps(pack, ensure_ascii=False), encoding="utf-8")
    return path
