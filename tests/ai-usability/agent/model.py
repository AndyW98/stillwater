"""Plain data passed between the loop, the policies and the report."""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Optional

ACTION_KINDS = ("tap", "long_press", "swipe_up", "swipe_down", "drag", "back", "type", "wait", "done")


@dataclass
class Action:
    kind: str
    index: Optional[int] = None      # node to act on
    to_index: Optional[int] = None   # drag target
    text: str = ""                   # for type
    reason: str = ""
    success: Optional[bool] = None   # for done
    cost_usd: float = 0.0            # what choosing this action cost (paid policies)

    def as_dict(self) -> dict:
        return {k: v for k, v in self.__dict__.items() if v is not None and v != "" and not (k == "cost_usd" and v == 0)}


@dataclass
class Scenario:
    id: str
    title: str
    persona: str
    goal: str
    success: list = field(default_factory=list)      # predicates, all must hold
    invariants: list = field(default_factory=list)   # checked on every screen
    heuristic: dict = field(default_factory=dict)    # hints for the offline policy only; never sent anywhere
    max_actions: int = 40
    max_seconds: float = 300.0
    setup: dict = field(default_factory=dict)

    @staticmethod
    def from_dict(d: dict) -> "Scenario":
        required = ("id", "title", "persona", "goal", "success")
        missing = [k for k in required if k not in d]
        if missing:
            raise ValueError(f"scenario {d.get('id', '?')} lacks {missing}")
        return Scenario(
            id=d["id"], title=d["title"], persona=d["persona"], goal=d["goal"], success=d["success"],
            invariants=d.get("invariants", []), heuristic=d.get("heuristic", {}),
            max_actions=int(d.get("max_actions", 40)), max_seconds=float(d.get("max_seconds", 300)),
            setup=d.get("setup", {}),
        )


@dataclass
class Observation:
    step: int
    nodes: list
    signature: str
    screenshot_png: Optional[bytes] = None


@dataclass
class Finding:
    kind: str          # invariant | crash | budget | dead_end
    id: str
    message: str
    step: int
