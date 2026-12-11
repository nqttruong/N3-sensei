"""Knowledge Base access for the generation pipeline (records as dicts)."""
from __future__ import annotations

from pathlib import Path


def load_records(kb_path: str | Path | None = None) -> list[dict]:
    """Records of a built knowledge_base.json, or of an in-memory build of the repository's data."""
    from listening_kb import build as B

    if kb_path:
        return B.load_kb(Path(kb_path))["records"]
    result = B.build()
    if not result.ok:
        raise RuntimeError("knowledge base has validation errors: " + "; ".join(result.findings.errors[:5]))
    return [r.to_dict() for r in result.records]
