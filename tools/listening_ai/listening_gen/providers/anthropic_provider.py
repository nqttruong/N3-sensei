"""Claude provider (official `anthropic` SDK, Messages API with structured outputs).

- Request: client.messages.create(model, max_tokens, system, messages, output_config={"effort": …,
  "format": {"type": "json_schema", "schema": …}}). The schema is draft_schema.api_schema() (keywords
  the API rejects removed); the full schema is checked again client-side by the pipeline.
- Thinking: not sent; on claude-opus-5-5 thinking is adaptive and cannot be disabled, its depth is set
  with output_config.effort. Only text blocks are read.
- Errors: the SDK's own retries are turned off (max_retries=0) so the pipeline logs and paces each
  retry. Network errors, timeouts, 408/409/429/5xx are transient; 400/401/403/404/413/422 are fatal.
- stop_reason "refusal" is fatal for the item (logged with stop_details); "max_tokens" returns no
  content so the pipeline regenerates with a note to shorten. The SDK installed here (0.87) has no
  server-side refusal `fallbacks` parameter, so none is sent.
- The API key comes from the caller (environment variable or a local secret file, see config.py)
  and is never logged.
"""
from __future__ import annotations

import json

from .base import FatalProviderError, GenerationRequest, ProviderResult, TransientProviderError


def structured_call(client, model: str, max_tokens: int, effort: str, system: str, user: str, schema: dict) -> ProviderResult:
    """One Messages API request with a JSON-schema output, in a fresh context (no history).

    Shared by the generator and the AI reviewer. Raises TransientProviderError / FatalProviderError;
    returns a result with content None (and a problem) for truncated or unparseable output.
    """
    import anthropic

    try:
        response = client.messages.create(
            model=model,
            max_tokens=max_tokens,
            system=system,
            messages=[{"role": "user", "content": user}],
            output_config={"effort": effort, "format": {"type": "json_schema", "schema": schema}},
        )
    except (anthropic.APITimeoutError, anthropic.APIConnectionError) as e:
        raise TransientProviderError(f"{type(e).__name__}: {e}") from e
    except anthropic.RateLimitError as e:
        retry_after = None
        try:
            retry_after = float(e.response.headers.get("retry-after"))
        except (TypeError, ValueError, AttributeError):
            pass
        raise TransientProviderError("rate limited (429)", retry_after) from e
    except anthropic.APIStatusError as e:
        status = getattr(e, "status_code", None)
        if status in (408, 409) or (status is not None and status >= 500):
            raise TransientProviderError(f"HTTP {status}") from e
        raise FatalProviderError(f"HTTP {status}: {type(e).__name__}") from e

    usage = {"input_tokens": getattr(response.usage, "input_tokens", None), "output_tokens": getattr(response.usage, "output_tokens", None)}
    if response.stop_reason == "refusal":
        details = getattr(response, "stop_details", None)
        category = getattr(details, "category", None) if details else None
        raise FatalProviderError(f"model refused (category {category})")
    text = "".join(b.text for b in response.content if getattr(b, "type", None) == "text")
    if response.stop_reason == "max_tokens":
        return ProviderResult(None, text, response.model, usage, response.stop_reason,
                              problem=f"output truncated at max_tokens={max_tokens}: make the item shorter")
    try:
        content = json.loads(text)
    except json.JSONDecodeError as e:
        return ProviderResult(None, text, response.model, usage, response.stop_reason, problem=f"invalid JSON: {e}")
    return ProviderResult(content, text, response.model, usage, response.stop_reason)


class AnthropicProvider:
    name = "anthropic"
    supports_regeneration = True
    review_status = "AI_GENERATED"

    def __init__(self, model: str, max_tokens: int, effort: str, timeout: float, api_key: str | None = None, client=None):
        self.model = model
        self.max_tokens = max_tokens
        self.effort = effort
        if client is None:
            import anthropic

            client = anthropic.Anthropic(api_key=api_key, timeout=timeout, max_retries=0)
        self.client = client

    def generate(self, request: GenerationRequest) -> ProviderResult:
        return structured_call(self.client, self.model, self.max_tokens, self.effort,
                               request.prompt.system, request.prompt.user, request.schema)
