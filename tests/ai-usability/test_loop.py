import json
import tempfile
import unittest
from pathlib import Path

from agent.budget import Budget
from agent.loop import run_scenario
from agent.model import Scenario
from agent.policies import HeuristicPolicy
from fakes import FakeAdb, screen

SCREENS = {
    "library": screen("Alpha Etude", "Concerts"),
    "concerts": screen("Concerts", "No concerts yet", "Back"),
    "reader": screen("Page 1 of 3", "Reader options", "Back"),
}
TRANSITIONS = {("library", "Alpha Etude"): "reader", ("library", "Concerts"): "concerts"}


def scenario(**over):
    d = {"id": "T", "title": "t", "persona": "p", "goal": "open Alpha Etude",
         "success": [{"any_text": ["Page 1 of"]}], "heuristic": {"keywords": ["Alpha"]}, "max_actions": 5}
    d.update(over)
    return Scenario.from_dict(d)


def run(sc, adb, budget=None, **kw):
    with tempfile.TemporaryDirectory() as tmp:
        trace = run_scenario(sc, adb, HeuristicPolicy(sc), budget or Budget(max_actions=sc.max_actions), Path(tmp),
                             settle=0, sleep=lambda s: None, **kw)
        return trace, json.loads((Path(tmp) / "trace.json").read_text())


class LoopTest(unittest.TestCase):
    def test_reaches_the_goal_and_writes_a_trace(self):
        trace, on_disk = run(scenario(), FakeAdb(SCREENS, "library", TRANSITIONS))
        self.assertTrue(trace["completed"])
        self.assertEqual(trace["metrics"]["steps"], 1)
        self.assertEqual(on_disk["scenario"], "T")
        self.assertEqual(trace["steps"][0]["described"], "tap 'Alpha Etude'")

    def test_dead_end_is_reported_not_raised(self):
        sc = scenario(heuristic={"keywords": ["Nothing matches this"], "max_back": 1})
        trace, _ = run(sc, FakeAdb(SCREENS, "library", {}))
        self.assertFalse(trace["completed"])
        self.assertTrue(any(f["kind"] == "dead_end" for f in trace["findings"]))
        self.assertGreaterEqual(trace["metrics"]["backtracks"], 1)

    def test_budget_ends_the_run_and_is_a_finding(self):
        sc = scenario(heuristic={"keywords": ["Concerts"], "max_back": 99}, max_actions=1,
                      success=[{"any_text": ["never on screen"]}])
        trace, _ = run(sc, FakeAdb(SCREENS, "library", TRANSITIONS), Budget(max_actions=1))
        self.assertFalse(trace["completed"])
        self.assertTrue(any(f["kind"] == "budget" for f in trace["findings"]))
        self.assertEqual(trace["metrics"]["steps"], 1)

    def test_invariant_violation_is_recorded_once_per_screen(self):
        inv = {"id": "no-action", "when": {"any_text": ["Reader options"]}, "expect": {"any_text": ["Switch to MusicXML"]},
               "message": "MusicXML action missing"}
        trace, _ = run(scenario(invariants=[inv]), FakeAdb(SCREENS, "library", TRANSITIONS))
        found = [f for f in trace["findings"] if f["id"] == "no-action"]
        self.assertEqual(len(found), 1)

    def test_crash_in_logcat_is_a_finding(self):
        log = "E AndroidRuntime: FATAL EXCEPTION: main\nE AndroidRuntime: Process: app.stillwater, PID: 1"
        trace, _ = run(scenario(), FakeAdb(SCREENS, "library", TRANSITIONS, log=log))
        self.assertTrue(any(f["kind"] == "crash" for f in trace["findings"]))

    def test_wrong_turn_setup_then_recovery_counts_backtrack(self):
        sc = scenario(setup={"wrong_turn": ["Concerts"]}, heuristic={"keywords": ["Alpha"], "max_back": 2})
        trace, _ = run(sc, FakeAdb(SCREENS, "library", TRANSITIONS))
        self.assertTrue(trace["completed"])
        self.assertGreaterEqual(trace["metrics"]["backtracks"], 1)


if __name__ == "__main__":
    unittest.main()
