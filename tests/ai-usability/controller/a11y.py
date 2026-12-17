"""Parsing `uiautomator dump` output into a small list of nodes the agent can reason about."""
from __future__ import annotations

import hashlib
import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass

_BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


@dataclass(frozen=True)
class Node:
    index: int
    text: str
    desc: str
    resource_id: str
    cls: str
    clickable: bool
    long_clickable: bool
    scrollable: bool
    enabled: bool
    bounds: tuple  # left, top, right, bottom

    @property
    def label(self) -> str:
        return self.text or self.desc

    @property
    def center(self) -> tuple:
        l, t, r, b = self.bounds
        return ((l + r) // 2, (t + b) // 2)

    def describe(self) -> str:
        flags = [f for f, on in (("click", self.clickable), ("long", self.long_clickable), ("scroll", self.scrollable),
                                 ("disabled", not self.enabled)) if on]
        kind = "text" if self.text else "desc"
        return f"[{self.index}] {kind}={self.label!r}" + (f" ({', '.join(flags)})" if flags else "")


def _strip(xml: str) -> str:
    """`uiautomator dump /dev/tty` appends a status line after the document."""
    end = xml.rfind("</hierarchy>")
    start = xml.find("<?xml")
    if start < 0:
        start = xml.find("<hierarchy")
    if start < 0 or end < 0:
        raise ValueError("no UI hierarchy in dump output")
    return xml[start:end + len("</hierarchy>")]


def parse_hierarchy(xml: str, min_size: int = 2) -> list:
    """Nodes that carry a label or can be acted on, in document order, with sequential indices."""
    root = ET.fromstring(_strip(xml))
    nodes = []
    for el in root.iter("node"):
        a = el.attrib
        m = _BOUNDS.fullmatch(a.get("bounds", ""))
        if not m:
            continue
        bounds = tuple(int(v) for v in m.groups())
        if bounds[2] - bounds[0] < min_size or bounds[3] - bounds[1] < min_size:
            continue
        text, desc = a.get("text", "").strip(), a.get("content-desc", "").strip()
        clickable = a.get("clickable") == "true"
        long_clickable = a.get("long-clickable") == "true"
        if not (text or desc or clickable or long_clickable):
            continue
        nodes.append(Node(
            index=len(nodes), text=text, desc=desc, resource_id=a.get("resource-id", ""), cls=a.get("class", ""),
            clickable=clickable, long_clickable=long_clickable, scrollable=a.get("scrollable") == "true",
            enabled=a.get("enabled", "true") == "true", bounds=bounds,
        ))
    return nodes


def labels(nodes) -> list:
    return [n.label for n in nodes if n.label]


def signature(nodes) -> str:
    """A short id for 'which screen is this': the set of labels, ignoring order and counters that change."""
    stable = sorted({re.sub(r"\d+", "#", l) for l in labels(nodes)})
    return hashlib.sha1("\n".join(stable).encode()).hexdigest()[:12]


def contains(nodes, patterns, ci: bool = True) -> bool:
    """True if any label contains any of [patterns] (substring match)."""
    return find(nodes, patterns, ci) is not None


def find(nodes, patterns, ci: bool = True):
    pats = [p.lower() if ci else p for p in patterns]
    for n in nodes:
        label = n.label.lower() if ci else n.label
        if label and any(p in label for p in pats):
            return n
    return None


def render_tree(nodes, limit: int = 120) -> str:
    """Compact text form of the screen, what the LLM policy sees."""
    lines = [n.describe() + f" @{n.center[0]},{n.center[1]}" for n in nodes if n.label or n.clickable][:limit]
    return "\n".join(lines)
