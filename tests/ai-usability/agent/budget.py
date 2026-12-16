"""Hard limits for one scenario run. Checked before every step; exceeding any of them ends the run."""
from __future__ import annotations

import time
from dataclasses import dataclass, field
from typing import Callable


class BudgetExceeded(Exception):
    def __init__(self, reason: str):
        super().__init__(reason)
        self.reason = reason


@dataclass
class Budget:
    max_actions: int = 40
    max_seconds: float = 300.0
    max_cost_usd: float = 0.0  # 0 for the offline policy; the anthropic policy needs a positive cap
    clock: Callable = field(default=time.monotonic, repr=False)
    actions: int = 0
    cost_usd: float = 0.0
    _started: float = 0.0

    def start(self) -> "Budget":
        self._started = self.clock()
        self.actions = 0
        self.cost_usd = 0.0
        return self

    @property
    def elapsed(self) -> float:
        return self.clock() - self._started

    def record_action(self) -> None:
        self.actions += 1

    def add_cost(self, usd: float) -> None:
        self.cost_usd += usd

    def check(self, paid_policy: bool = False) -> None:
        if self.actions >= self.max_actions:
            raise BudgetExceeded(f"action budget used up ({self.actions}/{self.max_actions})")
        if self.elapsed >= self.max_seconds:
            raise BudgetExceeded(f"time budget used up ({self.elapsed:.0f}s/{self.max_seconds:.0f}s)")
        if paid_policy and self.cost_usd >= self.max_cost_usd:
            raise BudgetExceeded(f"cost budget used up (${self.cost_usd:.4f}/${self.max_cost_usd:.2f})")
