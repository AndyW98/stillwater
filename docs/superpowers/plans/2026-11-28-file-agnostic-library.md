# File-agnostic Library (PDFs first) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn Stillwater's video library into a library of typed files (VIDEO, PDF, OTHER), with a built-in PDF reader, without breaking existing libraries, backups or older peers.

**Architecture:** A common `local_files` row plus one details table per type (`video_details`, `pdf_details`); the same split for per-peer catalogs. The single `IngestPipeline` picks a prober by kind. Viewing routes by kind: video player, new PDF reader, or "Open with…" for other files. The peer protocol and backups grow additive fields so v1 clients and old backups keep working.

**Tech Stack:** Kotlin 2.4, Jetpack Compose, Room (hand-written migration 8→9), Ktor CIO server, `android.graphics.pdf.PdfRenderer`, `androidx.core.content.FileProvider`, Robolectric/JUnit.

**Spec:** `docs/superpowers/specs/2026-11-28-file-agnostic-library-design.md`

## Global Constraints

- Locked decisions 1–4 and the scope boundary in `AGENTS.md` are unchanged; only "video" → "file" wording changes.
- `StillwaterDatabase.version` 8 → 9; commit `app/schemas/app.stillwater.data.db.StillwaterDatabase/9.json`; `MigrationTest.LATEST = 9`. Migration 8→9 is a hand-written `Migration`, not `AutoMigration`.
- `PeerProtocol.VERSION` stays `1`. `BackupManifest.FORMAT` stays `1`. All new DTO/manifest fields have defaults.
- `/api/v1/library`'s `videos` list contains only `VIDEO` rows; `/api/v1/videos/...` routes return 404 for non-video ids.
- Peer PDFs are viewed from a temp copy in `cacheDir/peer-view/`, deleted when the reader closes and on app start. Never written to the library.
- A peer's `OTHER` file is download-only (no Open).
- Watched folders ingest `VIDEO` and `PDF` only.
- minSdk 26. UI colours from `Sw.*`. `collectAsStateWithLifecycle()`. No new third-party dependencies.
- Before every commit: `./gradlew :app:testDebugUnitTest :app:lintDebug` → 0 failures, 0 lint errors (read the reports, not the exit status of a pipe). Conventional Commit subjects. Never edit `CHANGELOG.md` / `app/version.properties`.

## Review Focus

1. **Upgrading a real v8 database** with folders, tags, favourites, resume positions, failed/paused rows and a cached peer catalog: everything survives, with `kind = VIDEO`. → Task 2 migration test covers every table.
2. **A v1 (old) peer talking to a new one, both directions:** old client gets only videos and never sees a PDF; new client reading an old peer's JSON (no `files`) shows its videos. → Task 7 tests.
3. **A broken or password-protected PDF:** ingest ends `FAILED` with "Can't open this PDF"; opening a PDF whose file has since gone shows an error, not a crash. → Task 4 and Task 5 tests.
4. **Peer goes offline mid-copy of a PDF:** the reader shows an error with Retry, and the partial temp file is deleted. → Task 7 test.
5. **Restoring an old backup (no `files` field) and a new backup on this version:** both restore; PDFs come back as PDFs with their page count. → Task 8 tests.

---

### Task 1: `FileKind` and kind detection

**Files:**
- Modify: `app/src/main/java/app/stillwater/core/model/Model.kt`
- Create: `app/src/main/java/app/stillwater/core/model/FileKinds.kt`
- Test: `app/src/test/java/app/stillwater/core/FileKindsTest.kt`

**Interfaces:**
- Produces: `enum class FileKind { VIDEO, PDF, OTHER }`; `object FileKinds { fun detect(mimeType: String?, name: String?): FileKind }`; `FileKinds.VIDEO_EXTENSIONS: Set<String>` (moved from `WatchFolders`/`StreamCopy` so both share it).

- [ ] **Step 1: Write the failing test** `FileKindsTest`:
  - `detect("application/pdf", null) == PDF`; `detect(null, "Score.PDF") == PDF`
  - `detect("video/mp4", null) == VIDEO`; `detect("audio/mp4", null) == VIDEO`; `detect(null, "clip.mkv") == VIDEO`
  - `detect("application/octet-stream", "notes.pdf") == PDF` (generic MIME falls back to extension)
  - `detect("text/plain", "a.txt") == OTHER`; `detect(null, null) == OTHER`
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests '*FileKindsTest'` → FAIL (unresolved `FileKinds`).
- [ ] **Step 3:** Implement. MIME wins unless it is null, `application/octet-stream` or `binary/octet-stream`; then the extension decides.
- [ ] **Step 4:** Run the test → PASS.
- [ ] **Step 5:** Commit `refactor: add file kinds and shared kind detection`.

### Task 2: Database v9: common file table + per-type details

**Files:**
- Modify: `data/db/Entities.kt`, `data/db/LibraryExtras.kt`, `data/db/StillwaterDatabase.kt`, `data/db/RemoteDao.kt`
- Rename: `data/db/LocalVideoDao.kt` → `data/db/LocalFileDao.kt`
- Create: `data/db/Migration8To9.kt`, `data/db/DetailsDao.kt`
- Modify (callers): `data/local/LocalLibrary.kt`, `data/local/RoomIngestIndex.kt`, `source/RemotePeerSource.kt`, backup, watch, subscriptions, tests using `db.localVideos()` / `TestLibrary`
- Create: `app/schemas/app.stillwater.data.db.StillwaterDatabase/9.json` (generated by the build)
- Test: `app/src/test/java/app/stillwater/data/MigrationTest.kt`

**Interfaces:**
- Consumes: `FileKind` (Task 1).
- Produces:
  - `LocalFileEntity` (`local_files`): every current `LocalVideoEntity` column **except** `durationMs`, `width`, `height`, plus `@ColumnInfo(defaultValue = "VIDEO") val kind: FileKind`.
  - `VideoDetailsEntity(fileId: String /*PK, FK local_files.id CASCADE*/, durationMs: Long?, width: Int?, height: Int?)` table `video_details`.
  - `PdfDetailsEntity(fileId: String /*PK, FK CASCADE*/, pageCount: Int?, lastPage: Int = 0)` table `pdf_details`.
  - `FileTagEntity(fileId: String, tagId: Long)` table `file_tags` (PK both; FKs CASCADE; index `tagId`).
  - `RemoteFileEntity` (`remote_files`): `RemoteVideoEntity` minus `durationMs/width/height/subtitleLangs`, plus `kind: FileKind`. `RemoteVideoDetailsEntity(peerId, remoteId, durationMs, width, height, subtitleLangs)` table `remote_video_details`; `RemotePdfDetailsEntity(peerId, remoteId, pageCount)` table `remote_pdf_details`; both PK `(peerId, remoteId)`, FK to `remote_files` CASCADE.
  - `LocalFileWithDetails` (Room `@Embedded` + two `@Relation`s, or a LEFT JOIN projection — builder's choice) returned by every list/get query on `LocalFileDao`; likewise `RemoteFileWithDetails`.
  - `StillwaterDatabase.localFiles(): LocalFileDao`, `details(): DetailsDao` (`upsertVideo`, `upsertPdf`, `setLastPage(fileId, page)`).
  - `LocalFileDao.markReady(...)` keeps its signature minus `durationMs/width/height`; video details are written in the same `@Transaction` via `DetailsDao`.
  - `RemoteDao.replaceCatalog(peerId, folders, files: List<RemoteFileEntity>, videoDetails, pdfDetails)`.
  - `LocalLibrary`'s domain class `LocalVideo` becomes `LocalFile(… kind, video: VideoInfo?, pdf: PdfInfo?)` with `data class VideoInfo(durationMs: Long?, width: Int?, height: Int?)`, `data class PdfInfo(pageCount: Int?, lastPage: Int)`.
- No behaviour change in this task: every row is `VIDEO` and the app works exactly as before.

- [ ] **Step 1: Write the failing migration test** (keep the existing v1 test, raise `LATEST` to 9) and add `v8 library survives migration to v9`: create a v8 DB with a folder, two `local_videos` rows (one READY with duration 1000/1280×720, one FAILED with nulls), a tag + `video_tags` link, a `playback_state` row `local/v1`, a peer, and a `remote_videos` row with `subtitleLangs = "en"`. After `runMigrationsAndValidate(DB, 9, true)` assert:
  - `local_files` has both rows with `kind = 'VIDEO'`, status/favorite/folderId unchanged;
  - `video_details` row for v1 = (1000, 1280, 720); the FAILED row has a details row of nulls;
  - `file_tags` holds the link; `playback_state` still has `local/v1`;
  - `remote_files` row has `kind = 'VIDEO'`; `remote_video_details.subtitleLangs = 'en'`;
  - tables `local_videos`, `video_tags`, `remote_videos` no longer exist.
- [ ] **Step 2:** Run `--tests '*MigrationTest'` → FAIL (no schema 9).
- [ ] **Step 3:** Add entities, DAOs and `MIGRATION_8_9` (`CREATE TABLE` new tables exactly as Room's 9.json declares them → `INSERT … SELECT` copies → `DROP` old tables → `CREATE INDEX` statements from 9.json). Register with `.addMigrations(MIGRATION_8_9)` in `StillwaterDatabase.create`, and in the test helper. Update every caller to the new names. Build once to generate 9.json; copy the DDL from it into the migration.
- [ ] **Step 4:** Run the full suite → all PASS (existing tests prove no behaviour change).
- [ ] **Step 5:** Commit `refactor(db): store items as files with per-type details (schema 9)`.

### Task 3: Domain model and `LibrarySource` generalised

**Files:**
- Modify: `source/LibrarySource.kt`, `source/LocalLibrarySource.kt`, `source/RemotePeerSource.kt`, `ui/**` users of `VideoCard`/`VideoDetail`/`Playback`, `ui/library/ListOptions.kt`
- Test: `source/LocalLibrarySourceTest.kt`, `ui/ListOptionsTest.kt`

**Interfaces:**
- Produces:
  - `FileCard` = today's `VideoCard` fields + `kind: FileKind` + `pageCount: Int? = null` + `extension: String? = null`; `durationMs` stays (null for non-video).
  - `FileDetail` = today's `VideoDetail` with `card: FileCard`.
  - `sealed interface OpenTarget { data class Video(uri, mimeType, title, subtitles) ; data class Pdf(uri: String /*file:// or content:// locally, http:// for a peer*/, title: String, lastPage: Int, isRemote: Boolean) ; data class External(uri: String, mimeType: String?, title: String) ; data object DownloadOnly }`.
  - `LibrarySource`: `files(filter, query): Flow<List<FileCard>>`, `file(id): Flow<FileDetail?>`, `suspend fun open(id): OpenTarget?` (replaces `videos`/`video`/`playback`).
  - `ListOptions` gains `kind: FileKind? = null` (null = all) applied in `ListOptions.apply`.
  - Remote `OTHER` → `OpenTarget.DownloadOnly`.

- [ ] **Step 1: Failing tests:** `LocalLibrarySourceTest` — a READY video opens as `OpenTarget.Video` with a `file://` URI (rename the existing playback test); `ListOptionsTest` — `kind = PDF` keeps only PDF cards; `kind = null` keeps all.
- [ ] **Step 2:** Run both → FAIL.
- [ ] **Step 3:** Rename and implement; mechanical rename across UI (`VideoGrid` keeps its file name for now).
- [ ] **Step 4:** Full suite → PASS.
- [ ] **Step 5:** Commit `refactor: describe library items as typed files`.

### Task 4: Ingest any file type, probed per kind

**Files:**
- Modify: `ingest/IngestPorts.kt`, `ingest/IngestPipeline.kt`, `ingest/StreamCopy.kt`, `ingest/HttpLinkAcquirer.kt`, `ingest/SmartLinkAcquirer.kt`, `ingest/AndroidMediaProber.kt` (→ `VideoProber`), `data/local/RoomIngestIndex.kt`, `watch/WatchFolders.kt`, `ui/library/AddVideoSheet.kt`, `AppContainer.kt`, `testing/TestLibrary.kt`
- Create: `ingest/PdfProber.kt`, `ingest/OtherProber.kt`, `ingest/PdfPages.kt`
- Test: `ingest/IngestPipelineTest.kt`, `ingest/PdfProberTest.kt`, `ingest/NormalizerAndMediaTypesTest.kt`, `ingest/HttpLinkAcquirerTest.kt`, `watch/…` (existing watch tests)

**Interfaces:**
- Consumes: `FileKinds.detect` (Task 1), `DetailsDao` (Task 2).
- Produces:
  - `ProbeResult` gains `kind: FileKind` and `pageCount: Int? = null`; `IngestResult` gains `kind: FileKind`, `pageCount: Int?`.
  - `interface FileProber { suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult }` (rename of `MediaProber`). `IngestPipeline(…, probers: Map<FileKind, FileProber>, …)`; `init` requires every `FileKind`.
  - Kind is decided after acquisition by `FileKinds.detect(acquired.mimeType, acquired.titleHint ?: input)`, then that kind's prober runs.
  - `interface PdfPages { fun open(fd: ParcelFileDescriptor): PdfDoc }`, `interface PdfDoc : Closeable { val pageCount: Int; fun renderPage(index: Int, maxEdge: Int): Bitmap }`; `AndroidPdfPages` wraps `PdfRenderer`. Also used by the reader (Task 5).
  - `PdfProber(context, storage, pages: PdfPages)` → page count + page-1 JPEG thumbnail (640 px long edge). Throws `java.io.IOException("Can't open this PDF")` when `PdfPages.open` throws (corrupt or encrypted) — this one is **not** best-effort: the item ends `FAILED`.
  - `OtherProber` → `kind = OTHER`, no thumbnail.
  - `StreamCopy.looksLikeMedia` → `looksLikeFile`: true for any non-HTML response (`text/html` and `application/xhtml+xml` stay pages). `StreamCopy` extension map adds `application/pdf → pdf`; unknown MIME keeps the URL/display-name extension, else `bin`.
  - Watched folders: accept `FileKinds.detect(type, name) in setOf(VIDEO, PDF)`.
  - File picker: `picker.launch(arrayOf("*/*"))`; sheet title "Add files".

- [ ] **Step 1: Failing tests:**
  - `IngestPipelineTest`: acquired `application/pdf` runs the PDF prober (fake), row READY with `kind = PDF`, `pageCount = 12`; acquired `text/plain` runs `OtherProber`, `kind = OTHER`; PDF prober throwing → `FAILED` with message "Can't open this PDF" and managed file deleted (the pipeline lets this prober's exception fail the item instead of swallowing it as it does for video probe errors); video path unchanged (existing tests).
  - `PdfProberTest` (Robolectric, fake `PdfPages`): 3-page doc → `pageCount = 3`, thumbnail file written; `open` throwing `SecurityException` → `IOException` with message "Can't open this PDF".
  - `HttpLinkAcquirerTest`: a direct `application/pdf` URL downloads to `<id>.pdf`; `text/html` still isn't treated as a file.
  - Watch test: folder with `a.mp4`, `b.pdf`, `c.srt` → only a and b found.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement as above; `RoomIngestIndex.markReady` sets `kind` and upserts the matching details row in one transaction.
- [ ] **Step 4:** Full suite → PASS. Also try a real `PdfRenderer` against `app/src/test/resources/pdf/three-pages.pdf` under Robolectric; if Robolectric can't render, keep the fake-based test and note "real rendering verified on device only" in `docs/developer/testing.md`.
- [ ] **Step 5:** Commit `feat: add PDFs and other files to the library`.

### Task 5: PDF reader and opening by kind (local)

**Files:**
- Create: `ui/reader/PdfReaderScreen.kt`, `ui/reader/PdfReaderViewModel.kt`, `ui/reader/PageCache.kt`, `app/src/main/res/xml/file_paths.xml`
- Modify: `ui/AppViewModel.kt` (`Screen`), `ui/shell/AppShell.kt`, `AndroidManifest.xml` (FileProvider), `data/local/LocalLibrary.kt` (`setLastPage`)
- Test: `ui/reader/PdfReaderViewModelTest.kt`, `ui/AppViewModelTest.kt`, `ui/reader/PageCacheTest.kt`

**Interfaces:**
- Consumes: `OpenTarget` (Task 3), `PdfPages`/`PdfDoc` (Task 4), `DetailsDao.setLastPage` (Task 2).
- Produces:
  - `Screen.Reader(source: SourceId, fileId: String)`.
  - `AppViewModel.openFile(card: FileCard, queue: List<String> = emptyList())`: VIDEO → `Screen.Player`; PDF → `Screen.Reader`; OTHER local → emits `UiEvent.OpenExternal(OpenTarget.External)` which `MainActivity` fires as `ACTION_VIEW` (`FLAG_GRANT_READ_URI_PERMISSION`), showing "No app on this device can open this file" on `ActivityNotFoundException`; `DownloadOnly` → snackbar "Download it to this device to open it". All existing `vm.open(Screen.Player(...))` call sites in `AppShell` switch to `openFile`.
  - `PdfReaderViewModel(target: OpenTarget.Pdf, pages: PdfPages, onPage: suspend (Int) -> Unit)`: `state: StateFlow<ReaderState>` with `Loading | Ready(pageCount, currentPage) | Error(message, canRetry)`; `onPageVisible(index)`; `retry()`; closes the `PdfDoc` in `onCleared`.
  - `PageCache(maxPages = 3)`: LRU of rendered bitmaps keyed by `(page, widthPx)`, recycles evicted ones.
  - Screen: vertical `LazyColumn` of pages at screen width, pinch-zoom (`transformable`, 1×–4×), top bar with back, title, "Page n of N"; opens at `lastPage`; last page saved (debounced 1 s and on close) via `LocalLibrary.setLastPage` for local files and `PlaybackStore` key `peer/<installId>/<id>` (`positionMs` = page index) for peer files.
  - FileProvider authority `${applicationId}.files`, paths: `external-files-path` `library/` and `cache-path` `peer-view/`.

- [ ] **Step 1: Failing tests:** `PdfReaderViewModelTest` (fake `PdfPages`): opens → `Ready(5, lastPage=2)`; `onPageVisible(4)` then advancing time 1 s → `onPage(4)` called once; `open` throws `FileNotFoundException` → `Error("This file is missing", canRetry = false)`. `PageCacheTest`: 4th insert evicts least-recent and recycles it. `AppViewModelTest`: `openFile` on a PDF card pushes `Screen.Reader`, on a video pushes `Screen.Player`, on a local OTHER emits `OpenExternal`.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement. Rotation keeps the page (ViewModel scoped like `PlayerViewModel`).
- [ ] **Step 4:** Full suite + lint → PASS. Render the library shell with `scripts/render-screens.sh` and check the PNGs.
- [ ] **Step 5:** Commit `feat(reader): read PDFs in Stillwater`.

### Task 6: Library UI for typed files

**Files:**
- Modify: `ui/library/VideoGrid.kt`, `ui/library/LibraryControls.kt`, `ui/AppViewModel.kt` (strings), `ui/shell/AppShell.kt`, `ui/library/AddVideoSheet.kt`
- Test: `ui/AppViewModelTest.kt`, `ui/ShellRenderTest.kt` (render opt-in)

**Interfaces:**
- Consumes: `FileCard.kind/pageCount/extension` (Task 3), `ListOptions.kind` (Task 3).
- Produces: ("Continue reading" row is deferred, per the spec.) Card badge — VIDEO shows duration (as today); PDF shows a "PDF" badge and "N pages" (thumbnail = first page); OTHER shows a file icon with the upper-case extension and size. Kind filter chips All / Videos / PDFs / Other in `LibraryControls`, hidden when the current list has only one kind. Copy: "1 file"/"N files" where it counts any item (`AppViewModel` result messages, folder counts, empty states, "Add files"); "Continue watching" stays video-only. Multi-select "Mark watched" is offered only when every selected item is a video.

- [ ] **Step 1: Failing tests:** `AppViewModelTest`: deleting 2 selected items reports "Deleted 2 files"; `markSelectedWatched` ignores non-video ids.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement with `Sw.*` colours only.
- [ ] **Step 4:** Full suite + lint → PASS; `scripts/render-screens.sh`, inspect PNGs, add a fixture PDF card to the render fixtures.
- [ ] **Step 5:** Commit `feat(library): show PDFs and other files with their own badges and filter`.

### Task 7: Peers: typed catalog, `/files` routes, temp-copy PDF viewing

**Files:**
- Modify: `peer/protocol/Protocol.kt`, `peer/server/LibraryServer.kt`, `peer/server/ServedLibrary.kt`, `peer/server/LocalServedLibrary.kt`, `source/RemotePeerSource.kt`, `StillwaterApp.kt` (cache sweep on start)
- Create: `source/PeerViewCache.kt`
- Test: `peer/LibraryServerTest.kt`, `peer/LocalServedLibraryTest.kt`, `peer/PeerStreamingIntegrationTest.kt`, `source/PeerViewCacheTest.kt`

**Interfaces:**
- Consumes: `RemoteDao.replaceCatalog` (Task 2), `OpenTarget` (Task 3), `PdfReaderViewModel` (Task 5).
- Produces:
  - `FileDto(id, title, kind: String = "VIDEO", folderId, sizeBytes, mimeType, addedAt, hasThumbnail, durationMs, width, height, subtitles: List<String> = emptyList(), pageCount: Int? = null)`; `LibraryDto.files: List<FileDto> = emptyList()` (every READY file, videos included). `videos` stays and holds only VIDEO rows.
  - `PeerProtocol.fileStreamPath(id) = "/api/v1/files/$id/stream"`, `fileThumbnailPath(id)`. `/api/v1/videos/{id}/…` return 404 for non-video ids.
  - Client: `RemotePeerSource.refresh` uses `files` when non-empty, else maps `videos` to `kind = VIDEO`. Unknown `kind` strings map to `OTHER`. Remote PDF opens as `OpenTarget.Pdf(uri = http stream URL, isRemote = true)`; remote OTHER → `DownloadOnly`. Download of any kind reuses the existing peer-download `IngestRequest.Link` with the `/files/` stream URL.
  - `PeerViewCache(dir: File /*cacheDir/peer-view*/, http: OkHttpClient /*AppContainer.http*/)`: `suspend fun fetch(url: String, id: String, onProgress: (Float?) -> Unit): File` (writes `<id>.part`, renames to `<id>.pdf`; deletes the partial on any failure or cancellation), `fun release(id)`, `fun sweep()` (delete everything; called from `StillwaterApp.onCreate` off the main thread). `PdfReaderViewModel` calls `fetch` for `isRemote` targets, shows progress in `Loading`, and `release` in `onCleared`.

- [ ] **Step 1: Failing tests:**
  - `LibraryServerTest`: library with a video and a PDF → JSON `videos` has 1 entry, `files` has 2 with kinds; `GET /api/v1/videos/<pdfId>/stream` → 404; `GET /api/v1/files/<pdfId>/stream` with `Range: bytes=0-9` → 206, 10 bytes, `Content-Type: application/pdf`.
  - Client parse: a v1-shaped JSON string with only `videos` (copy one from today's server output into the test) → catalog has those videos as VIDEO; `files` with `kind = "AUDIOBOOK"` → OTHER.
  - `PeerViewCacheTest` (`mockwebserver3`, already a test dependency): successful fetch leaves exactly `<id>.pdf`; server closing mid-body → exception and no files left; `release` deletes; `sweep` empties the dir.
  - `PeerStreamingIntegrationTest`: viewing a peer PDF never inserts a `local_files` row.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(peers): share PDFs and other files between devices`.

### Task 8: Backups carry non-video files

**Files:**
- Modify: `backup/BackupModel.kt`, `backup/BackupExporter.kt`, `backup/BackupRestorer.kt` (and `RestorePlanner` wherever it lives)
- Test: `backup/BackupRoundTripTest.kt`, `backup/BackupPlanningTest.kt`

**Interfaces:**
- Consumes: `LocalFile` (Task 2), ingest by kind (Task 4).
- Produces: `BackupManifest.files: List<BackupFile> = emptyList()`, `BackupManifest.FILES_DIR = "files"`. `BackupFile` = `BackupVideo`'s fields minus `durationMs/width/height`, plus `kind: String`, `pageCount: Int? = null`, `lastPage: Int = 0`. Exporter writes VIDEO rows to `videos` (unchanged) and everything else to `files`, copying bytes under `files/<Folder>/<Title>.<ext>`. Restorer plans both lists with the same `RestorePlanner` rules; restored PDFs get their `lastPage` back.

- [ ] **Step 1: Failing tests:** round trip with one video and one PDF (lastPage 7) → after restore both exist, PDF `kind = PDF`, `lastPage = 7`, video unchanged; a manifest JSON string with no `files` key (today's format) restores its videos; the exported manifest's `videos` array contains no PDF.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(backup): include PDFs and other files in backups`.

### Task 9: Docs and guidance

**Files:**
- Modify: `AGENTS.md`, `docs/developer/architecture.md`, `docs/developer/decisions.md`, `docs/developer/peer-protocol.md`, `docs/developer/testing.md`, `docs/index.md`, `docs/user-guide/adding-videos.md` (retitle "Adding files"; keep the file name or add a redirect so links don't break), `docs/user-guide/devices.md`, `docs/user-guide/backup-and-storage.md`, `mkdocs.yml`
- Create: `docs/user-guide/reading-pdfs.md`
- Update: `docs/assets/screens/` from `scripts/render-screens.sh`

**Content pinned by the spec:**
- `AGENTS.md`/`decisions.md`: "video library" → "file library"; locked decisions reworded "video" → "file" with meaning unchanged; add a decisions row: *Peer PDFs are viewed from a temporary copy* — "PdfRenderer needs a local file; the copy lives in the cache, is deleted when the reader closes, and is never added to the library. Clarifies locked decision 2. Approved by the owner." Add rows for *peer OTHER files are download-only* and *watched folders add videos and PDFs only*. Gotcha: migration 8→9 is hand-written.
- `architecture.md`: tables section (`local_files`, `video_details`, `pdf_details`, `file_tags`, remote equivalents), per-kind probers, `OpenTarget` routing.
- `peer-protocol.md`: `files`, `/files/...` routes, compatibility rules.
- User guide: what file types can be added, reading PDFs (page memory, zoom, viewing from another device), other files open in another app.

- [ ] **Step 1:** Write the docs.
- [ ] **Step 2:** `mkdocs build --strict` → no warnings/errors.
- [ ] **Step 3:** Commit `docs: describe the file library and PDF reader`.

---

## Device-only checks (cannot be done in the container; report to the owner)

- Real PDF rendering quality and memory on a 100+ page score.
- Opening a peer's PDF between two phones on Wi-Fi; temp file gone after closing.
- "Open with…" for an OTHER file on a real device.
