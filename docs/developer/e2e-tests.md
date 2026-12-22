# End-to-end tests

Two layers sit above the JVM unit tests (see [Testing](testing.md)):

- **Deterministic journeys** (`app/src/androidTest`): Compose UI tests that drive the real `MainActivity` on an
  emulator, from cleared app data, through the same paths a user takes.
- **AI usability harness** (`tests/ai-usability`): an agent that pursues a goal on the emulator and reports where a
  person would get stuck. It explores; it does not replace the journeys. See
  [the harness README](https://github.com/AndyW98/stillwater/blob/main/tests/ai-usability/README.md).

Neither runs in the Robolectric unit-test job. They need an emulator (or a device), so CI runs them in
`.github/workflows/e2e.yml` on a KVM-accelerated runner.

## How the journeys work

- **Clean state.** The suite uses the AndroidX Test Orchestrator with `clearPackageData`, so every test starts from
  empty app data: no library, no concerts, AI switched off.
- **Real seeding.** Files arrive through a *Share to Stillwater* intent (`IncomingShare`) carrying `content://`
  URIs, exactly as another app would send them. The fixtures are generated in code (`Fixtures.kt`): a three-page
  PDF with a valid xref table and a two-measure MusicXML scale. No third-party or copyrighted content.
- **No sleeps.** Tests wait on what the user would see (`waitUntil` on text or content descriptions). Titles in a
  fixture's file name become the library titles (`Alpha Etude`, `Beta Etude`, ...).
- **Failure evidence.** A failing test saves a screenshot to `/sdcard/e2e-failures` on the device. CI uploads those,
  the Gradle test reports and the full logcat as the `e2e-reports` artifact.

## Journeys

| ID | Journey | Class | Suite | Depends on |
|---|---|---|---|---|
| E2E-01 | Import PDFs, add to a concert, drag an Unordered piece into the performance order, reorder by drag, leave and reopen the editor, recreate the activity, relaunch the app: the order persists | `ConcertJourneysTest.e2e01_dragReorderPersists` | full | #118 fix |
| E2E-02 | Start Concert Mode, go to the next piece, end the concert | `ConcertJourneysTest.e2e02_concertModeNextAndExit` | smoke | |
| E2E-03 | Open a PDF in the reader and go back; open a MusicXML score and go back | `ReaderJourneysTest.e2e03_openPdfAndMusicXmlAndGoBack` | smoke | |
| E2E-04a | A PDF linked to its MusicXML shows the *Page* / *MusicXML* / *MIDI* chooser outside Concert Mode, hides it inside, and gets it back on exit | `MusicXmlActionTest.e2e04a_switchActionVisibleOutsideConcertMode` | full | #123 fix |
| E2E-04b | A PDF with no MusicXML shows *Convert to MusicXML* (AI on) outside Concert Mode, hides it inside, and gets it back on exit | `MusicXmlActionTest.e2e04b_convertActionVisibleWhenNotLinked` | full | #123 fix |
| E2E-05 | Send the app to the background and bring it back, then recreate the activity: the reader stays on the same page | `ReaderJourneysTest.e2e05_backgroundRestoreKeepsPage` | smoke | |
| E2E-06 | Metronome in the score viewer starts and stops (no audio assertion) | `ReaderJourneysTest.e2e06_metronomeStartStop` | full | |
| E2E-07a | Select three PDFs, review, convert; recreate and relaunch while they run; one is refused and only that one is retried, with one draft per score | `BulkConversionJourneyTest.e2e07a_selectedScoresConvertAndTheFailedOneIsRetried` | smoke | |
| E2E-07b | Convert all PDFs, then cancel the batch while the first score runs: nothing else is sent | `BulkConversionJourneyTest.e2e07b_convertAllCanBeCancelled` | full | |

### Three honest limits

- **E2E-07 uses a stand-in provider.** `FakeVisionServer` answers on the emulator's own loopback address with fixed
  music, so nothing leaves the device or costs money. It says nothing about how well a real model reads a score.
- **E2E-04a writes the link itself.** A PDF gets its MusicXML link (`musicxml_of`) only when the AI conversion
  finishes, and that needs a provider and a key. There is no AI-free way to create the link in the UI, so the test
  imports a MusicXML through the share path and then writes the same `FileLinkEntity` the converter writes, through
  the app's own DAO. Everything after that is real UI. E2E-04b needs only the AI master switch
  (`AiSettings.setEnabled`).
- **E2E-01 and E2E-04 guard the #118 and #123 fixes.** They are in the smoke suite, so a regression in concert
  drag-and-drop or in the PDF reader's MusicXML action fails every push.

## Suites

| Run | When | Selected by |
|---|---|---|
| Smoke | every push to `iteration-5/**`, every pull request | `annotation=Smoke` |
| Full | pushes to `milestone/**`; *Run workflow* (default) | every journey |

When a journey fails, the test logs every Compose root's semantics tree under the tag `E2E-TREE`, and the workflow
prints those lines, so the log shows what was on screen.

## Running locally

```sh
# An emulator or device must be attached (API 26+; the CI uses a Pixel 6 profile on API 35, x86_64)
./gradlew :app:connectedDebugAndroidTest

# Only the smoke subset
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.annotation=app.stillwater.e2e.Smoke

# One class
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.stillwater.e2e.ConcertJourneysTest
```

The orchestrator clears the app's data before each test, so a local run erases whatever the app holds on that
device. Use an emulator, not the phone with your library on it.

## Workflow to test map

`.github/workflows/e2e.yml`:

| Job | Runs | Test IDs |
|---|---|---|
| `harness-tests` | `python3 -m unittest discover tests/ai-usability` | harness unit tests |
| `journeys` | `:app:connectedDebugAndroidTest` on an API 35 x86_64 emulator | E2E-01 to E2E-06 per the suite above |
| `ai-usability` | manual only: seeds the synthetic library, runs the heuristic harness | scenarios S1 to S4 |

The job summary shows the commit SHA and the emulator's API level and ABI.

## Flaky-test policy

1. A test that fails once and passes on re-run is flaky, not green. Open an issue the same day with the artifact
   link; do not just re-run until it passes.
2. Fix the cause: wait on a visible condition, never add a fixed sleep or raise a timeout without saying why.
3. A test may be quarantined only by tagging it (for example removing `@Smoke` so it runs in the full suite) with a
   comment linking the issue. Never `@Ignore` it, never delete an assertion to get green.
4. A quarantined test that stays red for two weeks is either fixed or the journey is rewritten; it is not left
   to rot.
5. A real app bug found by a journey is reported and fixed in the app, not worked around in the test.

## Manual checklist for a physical device

The emulator cannot cover these. Run them before a release, on at least one phone and one tablet or foldable.

- [ ] **Gestures:** pinch-zoom and pan in the PDF reader; swipe page turns; long-press and drag a piece in a concert
      programme with a real finger, including dragging to the edge of a long list (it should scroll).
- [ ] **Stylus:** draw, erase (stroke and point) and undo on a PDF with a stylus; palm rejection; ink is still there
      after closing and reopening.
- [ ] **Pedal:** a Bluetooth page-turn pedal turns pages in the reader and moves to the next piece after the last page
      in Concert Mode.
- [ ] **Audio:** the metronome clicks in time and stops; MusicXML playback sounds and stops; a recording of a score
      captures sound and shows its level; read-aloud speaks and stops.
- [ ] **Picture-in-picture:** a playing video continues in PiP when leaving the app and returns to full screen.
- [ ] **Biometrics:** with App lock on, the app locks when backgrounded and unlocks with fingerprint or face; the
      fallback PIN works.
- [ ] **Fold and tablet:** unfold mid-reading (same page, no restart); two-page layout in landscape; the concert
      editor and library layouts at tablet width.
- [ ] **Background and battery:** sharing to your other devices keeps working with the screen off and battery
      optimisation on; a long yt-dlp download finishes in the background.
- [ ] **Concert Mode:** system bars stay hidden; screen stays on; no notifications interrupt.
- [ ] **LAN:** two real devices discover each other and stream a file without copying it.
