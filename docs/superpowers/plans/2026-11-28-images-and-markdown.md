# Images and Markdown Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add `IMAGE` and `MARKDOWN` as first-class file kinds (detection, details, probers, viewers, library cards, peers, backups) and let each watched folder choose which kinds it imports.

**Architecture:** Follows the PDF pattern: one details table per kind (schema 10 via `AutoMigration`), one prober per kind in the single `IngestPipeline`, one `OpenTarget` + screen per kind. Images render with Coil (already present); Markdown with `com.mikepenz:multiplatform-markdown-renderer-m3`. Peer viewing stays copy-free; protocol and backups grow additive fields.

**Tech Stack:** Kotlin 2.4.21, Compose (BOM 2026.11.01), Room, Coil 3.6.3, mikepenz multiplatform-markdown-renderer 0.46.0, Ktor, Robolectric.

**Spec:** `docs/superpowers/specs/2026-11-28-images-and-markdown-design.md`

## Global Constraints

- Locked decisions 1–4 and the scope boundary in `AGENTS.md` are unchanged.
- `StillwaterDatabase.version` 9 → 10 with `AutoMigration(from = 9, to = 10)`; commit `app/schemas/app.stillwater.data.db.StillwaterDatabase/10.json`; `MigrationTest.LATEST = 10`. Do not touch `MIGRATION_8_9`.
- `PeerProtocol.VERSION` stays `1`; `videos` stays VIDEO-only; new fields have defaults. `BackupManifest.FORMAT` stays `1`; images and Markdown go in `files`, never `videos`.
- Only new dependencies: `com.mikepenz:multiplatform-markdown-renderer` and `com.mikepenz:multiplatform-markdown-renderer-m3`, version `0.46.0`, added through `gradle/libs.versions.toml`.
- Viewing a peer's image or Markdown never writes a copy to disk (Coil disk cache disabled for full peer images; Markdown fetched into memory).
- Existing watched folders keep `kinds = VIDEO,PDF`; a scan only imports and records files of the folder's kinds.
- Markdown pictures are not loaded (alt-text placeholder); links open only when tapped.
- minSdk 26. UI colours from `Sw.*`. `collectAsStateWithLifecycle()`.
- Before every commit: `./gradlew :app:testDebugUnitTest :app:lintDebug` → 0 failures, 0 lint errors (read the report files). Conventional Commits. Never edit `CHANGELOG.md` / `app/version.properties`.

## Review Focus

1. **A `.md` file a provider reports as `text/plain`** (common for linked and watched files) must become MARKDOWN, not OTHER. → Task 1 test.
2. **A portrait phone photo** (EXIF rotation 90°) must report portrait width × height and a correctly rotated thumbnail. → Task 2 test.
3. **Upgrading with an existing watched camera/Downloads folder** must import no images on the next scan. → Task 3 test.
4. **A very large or non-UTF-8 Markdown file** must open (first 1 MB, replaced bytes) without crashing. → Task 2 and Task 4 tests.
5. **Viewing a peer's image** must leave no file on disk afterwards. → Task 6 test (Coil request built with disk cache disabled; asserted on the request, since Robolectric can't decode real images end to end).

---

### Task 1: Kinds, detection and schema 10

**Files:**
- Modify: `core/model/Model.kt`, `core/model/FileKinds.kt`, `data/db/Entities.kt`, `data/db/LibraryExtras.kt` (watched folder), `data/db/DetailsDao.kt`, `data/db/RemoteDao.kt`, `data/db/StillwaterDatabase.kt`, `data/local/LocalLibrary.kt` (domain)
- Create: `app/schemas/.../10.json` (generated)
- Test: `core/FileKindsTest.kt`, `data/MigrationTest.kt`, `data/FileDetailsTest.kt`

(All main paths are under `app/src/main/java/app/stillwater/`, tests under `app/src/test/java/app/stillwater/`.)

**Interfaces:**
- Produces:
  - `FileKind { VIDEO, PDF, OTHER, IMAGE, MARKDOWN }` (append; never reorder: stored by name).
  - `FileKinds.IMAGE_EXTENSIONS = setOf("jpg","jpeg","png","webp","gif","bmp","heic","heif","avif")`, `FileKinds.MARKDOWN_EXTENSIONS = setOf("md","markdown")`.
  - `ImageDetailsEntity(fileId PK→local_files CASCADE, width: Int?, height: Int?)` table `image_details`; `MarkdownDetailsEntity(fileId PK, title: String?, preview: String?)` table `markdown_details`; `RemoteImageDetailsEntity(peerId, remoteId, width, height)` table `remote_image_details`; `RemoteMarkdownDetailsEntity(peerId, remoteId, title, preview)` table `remote_markdown_details` (PK `(peerId, remoteId)`, FK → `remote_files` CASCADE).
  - `WatchedFolderEntity.kinds: String` with `@ColumnInfo(defaultValue = "VIDEO,PDF")`; helpers `WatchKinds.parse(s: String): Set<FileKind>` and `WatchKinds.format(set: Set<FileKind>): String` (in `watch/WatchKinds.kt`).
  - `DetailsDao.upsertImage`, `upsertMarkdown`; `replaceFor` handles all kinds (writes the matching row, deletes the other kinds' rows).
  - Domain: `LocalFile` gains `image: ImageInfo?` (`width, height`) and `markdown: MarkdownInfo?` (`title, preview`); `RemoteFileWithDetails` gains the same.
  - `RemoteDao.replaceCatalog(…, imageDetails: List<RemoteImageDetailsEntity> = emptyList(), markdownDetails: List<RemoteMarkdownDetailsEntity> = emptyList())`.

- [ ] **Step 1: Failing tests.**
  - `FileKindsTest`: `detect("image/jpeg", null) == IMAGE`; `detect(null, "IMG_1.HEIC") == IMAGE`; `detect("application/octet-stream", "a.heic") == IMAGE`; `detect("image/svg+xml", "a.svg") == OTHER`; `detect("text/markdown", null) == MARKDOWN`; `detect("text/x-markdown", null) == MARKDOWN`; `detect("text/plain", "notes.md") == MARKDOWN`; `detect(null, "README.markdown") == MARKDOWN`; `detect("image/png", "x.md") == IMAGE` (a MIME naming a kind wins); `detect("text/plain", "a.txt") == OTHER` (unchanged); all existing cases still pass.
  - `MigrationTest`: new `v9 library survives migration to v10`: v9 DB with a VIDEO file + video details, a PDF + pdf details (lastPage 4), a watched folder, a remote file → after `runMigrationsAndValidate(DB, 10, true)`: rows unchanged, `watched_folders.kinds = 'VIDEO,PDF'`, the four new tables exist and are empty. `LATEST = 10`.
  - `FileDetailsTest`: `replaceFor` an IMAGE writes `image_details` and clears video/pdf/markdown rows for that id; deleting the file cascades.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement; build once to generate 10.json.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `refactor(db): add image and Markdown kinds (schema 10)`.

### Task 2: Probers for images and Markdown

**Files:**
- Create: `ingest/ImageProber.kt`, `ingest/MarkdownProber.kt`, `ingest/MarkdownText.kt`
- Modify: `ingest/IngestPorts.kt` (`ProbeResult`, `IngestResult`), `ingest/IngestPipeline.kt`, `data/local/RoomIngestIndex.kt`, `AppContainer.kt` (prober map), `ingest/StreamCopy.kt` (extensions/MIMEs), `testing/TestLibrary.kt`
- Test: `ingest/MarkdownTextTest.kt`, `ingest/ImageProberTest.kt`, `ingest/MarkdownProberTest.kt`, `ingest/IngestPipelineTest.kt`, `ingest/HttpLinkAcquirerTest.kt`
- Test resources: `app/src/test/resources/images/` (a small JPEG with EXIF orientation 6, a PNG), `app/src/test/resources/markdown/`

**Interfaces:**
- Consumes: Task 1 kinds/entities.
- Produces:
  - `ProbeResult` gains `imageWidth: Int? = null`, `imageHeight: Int? = null`, `markdownTitle: String? = null`, `markdownPreview: String? = null`, and its existing `kind` may differ from the detected kind; the pipeline stores `probe.kind` when the probe returns one (this is how an undecodable image becomes OTHER). `IngestResult` carries the same four fields.
  - `object MarkdownText { fun title(text: String): String?; fun preview(text: String, max: Int = 200): String }`.
  - `ImageProber(context, storage)`: size via bounds-only decode, EXIF orientation 5–8 swaps width/height and rotates the thumbnail; thumbnail long edge 640, JPEG 82. On decode failure returns `ProbeResult(kind = OTHER, …)` with no thumbnail (never throws `UnreadableFileException`).
  - `MarkdownProber(context, storage)`: reads at most the first 64 KB as UTF-8 (malformed input replaced), fills title/preview, no thumbnail.
  - `StreamCopy`/`MediaTypes`: `image/*` and `text/markdown` map to sensible extensions; a direct image or `.md` URL downloads through `HttpLinkAcquirer` (it is a non-HTML file).

- [ ] **Step 1: Failing tests.**
  - `MarkdownTextTest`: `title("# Hello\nbody") == "Hello"`; setext `title("Hello\n=====") == "Hello"`; `title("no heading") == null`; `title("```\n# not\n```\n## Real") == "Real"` (headings in code fences ignored); `preview("# T\n\nSome *bold* and [link](http://x) text.") == "T Some bold and link text."`; preview collapses whitespace and is ≤ 200 chars ending on a word boundary with "…" when cut.
  - `ImageProberTest` (Robolectric): the EXIF-6 JPEG fixture reports portrait (`width < height`) and writes a thumbnail; a file of random bytes named `.jpg` returns `kind = OTHER`, no thumbnail.
  - `MarkdownProberTest`: a 2 MB fixture-generated file returns a preview from its start; a file with invalid UTF-8 bytes returns a preview containing `�`, no exception.
  - `IngestPipelineTest`: acquired `image/png` → READY `kind = IMAGE` with `image_details`; acquired `.md` as `text/plain` → READY `kind = MARKDOWN` with title; an image whose prober returns OTHER → READY `kind = OTHER`.
  - `HttpLinkAcquirerTest`: direct `image/jpeg` URL → `<id>.jpg`; `text/markdown` → `<id>.md`.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement (`ExifInterface` from the platform `android.media.ExifInterface`, API 24+; verify with `javap` on android.jar).
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat: add images and Markdown files to the library`.

### Task 3: Watched folders choose their kinds

**Files:**
- Modify: `watch/WatchFolders.kt`, `ui/settings/WatchFoldersSection.kt`, `data/db/LibraryExtras.kt` (DAO update query)
- Test: `watch/WatchFoldersTest.kt`

**Interfaces:**
- Consumes: `WatchedFolderEntity.kinds`, `WatchKinds` (Task 1).
- Produces:
  - `WatchFolders.add(treeUri, name, targetFolderId, copy, includeExisting, kinds: Set<FileKind> = setOf(VIDEO, PDF))` (require non-empty).
  - `WatchFolders.setKinds(id: Long, kinds: Set<FileKind>, includeExisting: Boolean)`: for kinds newly ticked, files of those kinds present now are recorded seen without importing unless `includeExisting`; unticked kinds only stop future imports.
  - `scan()` filters `FileKinds.detect(mime, name) in kinds` before recording seen or ingesting. The existing PDF baseline (`PdfBaselines`) keeps working unchanged.
  - UI: four checkboxes (Videos, PDFs, Images, Markdown) on the add sheet and on each folder's row/settings; "Also add the ones already there" toggle when ticking a new kind on an existing folder (default off). Copy: watched-folder strings say "files".

- [ ] **Step 1: Failing tests.** Folder with `a.mp4`, `b.pdf`, `c.jpg`, `d.md`:
  - default kinds → scan imports a and b only; `c.jpg`, `d.md` are not recorded seen.
  - `setKinds(+IMAGE, includeExisting = false)` → next scan imports nothing new; a new `e.jpg` added afterwards is imported.
  - `setKinds(+MARKDOWN, includeExisting = true)` → next scan imports `d.md`.
  - unticking VIDEO leaves the imported `a.mp4` in the library.
  - legacy folder (pre-existing row migrated to `VIDEO,PDF`) with photos present → scan imports no images (Review Focus 3).
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(watch): choose which file types each watched folder adds`.

### Task 4: Image viewer and Markdown viewer (local)

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts` (mikepenz core + m3, 0.46.0), `source/LibrarySource.kt` (`OpenTarget`), `source/LocalLibrarySource.kt`, `ui/AppViewModel.kt` (`Screen`, `openFile`), `ui/shell/AppShell.kt`
- Create: `ui/image/ImageViewerScreen.kt`, `ui/markdown/MarkdownDocument.kt`, `ui/markdown/MarkdownViewModel.kt`, `ui/markdown/MarkdownScreen.kt`
- Test: `ui/markdown/MarkdownViewModelTest.kt`, `ui/AppViewModelTest.kt`, `source/LocalLibrarySourceTest.kt`

**Interfaces:**
- Consumes: Task 1 domain, Task 2 rows.
- Produces:
  - `OpenTarget.Image(uri: String, title: String, isRemote: Boolean)`, `OpenTarget.Markdown(uri: String, title: String, isRemote: Boolean, canEdit: Boolean)` (`canEdit` = local MANAGED only; unused until issue #4).
  - `Screen.Image(source: SourceId, fileId: String)`, `Screen.Markdown(source: SourceId, fileId: String)`; `openFile` routes IMAGE/MARKDOWN there (and the "not ready yet → reroute when READY" logic from the PDF work covers them).
  - `data class MarkdownDocument(val text: String, val truncated: Boolean, val canEdit: Boolean)`.
  - `MarkdownViewModel(target, readText: suspend (String, Int) -> String /* uri, maxBytes */, playback: PlaybackStore, key: String)`: state `Loading | Ready(MarkdownDocument, scroll: Int) | Error(message)`; reads at most `1_048_576` bytes; `truncated` when more exists; saves scroll (debounced 1 s) to `PlaybackStore` under `key` (`PlaybackKeys.local(id)`).
  - Image viewer: Coil `AsyncImage` with `size` = 2× screen, pinch-zoom 1×–5×, pan, double-tap 1×↔2.5×, black background, top bar back + title.
  - Markdown screen: mikepenz `Markdown(content = …)` with colours from `Sw.*`; images replaced by an alt-text placeholder (custom image transformer that loads nothing); links open via `ACTION_VIEW` only on tap; banner "Showing the start of a large file" + "Open with another app" when `truncated` (local only).

- [ ] **Step 1: Failing tests.**
  - `LocalLibrarySourceTest`: local IMAGE → `OpenTarget.Image(file:// uri, isRemote = false)`; local managed MARKDOWN → `Markdown(canEdit = true)`; linked MARKDOWN → `canEdit = false`.
  - `MarkdownViewModelTest` (fake `readText`): opens → `Ready` with text; a 2 MB source → `truncated = true`, text length ≤ 1_048_576; scroll saved once after 1 s; reopening restores scroll; `readText` throwing → `Error("Couldn't open this file")`.
  - `AppViewModelTest`: `openFile` on IMAGE pushes `Screen.Image`, on MARKDOWN pushes `Screen.Markdown`.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement (verify the mikepenz API from its jar with `javap` / sources jar before using it).
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat: view images and Markdown files in Stillwater`.

### Task 5: Library cards and chips

**Files:**
- Modify: `source/LibrarySource.kt` (`FileCard` gains `imageWidth`, `imageHeight`, `markdownTitle`, `markdownPreview`), `source/LocalLibrarySource.kt`, `source/RemotePeerSource.kt`, `ui/library/VideoGrid.kt`, `ui/library/LibraryControls.kt`, `ui/library/ListOptions.kt`
- Test: `ui/ListOptionsTest.kt`, `ui/ShellRenderTest.kt` fixtures

**Interfaces:**
- Produces: card subtitle/badge rules — IMAGE: thumbnail, subtitle `"4032 × 3024 · 3.1 MB"`; MARKDOWN: text placeholder with the first lines of `preview`, "MD" badge, subtitle `"<title> · <size>"` (or size alone). Chips: All / Videos / PDFs / Images / Markdown / Other (only kinds present).

- [ ] **Step 1: Failing tests** in `ListOptionsTest` for the subtitle/badge helpers of both kinds and chip ordering.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement; add one IMAGE and one MARKDOWN card to `ShellRenderTest` fixtures; run `scripts/render-screens.sh` and check the PNGs (don't commit `docs/assets/screens` here).
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(library): show images and Markdown files with their own cards`.

### Task 6: Peers and backups

**Files:**
- Modify: `peer/protocol/Protocol.kt`, `peer/server/LocalServedLibrary.kt`, `source/RemotePeerSource.kt`, `ui/image/ImageViewerScreen.kt`, `ui/markdown/*`, `backup/BackupModel.kt`, `backup/BackupExporter.kt`, `docs/developer/peer-protocol.md`
- Test: `peer/LibraryServerTest.kt`, `peer/RemoteCatalogTest.kt`, `peer/PeerStreamingIntegrationTest.kt`, `backup/BackupRoundTripTest.kt`, `ui/image/ImageRequestsTest.kt`

**Interfaces:**
- Produces:
  - `FileDto` gains `imageWidth: Int? = null`, `imageHeight: Int? = null`, `markdownTitle: String? = null`, `markdownPreview: String? = null`; served for the matching kinds; client fills the remote details tables.
  - Remote IMAGE → `OpenTarget.Image(fileStreamPath URL, isRemote = true)`; remote MARKDOWN → `OpenTarget.Markdown(fileStreamPath URL, isRemote = true, canEdit = false)`, text fetched with a `Range: bytes=0-1048575` request into memory; scroll saved under `PlaybackKeys.peer(installId, id)`.
  - `fun peerImageRequest(context, url): ImageRequest` with `diskCachePolicy(CachePolicy.DISABLED)` used by the viewer for remote images.
  - Image and Markdown screens show the per-item *Download to this device* action for peers (reuse `AppViewModel.queueFromPeer`).
  - `BackupFile` gains the same four optional fields; exporter fills them; everything non-VIDEO stays in `files`.

- [ ] **Step 1: Failing tests.**
  - `LibraryServerTest`: an IMAGE and a MARKDOWN appear in `files` with their fields and not in `videos`; `/api/v1/videos/<imageId>/stream` → 404.
  - `RemoteCatalogTest`: catalog round trip fills remote image/markdown details; an old-shape `FileDto` without the new fields parses.
  - `PeerStreamingIntegrationTest`: opening a peer's Markdown returns its text and inserts no `local_files` row; downloading a peer IMAGE yields a local IMAGE.
  - `ImageRequestsTest`: `peerImageRequest(...).diskCachePolicy == CachePolicy.DISABLED` (Review Focus 5).
  - `BackupRoundTripTest`: export/restore with an IMAGE and a MARKDOWN → both in `files`, restored with their kinds; `videos` unchanged.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Full suite + lint → PASS; `mkdocs build --strict`.
- [ ] **Step 5:** Commit `feat(peers): share images and Markdown files between devices`.

### Task 7: Docs

**Files:**
- Modify: `AGENTS.md` ("Where things live": kinds, probers, `OpenTarget` variants, `ui/image`, `ui/markdown`), `docs/developer/architecture.md`, `docs/developer/decisions.md`, `docs/user-guide/adding-videos.md` ("Adding files": types, watched-folder checkboxes), `docs/user-guide/settings.md` (watched folders), `docs/user-guide/devices.md`, `docs/user-guide/backup-and-storage.md`, `mkdocs.yml`, README.md if it lists file types
- Create: `docs/user-guide/images-and-notes.md`
- Update: `docs/assets/screens/` via `scripts/render-screens.sh`

**Content pinned by the spec:** decisions rows — Markdown library choice (mikepenz, why not Markwon/commonmark-java); pictures inside Markdown not loaded (privacy; issue #3); peer images not disk-cached (locked decision 2); undecodable images kept as OTHER. Locked decisions text unchanged.

- [ ] **Step 1:** Write the docs; refresh screenshots and look at them.
- [ ] **Step 2:** `mkdocs build --strict` → passes.
- [ ] **Step 3:** Commit `docs: describe images and Markdown files`.

---

## Device-only checks (report to the owner)

- HEIC/AVIF decoding per Android version; real photo rotation; zoom gestures.
- Markdown rendering quality and long-document scrolling performance.
- Coil cache contents after viewing a peer's image on a real device.
