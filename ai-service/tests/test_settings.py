"""配置读取测试：默认值、环境变量覆盖、非法值快速失败。"""

from __future__ import annotations

import pytest

from app.settings import Settings


def test_defaults():
    settings = Settings.from_env({})
    assert settings.host == "127.0.0.1"
    assert settings.port == 8765
    assert settings.backend == "echo"
    assert settings.ollama_url == "http://127.0.0.1:11434"
    assert settings.openai_base == "http://127.0.0.1:8080/v1"
    assert settings.timeout_ms == 20000
    assert settings.max_sessions == 2048
    assert settings.session_ttl_s == 7200
    assert settings.max_memory_turns == 8
    assert settings.queue_size == 256
    assert settings.prompt_max_chars >= 120
    assert settings.heuristic_on_backend_error is True


def test_env_overrides():
    settings = Settings.from_env(
        {
            "CIV_HOST": "0.0.0.0",
            "CIV_PORT": "9000",
            "CIV_BACKEND": "OLLAMA",
            "CIV_MODEL": "qwen2.5:0.5b",
            "CIV_OLLAMA_URL": "http://127.0.0.1:11435",
            "CIV_OPENAI_BASE": "http://127.0.0.1:8081/v1",
            "CIV_TIMEOUT_MS": "1500",
            "CIV_MAX_SESSIONS": "16",
            "CIV_SESSION_TTL_S": "60",
            "CIV_MAX_MEMORY_TURNS": "3",
            "CIV_QUEUE_SIZE": "8",
            "CIV_LOG_LEVEL": "debug",
        }
    )
    assert settings.host == "0.0.0.0"
    assert settings.port == 9000
    assert settings.backend == "ollama"
    assert settings.model == "qwen2.5:0.5b"
    assert settings.ollama_url == "http://127.0.0.1:11435"
    assert settings.openai_base == "http://127.0.0.1:8081/v1"
    assert settings.timeout_ms == 1500
    assert settings.max_sessions == 16
    assert settings.session_ttl_s == 60
    assert settings.max_memory_turns == 3
    assert settings.queue_size == 8
    assert settings.log_level == "DEBUG"


def test_invalid_backend_rejected():
    with pytest.raises(ValueError):
        Settings.from_env({"CIV_BACKEND": "langchain"})


def test_invalid_integer_rejected():
    with pytest.raises(ValueError):
        Settings.from_env({"CIV_PORT": "not-a-number"})
