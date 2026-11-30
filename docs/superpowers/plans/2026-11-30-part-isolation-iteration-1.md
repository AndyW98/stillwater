# Part isolation, iteration 1: audio plumbing Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The whole "Isolate a part…" flow on a phone (decode → chunks → separator → stitch → encode → linked library file), with a pass-through separator, behind Debug mode and the AI switch.

**Architecture:** A new `app.stillwater.isolation` package. Pure, JVM-tested pieces (resampler, chunk plan, crossfade stitching, a resumable `PartIsolator` over `AudioCodec` and `PartSeparator` ports) are driven by a WorkManager `PartIsolationWorker`. The Android codec (MediaExtractor/MediaCodec/MediaMuxer) is the only device-only piece. Results enter the library through `LocalLibrary.ingest` and a `part_of` link.

**Tech Stack:** Kotlin 2.4, Jetpack Compose, WorkManager, Room (no schema change), Android media APIs, Robolectric.

**Spec:** `docs/superpowers/specs/2026-11-30-part-isolation-design.md` (iteration 1).

## Global Constraints

- Locked decisions 1–4 unchanged; parts are ordinary local files (peers stream them, backups include them).
- Every result goes through `IngestPipeline` (via `LocalLibrary.ingest`); the original recording is never changed.
- Entry points only when **AI is on and Debug mode is on**; turning AI off cancels running jobs.
- A job never starts while `ScoreRecorder.state.value != null`; it waits (WorkManager retry) until recording stops.
- Foreground type `mediaProcessing` on API 35+, `dataSync` below (as `IngestWorker`).
- No database version change: parts use the existing `file_links` table with `relation = 'part_of'`.
- minSdk 26, targetSdk 37; colours from `Sw.*`; `collectAsStateWithLifecycle()`; Conventional Commits; never edit `CHANGELOG.md` or `app/version.properties`.
- Before every commit: `./gradlew :app:testDebugUnitTest :app:lintDebug` with 0 failures and 0 lint errors (count from `app/build/test-results/testDebugUnitTest/*.xml` and `app/build/reports/lint-results-debug.xml`).
- Iteration-1 separator: `PassThroughSeparator` (sample rate 32 000 Hz, chunk 10 s, overlap 1 s). Its output title is "‹recording title› — ‹instrument› (test copy)".

## Review Focus

1. **A recording shorter than one chunk, or exactly one chunk:** one chunk, no crossfade, output length equals input length. (Task 1 test.)
2. **The process is killed mid-job and WorkManager reruns it:** finished chunks are reused, not recomputed, and the output is identical to an uninterrupted run. (Task 2 test.)
3. **Cancel mid-job:** the work folder is deleted and no library row or link is created. (Task 2 test.)
4. **Linked (reference-mode) recordings and videos:** isolating reads the content URI and never modifies or moves the original. (Task 3 test: the source location is unchanged after `addPart`.)
5. **Two requests for the same recording and instrument:** only one job runs (unique work, `KEEP`). (Task 5 test.)

---

### Task 1: PCM helpers: resampling, chunk plan, crossfade stitching

**Files:**
- Create: `app/src/main/java/app/stillwater/isolation/Pcm.kt`
- Test: `app/src/test/java/app/stillwater/isolation/PcmTest.kt`

**Interfaces:**
- Produces:
  - `object Resampler { fun linear(input: FloatArray, fromRate: Int, toRate: Int): FloatArray }`
  - `data class ChunkPlan(val totalSamples: Long, val chunkSamples: Int, val overlapSamples: Int) { val chunks: List<LongRange> }`: chunk `i` starts at `i * chunkSamples` and runs `chunkSamples + overlapSamples` samples (clipped to the end); the last chunk is dropped when it would only repeat the previous chunk's overlap.
  - `fun crossfade(plan: ChunkPlan, chunk: (Int) -> FloatArray, out: (FloatArray) -> Unit)`: streams the stitched signal to `out` in pieces, linear fade over each overlap (fade-in of chunk i+1 and fade-out of chunk i sum to 1). Never holds more than two chunks.

- [ ] **Step 1: Write the failing tests** in `PcmTest`:
  - `resampling keeps a 440 Hz tone's frequency and length`: 1 s of 44 100 Hz sine → 32 000 samples; zero-crossing count within ±2 of 880.
  - `same rate returns the input unchanged`.
  - `chunk plan covers the signal with overlaps`: `ChunkPlan(25 * 32000, 320000, 32000).chunks` = `[0..351999, 320000..671999, 640000..799999]`.
  - `a signal shorter than one chunk is one chunk`: `ChunkPlan(1000, 320000, 32000).chunks == listOf(0L..999L)`.
  - `a tail inside the last overlap adds no chunk`: `ChunkPlan(330000, 320000, 32000).chunks.size == 1`.
  - `pass-through chunks stitch back to the input`: random signal of 25 s at 32 kHz, `crossfade` with `chunk = { input slice }` reproduces the input within 1e-5 and with equal length.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*PcmTest'`. Expected: compilation failure (types missing).
- [ ] **Step 3: Implement** `Pcm.kt` with the signatures above.
- [ ] **Step 4: Run** the same command. Expected: 6 tests pass.
- [ ] **Step 5: Commit** `feat(isolation): add PCM resampling, chunking and crossfade` (it ships no UI; use `refactor:` if you prefer no release note).

### Task 2: Separator port and the resumable `PartIsolator`

**Files:**
- Create: `app/src/main/java/app/stillwater/isolation/PartSeparator.kt`, `app/src/main/java/app/stillwater/isolation/PartIsolator.kt`
- Test: `app/src/test/java/app/stillwater/isolation/PartIsolatorTest.kt`

**Interfaces:**
- Consumes: Task 1 (`ChunkPlan`, `crossfade`).
- Produces:
  - `sealed interface PartQuery { data class Instrument(val name: String) : PartQuery }`
  - `interface PartSeparator { val sampleRate: Int; val chunkSeconds: Int; val overlapSeconds: Int; val isPlaceholder: Boolean; suspend fun prepare(query: PartQuery); suspend fun separate(chunk: FloatArray): FloatArray }`
  - `class PassThroughSeparator : PartSeparator` (32 000 / 10 / 1 / `isPlaceholder = true`; returns the chunk unchanged).
  - `interface AudioCodec { suspend fun decodeMono(source: String, sampleRate: Int, out: File): Long; suspend fun encodeAac(pcm: File, sampleRate: Int, out: File) }`: `source` is a `file://` or `content://` URI string; PCM files are little-endian 16-bit mono; `decodeMono` returns the sample count.
  - `class PartIsolator(private val codec: AudioCodec, private val separator: PartSeparator, private val workDir: File) { suspend fun run(source: String, query: PartQuery, onProgress: (Float) -> Unit): File }`: returns the encoded `.m4a`. Work-folder layout under `workDir`: `input.pcm` plus `input.done` (marker written after decode), `chunk-<i>.pcm` per finished chunk (written to a temp name and renamed), `part.pcm`, `part.m4a`. On cancellation the caller deletes `workDir` (the isolator doesn't).
- [ ] **Step 1: Write the failing tests**, with a `FakeCodec` (decode writes a known ramp as PCM16; encode copies the PCM and records the call) and a `CountingSeparator` (passes through, counts calls, optional "throw after N calls"):
  - `a job decodes once, separates every chunk and encodes`: 25 s ramp at 32 kHz → 3 separate calls, 1 encode, output PCM equals the input within PCM16 rounding (±1 LSB).
  - `progress rises to 1`: values non-decreasing, last == 1f.
  - `a rerun after a failure reuses finished chunks`: first run throws on the 3rd chunk; second run with a new separator makes exactly 1 separate call and produces the same output as an uninterrupted run; decode is not repeated (`input.done` present).
  - `prepare is called once per run with the query`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*PartIsolatorTest'`. Expected: compilation failure.
- [ ] **Step 3: Implement** both files. Read and write chunks by sample offset from `input.pcm` (`RandomAccessFile`), never the whole file; progress = decode 10 %, chunks 80 % (evenly), encode 10 %.
- [ ] **Step 4: Run** the same command. Expected: 4 tests pass.
- [ ] **Step 5: Commit** `feat(isolation): add resumable part isolation over separator and codec ports`.

### Task 3: Parts in the library: ingest, link and list

**Files:**
- Modify: `app/src/main/java/app/stillwater/data/local/LocalLibrary.kt` (`ingest`, new `addPart`), `app/src/main/java/app/stillwater/recording/ScoreRecorder.kt` (call site), `app/src/main/java/app/stillwater/versions/VersionDao.kt` (`observeRecordings`, `ScoreRecordingEntry`), `app/src/main/java/app/stillwater/ui/reader/ScoreRecordingControls.kt` (`ScoreRecordingsDialog`)
- Test: `app/src/test/java/app/stillwater/data/LocalLibraryTest.kt`, `app/src/test/java/app/stillwater/versions/` (existing recordings tests, or a new `RecordingPartsTest.kt`)

**Interfaces:**
- Produces:
  - `data class FileLinkTo(val toId: String, val relation: String)` (in `data/local`), and `LocalLibrary.ingest(request: IngestRequest, link: FileLinkTo? = null): String` replacing the `recordingOf` parameter (`ScoreRecorder` passes `FileLinkTo(scoreId, "recording_of")`).
  - `suspend fun LocalLibrary.addPart(recordingId: String, encoded: File, label: String): String`: ingests a copy (`keepInPlace = false`) into the recording's folder with title "‹recording title› — ‹label›" and `expectedKind = FileKind.VIDEO`, linked `FileLinkTo(recordingId, "part_of")`. `label` already includes " (test copy)" when the separator is a placeholder (the worker decides).
  - `ScoreRecordingEntry(val id: String, val title: String, val partOf: String? = null)`: `observeRecordings(scoreId)` also returns READY parts of those recordings, with `partOf` = the recording id.
- [ ] **Step 1: Write the failing tests**:
  - `a part is copied in, titled after its recording and linked part_of` (TestLibrary, a READY recording in folder F; `addPart` with a temp `.m4a`) → after processing: row title "Concert — clarinet", folder F, `file_links` row `(part, recording, 'part_of')`.
  - `adding a part leaves a linked recording's location unchanged` (reference-mode recording).
  - `a score's recordings list their parts beneath them`: score S, recording R (`recording_of` S), part P (`part_of` R) → `observeRecordings(S).first()` contains `R(partOf = null)` and `P(partOf = R)`.
  - The existing ScoreRecorder tests still pass with the new `ingest` signature.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*LocalLibraryTest' --tests '*Recording*'`. Expected: new tests fail.
- [ ] **Step 3: Implement.** In `ScoreRecordingsDialog`, show each part indented under its recording (same `onOpen`).
- [ ] **Step 4: Run** the same command. Expected: pass.
- [ ] **Step 5: Commit** `feat(isolation): add isolated parts to the library, linked to their recording`.

### Task 4: Android audio codec

**Files:**
- Create: `app/src/main/java/app/stillwater/isolation/AndroidAudioCodec.kt`
- Modify: `app/src/main/java/app/stillwater/AppContainer.kt` (expose `audioCodec`)

**Interfaces:**
- Consumes: `AudioCodec` (Task 2), `Resampler.linear` (Task 1).
- Produces: `class AndroidAudioCodec(private val resolver: ContentResolver) : AudioCodec`.
  - `decodeMono`: `MediaExtractor` picks the first `audio/*` track (throws `IOException("No audio track")` if none), `MediaCodec` decodes to PCM, channels are averaged to mono, then resampled (per decoded buffer, carrying no state across buffers is acceptable for iteration 1) and written as PCM16 LE.
  - `encodeAac`: `MediaCodec` AAC-LC encoder (`audio/mp4a-latm`, mono, given rate, 96 kbps) + `MediaMuxer` MPEG-4.
- [ ] **Step 1:** Implement. Robolectric can't run real codecs: this class is **device-only**; state that in its KDoc and in the commit message. Keep it free of logic that Tasks 1–2 already test.
- [ ] **Step 2: Run** `./gradlew :app:compileDebugKotlin :app:lintDebug`. Expected: builds, 0 lint errors.
- [ ] **Step 3: Commit** `feat(isolation): decode and encode audio with Android media codecs` (body: "Device-only; not covered by JVM tests.").

### Task 5: The background job

**Files:**
- Create: `app/src/main/java/app/stillwater/isolation/PartIsolationWorker.kt` (worker + `PartIsolationScheduler`)
- Modify: `app/src/main/AndroidManifest.xml` (`FOREGROUND_SERVICE_MEDIA_PROCESSING` permission; `SystemForegroundService` `android:foregroundServiceType="dataSync|mediaProcessing"`), `app/src/main/java/app/stillwater/AppContainer.kt` (scheduler; cancel all on `aiSettings.onDisabled`)
- Test: `app/src/test/java/app/stillwater/isolation/PartIsolationWorkerTest.kt`

**Interfaces:**
- Consumes: Tasks 2–4; `AppContainer.aiSettings.enabled`, `AppContainer.debugSettings.enabled`, `AppContainer.scoreRecorder.state`.
- Produces:
  - `enum class JobGate { RUN, WAIT, STOP }` and `fun gate(aiOn: Boolean, debugOn: Boolean, recording: Boolean): JobGate` (STOP if AI or debug is off, WAIT while recording, else RUN).
  - `class PartIsolationScheduler(context: Context) { fun enqueue(recordingId: String, instrument: String); fun progress(recordingId: String): Flow<Float?>; fun cancelAll() }`: unique work name `"part-$recordingId-${instrument.lowercase()}"`, `ExistingWorkPolicy.KEEP`, tag `"part-isolation"` and `"part-of-$recordingId"`; `progress` reads the running job's `setProgress` value (`"progress"` key) for that recording, null when none.
  - Worker: input keys `recordingId`, `instrument`. On RUN: resolves the recording's media URI, runs `PartIsolator` in `cacheDir/part-isolation/<workName>/`, then `addPart(recordingId, output, label)` with label "‹instrument›" + " (test copy)" when `separator.isPlaceholder`, then deletes the work folder. On WAIT: `Result.retry()`. On STOP or cancellation: delete the work folder, `Result.failure()`. Foreground info: `FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING` on API 35+, `DATA_SYNC` on 29–34, untyped below; notification "Isolating ‹instrument›" with progress and a Cancel action (`WorkManager.createCancelPendingIntent`).
- [ ] **Step 1: Write the failing tests**:
  - `gate` truth table (STOP when AI off or debug off, WAIT while recording, RUN otherwise).
  - `enqueuing the same recording and instrument twice keeps one job` (WorkManager test driver; `getWorkInfosForUniqueWork` size 1).
  - `a finished job adds one linked part and removes its work folder` (worker built with `TestListenableWorkerBuilder`, a fake codec via the container, `PassThroughSeparator`): returns success; one `part_of` link; title ends with "(test copy)"; work folder gone.
  - `turning AI off cancels queued jobs`.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*PartIsolationWorkerTest'`. Expected: fail.
- [ ] **Step 3: Implement.** Make the codec and separator overridable on the container (e.g. `var audioCodec: AudioCodec` / `var partSeparator: () -> PartSeparator`) so tests swap in fakes.
- [ ] **Step 4: Run** the same command. Expected: pass.
- [ ] **Step 5: Commit** `feat(isolation): run part isolation as a resumable background job`.

### Task 6: "Isolate a part…" in the player, docs

**Files:**
- Create: `app/src/main/java/app/stillwater/ui/isolation/IsolatePartSheet.kt`, `app/src/main/java/app/stillwater/isolation/InstrumentHistory.kt`
- Modify: `app/src/main/java/app/stillwater/ui/player/PlayerScreen.kt` (entry point and progress line), `docs/developer/architecture.md`, `docs/user-guide/settings.md` (Debug mode section), `AGENTS.md` ("Where things live": `isolation`)
- Test: `app/src/test/java/app/stillwater/isolation/InstrumentHistoryTest.kt`, `app/src/test/java/app/stillwater/ui/IsolatePartUiTest.kt`

**Interfaces:**
- Consumes: `PartIsolationScheduler` (Task 5), `debugSettings.enabled`, `aiSettings.enabled`.
- Produces:
  - `class InstrumentHistory(context: Context) { val recent: StateFlow<List<String>>; fun used(name: String) }`: SharedPreferences `"isolation"`, most recent first, case-insensitive de-duplication, at most 8.
  - `fun suggestions(recent: List<String>, typed: String): List<String>`: recent first, then the common list (clarinet, bass clarinet, flute, oboe, bassoon, saxophone, trumpet, horn, voice, piano, violin), filtered by `typed` (case-insensitive contains), de-duplicated.
  - `IsolatePartSheet(onDismiss, onStart: (String) -> Unit)`: instrument text field + suggestion chips + **Start**; a line "Test build: makes an unchanged copy" (the separator is a placeholder).
- [ ] **Step 1: Write the failing tests**:
  - `InstrumentHistoryTest`: most recent first, de-duplicates "Clarinet"/"clarinet", keeps 8, persists across instances; `suggestions(listOf("alto sax"), "")` starts with "alto sax"; `suggestions(emptyList(), "cl")` == `["clarinet", "bass clarinet"]`.
  - `IsolatePartUiTest` (Robolectric, player on a READY local audio file): no "Isolate a part…" with AI off or Debug off; with both on, choosing "clarinet" and **Start** enqueues one job for that recording and instrument (scheduler fake or WorkManager test driver).
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*InstrumentHistoryTest' --tests '*IsolatePartUiTest'`. Expected: fail.
- [ ] **Step 3: Implement.** Entry point: the player's options (where "Move to folder" lives), only for this device's READY files; under the player, "Isolating clarinet… 35%" while `progress(recordingId)` is non-null. Docs: architecture section for `isolation` (ports, work folder, resume, gating, foreground types); Debug mode lists "Isolate a part… (test copy)".
- [ ] **Step 4: Run** the full suite and lint, and `mkdocs build --strict`. Expected: 0 failures, 0 lint errors, docs build.
- [ ] **Step 5: Commit** `feat(isolation): try part isolation from the player in debug mode`.

---

**After Task 6:** whole-branch review, then merge to `main` (owner's standing approval to merge plans). Device-only checks to list for the owner: decoding his real recordings (m4a, mp3, video soundtracks), the encoded part plays, the notification's Cancel works, the job resumes after the app is killed, and it waits while a recording runs.
