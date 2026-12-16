"""ADB adapter: everything the harness does to a device goes through this one class."""
from __future__ import annotations

import subprocess
import time
from typing import Callable, Optional

PACKAGE = "app.stillwater"
ACTIVITY = f"{PACKAGE}/.MainActivity"


class AdbError(RuntimeError):
    pass


def _run(cmd: list, timeout: float = 60.0) -> bytes:
    try:
        proc = subprocess.run(cmd, capture_output=True, timeout=timeout)
    except subprocess.TimeoutExpired as e:
        raise AdbError(f"timeout running {' '.join(cmd)}") from e
    except FileNotFoundError as e:
        raise AdbError("adb not found on PATH") from e
    if proc.returncode != 0:
        raise AdbError(f"{' '.join(cmd)} failed: {proc.stderr.decode(errors='replace').strip()}")
    return proc.stdout


class Adb:
    def __init__(self, serial: Optional[str] = None, runner: Callable = _run, sleep: Callable = time.sleep):
        self.serial = serial
        self._run = runner
        self._sleep = sleep

    def _adb(self, *args: str, timeout: float = 60.0) -> bytes:
        base = ["adb"] + (["-s", self.serial] if self.serial else [])
        return self._run(base + list(args), timeout)

    def shell(self, command: str, timeout: float = 60.0) -> str:
        return self._adb("shell", command, timeout=timeout).decode(errors="replace")

    # ---- device and app lifecycle

    def device_info(self) -> dict:
        def prop(name):
            return self.shell(f"getprop {name}").strip()
        return {
            "model": prop("ro.product.model"), "sdk": prop("ro.build.version.sdk"),
            "release": prop("ro.build.version.release"), "abi": prop("ro.product.cpu.abi"),
            "serial": self.serial or "default",
        }

    def install(self, apk: str) -> None:
        self._adb("install", "-r", "-t", apk, timeout=300)

    def clear_app(self) -> None:
        self.shell(f"pm clear {PACKAGE}")

    def force_stop(self) -> None:
        self.shell(f"am force-stop {PACKAGE}")

    def start_app(self) -> None:
        self.shell(f"am start -n {ACTIVITY}")

    def wake(self) -> None:
        self.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; input keyevent 82")

    def screen_size(self) -> tuple:
        out = self.shell("wm size")
        for line in reversed(out.splitlines()):
            if "x" in line and ":" in line:
                w, h = line.split(":")[-1].strip().split("x")
                return int(w), int(h)
        raise AdbError(f"cannot read screen size from {out!r}")

    # ---- observe

    def dump_ui(self) -> str:
        return self._adb("exec-out", "uiautomator", "dump", "/dev/tty", timeout=30).decode(errors="replace")

    def screenshot(self) -> bytes:
        return self._adb("exec-out", "screencap", "-p", timeout=30)

    def logcat_clear(self) -> None:
        self._adb("logcat", "-c")

    def logcat_dump(self) -> str:
        return self._adb("logcat", "-d", "-v", "threadtime", timeout=60).decode(errors="replace")

    # ---- act

    def tap(self, x: int, y: int) -> None:
        self.shell(f"input tap {x} {y}")

    def long_press(self, x: int, y: int, ms: int = 1000) -> None:
        self.shell(f"input swipe {x} {y} {x} {y} {ms}")

    def swipe(self, x1: int, y1: int, x2: int, y2: int, ms: int = 300) -> None:
        self.shell(f"input swipe {x1} {y1} {x2} {y2} {ms}")

    def drag_and_drop(self, x1: int, y1: int, x2: int, y2: int, ms: int = 800) -> None:
        """Android's own drag and drop gesture (system drag). Apps that reorder by long-press need [long_press_drag]."""
        self.shell(f"input draganddrop {x1} {y1} {x2} {y2} {ms}")

    def long_press_drag(self, x1: int, y1: int, x2: int, y2: int, hold_ms: int = 700, steps: int = 12) -> None:
        """Touch down, hold still (so a long-press is recognised), move in steps, release. One shell call."""
        parts = [f"input motionevent DOWN {x1} {y1}", f"sleep {hold_ms / 1000:.2f}"]
        for i in range(1, steps + 1):
            x = x1 + (x2 - x1) * i // steps
            y = y1 + (y2 - y1) * i // steps
            parts.append(f"input motionevent MOVE {x} {y}")
        parts += ["sleep 0.2", f"input motionevent UP {x2} {y2}"]
        self.shell("; ".join(parts), timeout=120)

    def key_back(self) -> None:
        self.shell("input keyevent KEYCODE_BACK")

    def type_text(self, text: str) -> None:
        safe = text.replace(" ", "%s").replace("'", "").replace('"', "").replace("\\", "").replace(";", "").replace("&", "")
        self.shell(f"input text '{safe}'")
