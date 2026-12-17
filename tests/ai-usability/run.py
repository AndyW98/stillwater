#!/usr/bin/env python3
"""One-command runner.

    python3 tests/ai-usability/run.py --scenario all --policy heuristic

Exit code: 0 when the harness ran (findings are results, not failures), 2 when the harness itself crashed,
1 only with --fail-on-findings and findings present.
"""
from __future__ import annotations

import argparse
import json
import sys
import traceback
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

from agent import policies, report  # noqa: E402
from agent.budget import Budget  # noqa: E402
from agent.loop import run_scenario  # noqa: E402
from agent.model import Scenario  # noqa: E402
from controller.adb import Adb  # noqa: E402


def load_scenarios(which: str) -> list:
    files = sorted((HERE / "scenarios").glob("*.json"))
    scenarios = [Scenario.from_dict(json.loads(f.read_text())) for f in files]
    if which == "all":
        return scenarios
    wanted = set(which.split(","))
    chosen = [s for s in scenarios if s.id in wanted or s.id.split("-")[0] in wanted]
    if not chosen:
        raise SystemExit(f"no scenario matches {which!r}; available: {[s.id for s in scenarios]}")
    return chosen


def main(argv=None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--scenario", default="all", help="'all', an id, or a comma list (S1, S2-concert-reorder, ...)")
    p.add_argument("--policy", choices=["heuristic", "anthropic"], default=None)
    p.add_argument("--config", default=None, help="JSON config (see config.example.json)")
    p.add_argument("--serial", default=None, help="adb serial")
    p.add_argument("--apk", default=None, help="install this APK first")
    p.add_argument("--out", default=str(HERE / "reports"))
    p.add_argument("--max-actions", type=int, default=None)
    p.add_argument("--max-seconds", type=float, default=None)
    p.add_argument("--max-cost-usd", type=float, default=None)
    p.add_argument("--no-screenshots", action="store_true")
    p.add_argument("--fail-on-findings", action="store_true")
    args = p.parse_args(argv)

    config = json.loads(Path(args.config).read_text()) if args.config else {}
    policy_name = args.policy or config.get("policy", "heuristic")
    bcfg = config.get("budget", {})
    adb = Adb(args.serial or config.get("adb_serial"))
    settle = float(config.get("settle_seconds", 1.0))
    started = datetime.now(timezone.utc)
    out_root = Path(args.out) / started.strftime("%Y%m%d-%H%M%S")

    try:
        apk = args.apk or config.get("apk")
        if apk:
            adb.install(apk)
        scenarios = load_scenarios(args.scenario)
        device = adb.device_info()
        traces, model = [], None
        for sc in scenarios:
            policy = policies.make_policy(policy_name, sc, config)
            model = policy.model
            budget = Budget(
                max_actions=args.max_actions or min(sc.max_actions, int(bcfg.get("max_actions", sc.max_actions))),
                max_seconds=args.max_seconds or min(sc.max_seconds, float(bcfg.get("max_seconds", sc.max_seconds))),
                max_cost_usd=args.max_cost_usd if args.max_cost_usd is not None else float(bcfg.get("max_cost_usd", 1.0)),
            )
            print(f"== {sc.id}: {sc.title}", flush=True)
            trace = run_scenario(sc, adb, policy, budget, out_root / sc.id, settle=settle, save_screens=not args.no_screenshots)
            print(f"   completed={trace['completed']} steps={trace['metrics']['steps']} findings={trace['metrics']['findings']} ({trace['end_reason']})", flush=True)
            traces.append(trace)
        header = report.run_header(sha=report.build_sha(HERE.parents[1]), device=device, policy=policy_name, model=model,
                                   prompt_version=policies.PROMPT_VERSION, started=started)
        report.write_run(out_root, header, traces)
        print(f"Reports: {out_root}")
        print((out_root / "summary.md").read_text())
        return 1 if args.fail_on_findings and any(t["findings"] for t in traces) else 0
    except Exception:  # a harness crash, not a usability finding
        traceback.print_exc()
        return 2


if __name__ == "__main__":
    sys.exit(main())
