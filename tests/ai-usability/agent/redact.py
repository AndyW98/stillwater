"""Remove anything that looks personal before text is saved in a report or sent to a model."""
from __future__ import annotations

import re

_PATTERNS = [
    (re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"), "[email]"),
    (re.compile(r"\b(?:sk|key|tok|ghp|xox[a-z])[-_A-Za-z0-9]{16,}\b"), "[secret]"),
    (re.compile(r"\b[A-Za-z0-9+/_-]{32,}\b"), "[secret]"),
    (re.compile(r"\+?\d[\d ()-]{8,}\d"), "[number]"),
    (re.compile(r"https?://\S+"), "[url]"),
]


def redact(text: str) -> str:
    for pattern, repl in _PATTERNS:
        text = pattern.sub(repl, text)
    return text
