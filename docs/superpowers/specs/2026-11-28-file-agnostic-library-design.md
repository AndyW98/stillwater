# File-agnostic library, starting with PDFs (design)

## Intent

Stillwater stops being a *video* library and becomes a library of **files**. Videos are one
type of file. Every item is a common file object; each type extends it with its own metadata,
ingest checks and viewer. The first new type is **PDF**, with a built-in reader.

The owner's longer-term interest is sheet music (a specific kind of PDF). That is explicitly
**out of scope** here; this work only has to leave room for it (a PDF sub-kind could be added
later without reshaping the model).

## Goals

1. A common file model in the database, the domain code, the peer protocol and backups, with
   per-type extensions: `VIDEO`, `PDF`, and `OTHER` (anything else).
2. Add PDFs the same ways videos are added: pick a file, paste a direct link, watched folders,
   download from a peer, restore from backup. All through the one `IngestPipeline`.
3. A PDF reader: page through, pinch-zoom, remember the last page read, first-page thumbnail in
   the grid, page count on the card.
4. Peers can browse and view each other's PDFs (streamed, not added to the library), and download
   them explicitly, exactly like videos.
5. Files of other types can be added, listed, shared and downloaded; they open in another app on
   the device ("Open with…").
6. Existing libraries, backups and peers keep working unchanged after upgrade.

## Non-goals

- Anything sheet-music specific (setlists, pedal page turning, annotations, MusicXML, Dorico).
- PDF editing, annotation, text search inside PDFs, password-protected PDFs.
- Audio, images, or other types getting their own viewer (they're `OTHER` for now).
- Any change to the locked decisions or the scope boundary in `AGENTS.md`.

## Anti-goals (failure even if it "works")

- An upgrade that loses or corrupts any existing video, folder, tag, favourite, resume position
  or subscription.
- An older Stillwater peer (protocol v1) trying to play a PDF as a video, or crashing on the new
  catalog.
- A second ingest path for PDFs, or per-type `if` chains scattered across the pipeline and UI.
- Local and remote rows ending up in one table or one list.
- Viewing a peer's PDF silently adding it to this device's library.

## Constraints (from the project)

- Locked decisions 1–4 and the scope boundary stay as they are. Their wording changes from
  "video" to "file" (in `AGENTS.md`, `docs/developer/decisions.md`) without changing their meaning.
- Database changes: bump `StillwaterDatabase.version` (8 → 9), commit `app/schemas/.../9.json`,
  bump `MigrationTest.LATEST`. **Deviation:** moving columns into a new table can't be an
  `AutoMigration`; this needs a hand-written `Migration(8, 9)` tested with `MigrationTestHelper`
  against real v8 data. Later migrations go back to auto.
- Peer protocol changes must be backward compatible (see below).
- `BackupManifest.FORMAT` stays 1 if the change is additive with defaults (it should be).
- UI colours from `Sw.*`; `collectAsStateWithLifecycle()`; tests with every behaviour change.
- minSdk 26.

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| A | **Common `local_files` table + one details table per type** (`video_details`, `pdf_details`); same split for remote catalogs | Matches "videos are one type of file"; next type is just another details table. Cost: hand-written migration and a wide rename. | **Chosen by the owner** |
| B | Keep `local_videos`, add a `kind` column and nullable PDF columns | Small migration, little renaming; but every type adds mostly-empty columns and the schema stays video-shaped. | Rejected |
| C | Separate `local_pdfs` table with its own pipeline | Duplicates everything, no common object. | Rejected |

## Design (decided)

### Domain model

- `FileKind { VIDEO, PDF, OTHER }` in `core/model`. Stored as text.
- Kind is decided at ingest from MIME type first, then extension (`application/pdf` / `.pdf` →
  `PDF`; `video/*`, `audio/*` and the existing video extensions → `VIDEO`; else `OTHER`).
  Audio stays `VIDEO` because the player already handles it today.
- In code, the common object is `LibraryFile` with a `details: FileDetails` sealed type:
  `VideoDetails(durationMs, width, height, subtitles…)`, `PdfDetails(pageCount, lastPage)`,
  `OtherDetails`. `VideoCard`/`VideoDetail` become `FileCard`/`FileDetail` carrying `kind` plus the
  type-specific summary the grid needs (duration for videos, page count for PDFs).

### Database (v9)

| Table | Holds |
|---|---|
| `local_files` | Renamed from `local_videos`. Common columns: id, title, origin, storageMode, input, sourceUrl, location, folderId, sizeBytes, mimeType, thumbnailPath, addedAt, status, progress, error, provenance, downloadQuality, favorite, pageUrl, **`kind`** (default `VIDEO`). |
| `video_details` | `fileId` (PK, FK → `local_files` cascade), durationMs, width, height. |
| `pdf_details` | `fileId` (PK, FK cascade), pageCount, lastPage. |
| `file_tags` | Renamed from `video_tags` (`videoId` → `fileId`). |
| `remote_files` | Renamed from `remote_videos`; common columns + `kind`. |
| `remote_video_details`, `remote_pdf_details` | Per-peer details keyed by `(peerId, remoteId)`, cascade on the remote row. |

Migration 8 → 9: create new tables, copy rows (every existing row gets `kind = VIDEO` and a
`video_details` row with its duration/width/height), drop old tables, recreate indices.
`playback_state` keys stay `local/<id>` / `peer/<installId>/<id>`, so resume positions survive.
The PDF last page lives in `pdf_details` (local) and, for peer PDFs, in `playback_state` reusing
`positionMs` as the page index (keeps peer viewing state out of the peer catalog, as today).

### Ingest

- One pipeline, unchanged in shape. The acquirers stop rejecting non-video MIME types
  (`StreamCopy`, `HttpLinkAcquirer`, file picker `*/*`).
- Watched folders pick up **videos and PDFs only**, not every file, so upgrading doesn't flood
  libraries with `.srt`/`.nfo`/`.jpg` files. No new setting. *(Builder's call.)*
- `MediaProber` becomes a per-kind `FileProber` chosen by kind: `VideoProber` (today's
  `AndroidMediaProber`), `PdfProber` (page count + first-page thumbnail via
  `android.graphics.pdf.PdfRenderer`), `OtherProber` (size and MIME only, no thumbnail).
  A PDF that `PdfRenderer` can't open (corrupt, encrypted) ends `FAILED` with a clear message.
- Pasted links: direct PDF URLs go through `HttpLinkAcquirer`. yt-dlp and the page scanner stay
  video-only.

### Viewing

- Opening a card routes by kind: `VIDEO` → existing player; `PDF` → new `PdfReaderScreen`;
  `OTHER` → `ACTION_VIEW` intent ("Open with…") via a `FileProvider` URI for managed files or
  the reference URI; "No app can open this" if none.
- `PdfReaderScreen`: vertical scroll of pages rendered by `PdfRenderer` on demand into bitmaps
  (only visible pages ± 1 kept), pinch-zoom, page indicator, remembers last page. Rotation keeps
  position (state in a ViewModel, like `PlayerViewModel`).
- `LibrarySource.playback()` generalises to `open(fileId): OpenTarget` (URI, MIME, title, kind,
  subtitles for video).

### Peers

- `/api/v1/library` (v1) keeps returning **only videos** in `videos`, so old clients see exactly
  what they see today.
- New field, additive: `LibraryDto.files: List<FileDto> = emptyList()` holding **every kind,
  videos included**, with a `kind` field and type-specific optional fields (`pageCount`,
  `durationMs`…). New clients read only `files` when it is present (never merge it with `videos`)
  and fall back to `videos` from an older peer. The duplicated video entries are a small cost for
  a simpler client. *(Builder's call.)*
- A peer's `OTHER` file is **download-only**: its card offers *Download to this device*, not
  *Open*. Handing a LAN URL to another app or caching it would bend locked decision 2.
  *(Builder's call.)*
- New routes `/api/v1/files/{id}/stream` and `/api/v1/files/{id}/thumbnail` serving any kind,
  with the same range support; the `/videos/...` routes stay as aliases for video rows.
- `PeerProtocol.VERSION` stays 1 (nothing breaking).
- **Viewing a peer's PDF:** `PdfRenderer` needs a seekable local file, so the reader streams the
  PDF into the app's **cache directory** (not the library), opens it, and deletes it when the
  reader closes (and on app start for leftovers). Nothing is added to the library; *Download to
  this device* is still the only way to keep it. This is the same rule as streaming a video,
  which ExoPlayer also buffers locally. *(Approved by the owner; record it in
  `docs/developer/decisions.md` as a clarification of locked decision 2, not a change to it.)*

### Backup

- Videos stay in the manifest's `videos` list exactly as today. Non-video files go in a new
  `files: List<BackupFile> = emptyList()` field (common fields + `kind`, `pageCount`), copied
  under `files/` in the backup. Old apps ignore the unknown field, so they restore the videos and
  skip PDFs instead of mistaking them for videos. `FORMAT` stays 1. *(Builder's call.)*

### UI and docs

- Cards show a PDF badge and page count instead of duration; `OTHER` shows a generic file icon,
  extension and size.
- Strings: "video(s)" → "file(s)" where it means any item (Add video → Add, folder counts,
  empty states). "Continue watching" stays video-only; PDFs with a last page appear in a
  "Continue reading" row only if trivial, otherwise later.
- Type filter chip in the library (All / Videos / PDFs / Other).
- Docs: user guide (adding files, a new "Reading PDFs" page), developer architecture, peer
  protocol, decisions wording; screenshots via `scripts/render-screens.sh`.

## Left to the builder

- Exact class names and package layout beyond what's above; whether `FileCard` is a sealed
  hierarchy or a flat class with a details field.
- How the rename is staged into commits (suggested: model + migration first, then ingest, then
  reader, then peers, then backup, then UI/docs), each passing tests and lint.
- Thumbnail size and render resolution for PDF pages; bitmap cache size.
- Whether to use `androidx.pdf` instead of `PdfRenderer` — only if its minSdk and stability are
  verified to fit; default is `PdfRenderer`.

## Testing

- `MigrationTest`: v8 database with videos, tags, favourites, playback state, remote catalog →
  v9, every value preserved and kinds set to `VIDEO`.
- Kind detection, per-kind prober selection, PDF prober on a fixture PDF (Robolectric, if its
  `PdfRenderer` shadow works; otherwise a pure page-count parser test plus a note that rendering
  needs a device).
- Protocol: old-shape JSON (no `files`) still parses; new server's `videos` excludes PDFs.
- Backup round trip with a PDF; an old-format manifest still restores.
- Device-only (say so): real PDF rendering quality, large-PDF memory, peer PDF viewing between
  two phones.
