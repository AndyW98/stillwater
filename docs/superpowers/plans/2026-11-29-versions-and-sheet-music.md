# File Versions and Sheet-Music Tools Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Branch-style versions for library files (PDF ink first), shared across the owner's devices with the newest as default, plus drawing on PDFs, printing the chosen version and recording while playing.

**Architecture:** A generic version tree (`file_versions`, parent pointers, content-hash roots) with a per-kind payload; the first kind is a Jetpack Ink layer over an untouched PDF. The reader composes PDF page + ancestor ink + version ink. Peers expose versions in the catalog and serve ink payloads; printing flattens into a `PdfDocument`; recording uses `MediaRecorder` and the normal ingest pipeline.

**Tech Stack:** Kotlin, Compose, Room, `androidx.ink:*` 1.0.0, platform `PdfRenderer` / `PdfDocument` / `PrintManager` / `MediaRecorder`, Ktor, Robolectric.

**Spec:** `docs/superpowers/specs/2026-11-29-versions-and-sheet-music-design.md`

## Global Constraints

- Owner's rule: default to public libraries; write as little code as necessary.
- Locked decisions 1–4 unchanged: originals never modified; viewing a peer's version streams (no copy without explicit download); local and remote version rows in separate tables.
- New dependency only: `androidx.ink` **1.0.0** artifacts actually needed (e.g. `ink-authoring`, `ink-brush`, `ink-rendering`, `ink-strokes`, `ink-storage`), via `gradle/libs.versions.toml` (Google Maven). Verify each API with `javap`.
- Database 12 → 13 with `AutoMigration(from = 12, to = 13)`; commit `13.json`; `MigrationTest.LATEST = 13`.
- Peer protocol additive only (`PeerProtocol.VERSION` stays 1); backup additive (`FORMAT` stays 1).
- Owner decisions: newest version is the default; unsaved ink auto-saves as an unnamed version after **2 minutes** without drawing; the same PDF on two devices shares a tree by **SHA-256 content hash**; recordings go in the **score's folder**, titled `"<score title> — recording <yyyy-MM-dd HH:mm>"`.
- Recording shows a visible red indicator and stops on tap, on leaving the reader, or when the app goes to the background.
- minSdk 26. `Sw.*` colours. `collectAsStateWithLifecycle()`. Before every commit: `./gradlew :app:testDebugUnitTest :app:lintDebug` → 0 failures, 0 lint errors. Conventional Commits. Never edit `CHANGELOG.md` / `app/version.properties`.

## Review Focus

1. **A version whose parent lives on an offline device** opens as "Needs <device>" instead of showing the PDF without the missing ink. → Task 1 test.
2. **Drawing, then leaving the reader within 2 minutes** keeps the ink (saved as an unnamed version on exit, not lost). → Task 3 test.
3. **Two devices' versions created at the same millisecond**: "newest" is deterministic (tie broken by version id). → Task 1 test.
4. **Printing a 100-page score** doesn't load every page bitmap at once (pages rendered one at a time). → Task 5 test with a fake counting live bitmaps.
5. **Recording when the microphone permission is denied** shows "Allow the microphone to record" and saves nothing. → Task 6 test.

---

All main paths under `app/src/main/java/app/stillwater/`, tests under `app/src/test/java/app/stillwater/`.

### Task 1: Version tree, content hashes, schema 13

**Files:** Create `versions/VersionEntities.kt`, `versions/VersionDao.kt`, `versions/VersionTree.kt`, `versions/ContentHash.kt`; modify `data/db/StillwaterDatabase.kt`, `gradle/libs.versions.toml`, `app/build.gradle.kts` (ink deps), `AppContainer.kt`. Tests: `versions/VersionTreeTest.kt`, `versions/ContentHashTest.kt`, `data/MigrationTest.kt`.

**Interfaces (produces):**
- `FileVersionEntity(id: String PK, fileId: String → local_files CASCADE, parentId: String? /* null = from the original */, parentPeerId: String?, parentVersionId: String? /* parent on another device */, kind: String /* "PDF_INK" */, name: String?, deviceName: String, createdAt: Long, payloadPath: String)` table `file_versions`.
- `RemoteFileVersionEntity(peerId, remoteFileId, versionId, parentId: String?, parentPeerId: String?, name: String?, deviceName: String, createdAt: Long)` PK `(peerId, versionId)` table `remote_file_versions`, FK to `remote_files` CASCADE.
- `FileHashEntity(fileId PK → local_files CASCADE, sha256: String)` table `file_hashes`; `RemoteFileHash` as a nullable `sha256` column on `remote_file_versions`' parent catalog via `FileDto` (Task 4).
- `FileLinkEntity(fromId, toId, relation: String)` PK all three, table `file_links` (both FKs → local_files CASCADE).
- `object ContentHash { suspend fun sha256(stream: InputStream): String }` (lower-case hex).
- `data class VersionNode(val id: String, val parent: VersionRef?, val name: String?, val device: String, val createdAt: Long, val available: Boolean, val local: Boolean)`; `sealed interface VersionRef { data class Local(val id: String); data class Remote(val peerId: String, val id: String) }`.
- `object VersionTree { fun newest(nodes: List<VersionNode>): VersionNode? /* max createdAt, tie → max id */; fun chain(node: VersionNode, all: List<VersionNode>): List<VersionNode>? /* root→node; null if any ancestor unavailable */; fun indented(nodes: List<VersionNode>): List<Pair<VersionNode, Int>> }`.
- [ ] Step 1 — failing tests: newest picks latest, tie broken by id (Review Focus 3); `chain` returns ancestors in order and **null when an ancestor is unavailable** (Review Focus 1); `indented` depth; `ContentHash.sha256("abc")` = `ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad`; migration 12 → 13 creates the four empty tables and keeps rows.
- [ ] Step 2 — run, FAIL. Step 3 — implement. Step 4 — full check PASS.
- [ ] Step 5 — commit `feat(versions): keep a version tree for library files`.

### Task 2: Ink layers and composed page rendering

**Files:** Create `versions/InkLayers.kt`, `versions/InkPageRenderer.kt`. Tests: `versions/InkLayersTest.kt`, `versions/InkPageRendererTest.kt`.

**Interfaces:**
- `interface InkStore { fun save(path: File, strokes: Map<Int /*page*/, List<InkStroke>>); fun load(path: File): Map<Int, List<InkStroke>> }`; `AndroidInkStore` uses `androidx.ink` storage encoding. `InkStroke` = the Ink library's `Stroke` (or a thin wrapper if Ink types don't load under Robolectric — then test through the port with a fake and say so).
- `class InkPageRenderer(pages: PdfPages, ink: InkStore, drawStrokes: (Canvas, List<InkStroke>) -> Unit)`: `fun render(doc: PdfDoc, page: Int, maxEdge: Int, layers: List<File> /* root→version */): Bitmap` draws the PDF page then each layer's strokes for that page, in order.
- [ ] Tests: save/load round trip (or via fake); render draws layers in chain order (fake `drawStrokes` records calls); a page with no ink renders only the PDF.
- [ ] Implement; full check; commit `feat(versions): store PDF ink as layers over the original`.

### Task 3: Drawing in the reader, drafts and the version picker

**Files:** Modify `ui/reader/PdfReaderScreen.kt`, `ui/reader/PdfReaderViewModel.kt`; create `ui/reader/InkToolbar.kt`, `ui/reader/VersionPicker.kt`, `versions/LocalVersions.kt`. Tests: `ui/reader/PdfReaderViewModelTest.kt` (extend), `versions/LocalVersionsTest.kt`.

**Interfaces:**
- `class LocalVersions(dao, storage, ink: InkStore, hashes, deviceName: () -> String, clock: () -> Long)`: `suspend fun save(fileId: String, parent: VersionRef?, strokes: Map<Int, List<InkStroke>>, name: String?): String`; `fun observe(fileId): Flow<List<VersionNode>>` (local + matching remote by hash, Task 4 fills remote).
- Reader VM: `selected: StateFlow<VersionNode?>` (default `VersionTree.newest`), `draft: StateFlow<Map<Int, List<InkStroke>>>`, `fun addStroke(page, stroke)`, `undo()`, `redo()`, `saveVersion(name: String?)`; auto-save after **120 000 ms** idle; on `onCleared`/leaving with a non-empty draft → save unnamed (Review Focus 2).
- UI: toolbar (pen ×3 colours, highlighter, eraser, undo, redo, Save version → name dialog, optional); stylus draws whenever ink mode is on; finger draws only while the toolbar is open; top-bar picker "Original ▾" listing `VersionTree.indented`, offline ancestors greyed with "Needs <device>"; library card badge `"N versions"`.
- [ ] Tests (virtual time): idle 2 min → one unnamed version saved; leave with draft → saved; undo/redo; opening selects newest; selecting a version whose chain is null shows `"Needs <device>"`.
- [ ] Implement (use `androidx.ink` authoring for low-latency in-progress strokes; verify API); full check; render the reader with a fake ink layer via `scripts/render-screens.sh` and look; commit `feat(reader): draw on PDFs and save versions`.

### Task 4: Versions across devices and in backups

**Files:** Modify `peer/protocol/Protocol.kt`, `peer/server/LocalServedLibrary.kt`, `peer/server/LibraryServer.kt`, `source/RemotePeerSource.kt`, `backup/*`, `docs/developer/peer-protocol.md`. Tests: `peer/LibraryServerTest.kt`, `peer/RemoteCatalogTest.kt`, `backup/BackupRoundTripTest.kt`.

**Interfaces:**
- `FileDto.sha256: String? = null`, `FileDto.versions: List<VersionDto> = emptyList()`; `VersionDto(id, parentId: String? = null, parentPeerId: String? = null, name: String? = null, deviceName: String, createdAt: Long, kind: String)`; route `GET /api/v1/files/{id}/versions/{versionId}/ink` serves the payload (404 for unknown).
- Client fills `remote_file_versions`; `LocalVersions.observe` merges remote versions whose file `sha256` equals the local file's; opening a remote version streams its ink (memory only, no copy); a new local version on top of a remote one stores `parentPeerId`/`parentVersionId`.
- Backup: `BackupFile`/`BackupVideo` gain `versions: List<BackupVersion> = emptyList()` with the ink payload copied under `versions/`; restore re-creates rows.
- [ ] Tests: catalog round trip with versions; old-shape JSON parses; ink route serves bytes and 404s; branching from a remote version records the remote parent; backup round trip keeps the tree and payloads.
- [ ] Implement; full check; commit `feat(versions): share versions with your other devices and back them up`.

### Task 5: Print the chosen version

**Files:** Create `ui/reader/PrintVersion.kt`; modify reader menu. Test: `ui/reader/PrintVersionTest.kt`.

**Interfaces:** `class VersionPrintAdapter(pageCount: Int, renderPage: (Int) -> Bitmap) : PrintDocumentAdapter` writing one page at a time into `android.graphics.pdf.PdfDocument` and recycling each bitmap before the next (Review Focus 4); reader menu **Print** → `PrintManager.print("<title> — <version name or 'Original'>", adapter, null)`.
- [ ] Tests: written document has N pages; at most one live bitmap at any time (fake counter); cancellation stops writing.
- [ ] Implement; full check; commit `feat(reader): print the chosen version`.

### Task 6: Record while playing

**Files:** Create `recording/ScoreRecorder.kt`, `recording/Recorder.kt` (port + `MediaRecorderRecorder`); modify reader UI and `AppContainer.kt`. Tests: `recording/ScoreRecorderTest.kt`.

**Interfaces:** `interface Recorder { fun start(out: File); fun stop() }`; `class ScoreRecorder(recorder, library, storage, clock)`: `state: StateFlow<Recording?>` (elapsed ms), `start(score: LocalFile)`, `stop()` → ingest the `.m4a` via `IngestRequest.File(keepInPlace = false, folderId = score.folderId, title = "<score title> — recording <yyyy-MM-dd HH:mm>")` and add `FileLinkEntity(recordingId, scoreId, "recording_of")`; stops on reader exit and on `ON_STOP`. Permission denied → `"Allow the microphone to record"`, nothing saved (Review Focus 5). Reader shows "Recordings of this score".
- [ ] Tests with a fake recorder: start/stop ingests one file in the score's folder with the exact title and a link; leaving stops and saves; denied permission saves nothing and shows the message.
- [ ] Implement; full check; commit `feat(reader): record yourself while playing`.

### Task 7: Docs

`AGENTS.md` (Where things live: `versions`, `recording`; gotcha for ink testing), `docs/developer/architecture.md`, `docs/developer/decisions.md` (overlay model, no merging, content-hash roots), `docs/developer/peer-protocol.md`, user guide page `docs/user-guide/sheet-music.md` (drawing, versions, printing, recording) + nav, screenshots. `mkdocs build --strict`; commit `docs: describe versions, drawing, printing and recording`.

---

## Device-only checks (report to the owner)

Ink latency and stylus feel on the Fold, palm rejection, real printing, real microphone recording, versions between two real devices.
