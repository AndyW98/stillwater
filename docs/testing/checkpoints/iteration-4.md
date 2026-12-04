# Iteration 4 engineering baseline

This baseline records Stillwater at commit `c2773d3415c5fa561cb21f5ef0f45112e6238c39`
(v3.0.0) for [#114](https://github.com/AndyW98/stillwater/issues/114),
[#53](https://github.com/AndyW98/stillwater/issues/53), and
[#90](https://github.com/AndyW98/stillwater/issues/90). The previous audit covered v2.2.0.
The Iteration 3 merge and the v3.0.0 tag differ only in generated release metadata.

## Build and test evidence

| Check | Evidence |
| --- | --- |
| Debug APKs, unit tests, lint, coverage, and strict docs | [CI at the Iteration 3 merge](https://github.com/AndyW98/stillwater/actions/runs/47265126878) completed successfully. |
| Signed installable baseline | [v3.0.0](https://github.com/AndyW98/stillwater/releases/tag/v3.0.0) publishes arm64-v8a, armeabi-v7a, and x86_64 APKs and a SHA-256 manifest. |
| Local measurement | Run `./gradlew :app:testDebugUnitTest :app:lintDebug :app:koverXmlReportDebug`. Read the JUnit and lint XML reports and record the Kover aggregate and package counters below. |

## Findings

| Priority and issue | Evidence | Regression to verify |
| --- | --- | --- |
| P0 scope · [#95](https://github.com/AndyW98/stillwater/issues/95) | `ConvertScoreDialog` owns the conversion coroutine and progress. `ScoreConversions` delegates the provider call and saves the draft after the conversion completes. Leaving the composition can cancel the local request and remove its state. | Navigate away and return during a conversion. Reattach to the same job and check that its status and linked result remain available. After simulated process death, distinguish interrupted work from a queued request and check that no paid request is repeated automatically. |
| P0 scope · [#112](https://github.com/AndyW98/stillwater/issues/112) | Iteration 3 gained part and voice playback. The v3.0.0 practice parser identifies tracks by part and voice. Staff identity is needed to distinguish reused voice numbers, selectable alternative lines, and a grand staff. | Compare top and bottom alternatives across system breaks, a true grand staff with both hands, and an ensemble. Verify repeat, seek, and loop behavior on the selected track. |
| P1 · [#30](https://github.com/AndyW98/stillwater/issues/30) | `TakeStore.list()` skips a corrupt marker, while `orphanAudio()` excludes audio whose marker still exists. The stated orphan fallback is therefore unreachable for that take. `TakeIngest.ingest()` also treats a failed ADTS scan like an empty take. | Recover otherwise playable audio beside an unreadable marker. Simulate a scan I/O failure and check that the audio is kept. |
| P2 · [#30](https://github.com/AndyW98/stillwater/issues/30) | `TakeIngest.ingest()` adds to the library and then removes the pending take files. Process death between those operations can show a second copy after the next launch. | Simulate an interruption after library admission and retry recovery. The library should retain a single recording and its score link. |

The P0 entries are the priorities assigned by the iteration plan. The P1 recording finding
describes inaccessible or prematurely discarded recovery data. The P2 finding describes duplicate
rows after an interruption. Keep remediation on the linked tickets.

## Reviewed boundaries

- Peer reads use the `LibrarySource` implementations and the Ktor read-only library server. The
  existing peer trust model and separate per-device catalogs remain in scope for regression.
- The updater checks release metadata, download size, checksum, and Android package identity.
  Its verified APKs use a dedicated non-exported provider. Peer PDF cache files stay outside it.
- Backup file-ID checks added after the v2.2.0 audit are exercised by the backup tests. Continue
  checking file, version, and link preservation on restore.
- Android key storage, OS installer consent, microphone and codec behavior, the platform PDF
  renderer, and native speech/model execution retain device acceptance requirements. The JVM
  tests exercise the available fakes and ports.
- The local language model guards native unload with a mutex. The speech wrappers keep the
  engine alive while a call is in use. A phone or tablet run is required for cancellation latency,
  CPU compatibility and memory behavior under pressure.

## Device run sheet

Use the [musician acceptance template](../MUSICIAN_ACCEPTANCE.md) for observations and sign-off.
Record the exact app build, Android version, hardware, score page counts and sizes, and input
accessories. Use the same test library in both apps for the MobileSheets comparison.

| Ticket | Reproduce on a Fold and the target tablet | Record |
| --- | --- | --- |
| [#84](https://github.com/AndyW98/stillwater/issues/84) | Open a short reference PDF and a large scanned score from a cold start. Turn pages by touch and pedal. Scroll, zoom, annotate, rotate, switch to split/two-page modes where offered, then background and resume. | Open and page-turn times, memory from `adb shell dumpsys meminfo app.stillwater`, any missed turns and recovery behavior. Record repeated runs and the observed range. |
| [#82](https://github.com/AndyW98/stillwater/issues/82) | In each app independently import a score, find it by title and metadata, annotate a page, turn with a pedal, make a setlist, perform offline, and export or restore. Let the musician try the workflows without coaching. | Steps taken, points of confusion, observed capability gaps, issue links, ranked severity and the musician's decision. |
| [#53](https://github.com/AndyW98/stillwater/issues/53) | On a local network without internet, stream a PDF from a second allowlisted device. Check pages and annotations, then disconnect and reconnect the peer. Explicitly download a second score. | Whether the viewer kept a temporary cache or a durable library copy, how uncached pages fail, version integrity, and recording links where supported. |
| [#30](https://github.com/AndyW98/stillwater/issues/30) | Record with the built-in microphone and, where available, a USB input. Interrupt an in-progress test take by killing the process. Relaunch and open the recovered recording from the library. | Whether the recovered recording is playable and linked once to the score, the audible tail lost at interruption, and the recovery message. |

Device observations are pending. [#25](https://github.com/AndyW98/stillwater/issues/25) separately
requires approval for microphone recording to continue after the app goes to the background.
