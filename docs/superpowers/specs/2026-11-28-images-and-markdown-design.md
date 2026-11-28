# Images and Markdown files (design)

## Intent

Stillwater is a file library where each file type extends a common file object (videos, PDFs and
"other" today). The owner wants two more first-class types: **images** and **Markdown** files,
each shown properly inside the app instead of handed to another app. Markdown is a common format
the owner wants rendered with an established library, and the viewer must leave room for an
editor later (tracked in issue #4).

## Goals

1. New kinds `IMAGE` and `MARKDOWN`, detected at ingest, each with its own details table and
   prober, through the one `IngestPipeline`.
2. **Images:** a grid thumbnail, pixel size on the card, and a full-screen viewer with pinch-zoom
   and pan (one image at a time).
3. **Markdown:** rendered, read-only viewer (headings, lists, emphasis, code, quotes, tables,
   links). The library card shows the document's first heading as a subtitle and a short plain-text
   preview in place of a thumbnail.
4. **Watched folders choose their types:** each watched folder has checkboxes for Videos, PDFs,
   Images and Markdown. Existing folders keep exactly today's behaviour (Videos + PDFs).
5. Everything PDFs got: kind filter chips, peers browse/view/download them, backups include them.
6. Older app versions (and peers) keep working.

## Non-goals (saved as issues)

- Swiping between images (#2).
- Loading pictures from the internet inside Markdown (#3).
- Editing Markdown (#4), but see "Room for an editor" below.
- A server/Docker source (#5).
- Image editing, albums, EXIF browsing, RAW formats, animated GIF playback (a GIF shows its first
  frame), video thumbnails for Live Photos.
- Any other text formats (`.txt`, `.org`…): they stay `OTHER`.

## Anti-goals

- Upgrading loses or changes anything already in the library, or an existing watched folder starts
  importing images (a watched camera or Downloads folder could pull in thousands of photos).
- A second ingest path, or per-type `if` chains scattered across the app.
- Opening a Markdown file makes the phone contact an outside server.
- Viewing a peer's image or note leaves a copy on this device (locked decision 2).
- An older peer or older app version crashes on the new kinds.

## Constraints

- Locked decisions 1–4 and the scope boundary in `AGENTS.md` are unchanged.
- **Database:** `StillwaterDatabase.version` 9 → 10 with an `AutoMigration(9, 10)` (new tables
  and one new column with a default are auto-migratable); commit `10.json`; bump
  `MigrationTest.LATEST` to 10.
- **Peer protocol:** additive only; `PeerProtocol.VERSION` stays 1. The `videos` list stays
  VIDEO-only. New kinds travel in `files` with `kind = "IMAGE"` / `"MARKDOWN"`; current clients
  already map unknown kinds to `OTHER` (download-only), which is acceptable.
- **Backups:** additive; `BackupManifest.FORMAT` stays 1. Current restorers already ignore an
  unknown `kind` string and fall back to detection.
- **One new dependency family**, verified on Maven Central and compatible with the app:
  `com.mikepenz:multiplatform-markdown-renderer` + `-m3`, version **0.46.0** (13 Oct 2026; built
  with Kotlin 2.4.21; needs Compose foundation ≥ 1.12.1, the app's BOM 2026.11.01 has 1.13.0).
  No other new third-party libraries (images use Coil 3, already in the app).
- minSdk 26. UI colours from `Sw.*`. `collectAsStateWithLifecycle()`. Tests with every behaviour
  change; Robolectric where possible.

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| A | **New kinds `IMAGE` and `MARKDOWN` with their own details tables, probers and viewers, following the PDF pattern** | Thumbnails, sizes, previews, filter chips; consistent model; room for the editor. Larger change. | **Chosen by the owner** |
| B | Keep them as `OTHER` and open in in-app viewers by MIME type | Much smaller; no thumbnails/previews/chips; works against "every type has its own details"; no clean home for an editor. | Rejected |

Markdown library: **mikepenz/multiplatform-markdown-renderer** (Compose-native, active, matches the
app's Kotlin/Coil versions). Rejected: Markwon (last release 4.6.2, Feb 2021; View-based),
commonmark-java alone (parser only, we'd write the whole renderer).

## Design (decided)

### Kinds and detection

- `FileKind` gains `IMAGE` and `MARKDOWN`.
- `FileKinds.detect`:
  - `IMAGE`: MIME `image/*` (except `image/svg+xml`, which stays OTHER), or extension `jpg`,
    `jpeg`, `png`, `webp`, `gif`, `bmp`, `heic`, `heif`, `avif`.
  - `MARKDOWN`: MIME `text/markdown` / `text/x-markdown`, or extension `md`, `markdown`, also
    when the MIME is `text/plain` (providers often report `.md` as plain text).
  - Precedence (extends today's rule): a MIME that names a kind (`video/*`, `audio/*`,
    `application/pdf`, `image/*` except SVG, `text/markdown`) wins. Otherwise (missing, generic,
    `text/plain` or any other type) the extension decides; `.heic` with a generic MIME is IMAGE.
    *(Builder's call, confirmed by the controller.)*

### Database (v10, auto-migration)

| Table | Columns |
|---|---|
| `image_details` | `fileId` PK → `local_files` CASCADE, `width`, `height` |
| `markdown_details` | `fileId` PK → `local_files` CASCADE, `title` (first heading, nullable), `preview` (≤ 200 chars of plain text) |
| `remote_image_details` | `(peerId, remoteId)` PK → `remote_files` CASCADE, `width`, `height` |
| `remote_markdown_details` | `(peerId, remoteId)` PK → `remote_files` CASCADE, `title`, `preview` |
| `watched_folders.kinds` | new TEXT column, default `'VIDEO,PDF'` (comma-separated `FileKind` names) |

`DetailsDao.replaceFor` (which writes the matching details row and clears the others' rows) covers
the new kinds.

### Ingest

- `ImageProber`: reads the pixel size without decoding the whole image, applies EXIF orientation
  (rotated photos report swapped width/height), and writes a JPEG thumbnail (long edge 640 px,
  quality 82, like the others). An image the platform can't decode (e.g. HEIC/AVIF on older
  Android versions, or a damaged file) is **kept as an `OTHER` file** (no thumbnail, opens with
  another app) rather than failing, so watched photo folders don't fill with failed items.
  *(Controller's call.)*
- `MarkdownProber`: reads the file as UTF-8 (invalid bytes replaced), extracts the first heading
  (`#`-style or setext) as `title` and the first ≤ 200 characters of plain text (Markdown syntax
  stripped, whitespace collapsed) as `preview`. No thumbnail. Files larger than 5 MB are still
  added, but the preview is taken from the first 64 KB.
- The file's display title stays the file name (as for other kinds); the Markdown `title` is
  shown as a subtitle/preview, not substituted.
- Pasted links: a direct image or `.md` URL downloads like a PDF does (`HttpLinkAcquirer`);
  yt-dlp and the page scanner stay video-only.

### Watched folders

- The add-folder sheet gets four checkboxes (Videos, PDFs, Images, Markdown), defaulting to
  Videos + PDFs. At least one must be ticked.
- Each folder's settings can change its types later (Settings → Watched folders → the folder).
- A scan ingests only files whose detected kind is in the folder's `kinds`.
- Only files of a ticked kind are imported and recorded as seen; files of unticked kinds are
  left alone (not recorded).
- Ticking a new type on an existing folder: files of that type present at that moment are
  **recorded as seen without importing** unless the user confirms "Also add the ones already
  there" (mirroring the existing choice at creation time). Default: not added. Choosing "No"
  records them as seen, so later scans skip them.
- Unticking a type only stops future imports; files already in the library stay.
- The existing one-time PDF baseline for folders from before schema 9 stays as it is.
  *(Controller's calls.)*
- Existing folders migrate to `VIDEO,PDF`, so nothing changes for them.

### Viewing

`OpenTarget` gains `Image(uri, title, isRemote)` and `Markdown(source, title, isRemote)`;
`AppViewModel.openFile` routes them to two new screens.

- **Image viewer** (`ui/image/ImageViewerScreen`): Coil `AsyncImage`, decoded at up to 2× the
  screen size (enough for the zoom range, bounded memory), pinch-zoom 1×–5× and pan, double-tap
  to toggle 1×/2.5×, top bar with back and title, black background. For a peer's image the full
  image is loaded with Coil's **disk cache disabled** (memory only), so viewing never leaves a
  copy of the file on this device. Grid thumbnails keep today's caching (a thumbnail is a preview,
  not the file). *(Controller's call.)*
- **Markdown viewer** (`ui/markdown/MarkdownScreen`): reads the text (local file, or the peer's
  `/files/{id}/stream` into memory: no disk copy) and renders it with the mikepenz Material 3
  renderer, styled from `Sw.*` tokens. Links open in the browser only when tapped. **Pictures
  inside Markdown are not loaded in this version**: they show their alt text in a placeholder
  (web pictures are issue #3; resolving relative picture paths to library files is left with it).
  Remembers scroll position per file in `playback_state` (keys `local/<id>` and
  `peer/<installId>/<id>`, `positionMs` holding the scroll position), so no extra column is needed.
  Files over 1 MB show their first 1 MB with a note "Showing the start of a large file" and an
  *Open with another app* action for local files (peers: the first 1 MB is fetched with a range
  request). Search stays title-only, as for other kinds. *(Controller's calls.)*
- **Room for an editor:** the screen is split into a document state holder
  (`MarkdownDocument`: text, source, `canEdit`) and a read-only renderer composable. `canEdit` is
  true only for MANAGED local files (false for linked files and peers), and is unused until #4.
  Nothing else is built for editing.
- A peer's image and Markdown file get the same per-item *Download to this device* action as PDFs.

### Library UI

- Image cards: the thumbnail, and "4032 × 3024 · 3.1 MB" as the subtitle.
- Markdown cards: a text-styled placeholder showing the first lines of `preview`, an "MD" badge,
  and the Markdown title (if any) plus size as the subtitle.
- Kind chips: All / Videos / PDFs / Images / Markdown / Other (only kinds present, as today).

### Peers and backups

- `FileDto` gains `imageWidth`, `imageHeight`, `markdownTitle`, `markdownPreview` (all nullable,
  default null). Peers fill the remote details tables from them.
- Images and Markdown go in the manifest's `files` list (never `videos`), so older apps skip or
  detect them. `BackupFile` gains the same four optional fields; restore goes through the pipeline,
  which re-probes anyway.

### Docs

User guide: "Adding files" (types, watched-folder checkboxes), a new "Images and notes" page,
devices/backup mentions. Developer guide: architecture (kinds, tables, probers, viewers),
decisions (Markdown library choice; pictures in Markdown not loaded; peer images not disk-cached).
`AGENTS.md` "Where things live" lists the new kinds and screens. Screenshots refreshed with an
image card and a Markdown card in the render fixtures.

## Left to the builder

- Exact composable structure, zoom gesture code, placeholder visuals within `Sw.*` tokens.
- How Markdown syntax is stripped for `preview` (a small pure function; tests pin examples).
- Whether `ImageProber` uses `BitmapFactory` or `ImageDecoder` per API level.
- Commit staging (suggested: kinds + schema 10 → probers → watched-folder kinds → viewers → UI →
  peers/backups → docs).

## Testing

- `MigrationTest`: v9 → v10 keeps every row; `watched_folders.kinds` is `VIDEO,PDF` for existing
  folders; new tables exist and are empty.
- `FileKindsTest`: each MIME/extension rule above, including `text/plain` + `.md` → MARKDOWN and
  `image/svg+xml` → OTHER.
- Probers through fakes/fixtures: image size with EXIF rotation (Robolectric decoding permitting),
  undecodable image → FAILED, Markdown title/preview extraction (pure function, many cases).
- Watched folders: a folder with `kinds = VIDEO,PDF` ignores images; ticking IMAGE later marks
  existing images seen unless confirmed.
- Peers: catalog round trip with IMAGE/MARKDOWN details; viewing a peer's Markdown inserts no
  `local_files` row.
- Backup round trip with an image and a Markdown file.
- Device-only (say so): real HEIC/AVIF decoding, zoom gestures, Markdown rendering quality,
  Coil cache behaviour for peer images.
