"""Review states, allowed transitions, and the append-only approval ledger.

States:
- DRAFT          imported or revised content, not validated yet;
- VALIDATING     being validated, or passed both automatic layers and waiting for a person's sign-off
                 (`stage` says which); never production content;
- NEEDS_REVIEW   a check or the AI reviewer raised something a person must decide;
- APPROVED       signed off by a registered reviewer, for the exact content hash approved;
- REJECTED       failed a rule, or rejected by a person.

Only a PERSON moves content to APPROVED (D6): the automatic layers can at most leave it VALIDATING.
Every change is one line in ledger.jsonl (time, lesson, from, to, actor, reason, content hash): the
current state is the replay of the ledger, and the ledger is the approval history. Lines are never
edited or removed.
"""
from __future__ import annotations

import hashlib
import json
import threading
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

DRAFT, VALIDATING, APPROVED, NEEDS_REVIEW, REJECTED = "DRAFT", "VALIDATING", "APPROVED", "NEEDS_REVIEW", "REJECTED"
STATES = (DRAFT, VALIDATING, APPROVED, NEEDS_REVIEW, REJECTED)

# from -> allowed targets. Automatic actors may not target APPROVED (checked in Ledger.transition).
TRANSITIONS = {
    DRAFT: {VALIDATING, REJECTED},
    VALIDATING: {VALIDATING, NEEDS_REVIEW, REJECTED, APPROVED, DRAFT},
    NEEDS_REVIEW: {APPROVED, REJECTED, DRAFT, VALIDATING},
    REJECTED: {DRAFT},
    APPROVED: {DRAFT, REJECTED},  # DRAFT: content changed after approval; REJECTED: withdrawn by a person
}
AUTOMATIC_ACTORS = ("rules", "ai-reviewer", "system")


class TransitionError(ValueError):
    pass


def content_hash(content: dict) -> str:
    """SHA-256 of the draft content in canonical JSON: an approval is valid only for these bytes."""
    canonical = json.dumps(content, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


@dataclass(frozen=True)
class Event:
    time: str
    lessonId: str
    fromState: str | None
    toState: str
    actor: str
    reason: str
    contentSha256: str
    details: dict

    def to_dict(self) -> dict:
        return dict(self.__dict__)


class Ledger:
    def __init__(self, path: Path, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)):
        self.path = Path(path)
        self.clock = clock
        self._lock = threading.Lock()

    def events(self, lesson_id: str | None = None) -> list[Event]:
        if not self.path.exists():
            return []
        out = []
        for line in self.path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                e = Event(**json.loads(line))
                if lesson_id is None or e.lessonId == lesson_id:
                    out.append(e)
        return out

    def state(self, lesson_id: str) -> tuple[str | None, Event | None]:
        events = self.events(lesson_id)
        return (events[-1].toState, events[-1]) if events else (None, None)

    def states(self) -> dict[str, Event]:
        last: dict[str, Event] = {}
        for e in self.events():
            last[e.lessonId] = e
        return last

    def transition(self, lesson_id: str, to: str, actor: str, reason: str, content_sha: str, details: dict | None = None) -> Event:
        if to not in STATES:
            raise TransitionError(f"unknown state {to}")
        current, _ = self.state(lesson_id)
        if current is None:
            if to != DRAFT:
                raise TransitionError(f"{lesson_id}: the first state is DRAFT")
        elif to not in TRANSITIONS[current]:
            raise TransitionError(f"{lesson_id}: {current} -> {to} is not allowed")
        if to == APPROVED and (actor in AUTOMATIC_ACTORS or not actor.startswith("human:")):
            raise TransitionError("only a registered person (actor 'human:<id>') can approve")
        event = Event(self.clock().isoformat(), lesson_id, current, to, actor, reason, content_sha, details or {})
        with self._lock:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            with self.path.open("a", encoding="utf-8") as f:
                f.write(json.dumps(event.to_dict(), ensure_ascii=False) + "\n")
        return event


# ---- reviewers --------------------------------------------------------------------------------------

REPO = Path(__file__).resolve().parents[3]
REVIEWERS_FILE = REPO / "local-content/listening-reviewers.json"


@dataclass(frozen=True)
class Reviewer:
    id: str
    qualification: str
    canApprove: bool


def load_reviewers(path: Path = REVIEWERS_FILE) -> dict[str, Reviewer]:
    """Reviewers allowed to record decisions. Kept in local-content/ (not committed): ids and declared
    qualifications only, no personal data. See tools/listening_ai/data/reviewers.example.json."""
    if not Path(path).exists():
        return {}
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    return {r["id"]: Reviewer(r["id"], r.get("qualification", ""), bool(r.get("canApprove"))) for r in data.get("reviewers", [])}
