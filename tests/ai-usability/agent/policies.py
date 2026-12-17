"""Pluggable policies: choose the next action from what is on screen.

`heuristic` is offline and deterministic. `anthropic` calls the Messages API and is only ever built when the user
asks for it explicitly (--policy anthropic) and ANTHROPIC_API_KEY is set. Nothing else in the harness touches the network.
"""
from __future__ import annotations

import base64
import json
import os
import re
import urllib.error
import urllib.request
from typing import Optional

from agent.model import ACTION_KINDS, Action, Observation, Scenario
from agent.redact import redact
from controller import a11y

PROMPT_VERSION = "2026-12-v1"
DEFAULT_MODEL = "claude-sonnet-5-5"
API_URL = "https://api.anthropic.com/v1/messages"

# Never tapped by the offline policy: destructive or leaving the app under test.
AVOID = ("delete", "remove from", "clear data", "sign out", "log out", "uninstall", "reset")


class HeuristicPolicy:
    """Matches the scenario's keywords (highest priority first) against accessibility labels, never repeating itself."""

    name = "heuristic"
    paid = False

    def __init__(self, scenario: Scenario):
        h = scenario.heuristic
        self.keywords = [k.lower() for k in h.get("keywords", [])]
        self.drags = list(h.get("drags", []))
        self.long_press = [k.lower() for k in h.get("long_press", [])]
        self.max_back = int(h.get("max_back", 2))
        self.inputs = list(h.get("inputs", []))  # text typed once into the first empty text field
        self._acted: set = set()
        self._scrolled: set = set()
        self._done_drags: set = set()
        self._backs = 0
        self.model = None

    def decide(self, scenario: Scenario, obs: Observation, history: list) -> Action:
        nodes = obs.nodes
        # Scripted drags first: reordering is a gesture, not a label.
        for i, d in enumerate(self.drags):
            if i in self._done_drags:
                continue
            src, dst = a11y.find(nodes, [d["from"]]), a11y.find(nodes, [d["to"]])
            if src and dst and src.index != dst.index:
                self._done_drags.add(i)
                return Action("drag", src.index, dst.index, reason=f"drag {src.label!r} onto {dst.label!r}")
        if self.inputs:
            field = next((n for n in nodes if n.cls.endswith("EditText") and n.enabled), None)
            if field is not None:
                return Action("type", field.index, text=self.inputs.pop(0), reason="filling in a name the goal asks for")
        best, best_score = None, 0
        for n in nodes:
            if not n.enabled or not (n.clickable or n.long_clickable) or not n.label:
                continue
            low = n.label.lower()
            if any(a in low for a in AVOID):
                continue
            key = (obs.signature, low)
            if key in self._acted:
                continue
            score = max((len(self.keywords) - i for i, k in enumerate(self.keywords) if k in low), default=0)
            if score > best_score:
                best, best_score = n, score
        if best is not None:
            self._acted.add((obs.signature, best.label.lower()))
            self._backs = 0
            kind = "long_press" if any(k in best.label.lower() for k in self.long_press) else "tap"
            return Action(kind, best.index, reason=f"label {best.label!r} matches goal keywords")
        if obs.signature not in self._scrolled and any(n.scrollable for n in nodes):
            self._scrolled.add(obs.signature)
            return Action("swipe_up", reason="no matching control on screen; looking further down")
        if self._backs < self.max_back:
            self._backs += 1
            return Action("back", reason="nothing on this screen advances the goal; backing out")
        return Action("done", success=False, reason="dead end: no control matches the goal and backing out did not help")


SYSTEM_PROMPT = """You are testing an Android app called Stillwater, as the user described in the task. You see the \
screen as an accessibility tree (labels, whether each element is clickable, and its position). Pursue the user's goal \
the way that person naturally would. Do not invent controls that are not listed. If you cannot find a way forward, \
say so honestly with the "done" action and success=false: that is a valuable finding.

Reply with exactly one JSON object and nothing else: \
{"action": one of %s, "index": node index (for tap, long_press, drag source), "to_index": drag target node index, \
"text": text to type, "success": true or false (only for done), "reason": one short sentence}.""" % json.dumps(list(ACTION_KINDS))


class AnthropicPolicy:
    """Sends the (redacted) accessibility tree, and optionally a screenshot, to the Messages API."""

    name = "anthropic"
    paid = True

    def __init__(self, model: str = DEFAULT_MODEL, api_key: Optional[str] = None, send_screenshot: bool = False,
                 price_in_per_mtok: float = 3.0, price_out_per_mtok: float = 15.0, http=None, max_tokens: int = 400):
        self.model = model
        self._key = api_key or os.environ.get("ANTHROPIC_API_KEY", "")
        if not self._key:
            raise RuntimeError("the anthropic policy needs ANTHROPIC_API_KEY in the environment")
        self.send_screenshot = send_screenshot
        self.price_in, self.price_out = price_in_per_mtok, price_out_per_mtok
        self._http = http or self._post
        self.max_tokens = max_tokens

    def _post(self, body: dict) -> dict:
        req = urllib.request.Request(
            API_URL, data=json.dumps(body).encode(), method="POST",
            headers={"x-api-key": self._key, "anthropic-version": "2023-06-01", "content-type": "application/json"},
        )
        try:
            with urllib.request.urlopen(req, timeout=90) as resp:
                return json.load(resp)
        except urllib.error.HTTPError as e:
            raise RuntimeError(f"Anthropic API error {e.code}: {e.read().decode(errors='replace')[:300]}") from e

    def build_request(self, scenario: Scenario, obs: Observation, history: list) -> dict:
        recent = "\n".join(f"{i + 1}. {h}" for i, h in enumerate(history[-8:])) or "(none yet)"
        text = (
            f"Who you are: {scenario.persona}\nGoal: {scenario.goal}\n\nActions so far:\n{recent}\n\n"
            f"Current screen (step {obs.step}):\n{redact(a11y.render_tree(obs.nodes))}"
        )
        content: list = []
        if self.send_screenshot and obs.screenshot_png:
            content.append({"type": "image", "source": {
                "type": "base64", "media_type": "image/png", "data": base64.b64encode(obs.screenshot_png).decode()}})
        content.append({"type": "text", "text": text})
        return {"model": self.model, "max_tokens": self.max_tokens, "system": SYSTEM_PROMPT,
                "messages": [{"role": "user", "content": content}]}

    @staticmethod
    def parse_action(text: str) -> Action:
        m = re.search(r"\{.*\}", text, re.S)
        if not m:
            return Action("done", success=False, reason=f"model reply had no JSON action: {text[:80]!r}")
        try:
            d = json.loads(m.group(0))
        except json.JSONDecodeError:
            return Action("done", success=False, reason="model reply was not valid JSON")
        kind = d.get("action")
        if kind not in ACTION_KINDS:
            return Action("done", success=False, reason=f"model chose unknown action {kind!r}")
        return Action(kind, d.get("index"), d.get("to_index"), str(d.get("text", "")), str(d.get("reason", "")), d.get("success"))

    def decide(self, scenario: Scenario, obs: Observation, history: list) -> Action:
        resp = self._http(self.build_request(scenario, obs, history))
        usage = resp.get("usage", {})
        cost = (usage.get("input_tokens", 0) * self.price_in + usage.get("output_tokens", 0) * self.price_out) / 1e6
        reply = "".join(b.get("text", "") for b in resp.get("content", []) if b.get("type") == "text")
        action = self.parse_action(reply)
        action.cost_usd = cost
        return action


def make_policy(name: str, scenario: Scenario, config: dict):
    if name == "heuristic":
        return HeuristicPolicy(scenario)
    if name == "anthropic":
        a = config.get("anthropic", {})
        return AnthropicPolicy(
            model=a.get("model", DEFAULT_MODEL), send_screenshot=bool(a.get("send_screenshot", False)),
            price_in_per_mtok=float(a.get("price_in_per_mtok", 3.0)), price_out_per_mtok=float(a.get("price_out_per_mtok", 15.0)),
        )
    raise ValueError(f"unknown policy {name!r} (heuristic | anthropic)")
