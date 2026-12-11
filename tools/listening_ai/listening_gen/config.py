"""Pipeline configuration (TOML) and secrets.

Order: built-in defaults < config file (--config, default local-content/listening-gen.toml if it
exists) < command-line flags. The example is tools/listening_ai/config/generation.example.toml.

API key: environment variable (default ANTHROPIC_API_KEY), else a local secret file (default
local-content/secrets/anthropic_api_key, inside the git-ignored local-content/). Keys are never
written to logs, drafts or reports. Paid providers refuse to run unless `allow_paid_calls = true` or
--allow-paid is given: no paid call happens by accident.
"""
from __future__ import annotations

import os
import stat
import tomllib
from dataclasses import dataclass, field, fields
from pathlib import Path

from .draft_schema import REPO

DEFAULT_CONFIG = REPO / "local-content/listening-gen.toml"
DEFAULT_SECRET = REPO / "local-content/secrets/anthropic_api_key"
DEFAULT_OUT = REPO / "local-content/listening-drafts"
PAID_PROVIDERS = {"anthropic"}


class ConfigError(ValueError):
    pass


@dataclass
class Config:
    provider: str = "mock"                # mock | manual | anthropic
    model: str = "claude-opus-5-5"
    effort: str = "high"
    max_tokens: int = 16000
    timeout_sec: float = 300.0
    max_retries: int = 3                  # transient errors, per attempt
    backoff_base_sec: float = 2.0
    backoff_max_sec: float = 60.0
    max_regenerations: int = 2            # extra attempts after invalid content
    concurrency: int = 1
    allow_paid_calls: bool = False
    api_key_env: str = "ANTHROPIC_API_KEY"
    api_key_file: str = str(DEFAULT_SECRET)
    manual_dir: str | None = None
    output_dir: str = str(DEFAULT_OUT)
    kb_path: str | None = None            # a built knowledge_base.json; None: build in memory
    log_level: str = "INFO"
    extra: dict = field(default_factory=dict)

    def validate(self) -> None:
        if self.provider not in ("mock", "manual", "anthropic"):
            raise ConfigError(f"provider {self.provider!r} unknown (mock, manual, anthropic)")
        if self.effort not in ("low", "medium", "high", "xhigh", "max"):
            raise ConfigError("effort must be low, medium, high, xhigh or max")
        if self.max_regenerations < 0 or self.max_regenerations > 5:
            raise ConfigError("max_regenerations must be 0..5")
        if self.max_retries < 0 or self.max_retries > 10:
            raise ConfigError("max_retries must be 0..10")
        if self.concurrency < 1 or self.concurrency > 8:
            raise ConfigError("concurrency must be 1..8")
        if self.timeout_sec <= 0:
            raise ConfigError("timeout_sec must be > 0")
        if self.provider == "manual" and not self.manual_dir:
            raise ConfigError("provider manual needs manual_dir")


def load(path: Path | None = None, **overrides) -> Config:
    cfg = Config()
    file = path or (DEFAULT_CONFIG if DEFAULT_CONFIG.exists() else None)
    known = {f.name for f in fields(Config)}
    if file is not None:
        data = tomllib.loads(Path(file).read_text(encoding="utf-8"))
        section = data.get("generation", data)
        for k, v in section.items():
            if k in ("api_key", "key", "secret"):
                raise ConfigError("do not put API keys in the config file: use the environment variable or the secret file")
            if k in known:
                setattr(cfg, k, v)
            else:
                cfg.extra[k] = v
    for k, v in overrides.items():
        if v is not None:
            setattr(cfg, k, v)
    cfg.validate()
    return cfg


def resolve_api_key(cfg: Config) -> tuple[str | None, str]:
    """(key or None, where it came from). The key itself is never printed."""
    value = os.environ.get(cfg.api_key_env)
    if value:
        return value.strip(), f"environment variable {cfg.api_key_env}"
    path = Path(cfg.api_key_file).expanduser()
    if path.exists():
        mode = path.stat().st_mode
        if mode & (stat.S_IRGRP | stat.S_IROTH):
            raise ConfigError(f"{path} is readable by other users: chmod 600 it")
        return path.read_text(encoding="utf-8").strip() or None, f"file {path}"
    return None, "none"


def make_provider(cfg: Config, kb_by_id: dict | None = None):
    """The configured provider. Paid providers need allow_paid_calls and a key."""
    from .providers.manual import ManualProvider
    from .providers.mock import MockProvider

    if cfg.provider == "mock":
        return MockProvider(kb_by_id=kb_by_id)
    if cfg.provider == "manual":
        return ManualProvider(Path(cfg.manual_dir))
    if cfg.provider in PAID_PROVIDERS and not cfg.allow_paid_calls:
        raise ConfigError(f"provider {cfg.provider} calls a paid API: set allow_paid_calls = true or pass --allow-paid once the budget is approved")
    key, _source = resolve_api_key(cfg)
    if not key:
        raise ConfigError(f"no API key: set {cfg.api_key_env} or write it to {cfg.api_key_file} (chmod 600); or use --provider manual")
    from .providers.anthropic_provider import AnthropicProvider

    return AnthropicProvider(cfg.model, cfg.max_tokens, cfg.effort, cfg.timeout_sec, api_key=key)
