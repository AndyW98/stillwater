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

## 2026-12-04 — #30 recording recovery

- The v3.0.0 marker probe hid playable audio with a corrupt marker. The same probe found it after the fix.
- The combined suite passed 1,188 tests with zero lint errors. Strict MkDocs passed. The 13 recording
  recovery tests include unreadable metadata,
  a transient read failure, recovery after a library row was committed, and an ingest scheduling failure.
- Across #112 and #30, Kover reported 12,964/20,161 lines (64.3%) and 9,230/19,967 branches
  (46.2%). For the recording package, it reported 409/502 lines (81.5%) and 226/376 branches
  (60.1%).
- Force-killing the app mid-recording and playing the result still require a physical device.

## 2026-12-04 — #92 persistent Concert Mode exit

- Two Compose regressions check one-tap exit with the controls hidden, return to the PDF reader,
  and ending a setlist with the controls either hidden or open. The combined suite passed 1,190 tests with zero lint errors.
  Strict MkDocs passed.
- The phone render shows the labelled back arrow above the sample score's first staff.
- Verify the exit and page turns on a Fold or tablet in both orientations, with Android gesture
  and three-button navigation.

## 2026-12-04 — #107 collapsible score navigation

- The combined suite passed 1,192 tests with zero lint errors. Strict MkDocs passed. MusicXML routing
  starts with the sidebar collapsed for each
  new score, and book PDFs retain the ordinary rail. The half-page PDF fixture starts on page two
  and checks that the page and its bounds survive opening, closing, and Android Back.
- The tablet render shows the navigation chevron apart from the drawing handle and notation.
  The user guide uses the inspected screenshot.
- On a real phone and tablet, open a PDF score and a MusicXML score. Check the handle with TalkBack
  and both orientations, and confirm that toggling preserves zoom, annotations, and active playback.

## 2026-12-05 — #96 visible Add to concert

- The combined suite passed 1,192 tests with zero lint errors. Strict MkDocs passed.
- The 360 dp phone scenario selected an imported MusicXML score, exposed the action, added a PDF to
  the selection, opened the picker, and verified confirmation and both saved programme entries.
- The phone render was inspected. Device verification and generated-score exclusion (#94) are pending.

## 2026-12-05 — #95 durable PDF conversion

- The combined suite passed 1,201 tests with zero lint errors. Strict MkDocs passed. Focused checks
  cover WorkManager deduplication, saved-result
  recovery, notification routing and permission, suppressing notifications when AI is off, and
  preventing OkHttp from replaying a tracked paid request.
- The rendered phone dialog shows progress, a close action, and a stop action with a confirmation.
- On a device, use an approved provider to convert a PDF. Navigate away and return during work.
  Background and interrupt a test job to verify notification, recovery, the original PDF and its
  MusicXML toggle, and the warning before a new paid submission. The automated tests use fixtures.

## 2026-12-05 — #90 and #53 regression follow-up

- Branch `test/iteration-4/90-regression-gaps`. The suite passed 1,219 tests (18 added) with zero
  failures and zero lint errors. Kover recorded 65.9% line coverage (13,570/20,602) and 47.6% branch
  coverage (9,786/20,551), measured with the baseline scope.
- New tests cover hostile MXL archives, the read-only LAN endpoint and path-shaped ids, restore of
  hostile or damaged version payloads and saved-position rules, and the real `queue_download` action
  behind the approval flow. Three deliberate breaks made the matching tests fail.
- Triage found no release-blocking defect. [#117](https://github.com/AndyW98/stillwater/issues/117)
  tracks a P2 hardening gap in restore. See the
  [checkpoint](../../testing/checkpoints/iteration-4.md) for the full table and device-only checks.
