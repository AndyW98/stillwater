# Iteration 4 — test results

## 2026-12-04 — v3.0.0 baseline

- 1,172 unit tests passed and lint reported zero errors. Strict MkDocs passed.
- Kover recorded 63.9% line coverage and 45.9% branch coverage. The
  [engineering baseline](../../testing/checkpoints/iteration-4.md) records the suite and coverage scope.

## 2026-12-04 — #112 staff-aware conversion and playback

- Branch `feat/iteration-4/112-staff-aware-playback` at `fe57dc5`, integrated into `milestone/iteration-4`.
- 1,184 unit tests passed and lint reported zero errors. Strict MkDocs passed.
- The rendered phone Play Along screen showed both staff choices for the sample score.
- Tests cover grand-staff playback, alternative parts, independent staff identity across pages,
  preserving offsets around empty staves, and repeat, seek, and loop behavior.
- Real OMR-provider output, rendered PDF cursor alignment, and audio still require a physical device.
