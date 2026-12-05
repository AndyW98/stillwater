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
| Local unit suite | `./gradlew :app:testDebugUnitTest`. The JUnit XML reports record 1,172 tests, zero failures, and zero skips. |
| Local lint | `./gradlew :app:lintDebug`. The lint XML contains zero errors. |
| Local coverage | `./gradlew :app:koverXmlReportDebug`. The XML report measures 12,713 of 19,880 lines (63.9%) and 8,993 of 19,581 branches (45.9%). |

## Findings

| Priority and issue | Evidence | Regression to verify |
| --- | --- | --- |
| P0 scope · [#95](https://github.com/AndyW98/stillwater/issues/95) | `ConvertScoreDialog` owns the conversion coroutine and progress. `ScoreConversions` delegates the provider call and saves the draft after the conversion completes. Leaving the composition can cancel the local request and remove its state. | Navigate away and return during a conversion. Reattach to the same job and check that its status and linked result remain available. After simulated process death, distinguish interrupted work from a queued request and check that no paid request is repeated automatically. |
| P0 scope · [#112](https://github.com/AndyW98/stillwater/issues/112) | Iteration 3 gained part and voice playback. The v3.0.0 practice parser identifies tracks by part and voice. Staff identity is needed to distinguish reused voice numbers, selectable alternative lines, and a grand staff. | Compare top and bottom alternatives across system breaks, a true grand staff with both hands, and an ensemble. Verify repeat, seek, and loop behavior on the selected track. |
| P1 · [#30](https://github.com/AndyW98/stillwater/issues/30) | `TakeStore.list()` skips a corrupt marker, while `orphanAudio()` excludes audio whose marker still exists. The stated orphan fallback is therefore unreachable for that take. `TakeIngest.ingest()` also treats a failed ADTS scan like an empty take. | Recover otherwise playable audio beside an unreadable marker. Simulate a scan I/O failure and check that the audio is kept. |
| P2 · [#30](https://github.com/AndyW98/stillwater/issues/30) | `TakeIngest.ingest()` adds to the library and then removes the pending take files. Process death between those operations can show a second copy after the next launch. | Simulate an interruption after library admission and retry recovery. The library should retain a single recording and its score link. |

A local probe of the v3.0.0 `TakeStore` reproduced the corrupt-marker finding: the audio appeared in neither the marker-backed nor orphan recovery list. The P0 entries are the priorities assigned by the iteration plan. The P1 recording finding
describes inaccessible or prematurely discarded recovery data. The P2 finding describes duplicate
rows after an interruption. Keep remediation on the linked tickets.

## Reviewed boundaries

- Peer reads use the `LibrarySource` implementations and the Ktor read-only library server. The
  existing peer trust model and separate per-device catalogs remain in scope for regression.
  `PeerViewCache` fills a temporary seekable cache file before opening a remote PDF. The Android
  renderer cannot open a partially received document. Disconnect once during fetch and once
  after the viewer opens. A completed cache can continue to display the original; peer ink
  layers have their own availability and may still need a live peer.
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

## Architecture and maintainability

A scan of explicit Kotlin imports found reciprocal dependencies between `data` and `versions`,
`peer` and `source`, `source` and `versions`, and `lock` and `ui`. The app has one Gradle module,
and these are package dependencies. `AppContainer` still owns the composition root,
`LibrarySource` owns browsing and opening media, and `IngestPipeline` owns changes from pending
to ready. Preserve those boundaries in the conversion and recovery repairs. The shell (1,059
lines) and PDF reader view model (824 lines) remain large. Treat their size and reciprocal
imports as P3 maintenance observations. Avoid moving code across those boundaries as part of
unrelated reliability fixes.

## Coverage inventory

Kover excludes generated Room implementations, Compose singleton holders, and `BuildConfig`.
Opt-in graphics tests run without coverage instrumentation. The figures group production packages
by first level and show UI packages separately. Use the same filters when comparing later runs.

| Production package | Lines | Branches |
| --- | ---: | ---: |
| `(app root)` | 186/332 (56.0%) | 18/138 (13.0%) |
| `ai` | 2,254/2,819 (80.0%) | 1,298/2,371 (54.7%) |
| `audio` | 59/281 (21.0%) | 35/186 (18.8%) |
| `backup` | 341/436 (78.2%) | 324/720 (45.0%) |
| `concerts` | 153/160 (95.6%) | 157/214 (73.4%) |
| `core` | 32/32 (100.0%) | 43/48 (89.6%) |
| `data` | 491/502 (97.8%) | 183/266 (68.8%) |
| `downloads` | 30/38 (78.9%) | 4/4 (100.0%) |
| `extract` | 77/147 (52.4%) | 96/182 (52.7%) |
| `ingest` | 553/606 (91.3%) | 409/597 (68.5%) |
| `isolation` | 554/621 (89.2%) | 426/559 (76.2%) |
| `lock` | 26/57 (45.6%) | 18/32 (56.2%) |
| `peer` | 287/442 (64.9%) | 202/448 (45.1%) |
| `playback` | 64/64 (100.0%) | 54/62 (87.1%) |
| `recording` | 397/489 (81.2%) | 221/370 (59.7%) |
| `score` | 2,399/2,543 (94.3%) | 2,262/3,153 (71.7%) |
| `source` | 299/320 (93.4%) | 164/246 (66.7%) |
| `storage` | 52/57 (91.2%) | 38/48 (79.2%) |
| `subscriptions` | 37/45 (82.2%) | 10/14 (71.4%) |
| `ui` | 423/490 (86.3%) | 270/444 (60.8%) |
| `ui.ai` | 238/928 (25.6%) | 168/1,064 (15.8%) |
| `ui.components` | 118/141 (83.7%) | 75/138 (54.3%) |
| `ui.concerts` | 33/490 (6.7%) | 9/504 (1.8%) |
| `ui.downloads` | 5/127 (3.9%) | 13/90 (14.4%) |
| `ui.image` | 0/92 (0.0%) | 0/68 (0.0%) |
| `ui.isolation` | 62/85 (72.9%) | 33/58 (56.9%) |
| `ui.library` | 223/729 (30.6%) | 212/830 (25.5%) |
| `ui.note` | 224/277 (80.9%) | 141/276 (51.1%) |
| `ui.player` | 15/443 (3.4%) | 5/412 (1.2%) |
| `ui.reader` | 1,069/2,245 (47.6%) | 1,059/2,901 (36.5%) |
| `ui.score` | 169/553 (30.6%) | 146/636 (23.0%) |
| `ui.settings` | 820/1,703 (48.2%) | 292/1,092 (26.7%) |
| `ui.shell` | 369/722 (51.1%) | 279/818 (34.1%) |
| `ui.storage` | 0/99 (0.0%) | 0/60 (0.0%) |
| `ui.theme` | 156/160 (97.5%) | 10/22 (45.5%) |
| `ui.transcription` | 35/59 (59.3%) | 21/48 (43.8%) |
| `update` | 159/182 (87.4%) | 118/220 (53.6%) |
| `versions` | 250/298 (83.9%) | 147/196 (75.0%) |
| `watch` | 54/66 (81.8%) | 33/46 (71.7%) |

## Behavioral test map

| Workflow | Existing behavior assertions reviewed | Evidence gap |
| --- | --- | --- |
| Import and PDF reading | `AppViewModelTest` and `MusicXmlArchiveTest` exercise routing and namespace-declared MXL entries. `PdfReaderViewModelTest` verifies new visits, teardown, page selection, and bitmap ownership through the PDF port. | Real PdfRenderer reopen and cache loss. File picker and document grants from another app. |
| Practice and concert playback | `PlayAlongSessionTest` and `PracticeLoopTest` verify seek and playback positions, loop ranges, and audio calls. `IndependentMetronomeTest` verifies beat alignment against a controlled clock. | #112 staff selection across systems. AudioTrack and pedal timing on Android. |
| Backups and versions | `BackupRoundTripTest` verifies restored rows, assets and links. `ZipBackupTest` covers compressed storage boundaries. `VersionTreeTest` verifies ancestors and availability. | Large backup with interrupted import and a revoked provider grant. |
| LAN sharing | `PeerStreamingIntegrationTest` uses a Ktor server and Room to verify streaming, per-peer metadata, and explicit copying. | Both physical devices on an offline LAN, including disconnect during initial PDF fetch and after it completes. |
| Assistant and release changes | `AiAgentTest` verifies approval outcomes for actions, and `AppUpdatesTest` exercises checksum, signing, and interrupted downloads. | Actual Android Keystore, cloud vision response for #112, and system consent when installing a signed update. |
| Recording | `RecordingRecoveryTest` covers torn ADTS frames, retry and score links. | Corrupt markers, scan failures, idempotent recovery, and actual microphone/encoder behavior. |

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

## Follow-up: regression tests and release-critical re-check (#90, #53)

Measured on branch `test/iteration-4/90-regression-gaps`, which builds on `milestone/iteration-4`
(including #112, #30, #92, #107, #96, and #95). The suite has 1,219 tests with zero failures and zero skips. Lint reports zero
errors (94 warnings). Kover (`./gradlew :app:koverXmlReportDebug`, same exclusions) measures
13,570 of 20,602 lines (65.9%) and 9,786 of 20,551 branches (47.6%). The v3.0.0 baseline was
63.9% and 45.9%. The gain comes from the whole iteration's work, not these tests alone. The
18 tests added here cover paths that already had code coverage but weak assertions, so they
mostly harden the checks without moving the percentages. Package changes since the baseline:
`peer` lines 64.9% to 65.8% and branches 45.1% to 49.1%, `backup` branches 45.0% to 46.0%,
`ai` branches 54.7% to 54.9%, `score` lines 94.3% to 92.3% (new production code from #112 and
#95 that the UI does not yet exercise).

### Tests added

| Workflow | Test | What it guards |
| --- | --- | --- |
| Score import | `MusicXmlHostileArchiveTest` (4) | An MXL container with an external entity is rejected and never resolved. Rootfile paths that are absolute, empty-segment, dot, backslash or scheme-qualified are refused. A 17 MiB inflating score is refused while a 1 MB score still opens. |
| Backups and restore | `BackupRestoreIntegrityTest` (6) | A version payload outside the library, or with an unsafe id, aborts restore with no row and no file outside the library root. A payload missing from the backup leaves no row and no half-copied file. An intact payload restores its exact bytes. Entries with unsafe ids are not restored and nothing links to them. An existing saved position wins over the backup, positions for absent files are dropped, and links are restored only between files that exist. |
| Peer sharing | `PeerServingRulesTest` (4) | Over HTTP against a real library: POST, PUT, DELETE and PATCH never change anything. A file still being added is neither listed, streamed nor thumbnailed. Path-shaped ids never reach the disk. A stored version path that escapes the library is not served. |
| AI approval boundaries | `AiApprovalBoundaryTest` (4) | With the real `queue_download` action: a fresh install asks first and a denial leaves the library empty and stores no policy. Allow once queues exactly the approved link. Tools switched off or `Never` stop a model that names the action. |

### Proof that the tests can fail

Each break was applied locally, observed, then reverted (not committed):

- Removing the `payload == path` check in `BackupRestorer.restoreVersions` failed both restore path tests.
- Setting the default approval tier for state-changing actions to Allow failed the fresh-install denial test.
- Raising the MXL score size limit failed the inflating-score test.
- Removing the READY check in `LocalServedLibrary.handle` did **not** fail the pending-file test, because a pending row has no media file yet and the snapshot already filters on READY. That check is defence in depth and has no direct test.

### #53 release-critical re-check

| Item | Result on this branch |
| --- | --- |
| Path traversal: backup restore | Restore validates file ids, version ids and payload paths (now tested). `LibraryStorage.resolve` refuses paths that leave the root. Zip entry names are covered by `ZipBackupTest`. |
| Path traversal: LAN server | Ids are database lookups, so a path-shaped id finds nothing. A stored version path outside the library is not served (new test). |
| Peer read-only serving | Only GET routes exist. Only READY files are listed. No route writes. |
| Peer allowlist | Enforced on the client (`PeerManagerTest`). The server has no authentication by documented decision (`docs/developer/decisions.md`), so anyone on the same LAN who learns an install id and port can read the library. Unchanged and accepted. |
| Key storage | `AiKeyStore` is the only store, backups exclude every AI table, and no key or token appears in a log call. Android Keystore behaviour still needs a device. |
| Backup restore validation | Manifest format and ids are validated. One non-blocking hardening gap: [#117](https://github.com/AndyW98/stillwater/issues/117), where a tampered manifest can relink a `file://` path into the library. |
| MXL parsing | DOCTYPE and entities are refused, and sizes are bounded (new tests). |

No new release-blocking defect was found. #117 is P2.

### Remaining gaps

| Gap | Reason | Follow-up |
| --- | --- | --- |
| `ui.player` (3.4%), `ui.downloads` (3.9%), `ui.image` (0%), `ui.storage` (0%), `ui.concerts` (10.6%), `ui.library` (30.6%) | Compose screens that need real playback, a device or screenshot runs. Their view models and logic are tested separately. | Add Compose tests alongside the next change to each screen. |
| `audio` (21%) | Android codec and AudioTrack wrappers. | Device checks below. |
| `peer` branches (49%), `extract` (52%) | Network error paths and yt-dlp, which runs only on Android. | Disconnect-during-fetch device check. |
| Backup interrupted mid-restore, revoked provider grant | Needs a real SAF provider. | Device check. |
| `LocalServedLibrary` pending-file check | See mutation result above. | Test with a pending row that already has media. |
| #93 (reader and concerts) and #94 (library MusicXML visibility) | In progress on other branches, so left alone. | Add regressions with those changes. |

### Device-only checks

Real PdfRenderer reopen and cache loss, stylus and pedal input, AudioTrack and pedal timing,
microphone and encoder behaviour, force-kill mid-recording, Android Keystore key storage,
WebView rendering of MusicXML and the Python sandbox, SAF file picker grants, a large backup
with an interrupted import, two phones on an offline LAN with a disconnect during and after the
initial PDF fetch, and the installer consent for a signed update. The run sheet above has the
reproduction steps.
