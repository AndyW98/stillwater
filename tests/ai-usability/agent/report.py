"""Markdown and JSON reports for a harness run."""
from __future__ import annotations

import json
import os
import subprocess
from datetime import datetime, timezone
from pathlib import Path


def build_sha(repo: Path) -> str:
    sha = os.environ.get("GITHUB_SHA")
    if sha:
        return sha
    try:
        return subprocess.run(["git", "-C", str(repo), "rev-parse", "HEAD"], capture_output=True, text=True, timeout=10).stdout.strip() or "unknown"
    except Exception:
        return "unknown"


def run_header(*, sha: str, device: dict, policy: str, model, prompt_version: str, started: datetime = None) -> dict:
    return {
        "started": (started or datetime.now(timezone.utc)).isoformat(timespec="seconds"),
        "build_sha": sha, "device": device, "policy": policy, "model": model, "prompt_version": prompt_version,
    }


def scenario_markdown(trace: dict, header: dict) -> str:
    m = trace["metrics"]
    lines = [
        f"# {trace['scenario']}: {trace['title']}", "",
        f"- **Outcome:** {'completed' if trace['completed'] else 'not completed'} ({trace['end_reason']})",
        f"- **Persona:** {trace['persona']}", f"- **Goal:** {trace['goal']}",
        f"- **Metrics:** {m['steps']} actions, {m['seconds']}s, {m['backtracks']} backtracks, {m['dead_ends']} dead ends, "
        f"{m['findings']} findings, cost ${m['cost_usd']}",
        f"- **Build:** `{header['build_sha'][:12]}` on {header['device'].get('model', '?')} "
        f"(API {header['device'].get('sdk', '?')}, {header['device'].get('abi', '?')})",
        f"- **Policy:** {header['policy']}" + (f" / {header['model']}" if header.get("model") else "") + f" (prompt {header['prompt_version']})",
        "", "## Findings", "",
    ]
    if trace["findings"]:
        lines += [f"- **{f['kind']} / {f['id']}** (step {f['step']}): {f['message']}" for f in trace["findings"]]
    else:
        lines.append("None.")
    lines += ["", "## Trace", ""]
    for s in trace["steps"]:
        lines.append(f"{s['step']}. {s.get('described') or 'screen only'}" + (f" - {s['action'].get('reason')}" if s.get("action") and s["action"].get("reason") else ""))
    lines += ["", "Screenshots (`stepNN.png`), accessibility dumps (`stepNN.xml`) and `logcat.txt` are next to this file.", ""]
    return "\n".join(lines)


def summary_markdown(traces: list, header: dict) -> str:
    lines = [
        "# AI usability run", "",
        f"Build `{header['build_sha'][:12]}` · {header['device'].get('model', '?')} API {header['device'].get('sdk', '?')} "
        f"{header['device'].get('abi', '?')} · policy **{header['policy']}**" + (f" ({header['model']})" if header.get("model") else "")
        + f" · prompt {header['prompt_version']} · started {header['started']}", "",
        "Findings are leads for a human to look at, not verdicts. Nothing here files issues.", "",
        "| Scenario | Completed | Actions | Seconds | Backtracks | Dead ends | Findings |", "|---|---|---|---|---|---|---|",
    ]
    for t in traces:
        m = t["metrics"]
        lines.append(f"| {t['scenario']} | {'yes' if t['completed'] else 'no'} | {m['steps']} | {m['seconds']} | {m['backtracks']} | {m['dead_ends']} | {m['findings']} |")
    heads = [(t["scenario"], f) for t in traces for f in t["findings"]]
    lines += ["", "## Headline findings", ""]
    lines += [f"- `{s}` **{f['id']}**: {f['message']}" for s, f in heads] or ["None."]
    return "\n".join(lines) + "\n"


def write_run(out_root: Path, header: dict, traces: list) -> Path:
    out_root.mkdir(parents=True, exist_ok=True)
    (out_root / "summary.md").write_text(summary_markdown(traces, header))
    (out_root / "summary.json").write_text(json.dumps({"header": header, "scenarios": traces}, indent=2))
    for t in traces:
        d = out_root / t["scenario"]
        d.mkdir(parents=True, exist_ok=True)
        (d / "report.md").write_text(scenario_markdown(t, header))
    return out_root
