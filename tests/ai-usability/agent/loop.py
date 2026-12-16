"""observe -> reason -> act -> verify, under a hard budget."""
from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Callable, Optional

from agent import predicates
from agent.budget import Budget, BudgetExceeded
from agent.model import Action, Finding, Observation, Scenario
from agent.redact import redact
from controller import a11y


def describe(action: Action, nodes: list) -> str:
    def label(i):
        return repr(nodes[i].label) if i is not None and 0 <= i < len(nodes) else "?"
    if action.kind in ("tap", "long_press"):
        return f"{action.kind} {label(action.index)}"
    if action.kind == "drag":
        return f"drag {label(action.index)} -> {label(action.to_index)}"
    if action.kind == "type":
        return f"type {action.text!r}"
    return action.kind


def perform(adb, action: Action, nodes: list, size: tuple) -> None:
    w, h = size

    def node(i):
        if i is None or not 0 <= i < len(nodes):
            raise ValueError(f"action refers to unknown node {i}")
        return nodes[i]
    if action.kind == "tap":
        adb.tap(*node(action.index).center)
    elif action.kind == "long_press":
        adb.long_press(*node(action.index).center)
    elif action.kind == "drag":
        (x1, y1), (x2, y2) = node(action.index).center, node(action.to_index).center
        adb.long_press_drag(x1, y1, x2, y2)
    elif action.kind == "swipe_up":
        adb.swipe(w // 2, h * 3 // 4, w // 2, h // 3)
    elif action.kind == "swipe_down":
        adb.swipe(w // 2, h // 3, w // 2, h * 3 // 4)
    elif action.kind == "back":
        adb.key_back()
    elif action.kind == "type":
        if action.index is not None and 0 <= action.index < len(nodes):
            adb.tap(*nodes[action.index].center)
        adb.type_text(action.text)
    elif action.kind == "wait":
        time.sleep(1.0)


def run_scenario(scenario: Scenario, adb, policy, budget: Budget, out_dir: Path, *, settle: float = 1.0,
                 sleep: Callable = time.sleep, save_screens: bool = True) -> dict:
    """Runs one scenario; returns the trace dict (also written to [out_dir]/trace.json)."""
    out_dir.mkdir(parents=True, exist_ok=True)
    adb.logcat_clear()
    adb.wake()
    adb.force_stop()
    if scenario.setup.get("clear_data"):
        adb.clear_app()
    adb.start_app()
    sleep(settle * 3)
    size = adb.screen_size()
    # A deliberate wrong turn for recovery scenarios: tap these labels before the agent takes over.
    for label in scenario.setup.get("wrong_turn", []):
        n = a11y.find(a11y.parse_hierarchy(adb.dump_ui()), [label])
        if n is not None:
            adb.tap(*n.center)
            sleep(settle)
    budget.start()

    steps, findings, history = [], [], []
    seen_signatures: set = set()
    backtracks = dead_ends = 0
    completed, end_reason = False, ""
    seen_findings: set = set()

    def observe(step: int) -> Observation:
        xml = adb.dump_ui()
        nodes = a11y.parse_hierarchy(xml)
        obs = Observation(step, nodes, a11y.signature(nodes))
        if save_screens:
            (out_dir / f"step{step:02d}.xml").write_text(redact(xml))
            try:
                obs.screenshot_png = adb.screenshot()
                (out_dir / f"step{step:02d}.png").write_bytes(obs.screenshot_png)
            except Exception:  # a missing screenshot must not end the run
                obs.screenshot_png = None
        return obs

    try:
        while True:
            obs = observe(len(steps))
            if steps and steps[-1].get("action"):
                prev = steps[-1]
                kind = prev["action"]["kind"]
                if kind not in ("wait", "swipe_up", "swipe_down"):
                    if obs.signature == prev["signature"]:
                        dead_ends += 1  # the action changed nothing visible
                    elif obs.signature in seen_signatures and kind != "back":
                        backtracks += 1  # ended up on a screen already visited
            seen_signatures.add(obs.signature)
            for inv in predicates.violations(scenario.invariants, obs.nodes):
                key = (inv["id"], obs.signature)
                if key not in seen_findings:
                    seen_findings.add(key)
                    findings.append(Finding("invariant", inv["id"], inv["message"], obs.step))
            if predicates.success(scenario.success, obs.nodes):
                completed, end_reason = True, "success condition met"
                steps.append({"step": obs.step, "signature": obs.signature, "action": None, "labels": a11y.labels(obs.nodes)[:30]})
                break
            budget.check(paid_policy=policy.paid)
            action = policy.decide(scenario, obs, history)
            budget.add_cost(action.cost_usd)
            record = {"step": obs.step, "time": round(budget.elapsed, 2), "signature": obs.signature,
                      "labels": a11y.labels(obs.nodes)[:30], "action": action.as_dict(),
                      "described": describe(action, obs.nodes)}
            steps.append(record)
            if action.kind == "done":
                completed = bool(action.success)
                end_reason = action.reason or ("policy reported success" if completed else "policy gave up")
                if not completed:
                    dead_ends += 1
                    findings.append(Finding("dead_end", "policy-gave-up", end_reason, obs.step))
                break
            history.append(f"{record['described']} ({action.reason})" if action.reason else record["described"])
            perform(adb, action, obs.nodes, size)
            budget.record_action()
            if action.kind == "back":
                backtracks += 1
            sleep(settle)
    except BudgetExceeded as e:
        end_reason = e.reason
        findings.append(Finding("budget", "budget-exceeded", e.reason, len(steps)))

    log = adb.logcat_dump()
    (out_dir / "logcat.txt").write_text(redact(log))
    if "FATAL EXCEPTION" in log and "app.stillwater" in log:
        findings.append(Finding("crash", "app-crash", "the app crashed during the run (see logcat.txt)", len(steps)))

    trace = {
        "scenario": scenario.id, "title": scenario.title, "persona": scenario.persona, "goal": scenario.goal,
        "completed": completed, "end_reason": end_reason,
        "metrics": {"completion": completed, "steps": budget.actions, "seconds": round(budget.elapsed, 1),
                    "backtracks": backtracks, "dead_ends": dead_ends, "cost_usd": round(budget.cost_usd, 4),
                    "findings": len(findings)},
        "findings": [f.__dict__ for f in findings], "steps": steps,
    }
    (out_dir / "trace.json").write_text(json.dumps(trace, indent=2))
    return trace
