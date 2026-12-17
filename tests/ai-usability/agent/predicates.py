"""Success conditions and invariants, evaluated on the accessibility tree (what a user could see or hear)."""
from __future__ import annotations

from controller import a11y


def holds(pred: dict, nodes: list) -> bool:
    """One predicate: any_text (at least one label present), all_text (all present), none_text (none present),
    order_text (the first match of each appears top to bottom in this order)."""
    texts = pred.get("any_text")
    if texts is not None and not a11y.contains(nodes, texts):
        return False
    texts = pred.get("all_text")
    if texts is not None and not all(a11y.contains(nodes, [t]) for t in texts):
        return False
    texts = pred.get("none_text")
    if texts is not None and a11y.contains(nodes, texts):
        return False
    order = pred.get("order_text")
    if order is not None:
        tops = []
        for t in order:
            n = a11y.find(nodes, [t])
            if n is None:
                return False
            tops.append(n.bounds[1])
        if any(a >= b for a, b in zip(tops, tops[1:])):
            return False
    return True


def success(preds: list, nodes: list) -> bool:
    return bool(preds) and all(holds(p, nodes) for p in preds)


def violations(invariants: list, nodes: list) -> list:
    """Invariants shaped {"id", "when": predicate, "expect": predicate, "message"}: when [when] holds, [expect] must too."""
    out = []
    for inv in invariants:
        if holds(inv["when"], nodes) and not holds(inv["expect"], nodes):
            out.append(inv)
    return out
