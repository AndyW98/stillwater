"""A scripted device for the loop tests: each screen is a UI dump, taps move between screens."""
from __future__ import annotations


def screen(*items):
    """items: (label, clickable, [l,t,r,b]) or a label string (clickable, laid out in a column)."""
    nodes = []
    for i, it in enumerate(items):
        if isinstance(it, str):
            it = (it, True, [0, 100 * i + 100, 500, 100 * i + 190])
        label, clickable, b = it
        nodes.append(
            f'<node index="{i}" text="{label}" class="android.widget.TextView" clickable="{str(clickable).lower()}" '
            f'enabled="true" scrollable="false" long-clickable="false" bounds="[{b[0]},{b[1]}][{b[2]},{b[3]}]" />'
        )
    return "<?xml version='1.0'?><hierarchy>" + "".join(nodes) + "</hierarchy>"


class FakeAdb:
    """Tapping a label listed in [transitions] for the current screen moves to the named screen."""

    def __init__(self, screens: dict, start: str, transitions: dict, log: str = ""):
        self.screens, self.current, self.transitions, self.log = screens, start, transitions, log
        self.start_screen = start
        self.actions = []
        self.stack = []

    def logcat_clear(self): pass
    def logcat_dump(self): return self.log
    def wake(self): pass
    def force_stop(self): pass
    def clear_app(self): pass
    def start_app(self): self.current = self.start_screen
    def screen_size(self): return (1080, 2400)
    def screenshot(self): return b"\x89PNG"
    def dump_ui(self): return self.screens[self.current]

    def _label_at(self, x, y):
        from controller import a11y
        for n in a11y.parse_hierarchy(self.screens[self.current]):
            l, t, r, b = n.bounds
            if l <= x <= r and t <= y <= b and n.label:
                return n.label
        return None

    def tap(self, x, y):
        label = self._label_at(x, y)
        self.actions.append(("tap", label))
        nxt = self.transitions.get((self.current, label))
        if nxt:
            self.stack.append(self.current)
            self.current = nxt

    def long_press(self, x, y): self.actions.append(("long_press", self._label_at(x, y)))
    def swipe(self, *a): self.actions.append(("swipe",))
    def long_press_drag(self, *a): self.actions.append(("drag",))
    def type_text(self, t): self.actions.append(("type", t))

    def key_back(self):
        self.actions.append(("back",))
        if self.stack:
            self.current = self.stack.pop()
