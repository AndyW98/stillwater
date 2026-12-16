# AI usability harness

An agent that pursues a *goal* on an emulator or device, the way a person would, and records where it got stuck:
the path it took, backtracks, dead ends, and any moment a screen broke a rule we care about. It finds usability
problems the deterministic journeys (`app/src/androidTest`, see `docs/developer/e2e-tests.md`) cannot think of. It
does **not** replace them: a finding here becomes a regression test there once a person has confirmed it.

```
tests/ai-usability/
  run.py                  one-command runner
  config.example.json     copy to config.json (gitignored)
  scenarios/              persona + goal + outcome, no click paths
  fixtures/generate.py    synthetic PDF and MusicXML generator
  controller/             ADB adapter (adb.py) and accessibility-tree parser (a11y.py)
  agent/                  observe -> reason -> act -> verify loop, budgets, policies, reports, redaction
  reports/                run output (gitignored)
  test_*.py, fakes.py     unit tests, no device needed
```

## Run it

```sh
# Unit tests for the harness itself (no device, no network)
python3 -m unittest discover tests/ai-usability

# Offline heuristic policy against the attached emulator or device, all scenarios
python3 tests/ai-usability/run.py --scenario all --policy heuristic
python3 tests/ai-usability/run.py --scenario S1 --apk app/build/outputs/apk/debug/app-x86_64-debug.apk
```

The app needs a library to explore. In CI the `ai-usability` job installs the debug APK and a tiny seeding
instrumentation (`SeedLibraryForHarness`) that imports the synthetic files through the app's share path and links a
MusicXML to a PDF. On your own emulator, run
`adb shell am instrument -w -e class app.stillwater.e2e.SeedLibraryForHarness -e seed true app.stillwater.test/androidx.test.runner.AndroidJUnitRunner`
after `./gradlew :app:installDebug :app:installDebugAndroidTest`, or generate the files with
`python3 tests/ai-usability/fixtures/generate.py out/` and share them to Stillwater by hand.

Exit codes: `0` the harness ran (findings are results, not failures), `2` the harness crashed,
`1` findings present with `--fail-on-findings`. CI uses the default, so findings never fail the build.

## Scenarios

JSON files in `scenarios/`. Each has a **persona**, a **goal** written as an outcome, and:

- `success`: predicates on the accessibility tree that mean the goal was reached (`any_text`, `all_text`,
  `none_text`, `order_text`). They look at the end state; the trace shows the path.
- `invariants`: "when this is on screen, that must be too" rules checked on every screen. These are how a vanishing
  action (#123) is caught while the agent is busy with something else.
- `heuristic`: hints for the offline policy **only** (keywords, scripted drags, text to type). Never sent anywhere.
- `max_actions`, `max_seconds`, and `setup` (for example `wrong_turn`, a label tapped before the agent starts, for the
  recovery scenario).

| ID | Covers |
|---|---|
| S1-musicxml-action | PDF to MusicXML: switch or convert action visible outside Concert Mode, may hide inside it (#123) |
| S2-concert-reorder | Build a concert and put pieces in order by dragging (#118) |
| S3-playback-and-concert-mode | Start and stop playback; enter and exit Concert Mode |
| S4-navigation-recovery | Deliberate wrong turn, then find the way back |

## Policies

- `heuristic` (default): offline and deterministic. Matches the scenario's keywords against accessibility labels,
  never taps the same control twice on a screen, avoids destructive labels, scrolls once, backs out, then gives up.
  It cannot judge anything; it makes the harness runnable in CI without a key and finds dead ends.
- `anthropic`: calls the Messages API over HTTPS (`urllib`, no SDK). Needs `ANTHROPIC_API_KEY` in the environment.
  Default model `claude-sonnet-5-5`, set in `config.json` (`anthropic.model`). It sends the persona, the goal,
  recent actions and the redacted accessibility tree; a screenshot only when `anthropic.send_screenshot` is true.
  The policy is built only when you ask for it with `--policy anthropic`; nothing else in the harness uses the network.

## Budgets

Every scenario has hard limits, checked before each step: `max_actions`, `max_seconds`, and for the paid policy
`max_cost_usd` (computed from the API's token usage and the prices in the config: check them against Anthropic's
current price list). Hitting one ends the run and is recorded as a finding.

## Reports

`reports/<timestamp>/summary.md` and `summary.json`, plus per scenario `report.md`, `trace.json`, `stepNN.png`
(screenshot), `stepNN.xml` (accessibility dump) and `logcat.txt`. Each carries the build SHA, device model, API
level and ABI, policy, model and prompt version, and these metrics: completion, steps, seconds, backtracks
(a back press, or an action that lands on an already-seen screen), dead ends (an action that changed nothing
visible, or a policy that gave up), findings. An app crash in logcat is a finding.

## Limits

- The accessibility tree shows labels, not looks. Contrast, clutter, touch-target size and animation are not judged.
- The heuristic policy follows keywords; "completed" there means the keywords led to the success state, not that a
  stranger would manage. Use the `anthropic` policy for judgement, and a person for taste.
- Long-press-and-drag uses `input motionevent` (Android 12+). Android's `input draganddrop` is also wrapped but
  does not trigger Compose's long-press-then-drag.
- Success predicates look at the end state. The agent can reach it by an odd path; read the trace.
- Findings are leads. Some will be harness limits, not app bugs. A model can misread a screen.
- Audio, biometrics, stylus, pedals, PiP and real LAN peers are out of reach; see the manual checklist in
  `docs/developer/e2e-tests.md`.

## Privacy

- **Synthetic fixtures only.** The PDF and MusicXML are generated in code. Never point the harness at a library with
  real files, and never at a device signed in to anything you care about: the agent taps things.
- **Redaction.** Before text is saved in a report or sent to a model, emails, URLs, phone-number-like digits and
  token-like strings are replaced (`agent/redact.py`). Screenshots are not redacted: they are not sent unless you
  turn `send_screenshot` on, and they are saved only under the gitignored `reports/`. Look at them before sharing.
- **Nothing is filed automatically.** The harness never creates issues, comments or pull requests. A person reads
  the report and decides.
- **No key, no call.** Without `--policy anthropic` and `ANTHROPIC_API_KEY`, nothing leaves the machine.
- The agent avoids destructive controls (delete, remove, sign out, reset) by label, but this is a convenience, not a
  safety guarantee: run it on a disposable emulator.
