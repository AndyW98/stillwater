# Musician checkpoint acceptance template

Copy this template for each candidate checkpoint to `docs/testing/checkpoints/<checkpoint>.md`.

## Candidate
- Checkpoint / iteration label:
- Candidate commit and APK download:
- Device(s), Android version, tablet orientation, stylus/pedal:
- Evaluator:
- Date:
- Features included, excluded and known limitations:

## Independent usability tasks
Prepare 5–10 realistic tasks from the relevant `docs/ROADMAP.md` checkpoint. Let the musician work **without coaching**. Record for each:
| Task | Expected behavior | Observed behavior | Pass / fail | Friction / severity |
| --- | --- | --- | --- | --- |
| Example: import and open a score | Score opens and can be found again | | | |

## Reliability and engineering evidence
- Automated tests / lint / build: command, commit, result
- Offline operation:
- Data safety / recovery:
- Stylus, pedal, recording and device checks (as applicable):
- Known issues, linked GitHub issues:

## Decision
- Musician assessment: **Accept / Needs changes / Defer** and explanation
- Owner release decision: **Go / Fix / Defer**
- Required fixes and issue links:
- Deferred scope and justification:
- Retest date / notes:

**Gate:** automated success alone is not usability acceptance; musician feedback and owner release approval must be recorded before merging a checkpoint to `main`.
