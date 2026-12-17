import json
import unittest

from agent import predicates
from agent.model import Observation, Scenario
from agent.policies import AnthropicPolicy, HeuristicPolicy, make_policy
from agent.redact import redact
from controller import a11y
from fakes import screen


def sc(**h):
    return Scenario.from_dict({"id": "x", "title": "t", "persona": "a pianist", "goal": "open Alpha",
                               "success": [{"any_text": ["x"]}], "heuristic": h})


def obs(*items, step=0):
    nodes = a11y.parse_hierarchy(screen(*items))
    return Observation(step, nodes, a11y.signature(nodes))


class HeuristicTest(unittest.TestCase):
    def test_prefers_the_higher_priority_keyword(self):
        p = HeuristicPolicy(sc(keywords=["alpha", "beta"]))
        a = p.decide(sc(), obs("Beta Etude", "Alpha Etude"), [])
        self.assertEqual((a.kind, a.index), ("tap", 1))

    def test_never_repeats_a_tap_on_the_same_screen(self):
        p = HeuristicPolicy(sc(keywords=["alpha"], max_back=0))
        o = obs("Alpha Etude")
        self.assertEqual(p.decide(sc(), o, []).kind, "tap")
        self.assertEqual(p.decide(sc(), o, []).kind, "done")

    def test_skips_destructive_controls(self):
        p = HeuristicPolicy(sc(keywords=["delete", "alpha"]))
        a = p.decide(sc(), obs("Delete concert", "Alpha Etude"), [])
        self.assertEqual(a.index, 1)

    def test_backs_out_then_gives_up(self):
        p = HeuristicPolicy(sc(keywords=["zzz"], max_back=1))
        o = obs("Alpha Etude")
        self.assertEqual(p.decide(sc(), o, []).kind, "back")
        last = p.decide(sc(), o, [])
        self.assertEqual((last.kind, last.success), ("done", False))

    def test_scripted_drag_when_both_handles_are_visible(self):
        p = HeuristicPolicy(sc(keywords=[], drags=[{"from": "Reorder Gamma", "to": "Reorder Alpha"}]))
        a = p.decide(sc(), obs("Reorder Alpha: long-press", "Reorder Gamma: long-press"), [])
        self.assertEqual((a.kind, a.index, a.to_index), ("drag", 1, 0))

    def test_no_network_object_is_built_for_heuristic(self):
        self.assertEqual(make_policy("heuristic", sc(), {}).name, "heuristic")


class AnthropicTest(unittest.TestCase):
    def test_requires_a_key(self):
        import os
        old = os.environ.pop("ANTHROPIC_API_KEY", None)
        try:
            with self.assertRaises(RuntimeError):
                AnthropicPolicy()
        finally:
            if old:
                os.environ["ANTHROPIC_API_KEY"] = old

    def test_request_shape_and_redaction(self):
        p = AnthropicPolicy(api_key="k", send_screenshot=True, http=lambda b: None)
        o = obs("Mail me at jane@example.com", "Alpha Etude")
        o.screenshot_png = b"png"
        body = p.build_request(sc(), o, ["tap 'x'"])
        self.assertEqual(body["model"], "claude-sonnet-5-5")
        kinds = [c["type"] for c in body["messages"][0]["content"]]
        self.assertEqual(kinds, ["image", "text"])
        text = body["messages"][0]["content"][1]["text"]
        self.assertIn("a pianist", text)
        self.assertNotIn("jane@example.com", text)

    def test_screenshot_not_sent_by_default(self):
        p = AnthropicPolicy(api_key="k", http=lambda b: None)
        o = obs("Alpha Etude")
        o.screenshot_png = b"png"
        kinds = [c["type"] for c in p.build_request(sc(), o, [])["messages"][0]["content"]]
        self.assertEqual(kinds, ["text"])

    def test_decide_parses_reply_and_prices_usage(self):
        reply = {"content": [{"type": "text", "text": 'Sure. {"action": "tap", "index": 0, "reason": "open it"}'}],
                 "usage": {"input_tokens": 1000, "output_tokens": 100}}
        p = AnthropicPolicy(api_key="k", price_in_per_mtok=3.0, price_out_per_mtok=15.0, http=lambda b: reply)
        a = p.decide(sc(), obs("Alpha Etude"), [])
        self.assertEqual((a.kind, a.index), ("tap", 0))
        self.assertAlmostEqual(a.cost_usd, 0.0045)

    def test_garbage_reply_becomes_a_failed_done(self):
        for text in ("no json here", '{"action": "teleport"}', "{bad json}"):
            a = AnthropicPolicy.parse_action(text)
            self.assertEqual((a.kind, a.success), ("done", False))


class PredicateTest(unittest.TestCase):
    def test_order_text_is_top_to_bottom(self):
        nodes = a11y.parse_hierarchy(screen("Gamma", "Alpha", "Unordered"))
        self.assertTrue(predicates.holds({"order_text": ["Gamma", "Alpha", "Unordered"]}, nodes))
        self.assertFalse(predicates.holds({"order_text": ["Alpha", "Gamma"]}, nodes))
        self.assertFalse(predicates.holds({"order_text": ["Gamma", "Missing"]}, nodes))

    def test_invariants_fire_only_when_the_condition_holds(self):
        inv = [{"id": "i", "when": {"any_text": ["Reader options"]}, "expect": {"any_text": ["Switch to MusicXML"]}, "message": "m"}]
        self.assertEqual(len(predicates.violations(inv, a11y.parse_hierarchy(screen("Reader options")))), 1)
        self.assertEqual(predicates.violations(inv, a11y.parse_hierarchy(screen("Reader options", "Switch to MusicXML"))), [])
        self.assertEqual(predicates.violations(inv, a11y.parse_hierarchy(screen("Library"))), [])

    def test_empty_success_never_passes(self):
        self.assertFalse(predicates.success([], []))


class RedactTest(unittest.TestCase):
    def test_redacts_email_url_and_tokens(self):
        out = redact("a@b.co https://x.test/p sk-abcdefghijklmnopqrstuvwxyz0123 call +44 7700 900123")
        for secret in ("a@b.co", "https://x.test/p", "sk-abcdefghijklmnop", "7700 900123"):
            self.assertNotIn(secret, out)


class ScenarioFilesTest(unittest.TestCase):
    def test_every_shipped_scenario_loads_and_is_outcome_oriented(self):
        from pathlib import Path
        files = sorted((Path(__file__).parent / "scenarios").glob("*.json"))
        self.assertGreaterEqual(len(files), 4)
        for f in files:
            s = Scenario.from_dict(json.loads(f.read_text()))
            self.assertTrue(s.success, f.name)
            self.assertNotIn("tap ", s.goal.lower(), f"{f.name}: the goal must not prescribe clicks")


if __name__ == "__main__":
    unittest.main()
