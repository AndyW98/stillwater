# Architecture

One Android app module, `:app`, written in Kotlin with Jetpack Compose. Dependencies are wired by
hand in `AppContainer` (one instance per process, owned by `StillwaterApp`).

```
app.stillwater
├── core/model        Origin (REMOTE_LINK | LOCAL_FILE), FileKind (VIDEO | PDF | MARKDOWN | OTHER | MIDI), StorageMode, Provenance (LOCAL | PEER), MediaLocation
├── ingest            the ingestion pipeline (shared by link paste and file pick)
├── midi              MidiFile model, MidiParser (formats 0/1/2), MidiTimeline (tick ↔ time), MidiSummary; pure Kotlin
├── extract           LinkExtractor port + yt-dlp implementation, JSON parsing, quality
├── storage           LibraryStorage: on-disk layout under the library root
├── data/db           Room entities/DAOs (schema v9)
├── playback          resume positions (PlaybackStore, ResumePolicy), player prefs
├── downloads         download prefs and the DownloadGate concurrency limit
├── conversions       the one conversion queue: ConversionCoordinator, persisted jobs, WorkManager runner
├── subscriptions     playlist/channel subscriptions + periodic worker
├── watch             watched device folders + periodic worker
├── backup            manifest, exporter, restore planner/restorer, BackupWorker
├── lock              app lock policy and biometric prompt
├── data/local        LocalLibrary facade, RoomIngestIndex, IngestWorker (WorkManager)
├── source            LibrarySource seam: LocalLibrarySource, RemotePeerSource, SourceRegistry
├── peer              protocol, LAN server, NSD discovery, PeerManager, PeerNetworking
├── ai/models         on-device model manager: use cases, registry, store, set-up worker, job rules
├── ai/speech         speech in the chat, Whisper transcription and Kokoro read aloud
├── isolation         "Isolate your part": stem engine, checkpoint converter, worker
└── ui                Compose: theme, adaptive shell, grid, add sheet, player, PDF reader, settings
```

## The `LibrarySource` seam

Everything the UI shows comes from a `LibrarySource`: folders, a filtered/searchable list of
`FileCard`s (any kind), details, and `open(id)`, which returns an `OpenTarget`. Two
implementations exist:

| Source | Provenance | Writable | Playback URI |
|---|---|---|---|
| `LocalLibrarySource` | `LOCAL` | yes | `file://…` (managed) or `content://…` (linked) |
| `RemotePeerSource` | `PEER` | no | `http://<peer>/api/v1/files/<id>/stream` (video, PDF copy, download) |

`LocalLibrary.visibleVideos` drives the local library and concert picker (#94). It hides a MusicXML
draft when a `musicxml_of` link points to a ready PDF or photo (a deleted source makes it visible again). The reader resolves the draft through that
same link, and direct file lookup and exports can still open the stored MusicXML.

### Opening a file: `OpenTarget`

`AppViewModel.openFile` routes by the card's kind, and `LibrarySource.open` answers with what to do:

| Kind | `OpenTarget` | Where it goes |
|---|---|---|
| `VIDEO` | `Video` (URI, MIME type, subtitles) | `PlayerScreen` (ExoPlayer); peers stream |
| `PDF` | `Pdf` (URI, last page, `isRemote`) | `PdfReaderScreen` |
| `OTHER`, this device | `External` (URI, MIME type) | `ACTION_VIEW` intent from `MainActivity` ("Open with…") |
| `OTHER`, a peer's | `DownloadOnly` | Nothing opens; tapping says to download it first (multi-select ⬇) |

An item that isn't `READY` yet (or failed) is not opened; a message says so instead.

`PdfReaderViewModel` owns the `PdfRenderer` document (through the `PdfPages` port, with a
`PageCache` of bitmaps) so rotation keeps the position. For a peer's PDF, `PeerViewCache` first
streams `/api/v1/files/{id}/stream` into `cacheDir/peer-view/`, because `PdfRenderer` needs a
seekable file. The copy is deleted when the reader closes and any leftovers when the app starts;
it never enters the library (locked decision 2). The last page is stored in `pdf_details` for
local files and under `peer/<installId>/<id>` in `playback_state` for a peer's.

Reader layouts (#31): `PageSequencer` is the pure turn logic for `ReadingMode` SCROLL / HALF_PAGE / TWO_UP
(a step per turn; half-page steps alternate "replace the top half" and "replace the bottom half", two-up steps
are page pairs). `PagedPages` lays the same `Page` composables out per step: a half is a crop (`layout`
modifier) of the full page, so the ink canvas keeps full-page coordinates and strokes map as in the scrolling
layout; `FitLayout` scales the layer down to fit the screen. Turns come from `pageTurnKeys(swapped, onTurn)`
(the pedal path, shared with scrolling) and taps. The chosen mode (global) and each score's `HalfDividers`
(per page, `ReaderLayoutPrefs`, SharedPreferences `reader_layout`) are device preferences, not database
state. Two-up only applies when the screen is wider than tall (`effectiveMode`).

Repeat and D.S. links (#32): `jump_link_sets` holds one row per (file, version) with that version's links as
JSON, `versionId` "" being the original. `JumpLinks` is the pure version logic: a version without a row uses its
nearest ancestor's (so an autosaved ink version keeps them), and editing a version first freezes the links of
children that were inheriting them. `JumpRun` is the pure turn logic over `PageSequencer` steps: which links have
been taken this time through, which one a forward turn follows, and how a backward turn retraces it.
`JumpNavigator` (one per reader ViewModel, so one per piece in a concert's scroll) holds the run; `ScrollPages`,
`PagedPages` and `SetlistScrollPages` ask it before turning and do the moving. Playback following turns by
the MusicXML's own repeats, not the links; when it turns along one, `JumpNavigator.followed` marks that link as taken. Peers aren't sent them.

The PDF reader opens a fresh document and bitmap cache when the same score is revisited (#89).
An in-progress render finishes before its document closes. A page's display lease keeps its
bitmap alive through disposal, and the next visit uses its own cache. **Retry page** repeats a
failed page render at the same reading position.

Read aloud for PDFs (#66): `PdfDoc.pageText(index)` returns the embedded text layer (no OCR) through
`PdfRenderer.Page.getTextContents()`, Android 15 / API 35+ only (null below that, "" for a scan).
`PdfSpeechText` tidies it (hyphens, whitespace, page numbers, repeated headers), and `PdfReadAloud`
reads it sentence by sentence on one Kokoro engine (`OnDeviceReadAloud.withSpeaker`), with pause, speed and
next-page; its position is independent of scrolling. `pdfReadAloudOffered` is the single gate for the menu item.

`SourceRegistry` holds "This device" plus one source per allowlisted peer; that list is the
rail. A future server source would be a third implementation with its own `SourceId` and
`Provenance` values and its own catalog table, following the same streaming-by-default rule.

## Ingestion: one pipeline

```text
Paste link ─┐
            ├─▶ IngestRequest ─▶ IngestNormalizer ─▶ IngestSpec
Pick files ─┘                                          │
                                       submit(): PENDING row (grid)
                                                       │
                                       IngestWorker ─▶ process()
                                                       │
                     REMOTE_LINK ─▶ HttpLinkAcquirer ──┤
                     LOCAL_FILE  ─▶ ContentUriAcquirer ┤
                                                       ▼
                              FileKinds.detect ─▶ kind
                                                       │
                     VIDEO ─▶ VideoProber ─────────────┤
                     PDF   ─▶ PdfProber (PdfPages) ────┤
                     MIDI  ─▶ MidiProber (MidiParser) ─┤
                     OTHER ─▶ OtherProber ─────────────┤
                                                       ▼
                                                READY / FAILED
```

- `submit()` validates the request and writes a `PENDING` row straight away, so the grid shows it.
- `IngestWorker` (WorkManager, `dataSync` foreground) calls `process()`: acquire bytes, decide the
  file's kind (`FileKinds.detect`: a MIME type naming a video or PDF wins, else the stored file's
  extension, so `application/x-matroska` + `.mkv` is a video), run that
  kind's `FileProber`, then mark the row `READY` with its kind and details row (`video_details` or
  `pdf_details`). On failure it marks it `FAILED` and deletes partial files.
    - `VideoProber`: duration, dimensions and one thumbnail frame. Best-effort: a video it can't
      parse is still `READY`.
    - `PdfProber`: page count and page 1 as the thumbnail (640 px long edge, on white), through the
      `PdfPages` port (`AndroidPdfPages` wraps `PdfRenderer`). A PDF it can't open throws
      `UnreadableFileException`, so the item ends `FAILED` with *Can't open this PDF*.
    - `MidiProber`: reads the whole file. One that isn't MIDI, is too large or has nothing readable ends `FAILED`
      with the parser's reason. The original bytes are stored as they came.
    - `OtherProber`: nothing beyond the size and MIME type the acquirer found; no thumbnail.
- **The only branches are which `MediaAcquirer` runs (by origin) and which `FileProber` runs (by
  kind).** Downstream code doesn't know whether a file came from a link or a file pick.
- Watched folders only pick up videos and PDFs. A folder watched before PDFs were supported gets a
  one-time PDF baseline on its first scan (`PdfBaselines`, a prefs flag per folder): unless it was
  added with "add what's already there" (inferred: every file seen then is in the library), the PDFs
  already present are marked seen without being added. Folders added now set the flag at creation.
- For links, `SmartLinkAcquirer` routes as follows:
    - Direct file URLs of any type (anything that isn't an HTML page, e.g. a video or a PDF) and
      peer downloads (checked with HEAD, or a 1-byte ranged GET) go to `HttpLinkAcquirer`.
    - HLS/DASH manifests (`.m3u8`, `.mpd`, `audio/mpegurl`…) are never direct files.
    - Everything else goes to the `LinkExtractor` at the quality stored on the row. That is
      `PageScanningExtractor` around yt-dlp (see below).
    - If that reports *Unsupported URL*, `HttpLinkAcquirer` downloads the page's first direct file.
    - A site thumbnail fetched by the acquirer takes precedence over the grabbed frame.
- Downloading a peer's video is a `Link` request with an explicit title and a stable
  `stillwater-peer://<installId>/<videoId>` provenance URL.
  That provenance tells the acquirer to expect a video (`PeerProvenance.expectedKind`), so a
  peer that reports a generic type still yields a probed `.mp4`. The peer server sends `video/*`
  for a generic type too.

## Link extraction (yt-dlp)

- `YtDlpLinkExtractor` wraps [youtubedl-android](https://github.com/JunkFood02/youtubedl-android),
  which bundles CPython, yt-dlp, QuickJS and ffmpeg as native libraries.
- `inspect()` runs `--dump-single-json --flat-playlist`, parsed by `YtDlpJson` into
  `LinkInfo.Single` or `LinkInfo.Playlist`. That's the preview in the add sheet.
- `download()` runs:

  ```
  -f <Quality.formatSelector()> -S ext:mp4:m4a --merge-output-format mp4 --no-playlist
  -o <tmp>/<videoId>.%(ext)s --print after_move:filepath
  ```

  Cancelling the coroutine kills the process.
- Playlists are expanded in `AppViewModel.addPlaylist`, one `IngestRequest.Link` per entry.
- The runtime is unpacked once, in the background at app start (`warmUp`). `warmUp` then updates
  yt-dlp (`updateYoutubeDL(STABLE)`) when `YtDlpUpdatePolicy` says a day has passed, unless the
  network is metered. **Update yt-dlp** in Settings does the same on demand.

### Scanning pages yt-dlp doesn't know

`PageScanningExtractor` (the app's `LinkExtractor`) asks yt-dlp first. When yt-dlp finds nothing,
it fetches the page and `LinkResolver` lists:

| Kind | Where it's found | Downloaded by |
|---|---|---|
| Direct files | `og:video`, `twitter:player:stream`, `<video>`, `<source type="video/…">`, `.mp4`/`.webm`/… URLs in the page source (JSON-escaped too) | `HttpLinkAcquirer` |
| Streams | `<source>` with an HLS/DASH type, `.m3u8`/`.mpd` URLs | yt-dlp (segments merged by ffmpeg) |
| Embeds | `<iframe src/data-src>`, minus ads, analytics and social widgets | yt-dlp |

- `inspect`: one result becomes `LinkInfo.Single` with site `Page`, or yt-dlp's own description of
  a lone stream or embed. Several results become `LinkInfo.Playlist(foundOnPage = true)`, which
  the add sheet labels *Found N videos on this page* (no subscribing).
- `download` of a page yt-dlp rejects retries its first stream or embed through yt-dlp.
- Because of the native payload, the app builds one APK per ABI (`splits.abi`) with
  `jniLibs.useLegacyPackaging = true`. The library executes those binaries from the extracted
  native library directory.

## Storage and the index

The Room database is the source of truth; files follow it.

```
<root>/library/unsorted/<videoId>.<ext>     <root>/thumbnails/<videoId>.jpg
<root>/library/f<folderId>/<videoId>.<ext>  <root>/tmp/<videoId>.part
```

- `<root>` is `Context.getExternalFilesDir(null)`, app-specific storage that needs no permission.
- Paths are stored relative to `<root>`, so a user-chosen root (SAF) could be added later without
  rewriting rows.
- Folder directories are keyed by id, so renaming a folder never touches files.
- `LibraryStorage.resolve` refuses paths that escape the root.

**Tables**

| Table | Holds |
|---|---|
| `folders` | This device's folders. |
| `local_files` | This device's library (provenance `LOCAL`), one row per file with its `kind`, including downloads from peers. Also `favorite`, `downloadQuality`, `pageUrl` (canonical URL for duplicate detection), and `role` (`ContentRole`: sheet music, book, concert programme, other; null = unclassified, which keeps every feature; #65). |
| `music_labels`, `file_music_labels` | Music groups, composers, instruments and genres (`MusicLabelKind`, stored by name, so a new kind needs no migration) and which local files carry them (#68). Unique per kind and name; deleting a label or a file removes only the link. Starter genres are seeded once (`MusicLabelDefaults`: on create and in the 15→16 migration spec). Not shared with peers yet. |
| `concerts`, `concert_pieces` | Concerts (#28, #64): name, optional ISO `date`, venue, notes; and their pieces, which link local files (`(concertId, fileId)` primary key, so a score is in a concert at most once, never copied). `ordered` pieces form the performance order by `position`; the rest wait in Unordered. Cascade on both sides: deleting a concert or a file removes only the link. Added in database 17. Not shared with peers. |
| `video_details`, `pdf_details` | Per-kind details of a local file, keyed by `fileId` (cascade on delete): duration and dimensions for videos, page count and last page for PDFs. |
| `tags`, `file_tags` | Tags and their files (cascade on delete). Local only. |
| `playback_state` | Resume position / watched per key `local/<id>` or `peer/<installId>/<id>`. Kept apart from catalogs so peer refreshes don't wipe it. |
| `peers` | The allowlist: install id, last-seen device name. |
| `remote_files`, `remote_video_details`, `remote_pdf_details`, `remote_folders` | Per-peer cached catalogs (provenance `PEER`), details keyed by `(peerId, remoteId)`. Every query is scoped to one peer. |
| `subscriptions`, `subscription_seen` | Followed playlists/channels and entries already added. |
| `watched_folders`, `watched_folder_seen` | Watched device folders and files already added. |

Local and remote rows live in different tables and are never combined into one list. Schema
changes use Room auto-migrations, except 8 → 9 (`MIGRATION_8_9`, hand-written because it moves
columns into the details tables); schemas are exported to `app/schemas/` and checked by
`MigrationTest`.

## Peers

```text
 Device A (viewer)                                Device B (owner)
       │                                  LibraryServer on an ephemeral port
       │ ◀──── mDNS _stillwater._tcp, TXT id=<installId> ─────│
       │ id on the allowlist? otherwise ignore                 │
       │ ── GET /api/v1/info ──────────────────────────────▶   │  health check (id must match)
       │ ── GET /api/v1/library ───────────────────────────▶   │  cached in remote_files
       │ ── GET /api/v1/videos/{id}/stream  Range: bytes=… ─▶  │   (PDFs and downloads: /files/{id}/stream)
       │ ◀──────────────────────────── 206 Partial Content ─── │
```

- **`NsdPeerDiscovery`** advertises this install and browses for others, resolving one at a time.
  Devices not on the allowlist are dropped unless Settings' *Add a device* screen is open.
- **`PeerManager`** joins the allowlist, discovery results and a 15-second `/info` health check
  into `PeerState`s, and publishes one source per allowlisted peer to the registry.
- **`LibraryServer`** (Ktor CIO) serves **only this device's own ready files** (all kinds under
  `/api/v1/files/…`, videos also under `/api/v1/videos/…`), read-only, with single-range support. It never relays other peers' content.
- **`PeerNetworking`** starts and stops the server and discovery with the app's foreground
  lifecycle (`ProcessLifecycleOwner`).
- **`RemotePeerSource`** refreshes a peer's catalog every 30 s, but only while some screen
  observes it and the peer is online.

## Queue, downloads and background work

| Job | Runs | Notes |
|---|---|---|
| `IngestWorker` (one per item) | On demand | Passes through `DownloadGate` (simultaneous limit). Link downloads require a network (unmetered with *Wi-Fi only*); local copies don't. `PAUSED` items are skipped; pausing keeps partial data. |
| `ScoreConversionWorker` (one per conversion job) | On demand, one at a time | Dispatched by `ConversionCoordinator` (below); foreground `dataSync`; never re-sends pages it already submitted. |
| `MidiExportWorker` (one per MIDI export) | On demand | Dispatched by `ConversionCoordinator`; on this device only, safe to restart. |
| `SubscriptionWorker` | Every 6 h | `SubscriptionManager.checkAll()` queues unseen entries. |
| `WatchFolderWorker` | Every 6 h (+ app start) | `WatchFolders.scanAll()` queues unseen files (link or copy). |
| `BackupWorker` | On demand | Export to a SAF `.zip` / plan+restore from a `.zip` or an old folder; foreground with progress; deletes a partial zip on failure or cancel. |
| `SharingService` | Opt-in | Foreground `specialUse` service; keeps `PeerNetworking` running after the app leaves the foreground, with Wi-Fi + partial wake locks. |

## Conversion queue

Every conversion (the reader's **Convert to MusicXML**, a library multi-select and **Convert all PDFs**, #121) is submitted as a `ConversionRequest` to the one `ConversionCoordinator` (#122). Screens never
run their own conversion loops; Downloads › Conversions and the reader observe the same Room tables
(`conversion_batches`, `conversion_jobs`).

- **State machine:** `QUEUED → RUNNING → COMPLETED | FAILED | CANCELLED`. A queued job is *dispatched* to the
  `ConversionRunner` (WorkManager, `ScoreConversionWorker`) only when a slot is free (one at a time by default);
  a queued job that was never dispatched is cancelled without sending anything.
- **Idempotency:** a job's id is also its WorkManager request id and checkpoint journal. One active job per
  source and kind; a request whose key (kind, source, pages, connection fingerprint) already produced a result
  still in the library is skipped unless the request is an explicit rescan.
- **Costs:** a request must carry `costApproved`. Retrying a job whose pages may have been billed needs a second,
  explicit approval, unless its draft was saved, in which case the retry only saves the draft.
- **Recovery:** at start-up the coordinator asks WorkManager about every dispatched, unfinished job, applies the
  result, then keeps following WorkManager's updates and dispatching the next job. Finished jobs are kept as
  recent history (the newest 200); **Clear finished** removes the rows, never the files.
- **Bulk (#121):** `BulkConversions` reviews a selection or every PDF (`plan`: what can be converted, how much of it
  already is, what is skipped and why) and submits the confirmed scores as one batch (`start`). It has no loop or state
  of its own. `start` plans again and drops any score that changed since the review, so nothing is sent twice. A
  finished draft of the whole score goes through `saveDraft`. `retryBatch` retries a batch's failed and cancelled jobs.
- **Waiting:** before anything is sent, a batch job returns `Result.retry()` when there is no network or Android refuses
  the foreground service (the app is in the background when the next job starts). The job goes back to `QUEUED`, keeps
  its slot, and WorkManager runs it again with linear backoff. A single score fails with a message instead.
- **Kinds:** `ConversionKind` names what a job produces and whether it `usesProvider`. MusicXML does: it needs an
  approved connection and cost. MIDI (#97) doesn't: `ConversionRequest.onDevice` carries a content key instead, and
  on-device jobs have their own slot, so they never wait behind a provider conversion. `WorkManagerConversionRunner`
  picks the worker by kind.

### MIDI export

`MidiExports` (#97) exports a MusicXML file's current text (its newest saved version):

- `ScoreToMidi` turns the score into a `MidiFile` (format 1, 480 ticks a quarter): a first track with tempo and
  metre, then a track per part. It reuses `PracticeScore` and `PlayOrder`, so notes, transposition and repeats match
  practice playback; `SoundMarks` adds the written tempos and dynamics. Bars get the metre of their actual length, so
  a pickup doesn't shift later bar lines. Anything MIDI can't carry becomes a warning.
- `MidiWriter` writes the bytes; `MidiParser` (#99) reads them back.
- The file is linked `midi_of` the MusicXML. `LocalLibrary.generatedIds` hides it from the library while that score
  is there, and folder counts leave it out too. The content key is the text, the playback transposition and a converter
  version; a new export replaces the previous one once it is ready.

### Score views and the shared playhead

A score has up to three views (#102): its page or photo, its MusicXML and its MIDI (`ScoreView`, `ScoreViewChooser`).
The PDF reader and the image viewer share `rememberScoreViews`; `ScoreScreen` has its own two-view version.

- **Two players, one in use.** The practice playback (`PlayAlongSession`) and the MIDI (`MidiPlayback`) never sound
  together. Choosing MIDI silences the session and starts from its place. Leaving the MIDI while it isn't playing, or
  closing its bar, gives the place back. While it plays, it carries on behind the other views.
- **One position.** With a `MidiFollower`, `rememberPlayAlong` fills the same `position` and `step` states from the
  MIDI's clock, so the cursor, the highlight and page turns need no second path. `MidiPlayback.seek` and `moves` tell
  every view about a move made in another.
- **Verified or nothing.** `MidiScoreMap.verified` converts the shown score again and compares every tempo, metre and
  note with the file (pitches relative to each track's first, so another key is no difference). Only then does it map
  time to a written measure and onset, through the bars `ScoreToMidi` played. Any difference gives no map: the MIDI
  plays, the other views mark nothing, and the bar says so. Where the score itself is on the page is still up to
  `ScoreMap` and its tracking levels.
- The MIDI view isn't remembered, so a score never opens on it and opening a score never makes a file.

### Processing version

`ScorePipeline.VERSION` is the version of the sheet music → MusicXML conversion, separate from the app version (#120).
`ScoreConversions` stamps each draft with a `ScoreProvenance` (conversion version, app version, model, pages) when it
reads the pages. The checkpoint keeps it, so a draft saved after an app update still names the version that read it, and
`LocalLibrary.addMusicXml` stores it in `score_provenance` with the file. Backups carry it; earlier scores have no row.

- **Changing the conversion:** add a `ScorePipeline.Change` with the next version. Set `recommended` only when older scores
  lack something a feature needs, because that marks them **Update available** and converting again can cost money.
- **Asking:** `LocalLibrary.scoreProcessing()` maps each original's id to its newest result's `ScoreProcessing`.
  Outdated means `RECOMMENDED`. `UNKNOWN` (no row) and `COMPATIBLE` don't count, and an original that isn't in the map
  has no MusicXML.
- **Converting again** adds a new linked MusicXML through the queue and never edits the old one, so a failure or
  cancellation changes nothing.

## Backup format

`stillwater-backup.json` (`BackupManifest`, `format = 1`; unknown fields ignored, newer formats
rejected) (the manifest is the same whatever the container) plus optional `videos/<Folder>/<Title>.<ext>` and `files/<Folder>/<Title>.<ext>` copies. Every item,
videos included, is one entry in the manifest's `files` list; a `videos` list from an earlier
backup is still read on restore. `RestorePlanner` decides, per file, copy
from backup / re-download from link / relink a still-readable `content://` reference (any other scheme, e.g. `file://`, is skipped so a tampered manifest can't register the app's private files, #117) / skip (with reason). Entries whose id isn't `[A-Za-z0-9_-]{1,128}` (`SafeIds`) are skipped, and `LibraryStorage` refuses such ids in any path it builds.

Container: `BackupTarget` has three implementations. `ZipBackupTarget` writes the default
single `.zip` (the manifest and layers DEFLATED, media STORED with a CRC first pass; streamed to the SAF
document, no temp copy; written last so a zip with a manifest is complete). `ZipBackupSource` reads one
(through `/proc/self/fd` for seekable providers, a cache copy otherwise), rejects archives with `..`,
absolute or backslash entry names (`BackupPaths`), and stages a media entry in
`noBackupFilesDir/backup-restore/` only when the restorer asks for its URI; `LibraryStorage` deletes
each staged file once it's ingested, and a restore purges leftovers older than a week. `FileBackupTarget` /
`DocumentTreeTarget` read the old folder layout (restore only from the UI). `filesDir/models/` is never
exported because the exporter walks database rows, not directories.
Restored items go through the normal pipeline with their **original ids** (`RestoreInfo`), so
playback state, tags and favourites re-attach. Music labels and concerts (`concerts`, `concertPieces`) are matched by name, so restoring twice
doesn't duplicate them; their links come back only for files present after the restore.

## AI assistant

`ai/` contains the optional assistant. `AppContainer` wires its settings, client, Room DAO,
key store, provider and action registry. The master switch defaults to off. `AiClient` gates
model requests and cancels active jobs when the switch turns off or the owner deletes AI data.

`AiProvider` exposes model listing and streaming chat. `OpenAiCompatibleProvider` implements
Chat Completions with OkHttp, SSE and kotlinx.serialization. `AiKeyStore` wraps an AEAD keyset
with the Android Keystore master key and binds each encrypted API key to its connection ID.
Connections hold ciphertext. The provider decrypts the key in memory when building a request.

`ai/connect` makes cloud connections one-click (#69). `CloudProvider` holds each provider's
OpenAI-compatible base URL, key page, plain-language steps and a model preference applied to the
provider's live model list. No model ids are stored, so new releases are picked up and retired ones
are never requested. `forKey` recognises a pasted key by its documented prefix. `OpenRouterSignIn`
runs OpenRouter's OAuth PKCE flow. OpenRouter accepts `https` or `localhost` callbacks, so a
Ktor listener binds `127.0.0.1` on a random port. The listener owns its coroutine scope so startup
can return while CIO accepts the callback. The attempt stops the listener after a valid callback,
cancellation, or a five-minute wait. It exchanges a received code at `/api/v1/auth/keys`. `AiSettingsViewModel.signInWithOpenRouter` runs it in
`viewModelScope`, so a rotation doesn't cancel it. The wait sits outside `AiClient.request`, so turning
AI off isn't held up. Connections are ordinary `OPENAI_COMPATIBLE` rows, with no schema change.
The browser round trip and each key page URL need checking on a device.

Room has five `ai_*` tables for connections, chats, messages, approval tiers and site exceptions. The activity-scoped
chat view model holds a `ChatSession` per active conversation. Sessions persist the transcript,
tool calls and results. Draft replies become stopped replies on cancellation or restore. The
approval card is kept in memory.

`AiAgent` offers actions from the registry according to their approval tiers. An action defaults to
Allow when read-only and Ask otherwise. The agent checks the tier before executing, returns
results to the model, and limits each user turn to eight tool rounds. The first action searches
the local library index. Chat context uses source metadata, with an optional JPEG from the
reader's open `PdfPages` document. The stored image attachment is represented by its page number.

## Isolate your part (on-device separation)

`isolation/` turns a recording into a new recording of one instrument, entirely on the phone. It is
gated by the AI master switch only; turning AI off cancels its jobs and model set-ups.

- **Native engine.** `app/src/main/cpp/stems` builds `libstillwater_stems.so` (see "Native engines" below)
  from vendored BSRoformer.cpp plus ggml (CPU backend, fetched pinned by `FetchContent`) and a
  checkpoint converter. Our changes to the vendored engine (compute only the selected stem, cancellation
  and others) are listed in `cpp/bsroformer/PATCHES.md`, each marked `Stillwater patch` in the source.
  `StemEngine` is the JNI wrapper behind the `StemModel` port; it checks the CPU features first and fails
  with an `IOException` when the device can't run it.
- **Model.** Set up through the shared model manager (`ai/models`, below) as the `ISOLATE_PART` use case;
  its preparation step is the checkpoint conversion.
- **On-device conversion.** MVSep publishes a PyTorch `.ckpt`. `CheckpointConverter` (native, no PyTorch)
  reads its zip and pickle, streams one tensor at a time and writes the `q8_0` GGUF the engine loads, so
  no converted file is hosted anywhere.
- **Separation.** `GgufStemSeparator` implements `PartSeparator` over the engine; `MvsepStems` maps an
  instrument name (with aliases) to one of the 53 stems, and the engine loads only that stem's mask
  estimator (patch 6). `PartIsolator` decodes to mono PCM through the `AudioCodec` port (16-bit, float,
  24-bit or 32-bit decoder output), separates overlapping chunks into a work folder in
  `noBackupFilesDir/part-isolation/` (named for the job, the separator and the model file, so a stopped job
  resumes and a changed model starts afresh), crossfades them and encodes AAC. It checks free space first
  (about 3.5 x the decoded size) and deletes the decoded input once every chunk exists, and each chunk once
  it is crossfaded.
- **Job.** `PartIsolationScheduler` enqueues unique work per recording and instrument (linear back-off
  of a minute) and exposes an `IsolationStatus` (running, waiting or the latest failure with its reason);
  `PartIsolationWorker` runs one job at a time (`OnDeviceJobs.oneAtATime`, shared with transcription, so two
  models never load at once),
  waits while a recording is in progress and, when one starts mid-job, cancels the separation and retries
  later with its work folder kept. It runs as a foreground service (media processing type on API 35+) with
  a determinate notification and hands the result to `LocalLibrary.addPart`, which ingests it through the
  normal pipeline with a `part_of` link to the recording (an `added` marker in the work folder stops a
  rerun after a kill from adding it twice). Failures are logged and returned as the work's `error` output.
  Without a ready model the worker fails with "Set up Isolate your part first".
- **UI.** `ui/isolation/IsolatePartSheet` (entry in the player for this device's ready files,
  suggestions from recent use (`InstrumentHistory`) and `MvsepStems.suggestions`, a **Set up** button
  while the model is missing) and `IsolatePartProgress` (the line under the player, with Cancel or Dismiss).
  "Delete all AI data" also deletes `filesDir/models/` and the instrument history.

Speed and memory on real phones, library loading on each ABI and the notification flow need a device.

### Music-first navigation

The library, player and score readers occupy the main pane directly (#88). The assistant remains
a contextual panel on those screens when AI is on. Score rendering uses a local OpenSheetMusicDisplay
WebView. OpenRouter sign-in and ordinary web links open in the system browser. Existing chat history
and library files are preserved on upgrade. The legacy `ai_site_rules` table stays in the Room
schema and is still cleared by **Delete all AI data**.

On the first start after the upgrade, `LegacyBrowserProfiles` deletes any `assistant-…` WebView
profiles that a killed browser session left behind (cookies and site data), then records that
it ran. This is the only remaining use of `androidx.webkit`.

## On-device models (`ai/models`)

The model manager every on-device AI feature shares. All of it sits behind the AI master switch: turning
AI off cancels set-ups and model jobs, and "Delete all AI data" deletes `filesDir/models/`.

- **Use cases as data.** `UseCase` lists what the owner can ask for (`ISOLATE_PART`, `SPEAK_TO_ASSISTANT`,
  `TRANSCRIBE_RECORDINGS`, `READ_ALOUD`, `CHAT_ON_DEVICE`); `available` is false until the app has the
  engine (Settings offers only available ones). `ModelRegistry.defaultFor(useCase)` is each default
  `ModelSpec`: downloads (URL, file name, nullable size and SHA-256, checked when known), a `ModelPreparation`
  (`NONE`: the download is the model; or an engine-specific step such as the BS-RoFormer checkpoint
  conversion, registered as a `ModelPreparer` in `AppContainer`), the installed file name, its `ModelFormat`
  (GGUF or whisper.cpp ggml, checked by header for "Use a file from this device"), and its licence and
  source for the licences screen. Defaults come only from public, ungated sources. Use cases with the same
  default model share its installed file.
- **Store and set-up.** `ModelStore` keeps each use case's state (`ModelState`: Missing, Downloading,
  Preparing, Ready or Failed), its tick in Settings, an optional custom file, and Wi-Fi-only (on by
  default), in `filesDir/models/` (app-private: never in the library, peer catalogs or backups).
  `ModelSetupWorker` runs `ModelSetup` (resumable `Range` downloads, free-space check, SHA-256, preparation)
  as unique work per use case. `setUpFirstMessage(useCase)` is the error a feature shows without its model.
- **Jobs.** `OnDeviceJobs` holds the rules every model job follows: one at a time in the process
  (`oneAtATime`), `gate()` (stop with AI off, wait while recording), `runUnlessRecording` and the
  work-folder rule (only the app's own cancel deletes it; a system stop resumes).
- **UI.** `ui/settings/AiModelsSection` ("What do you want to use it for?", "Customise models ›") and
  Settings → About → **Open-source licences** (`ui/settings/LicencesSection`, engines plus every model in
  the registry).

## Native engines (`app/src/main/cpp`)

One top-level `CMakeLists.txt` adds one subdirectory per engine, and each engine is its own JNI library
with its own pinned ggml, linked statically with hidden symbols (`-fvisibility=hidden`,
`--exclude-libs,ALL`): only `Java_*` entry points are exported, so engines that pin different ggml
revisions never clash. Always Release (`-DCMAKE_BUILD_TYPE=Release`), `c++_static`, NDK 30.0.16248370,
CMake 3.31.6; the ABIs (arm64-v8a, armeabi-v7a, x86_64) come from the APK splits. ggml is CPU-only, without
OpenMP or host-specific code; arm64 is built for ARMv8.2-A with dot product, x86_64 for SSE4.2, and each
engine checks those CPU features at run time before any ggml code runs.

| Directory | Library | Engine |
|---|---|---|
| `stems/` (sources in `bsroformer/`, `convert/`, `jni/`) | `libstillwater_stems.so` | BSRoformer.cpp + checkpoint converter on ggml pinned by `FetchContent` |
| `whisper/` | `libstillwater_whisper.so` | whisper.cpp `v1.9.6` with the ggml it bundles |

whisper.cpp is an `ExternalProject` (its own CMake run with the same toolchain, ABI and platform),
because its bundled ggml defines the same target names as the stems engine's ggml; only its static
`whisper`, `ggml`, `ggml-base` and `ggml-cpu` libraries are built and linked into the JNI library. Later
Kokoro and the local LLM use the same isolation.

## Speech to text (`ai/speech`, whisper.cpp)

- **Model files.** Whisper base and small use the public, revision-pinned Hugging Face GGML downloads.
  Setup verifies the published byte count and SHA-256 before installing a default model.
- **Engine.** `WhisperEngine` (JNI) implements the `SpeechToText` port: `open(model, threads)`,
  `transcribe(pcm16kMono, language, prompt)` returning `TranscriptSegment`s (start and end in ms, text) with
  whisper's own context carried between calls on one engine, a sticky `cancel()` (whisper's abort callback)
  and `close()`. Language `null` means auto-detect. `AppContainer.speechEngines` opens it with a use case's
  ready model, or throws `ModelNotReadyException`; tests swap in a fake engine. The JVM tests can't load the
  native library, so recognition itself is checked only on a device.
- **Speak to the assistant.** `SpeechBackend.ON_DEVICE` ("On this device") selects local speech to text. `AiSpeech.listen` records with
  `recordSpeech()` (16 kHz mono WAV), and `OnDeviceSpeech` converts it to floats and transcribes it with the
  `SPEAK_TO_ASSISTANT` model (loaded per question, freed afterwards; cancelling the chat cancels the engine).
  Without the model it raises an `AiProviderException` pointing to Settings → AI.
- **Transcribe recordings.** `TranscriptionScheduler` enqueues unique work per recording;
  `TranscriptionWorker` follows the `OnDeviceJobs` rules, opens the `TRANSCRIBE_RECORDINGS` model and runs
  `RecordingTranscriber`: decode through the shared `audio.AudioCodec` port to 16 kHz mono in a work folder in
  `noBackupFilesDir/transcription/` (named for the recording and the model file), then 30 s chunks (a short
  tail joins the one before; silent chunks are skipped), each saved as `seg-<i>.tsv` with times from the
  start of the recording, so a stopped job resumes after the last finished chunk (primed with the text
  before it). `TranscriptNote.markdown` turns the segments into "‹title› — transcript" with `[mm:ss]`
  (`[h:mm:ss]` from an hour) timestamps, and `LocalLibrary.addTranscript` ingests it through the pipeline as
  a Markdown note linked `transcript_of` the recording (`VersionDao.observeRecordings` lists it under the
  recording with the parts). `ui/transcription/TranscribeSheet` is the player entry (**Transcribe…**, AI on
  only) and the progress line under the player.

## File versions and sheet music

The `file_versions` table stores local version metadata and parent pointers. A PDF ink version
adds an immutable `versions/<id>.ink` overlay. The reader renders the unchanged PDF and its
selected chain of overlays in order. Ink format 2 records erasures as references to ancestor
strokes, so a child can hide a stroke without editing a saved ancestor.

`file_hashes` records SHA-256 roots. Version listings join on that hash while keeping peer
metadata in `remote_file_versions`. The reader streams required peer layers into memory.
Peer catalogs serve local versions only. The reader pins its initial version selection when
opening and autosaves drafts after two idle minutes, when leaving, or when going into the
background.

A Markdown note's version (`MARKDOWN_TEXT`) stores the note's whole text at `versions/<id>.md`,
so a version needs no ancestors to be shown. `LocalVersions.notes` and `PeerVersions.notes` expose
them as `NoteVersions`. Peers serve a version's payload of either kind from the same route
(`/api/v1/files/{id}/versions/{versionId}/ink`); older apps skip version kinds they don't know.
`NoteViewModel` never writes the original: an edit is saved as a new version on top of the one
shown. The note screen reads the original into memory (at most 1 MB), including a peer's note, so
viewing never stores a copy. Web pictures go through Coil only when the owner allows them.

The print adapter flattens the selected branch through `PrintedPdfDocument`. It renders one
bitmap per page and recycles it before requesting the next. `ScoreRecorder` uses the Android
microphone through a `Recorder` port (see [Recording](#recording)).

### Recording

`recording/` holds one microphone session per install, started from **Reader options → Record this
score…** (`ui/reader/ScoreRecordingControls.kt`: `RecordOptionsDialog`, `StopRecordingAction`,
`ScoreRecordingIndicator`). Nothing in it touches Concert Mode, setlists or the database schema.

- **Profiles and sources (#26).** `RecordingQuality` (`STANDARD`, `HIGH`, remembered by
  `RecordingPrefs`) maps through `RecordingProfiles.candidates` to AAC profiles (sample rate,
  channels, bitrate), filtered by what the chosen `InputDevice` reports. `RecordingProfiles.attempts`
  orders the configurations to try: each profile on `AudioSource.UNPROCESSED` first when
  `PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` is `"true"`, then `MIC`, then the same on the default
  input. `ScoreRecorder.startTake` tries them until `Recorder.start(out, config)` succeeds and
  tells the player when it fell back.
- **Inputs.** `InputDevices` (`AndroidInputDevices`: `AudioManager.getDevices(GET_DEVICES_INPUTS)` plus an
  `AudioDeviceCallback` flow) lists built-in, USB and wired inputs. A device is remembered by `key`
  (type, name, address), not by its id, which changes on every plug-in. `setPreferredDevice` is used on
  API 28+ only; below that the list is hidden. While a take runs on a chosen device, `InputSelection.change`
  detects its removal and the player is told; the platform reroutes the recording.
- **Level meter (#27).** `LevelMath` (peak, RMS, dB position, clip threshold -0.1 dBFS) and `MeterState`
  (current, average, peak hold, latched clip flag, advice) are pure. During a take the meter polls
  `Recorder.peak()` (`MediaRecorder.getMaxAmplitude`: peak only, so the "average" is a smoothed peak). The
  **Sound check** (`SoundCheck`) reads an `AudioRecord` behind the `LevelInput` port and computes peak and
  RMS from the samples. It stops when a take starts; the two never share the microphone. There is no gain
  control: Android has no API for it, and USB interfaces have their own knob.
- **Crash safety (#30).** The recorder writes **ADTS** (`OutputFormat.AAC_ADTS`) to
  `noBackupFilesDir/recordings-in-progress/<id>.aac`. `TakeStore.begin` writes `<id>.take` (a `Properties`
  marker: score id and title, folder, start time) first. `Adts` scans the stream and trims a torn last
  frame. On stop, `TakeIngest` wraps the stream into an M4A with `AacRemuxer` (`MediaExtractor` +
  `MediaMuxer`, no re-encode) in the normal recording staging area, ingests it with the `recording_of`
  link, and only then removes the take's files. `RecordingRecovery` runs from
  `StillwaterApp.startBackgroundWork`: every marker (and any `.aac` without one) goes through the same
  `TakeIngest`. A missing or corrupt marker can still yield an unlinked recording. Read or
  staging failures preserve the source audio for another launch. A stable library ID derived from
  the take ID makes admission and its score link idempotent. Existing queued files retain their
  staging input for the normal startup ingest recovery.
- **Background recording (#25).** `RecordingPrefs.keepRunning` (Settings › Library › Recording, default off) decides.
  When on, the Record action (foreground, from the dialog) calls `RecordingService.start`, a foreground service of type
  `microphone` (`FOREGROUND_SERVICE_MICROPHONE`), then `ScoreRecorder.start(..., background = true)`. The recorder stays the
  process-wide owner of the take (so the reader only observes it and leaving the reader doesn't stop it); the service keeps
  the process alive and renders `BackgroundRecordingSession` (pure state machine over `ScoreRecorder.state`/`busy`):
  `RecordingNotification.content` gives the title and elapsed time, **Stop** calls the same `ScoreRecorder.stop`, and the
  service ends only when `busy` is false, i.e. after ingest, so crash-recovery markers are removed by `TakeIngest` as before.
  `StopRecordingAction` stops on `ON_STOP`/dispose only for non-`background` takes. If notifications are off or the start is
  refused, the take is foreground-only. The service is `START_NOT_STICKY`: if it is killed, `RecordingRecovery` picks the take
  up at next launch. It holds audio focus (`GAIN_TRANSIENT_MAY_DUCK`); a loss marks the notification "may be silent" and never
  stops the take. Tests: `BackgroundRecordingTest`, `RecordingServiceTest`.
- **Limits.** A stream with only a torn frame is reported as empty. `Preflight` estimates free
  space as three copies of a 90-minute take and warns below 20% battery
  while not charging; it never blocks. Lossless (WAV/FLAC) recording is not implemented.
- **Tests.** `LevelsTest`, `SoundCheckTest`, `RecordingProfilesTest`, `AdtsAndPreflightTest`,
  `RecordingRecoveryTest` and `ScoreRecorderTest` use fakes for `Recorder`, `LevelInput`, `InputDevices` and
  `AudioFinalizer`. Real levels, USB microphones, `MediaExtractor`/`MediaMuxer` on ADTS and process death
  need a device.

Backup format 1 carries local version rows, their original ink bytes, and recording links.
Peer metadata is refreshed from peers. The backup includes ink layers even when copies of
original files are excluded.



### Converting sheet music (`score/`)

`ScoreConverter` turns PDF pages and photos into a MusicXML draft. Each page goes through `PageCleanup.normalize`
(the table around a photographed page becomes white, light is evened out by dividing by a local paper estimate),
then `StaffFinder.find`, which looks for five evenly spaced lines in each of 16 vertical strips and joins them into
staves with a fitted centre curve, so tilted, keystoned and curled lines and short last lines are found.
`StaffFinder.straighten` resamples each staff along its curve; `halves` cuts it into two overlapping halves that are
sent, scaled to 1568 px wide, in one request per line. A page with ink but no staves is sent whole as a fallback.
On a page with multiple staves, the first request includes a page overview and asks for a bounded
`SW-LAYOUT` comment. The converter keeps separate ABC contexts in system order, verifies matching measure
spans and durations, and writes numbered MusicXML staves for a grand-staff part and separate part IDs
for alternatives or ensembles. A draft reports unconfirmed grouping. Conflicting layouts or bar alignment
abort the conversion.
These choices come from the #50 bench (synthetic renders with known notes, simulated phone photos, blind
transcription): halves cut note errors on photos from about 25% to about 6%, and binarizing made reading worse.
The image steps are pure Kotlin on `GrayImage`, tested on the JVM with synthetic pages.

For a library PDF, `ScoreConversionScheduler` enqueues unique WorkManager work per original file.
`ScoreConversionWorker` owns its renderer, so the open reader can keep its document and reattach to
WorkManager status when it returns. The selected pages and a fingerprint of the approved connection
are stored in the job. Credentials still come from the encrypted key store at request time.
An atomic journal in the app's no-backup directory marks submission before the first provider call
and keeps provider request IDs when the server exposes them. The Chat Completions stream offers
no portable resume or status lookup. If a worker starts again after submission, it imports a
journaled draft or reports the uncertain outcome. The worker requests no transport retry and
never automatically resends a submitted conversion. The draft uses a stable ingest ID, so
recovery after library admission does not create a second result or link. A completion
notification opens the original through the normal library navigation and respects Android
notification settings.

### Playing along on the original page (#75)

- **Score map** (`ScoreMap`, `ScoreMapper`): while converting, each line's `Staff` geometry is kept, and
  `ScoreMapper.detect` finds bar lines and noteheads in the straightened line (staff lines removed by run length,
  ink threshold from the middle line's darkness; a stroke spanning the staff is a stem, not a bar line, when a
  notehead sits at one of its ends; filled and ring-shaped heads, stacked heads merged). `AbcConversion.lines`
  says which MusicXML measures each line became; `ScoreMapper.build` matches segments between bar lines to those
  measures and heads in order to pitched notes, checking each head's height against its pitch after the line's
  common offset. Confidence is per measure: `NOTE` (each note's x), `MEASURE` (the span only; notes spaced by
  onset) or `LINE`; see the rules in `ScoreMapper`'s KDoc. Coordinates are page-image pixels; the straightened x
  is the page x, and y comes back through the staff's centre curve.
- **Playback transposition and instruments (#108, #124):** `PartInstruments.kt`. `readPartInstruments` reads each
  part's `<score-part>` and `<transpose>`/clef data into `PartInstrument` (null where the file is silent; viewing
  never writes). `ScoreTransposition(adjustment, parts)` holds the listener's choices: a `PartOverride` REPLACES the
  file's `<transpose>` for that part (so the matching preset is not applied twice) and `adjustment` (±24) is added to
  every pitched part. `ScorePlayback.plan` applies it per note at pitch resolution (percussion excluded; notes
  outside MIDI 0..127 are dropped and counted in `PlayPlan.outOfRange`), so chords, seeking, loops and tempo
  changes need no special handling. `PracticeSettings.transposition` changes take effect live. Persistence is a
  `TranspositionStore` port (`PrefsTranspositionStore`: SharedPreferences, keyed by file id, compact text), kept apart
  from the MusicXML, which is never rewritten; no database change. MIDI sources will feed the same model.
- **Storage:** the map is JSON (kotlinx.serialization) inside the MusicXML's
  `<identification><miscellaneous><miscellaneous-field name="stillwater-score-map">`. No database change, no new
  relation: the MusicXML is already linked `musicxml_of` its source, so the map goes into backups, versions and
  peer listings with it and is deleted with it; other MusicXML apps ignore the field. Converting again makes a
  new MusicXML with a new map. `PlayAlongSources` picks the newest linked MusicXML with a map, reads its newest
  version (edits, #72) and checks the map from the converted file against it (`PlayAlong`): a measure whose
  notes changed drops to `MEASURE`; a different measure count turns tracking off with a reason.
- **Playback** (`PlayAlongSession`): one `ScorePlayer` session per open score serves the original page and the
  rendered MusicXML (the reader shows `ScoreWebView` in place of the pages), so switching views neither restarts
  nor loses the place. `PlayPlan.positionAt` gives (measure, whole notes into it) continuously; `PlayAlong.marker`
  turns that into a cursor (gliding between note x positions), a note box, or a measure/line box. The overlay is
  drawn in `Page` in page fractions, the same space as ink.
- **Practice core (#76)** (`score/PlayOrder`, `ScorePlayback.plan`, `PlayAlongSession`; shared by the MusicXML
  score screen and the play bar):
  - `MusicXmlScore.measureMarks()` reads repeat barlines, `<ending>` numbers and `<sound segno/coda/dacapo/
    dalsegno/fine/tocoda>` per measure; `PlayOrder.of` turns them into the **played order** (a list of written
    measure indices; repeated bars appear again). Pure, tested on `MeasureMarks` lists and on XML.
  - `PracticeScore` reads the per-part MusicXML time cursor, including `backup`, `forward` and chords.
    Each voice is scoped to its part, and score duration follows the longest voice in each measure.
    A default selection plays the top alternative, both staves of a grand-staff instrument, or a declared
    ensemble. Individual parts, staves and voices can be isolated. Accompaniment mixes the remaining
    voices more softly. Secondary page maps are additive and track measures; the editor continues to
    use the reference voice.
  - `plan(... repeats, loop, loopCountIn, resume)` lays that order (minus Skip rests bars) on a timeline.
    `PlayPlan.bars` has one entry per bar *played*, `indexes` the order index of each, so `locate(ms)` returns a
    `PlaySpot(index, measure, into)` and `positionAt` reports the written measure. A **loop** keeps occurrences
    of the selected written bars in played order. The plan holds the head (start-up and the
    partial first pass) plus one lap, and `loopStartMs` says where the audio goes back to; `fold`/`locate` wrap
    positions past `totalMs`. A bar of clicks leads a lap when `loopCountIn` is on or when rests at an end of the
    loop were skipped. `resume = Resume(index, onset)` plans from the middle of a bar with no count-in.
  - **Tempo change while playing:** over the metronome's mixer (the app), `PlayAlongSession.replay` asks
    `ScorePlayer.nextBeat()` for the playing run's next click far enough ahead to render in time (twice the last
    render time plus 80 ms), re-plans from the music's place at that beat with `resume`, and starts the new run
    with `switchAtMs`: the mixer hands over at that frame, so there is no gap and the click changes tempo on the
    same beat. Over a plain `PcmPlayer` (tests) it falls back to `play(compensate = true)`. Tempo, metronome,
    notes and loop count-in apply live. Count-in, Skip rests, repeats, pitch and voice selection wait for a stop.
  - **Audio loop:** `PcmPlayer.start(pcm, loopFromFrame, onDone)` (default: play once). The mixer wraps a run's
    frames at `loopFromFrame` itself. A looping plan renders to exactly `totalMs` (no tail) so the wrap is
    gapless. `ScorePlayer` maps the player's position to plan time and folds it into the loop.
- **Independent metronome (#87)** (`score/BeatMath`, `score/PracticeMixer`, `score/Metronome`,
  `audio/AudioTrackPcmStream`, `ui/score/MetronomeControls`):
  - **One clock.** `Metronome` (one per screen, so it outlives the per-score `PlayAlongSession` and edits) owns a
    `PracticeMixer` and starts a streaming `AudioTrack` (`PcmStream` port) on its own urgent-audio thread whenever
    something should sound, stopping it when idle. The mixer *is* the timeline: `render(buffer)` mixes the next
    frames, and every click and every note is placed at a frame on it. The metronome is the master; playback is a
    *layer* (`PcmRun`: the run's notes rendered without clicks, its clicks kept apart as `RunClick`s with beat
    number and metre, an optional `BeatEntry` and an optional switch time). `ScorePlayer` uses this path when its
    port has `sync`; the old static-buffer `AudioTrackPcmPlayer` is gone.
  - **Grid.** With no run sounding, `BeatGrid` makes the beats: fractional frames (no drift), a new tempo from the
    beat after the one already due (heard at the next beat), a new metre at the next downbeat. `find(index,
    meter, from)` simulates ahead without moving. While a run sounds, *its* clicks are the metronome's (they are
    on the same grid and tempo, and follow the music's bars, metre changes, pickups and skipped-rest lead-ins);
    they sound when the metronome is on, while count-in/lead-in clicks (`cue`) always sound. When a run pauses,
    stops or ends, `continueAfter(lastBeat)` carries the grid on from the run's last beat, so the click never jumps.
    The plan's beat clicks are therefore always planned; the old "metronome" plan option became the audibility of
    those clicks, i.e. the same switch as the independent metronome (one metronome, never two clicking).
  - **Alignment** (`BeatMath`): a beat is a 1/beat-type note. A measure start enters on the next downbeat in that
    measure's metre; a note on the next beat with the same number in the bar, plus the onset's offset from that
    beat; `barOffsets` puts a short first measure (pickup) at the end of its bar and lets a short measure complete
    the short one before it; no usable time signature is 4/4. `PlayAlongSession.entryFor` turns the plan's first
    spot into a `BeatEntry` (a plan opening with a lead-in bar enters on its downbeat); Count-in with the
    metronome running becomes `leadBars = 1` (wait at least a bar). The mixer resolves the entry against the grid
    when the run is handed over (after rendering), so the chosen beat is always still ahead.
  - **Pause and resume** with the metronome on: the mixer re-places the run so that its last sounded click falls
    on the next grid beat with the same number and metre (the music repeats from the start of the beat it paused
    in); a pending run (#86) enters with its own `BeatEntry`. With the metronome off, resume is immediate.
  - **Positions.** `positionMs` is from the frames actually played (`PcmStream.playedFrames`), negative before a
    pending switch (then `ScorePlayer` reports the old plan) and pinned to the entry while waiting
    (`PlayAlongSession.waiting()` drives "Waiting for the beat…").
  - **Tempo input:** `TempoInput.parse` accepts 40–208, clamps out-of-range values, rounds decimals (each with a
    note) and rejects non-numbers (tempo unchanged); `TempoControl` commits on Done, Enter or focus loss.
  - **Limits:** clicks are placed from the plan's whole milliseconds, so a run's click can sit up to 0.5 ms
    (22 frames) off the grid, never accumulating. A switch chosen too close (render slower than estimated) starts
    the new run part-way in rather than late. A tempo change during a skipped-rest lead-in bar re-enters at the
    coming bar's start. Latency (about one 1024-frame buffer plus the track's own buffer), the click's steadiness
    under load and the output thread under battery management need a device; the JVM tests pump the mixer
    through a fake `PcmStream` and find clicks in the mixed frames.
  - Page following treats a measure that is smaller than the previous one (repeat, D.S., loop wrap) as a jump back.
  - **Choosing a position while paused (#86):** `PlayAlongSession.select(measure, onset)` is ignored while
    playing (returns null). While stopped it sets the start; while paused it plans a *pending* run from that
    measure and onset (`plan(fromOnset = …)`, no count-in) and `position()`/`step()` report the pending start,
    so the cursor moves before any sound. Play then starts the pending plan instead of resuming the old audio;
    Play with nothing chosen resumes the paused audio. The returned position is where the plan really starts
    (Skip rests, a loop or an omitted ending can move it). Onsets come from an exact mapped notehead
    (`PlayAlong.positionAt`, only on measures tracked note by note) or an OSMD note; otherwise the bar's
    downbeat. Pages turned by following call `PdfReaderViewModel.onPageVisible(rememberPage = false)`, so the
    saved reading page stays the last page the person turned to.
- **MIDI instrument engine (#101)** (`synth/`, `ui/midi/MidiPlayback`):
  - **Sounds.** `Synth` asks a `SoundSet` for the `Region`s of a bank and program. `SoundFont` reads SF2 and SF3
    files (zones, generators, modulators), and `PlainTones` generates simple tones without a file. `prepare` loads
    only the samples a piece uses, off the audio thread: the bundled set is over 120 MB decoded. SF3 samples are Ogg
    Vorbis and go through the `SampleDecoder` port (`VorbisSampleDecoder`: `MediaExtractor` and `MediaCodec`).
    Decoders disagree about a file's last few hundred frames, so `SoundFont` completes a loop that comes up short.
  - **To change the set**, replace the asset and its licence text, `BundledSounds.ASSET` and the line in
    `OpenSourceNotices`. `.sf3` is stored uncompressed in the APK so that it can be memory-mapped; an `.sf2` needs the
    same `noCompress` entry.
  - **Synthesis.** 96 voices with stealing, volume and modulation envelopes, two LFOs, a resonant low-pass filter,
    velocity, sustain and sostenuto, volume, expression, pressure, pitch bend and its range, tuning, and exclusive
    drum groups. Notes start on their exact frame; envelopes and filters move every 64 frames. The output is mono, so
    pan, reverb and chorus are ignored.
  - **Pieces.** `Performance` holds channel messages and beats in microseconds with the tempo changes applied.
    `MidiFile.performance()` builds one: it merges the tracks, lets instrument choices go before notes at the same
    tick, and lays out beats from the time signatures. Independent patterns are built one at a time, and SMPTE files
    have no beats.
  - **Screen.** `MidiPlayback` lays the file out when it opens and loads its sounds at the first Play, from a set that
    is opened per screen (`AppContainer.openInstrumentSounds`) so the decoded samples go when it closes.
  - **Transport.** `PerformancePlayer` plays through the screen's `Metronome` and `PracticeMixer`, so MIDI and scores
    share one clock. `PcmRun.audio` is a `RunAudio`: `PcmAudio` for scores rendered ahead, `PerformanceAudio` for MIDI
    synthesized as it plays. A run's clicks are the piece's beats. A new speed or loop is handed over on the next beat
    (`switchAtMs`), and runs share one `Sequencer`, so held notes ring on through it. A seek or a loop's restart
    fades the old notes, replays earlier programs and controllers, and strikes the notes held at that place.
  - **Interruptions.** `PlaybackFocus` pauses for a call and resumes after it; losing focus for good stays paused.
    `silence()` is for the app going to the background.
- **Page turns** (#60): `PlayAlongSession.bars()` gives the run's written measures in played order and the current one
  (`PlayedBars`), so repeats, loops and skipped rests are already in it; while the MIDI plays, `MidiScoreMap.barsAt`
  does. Each new bar becomes a `FollowRequest`; the
  layouts pass it to `AutoTurn.decide`, which answers with a move or null, and report every turn by hand with
  `turnedByHand`.
  - `TurnAhead.plan` (pure) finds the next bar the layout shows elsewhere and how early to turn: the chosen lead
    (`PlayAlongPrefs.turnLead`, 0 by default), at most half the bars played on what is on screen, and 0 where a bar's
    page (or its line, in half pages) isn't known. Concert Mode always uses 0.
  - `PlayAlongFollow` decides whether a place is on screen and which step shows it; turns go forwards only unless the
    music itself goes back or a start is chosen.
  - A hand turn that leaves the current bar on screen drops the lead until that boundary has passed; any other one
    pauses following until the music reaches the page, goes back, or the person resumes. `undo` returns from an
    automatic turn to where it came from.
  - `TurnPreview` keeps `AutoTurn.upcoming` right for the layout: the flag on the page and the strip, and the status.
  - `AutoTurnTest` counts late, too early and false turns over whole pieces; `AutoTurnReaderTest` plays through the real
    reader over a fake output (`LocalPcmOutput`).
- **Play bar** (`PlayBar`, `PlayAlongBar`): every measure as an equal slice with page/line breaks from the map;
  a tap or drag chooses a start while stopped or paused. Both score views share the paused cursor.
  Reliable mapped noteheads select the onset, and playback page turns preserve the saved reading page. Preferences (`PlayAlongPrefs`): tracking mode for all
  scores (cursor by default), view and bar visibility per score. The MIDI view is never stored.
- **Images** (`ui/image/ImageViewerScreen`): JPEG/PNG/WebP/GIF/BMP on this device open in-app (`Screen.Image`),
  decoded exactly as `ScoreConversions.decodePhoto` decodes for conversion so the map lines up.
- **Bench (#50 pages, 8 pieces × clean/framed/photo, 16 bars each, ground truth from Verovio's SVG):** every note
  placed at `NOTE` level was within half a notehead of the printed note (clean 217/217, worst 0.14 gaps; framed
  photos 64/64, worst 0.21; tilted photos 39/39, worst 0.57). Measures at `NOTE` / `MEASURE` / `LINE`: clean
  79/25/24 of 128; framed 26/41/61; photo 15/15/50 of 80 (3 photo pages where `StaffFinder` found one staff are
  left out). Of the 201 measures given a span, two (the first or last on a line) had a note more than half a gap
  outside it.
  Cursor smoothness, sync over minutes and page turns need a device.

## MIDI files

`app.stillwater.midi` is the one MIDI model for reading, playing and writing (#98), with no Android types.

- `MidiParser` reads formats 0, 1 and 2 with PPQ or SMPTE timing. Its only failure is `MidiFormatException`, whose
  message is shown as is. Damage inside a track ends that track there; what came before it and the other tracks are
  kept, and `MidiFile.warnings` says so. Known meta events with impossible values stay raw `Meta` events.
- `MidiLimits` bounds a file to 16 MiB, 1,000,000 events and 1,024 tracks. Lengths in the file are checked against
  the bytes present before anything is copied.
- `MidiFile.timeline()` turns ticks into microseconds and back, exactly, across tempo changes. Format 2 patterns are
  independent: they are timed one track at a time and never merged.
- `MidiTrack.notes()` pairs note-ons with note-offs, and `MidiFile.summary()` holds what `MidiScreen` shows.
- `FileKind.MIDI` needs no details table: the screen parses the file when it opens. Rows from before that kind
  existed, stored as audio or other files, are recognised by type or extension in `LocalLibrary`.
- A peer's MIDI file is read into memory for viewing, and stored only by an explicit download.
- **Piano roll (#100)** (`ui/midi/PianoRoll`, `PianoRollView`). `PianoRoll.of` lays out the notes of all tracks (or one
  independent pattern) in microseconds, off the main thread. `forEachIn` finds the notes in view through blocks that
  know when their last note ends, so a long file costs what is on screen. `RollView` is the pure mapping between time and
  pixels, with zoom and scroll limits: at its widest it shows two minutes, or the whole of a shorter piece.
  The playhead is drawn on its own layer, so playing doesn't redraw the notes until the view moves on.
- `MidiPane` is the MIDI content without a top or play bar, for other screens to reuse. It takes the place from its
  `MidiPlayback`; move with `MidiPlayback.seek`, and watch `moves` for changes of place that aren't playing.
- Track colours come from `trackColor`: the palette's accent turned around the colour wheel, tested for 3:1 contrast in
  every theme. Tracks with no instrument or name are still told apart by hiding, picking and the description.
- Sharing, saving a copy and "Open with" (#104, `ui/midi/MidiFiles.kt`) hand out the stored bytes. `MidiParser` and
  `MidiWriter` are never on that path, so an unmodified import leaves as it came in.

### Rewriting a MIDI file

Nothing edits an imported file today. A feature that does must write a new file and keep the original, because
reading a file and writing it again keeps the music but not every byte (`MidiRoundTripTest`):

| Kept | Changed or lost |
| --- | --- |
| Format, timing division, and every event's tick, order and value | Running status is written out in full; a note-on with velocity 0 becomes a note-off with velocity 0 |
| Tempo, meter and key changes, so every event's time | Text that isn't UTF-8 is stored as UTF-8, and trailing NULs are dropped |
| Controllers, bends, pressure, SysEx and unknown meta events | Chunks other than `MThd` and `MTrk`, and extra header bytes, are left out |
| Each track's end, including silence after the last note | What the parser couldn't read. Don't rewrite a file that has `MidiFile.warnings` |

`MidiWriter` refuses a format 0 file that holds several tracks; it doesn't merge them.

Planned as separate follow-ups, none of them started:

- **Mute and solo:** a playback choice in the synthesizer. It needs no new file.
- **Transposition:** for playback first. Saving a transposed copy must leave channel 10 alone, report notes pushed
  outside 0 to 127, and update key signatures.
- **MIDI to notation:** lossy. MIDI has no spelling, voices, staves, slurs or exact written lengths, so the result
  has to be offered as a draft to correct, never as the original score.

## Interop with other apps (share, receive, save a copy)

All of it is user-initiated and goes through the existing seams; no peer or database changes.

- **Receive** (`ui/IncomingShare.kt`): `MainActivity` has intent filters for `ACTION_SEND` (specific types plus `*/*`),
  `ACTION_SEND_MULTIPLE` and `ACTION_VIEW` (content URIs of PDF/MusicXML types, MIDI types, or `.musicxml`/`.mxl`/`.mid`/`.midi` by path).
  `IncomingShare.parse(intent)` is pure and returns `Text` (the existing link flow; text with an
  `EXTRA_TEXT` always wins over a stream) or `Files(uris)`. `IncomingShare.pick` reads `OpenableColumns`
  names and sizes. `AppViewModel.addSharedFiles` calls `addFiles(keepInPlace = false)`: a copy through the one
  `IngestPipeline`, because the grant on a received URI is temporary. PDFs then get the usual role question.
- **Share** (`ui/ShareFiles.kt`): `AppViewModel.shareSelected` takes `LibrarySource.shareTarget` for each file
  (FileProvider `content://` URIs, with `externalType` deciding the MIME type, so MusicXML is
  `application/vnd.recordare.musicxml+xml`) and emits `UiEvent.Share`. `ShareFiles.intent` builds `ACTION_SEND` or
  `ACTION_SEND_MULTIPLE` with `EXTRA_STREAM`, `ClipData` and `FLAG_GRANT_READ_URI_PERMISSION`; the activity wraps it in
  `Intent.createChooser`. Recordings (`recording_of` links, `READY` only) are never added silently: `SharePrompt`
  asks first. Only `ThisDevice` can share; a peer's files must be downloaded first (locked decision 2).
- **Save a copy**: `UiEvent.SaveCopy` launches `CreateDocumentOfType` (`ACTION_CREATE_DOCUMENT` with the file's own
  type and name); `AppViewModel.saveCopyTo` copies the bytes on `Dispatchers.IO` through the `ContentIo` port.
- Receivers see the stored file name (`<id>.<ext>`) from the FileProvider, not the title; the extension is
  preserved. The FileProvider paths (`res/xml/file_paths.xml`) are unchanged.

The score viewer recognises both MusicXML media types. For an MXL archive it reads
`META-INF/container.xml` and streams the first rootfile into memory, with limits on the expanded
bytes. External apps and exports still receive the original archive.

## UI

- **`StillwaterRoot`** picks a layout from the window width class:
    - Expanded: rail + sidebar + content.
    - Medium: rail + folder chips.
    - Compact: drawer + top bar.
- Navigation is a small back stack in `AppViewModel` (Library, Player, Reader, Score, Settings, Downloads,
  Storage, Concerts, Concert).
- Score navigation (#107) starts collapsed for MusicXML and PDFs that support sheet-music features.
  In practice mode, the reader's lower-left handle reveals the shell's existing source rail as an overlay.
  It shares the page's layout slot so toggling it leaves the viewport, playback session, and ink intact.
  The score window owns this toggle independently of the library sidebar.
- Concerts (#28, #64, `concerts/`, `ui/concerts/`): `ConcertLibrary` (Room facade), pure `Setlist.kt`
  (`ConcertSchedule` upcoming/past split with an injected day, `ProgrammeOrder` for the editor's one list with a
  divider between the performance order and Unordered, `ConcertRun` for a concert being played). Concerts are
  reached from a **Concerts** row in the folders sidebar and drawer (a chip when the sidebar is hidden), this device
  only; no new top-level navigation. **Add to concert…** in the selection menu opens `AddToConcertSheet`
  (tri-state checkboxes, New concert inline; new pieces go to Unordered). **Start concert** pushes
  `Screen.Reader`/`Screen.Score`/`Screen.Midi` with a `ConcertRun` snapshot; next/previous piece `replaceTop`, so Back or
  **End concert** returns to the concert. The reader gets a `ConcertSetlist`: it enters Concert Mode, shows the
  piece controls in the summoned edge controls, and turns that can't move (`pageTurnKeys`/`PagedPages`
  `onEdge`) go through `ConcertRun.afterTurn` (forward on the last page = next piece; back never leaves a piece).
- Continuous setlist scroll (#93, `concerts/SetlistPages.kt`, `ui/reader/SetlistScroll.kt`): `ConcertSetlist`
  carries the `ConcertRun` and its `play`, and `PdfReaderScreen` hands a concert's PDF piece to
  `ConcertPdfReader`. `ConcertRun.stretch` picks the neighbours that can join (`SetlistPiece.paged`: not MusicXML or MIDI, an
  `OpenTarget.Pdf`, opened `Ready`); each gets the ordinary per-file `readerViewModel` (so the
  same ViewModel serves practice and concert), in Concert Mode, so nothing is saved. `SetlistPages` maps a global
  page index to a piece and its own page and back; `SetlistScrollPages` is one `LazyColumn` over all of them with
  the reader's usual 8 dp page gap everywhere, each item a `Page` of its own piece's ViewModel and selected version,
  so ink is baked in from that score in its own page coordinates. `SetlistStretch` drives the summoned controls
  (previous/next scroll within the stretch, `Play` beyond it, which `replaceTop`s as before) and the pedal at the
  ends (forward past the last page plays the piece after the stretch; back at the start stays). The shell's
  `Screen.Reader` keeps the piece the stretch was opened at; the scroll position is the list's saveable state. The
  stretch is decided once every piece has opened, so pages never reshuffle under the player. Half-page and two-up
  layouts (`effectiveMode` not `SCROLL`), a lone PDF piece, MusicXML pieces (`ScoreScreen`) and MIDI pieces (`MidiScreen`) keep the
  one-piece-at-a-time path.
- MIDI in concerts (#103): `MidiScreen` with a `ConcertSetlist` is in Concert Mode through the reader's `ReaderFrame`,
  so it shares the exit, the summoned controls and the hidden bars. It counts as one page, so a forward turn is
  `ConcertRun.afterTurn` to the next piece. The turn keys wrap the play bar as well, or a focused button would swallow
  Space and Enter. The shell keys the screen by file, so leaving a piece closes its `MidiPlayback`, also while its
  sounds are loading, and only the Play button ever starts one. `MidiPlayBar(staysOn = true)` leaves the window's
  keep-screen-on flag to Concert Mode.
- Pre-concert check (#33) lives in the programme header. `AndroidConcertPreflight` inspects ordered pieces,
  managed paths, known version metadata, and Android battery, storage, notification and input-device state.
  `ConcertPreflight` applies the offline and recording-budget rules. PDF checks follow the reader's newest
  available version and its ink ancestry, and flag a newer known version on an offline peer. MusicXML uses
  its newest local snapshot. The modal can confirm actual page-turn key events before starting a concert.
  Concert rows reference local library files and carry no version pin. Peer downloads use the existing
  per-file action in the peer library before a score can be put in the programme.
- Concert Mode (#77): `PdfReaderViewModel.enterConcertMode` keeps the practice page, shows page 0 and bumps
  `pageJumps` (the pages are laid out again under `key(pageJumps)`); page turns in Concert Mode are not saved, and
  `exitConcertMode`/`close` go back to (and only ever save) the practice page.
- Sorting and filtering are a pure `ListOptions.apply(cards)` shared by all sources; multi-select
  state and bulk actions live in `AppViewModel`.
- Cross-device search combines each source's own `videos(All, query)` flow into
  `SearchGroup`s, one per device, never merged.
- What a search matches (#83) is `LibrarySearch`: every word, in the title or in the file's music labels and tags
  (`LocalLibrary.searchNames`), ignoring case and accents. Peers share titles only, so `RemotePeerSource` matches those.
  `RecentScores` keeps the ids of the scores last opened from the library in preferences (no table, not in backups);
  `AppViewModel.recentScores` joins them with the visible files, so deleted or reclassified ones drop out.
- The list of pieces in Concert Mode is part of `SetlistControls`, not a popup: a focused popup window would take the
  pedal's keys and could bring the system bars back. `SetlistStretch.to` decides whether a piece is scrolled to or opened.
- Picture-in-picture: `PipController` (CompositionLocal) connects the player screen and `MainActivity`.
- App lock: `AppLock` (pure timing policy) + `LockScreen` overlay using `BiometricPrompt` with
  `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`; `MainActivity` is a `FragmentActivity` for the prompt.
- Colours come from the selected `SwPalette` (`ui/theme/Palettes.kt`), provided through a
  CompositionLocal. `Sw.*` tokens read it, and `ThemeStore` persists the choice.
- `PlayerViewModel` owns the `ExoPlayer`, so playback survives rotation.
- The theme (`ui/theme/Theme.kt`) defines layered surfaces (rail < sidebar < content < card <
  elevated) and a single teal accent.

## Read aloud (`ai/speech`, TTS.cpp)

Kokoro uses TTS.cpp at `c04c77a` and its pinned ggml fork in `libstillwater_kokoro.so`.
CMake builds it separately with the CPU backend and excludes eSpeak. The Android patch fixes
upstream resource ownership, allocates graphs for the current sentence, and supports speed
through predicted phoneme durations. The default model is the ungated Kokoro 82M Q8 GGUF
with its built-in English phonemizer. The registry pins its revision, size and SHA-256.

`OnDeviceReadAloud` owns one model per playback session. It synthesizes sentence-sized chunks
and releases the `AudioTrack` and model when playback stops. Cancellation signals ggml to stop
the current synthesis graph before freeing the runner. Markdown read aloud parses the displayed version
locally and skips link destinations and fenced code.

### Streaming read-aloud

Chat speech goes through `AiSpeech.speakStream(text: Flow<String>, …)`, where each emission is the whole
reply so far (`liveReplyText` follows the chat's messages after the prompt until the turn ends;
`speak(text)` is the one-emission case). `SpeechChunker` (`StreamingSpeech.kt`) turns the growing text into
speakable chunks: complete lines and sentence ends only (not `3.5`, `e.g.`, `Dr.`, list markers), a
partial line only up to a point where its Markdown is complete, fenced code skipped, link targets, URLs,
emphasis, headings, table pipes and HTML dropped, a line end becoming a pause. The first chunk may end at
a clause so speech starts quickly; later chunks group the sentences already in, up to 220 characters.
`speakPipelined` maps chunks through the backend's `synthesize` and a rendezvous buffer to `play`, so
chunk N plays while N+1 is synthesised and nothing further is prepared. Backends: Kokoro
(`OnDeviceReadAloud.speakStream`, one engine for the whole reply), Android TTS (`withAndroidSpeech`, one
engine, synthesis is the identity) and the server's `/audio/speech` (one request per chunk). Cancelling
the caller cancels both sides: Kokoro's graph stops, the `AudioTrack`/`MediaPlayer`/TTS engine are
released.

### Voice mode

`VoiceConversation` (`ai/speech`) owns the hands-free loop and exposes its `VoicePhase` as a `StateFlow`:
listen (`AiSpeech.listen`, which ends on a pause or on `finishListening()` for push to talk: a flag in the
`AudioRecord` loop, or `SpeechRecognizer.stopListening()`), send, speak the streamed reply through
`speakStream`, and listen again. Its ports are plain lambdas, so tests drive it with fakes. `interrupt()`
cancels the reply's coroutine (speech and synthesis) and calls `stopReply` (the chat's Stop). Before
listening it waits while `approvalPending` is true, and while a reply waits for an approval the phase is
`WAITING_FOR_APPROVAL`; approvals go through the normal `ChatSession` card. It ends with an
`AiProviderException` when `aiEnabled` turns false (the request is also cancelled by `AiClient`). The chat
panel's `ChatSpeechControls` builds it from the chat's connection and the speech settings and shows
`VoiceModeBar`. Voice activity detection is still the simple level threshold in `recordSpeech`.

### Voice waveform

`SpeechLevels` (owned by `AppContainer`, exposed as `AiSpeech.levels`) holds two `StateFlow<Float>` levels,
`input` and `output`, 0..1. `audioLevel` (pure, `SpeechLevels.kt`) is the RMS of a buffer in dBFS mapped
linearly from -50 dB. Sources: `recordSpeech` measures each 20 ms `AudioRecord` read; Android recognition
maps `onRmsChanged`; Kokoro's `playKokoroPcm` measures the 50 ms of samples at the `AudioTrack` play head;
Android TTS measures `onAudioAvailable` PCM (slightly ahead of what is heard); the server's `MediaPlayer`
uses a `Visualizer` on its session when microphone permission is granted, else no level. Each source resets
to 0 when it stops. `ui/ai/VoiceWaveform` draws seven bars from `waveformBars(mode, level, phase,
reducedMotion)` (pure): `LISTENING` (`Sw.Accent`) and `SPEAKING` (`Sw.Text`) follow the level with a small
ripple, `WAITING` (`Sw.TextMuted`) is a slow wave; with animations off (`rememberReducedMotion`) there is
no ripple or idle motion. The canvas's content description is the mode ("Listening", "Speaking",
"Thinking"). It is used by dictation, reading aloud and `VoiceModeBar`.

## Local chat (llama.cpp)

The on-device connection type uses the normal provider, chat history and approval interfaces.
`LocalModelProvider` passes requests through a JNI port backed by llama.cpp v1.1.0. The engine uses
the model's Jinja template, streams parsed reply text and uses the upstream parser for tool calls.
The connection offers only local library tools. Models without tool support receive a text prompt.
The CPU context is limited to 4,096 tokens and a reply to 768 tokens; each reply gets a fresh
context and processes the whole conversation again. `LocalChatModel` keeps one model loaded between
replies (so tool rounds and follow-ups don't reload it) and frees it 15 seconds after the chat panel
closes or the app goes to the background, at once when AI is turned off, and when the model file
changes. Stop (or cancelling the request) sets an abort flag that ends model loading, prompt
processing and generation. Before loading, the memory guard compares available RAM with the file
size plus working memory and refuses with a message that names both. The JNI library calls back
through `LlamaEvents.emit`, which `proguard-rules.pro` keeps.

The device's total RAM selects the default chat model: Gemma from 8 GB phones (about 7 GB
reported), else Qwen, because Gemma needs about 4.1 GB free. Google's Gemma 4 E2B QAT model
(3,349,516,256 bytes) and the compact Qwen3.5 0.8B model (532,517,120 bytes) are Apache-2.0.
We verified both pinned URLs with anonymous byte-range requests. They are installed through
the same app-private model store as the speech models.

## App updates

About checks the public GitHub Releases API on demand. `ReleaseCatalog` filters drafts and optional
prereleases, compares versions, and selects an asset for the device's ABI using the release
workflow's filename convention. `AppUpdates` fetches the selected APK and its SHA-256 through
fixed repository URLs. It bounds the response sizes and removes partial downloads on failure
or cancellation. Before the APK reaches the installer's dedicated FileProvider directory, Android's
package parser must report the expected package name, version and signing certificates. Store-installed apps and devices
with installation restrictions use their own update path. Android owns the final install and consent.
