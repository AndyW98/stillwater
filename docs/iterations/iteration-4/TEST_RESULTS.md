# Iteration 4 — test results

Only executed checks are listed. Local Gradle is unavailable (no JDK/Android SDK on this machine);
CI is the authority.

## 2026-12-04 — #112a staff-aware playback

- Branch: `feat/iteration-4/112-staff-aware-playback`
- Local: `git diff --check` clean; no compiler available.
- Unit tests added in `PracticeVoicesTest`:
  - grand-staff part plays both staves by default, labels `Piano · Staff 1/2`, either staff alone
  - alternative parts default to the top part
  - skip rests follows every staff of a grand staff
- CI: **pending push** (record run URL and conclusion here when the run finishes).

## Baseline commands for future runs (on a machine with the toolchain)

```
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```
