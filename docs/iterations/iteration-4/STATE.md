# Iteration 4 — state

Tracking issue: [#114](https://github.com/AndyW98/stillwater/issues/114). Updated 2026-12-04.

## Baseline (verified 2026-12-04)

- Default branch `main` at v3.0.0, clean and synced with `origin` (fast-forwarded from the
  iteration-3 merge and the 3.0.0 release commit).
- Iterations 1–3 integration branches are merged. Iteration-4 issues are **open and unimplemented**
  except where noted below; each carries a "Planning only" comment.
- `#30` is implemented and released (v2.12.0, ADTS + marker recovery) but not verified on a device.
- `#53` audit report exists at commit `9a348d4` (v2.2.0); findings `#57`, `#58`, `#59` were filed.
  Re-verify their status against v3.0.0 before treating them as open.
- The cloud workspace has the JDK, Android SDK, NDK, and CMake. Run unit tests, lint, and strict
  MkDocs before each code commit and check pushed changes in CI.
- No physical device/tablet is available. Device evidence items are marked blocked.

Integration is on `milestone/iteration-4` in [PR #116](https://github.com/AndyW98/stillwater/pull/116).
The related issues are collected in [GitHub milestone #1](https://github.com/AndyW98/stillwater/milestone/1).

## Execution queue (dependency order)

| # | Package | Depends on | Model cost (calls) | State |
|---|---|---|---|---|
| 0 | Baseline, checkpoint files, queue | — | 1 | done |
| 1 | **#112a** staff-aware playback defaults | — | 1–2 + 1 CI | implemented, device check pending |
| 2 | **#112b** conversion: group simultaneous staves into parts | #112a; OMR eval | 3–4 + 2 CI | implemented, device check pending |
| 3 | **#95** durable background conversion, progress, dedupe | #112b (links) | 4–6 + 2–3 CI | implemented, device check pending |
| 4 | **#94** hide generated MusicXML duplicates | #95 data model | 2 + 1 CI | queued |
| 5 | **#92** persistent Concert Mode exit | — | 1 + 1 CI | implemented, device check pending |
| 6 | **#107** auto-collapse reader sidebar | — | 1–2 + 1 CI | implemented, device check pending |
| 7 | **#96** visible Add to concert | #94 | 2 + 1 CI | implemented; generated-score exclusion depends on #94 |
| 8 | **#93** seamless setlist scrolling | #92, #107, setlist model (#28) | 3 + 2 CI | queued |
| 9 | **#25** screen-off recording | owner decision | 2–3 + 1 CI | blocked |
| 10 | **#30** crash-safe recording | device | 0–1 | shipped, recovery fixes verified locally, device check pending |
| 11 | **#53** audit triage (existing report) | — | 1–2 | queued |
| 12 | **#90** test/coverage audit | stable code | 3–4 | baseline published, follow-up queued |
| 13 | **#84 / #82** device + MobileSheets benchmarks | device, owner | 0 cloud (human) + 1 doc call | blocked |

Costs are coordinator model calls including review and one CI fix cycle; batched work reuses context.
Keep ≥20% of the daily budget free for integration and debugging.

## Blockers

1. **#25** needs an explicit owner decision on background recording (label
   `needs-owner-decision`). Do not change recording lifecycle before that.
2. No target device (Fold/tablet): #84, #82 and the device parts of #30/#95/#107 cannot be
   verified here.
3. #112b needs an OMR quality judgement (prompt/schema change) that also needs a device and a paid
   provider call; keep the structural part deterministic and unit-tested.

## Session log

- 2026-12-04: baseline, queue, #112a implementation on `feat/iteration-4/112-staff-aware-playback`.
- 2026-12-04: the owner assigned #92 and #107 to Codex for this work window. Claude has the
  remaining tickets and device follow-ups. The owner later reassigned #96 to Codex.
  [Ownership handoff](https://github.com/AndyW98/stillwater/issues/114#issuecomment-7424597425) ·
  [#96 reassignment](https://github.com/AndyW98/stillwater/issues/96#issuecomment-7426069138)
