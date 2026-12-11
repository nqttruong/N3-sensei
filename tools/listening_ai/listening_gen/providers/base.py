"""LLM provider interface. A provider turns one request (spec + prompt + JSON schema) into content.

Errors tell the pipeline what to do next:
- TransientProviderError: retry the same request after a backoff (network, timeout, 429, 5xx);
- FatalProviderError: stop this item (authentication, bad request, refusal, missing manual file);
- a returned result whose content fails the checks: regenerate with feedback, up to the limit.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Protocol

from ..prompts import Prompt
from ..spec import GenerationSpec


class ProviderError(Exception):
    pass


class TransientProviderError(ProviderError):
    def __init__(self, message: str, retry_after: float | None = None):
        super().__init__(message)
        self.retry_after = retry_after


class FatalProviderError(ProviderError):
    pass


@dataclass
class GenerationRequest:
    spec: GenerationSpec
    prompt: Prompt
    schema: dict
    attempt: int = 1


@dataclass
class ProviderResult:
    content: dict | None
    raw_text: str
    model: str
    usage: dict = field(default_factory=dict)
    stop_reason: str | None = None
    problem: str | None = None  # why content is None (unparseable JSON, truncated output…)


class LLMProvider(Protocol):
    name: str
    #: False for providers that return the same thing whatever the feedback (manual files).
    supports_regeneration: bool
    #: Status a draft from this provider must carry (AI_GENERATED; DRAFT for mock output).
    review_status: str

    def generate(self, request: GenerationRequest) -> ProviderResult: ...
