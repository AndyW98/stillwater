# Stillwater

A private, single-user media library for Android. Add videos by pasting a link or picking files,
organize them into folders, and browse/search them from a local index. Other installs of the app
on the same home network (an allowlist you configure) show up as sources you can stream from.

Android only. No accounts, no cloud, no server component (yet — see *Seams*).

## Build

Requirements: JDK 17+, Android SDK with `platforms;android-37.2` and `build-tools;37.0.0`.

```sh
./gradlew :app:assembleDebug        # APK at app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest    # JVM + Robolectric tests
./gradlew :app:lintDebug
```

Toolchain: AGP 9.5 (built-in Kotlin), Gradle 9.9, Kotlin 2.4, compileSdk/targetSdk 37, minSdk 26.
`ShellRenderTest` writes PNG renders of the app shell to `app/build/shell-renders/`.

## Architecture

```
app.stillwater
├── core/model        Origin (REMOTE_LINK | LOCAL_FILE), StorageMode, Provenance (LOCAL | PEER), MediaLocation
├── ingest            THE ingestion pipeline (shared by link paste and file pick)
│   ├── IngestRequest      Link | File  →  IngestNormalizer  →  one IngestSpec
│   ├── IngestPipeline     submit(): PENDING row  /  process(): acquire → probe → READY | FAILED
│   ├── IngestPorts        IngestIndex (persistence), MediaAcquirer (per Origin), MediaProber
│   ├── HttpLinkAcquirer   direct media URLs, or pages exposing og:video / <video>
│   ├── ContentUriAcquirer copy into library, or index a reference in place
│   └── AndroidMediaProber duration/size/dimensions + one thumbnail frame (no transcoding)
├── storage           LibraryStorage: on-disk layout under the library root
├── data
│   ├── db            Room: folders, local_videos, peers (allowlist), remote_videos, remote_folders
│   └── local         LocalLibrary facade, RoomIngestIndex, IngestWorker (WorkManager)
├── source            LibrarySource seam: LocalLibrarySource, RemotePeerSource, SourceRegistry (rail)
├── peer
│   ├── protocol      wire DTOs + paths (the whole P2P contract)
│   ├── server        Ktor CIO endpoint serving this device's own library (range requests)
│   ├── discovery     NSD/mDNS advertise + browse, filtered to the allowlist
│   ├── PeerManager   allowlist ⨝ discovery ⨝ health check → rail sources with online status
│   └── PeerNetworking serve + discover while the app is in the foreground
└── ui                Compose: theme, adaptive shell (rail/sidebar/drawer), grid, add sheet, player, settings
```

### Ingestion (one pipeline)

Both entry points produce an `IngestRequest`, normalized to a single `IngestSpec`. The only place
code branches on origin is choosing the `MediaAcquirer` for `REMOTE_LINK` vs `LOCAL_FILE`;
indexing, metadata probing, thumbnails, progress and failure cleanup are shared. A row is written
as `PENDING` immediately (visible in the grid), then `IngestWorker` runs `process()` as a
`dataSync` foreground job so long downloads survive process death and the 10-minute limit.

Link support is deliberately honest: direct media URLs, or pages that openly publish one
(`og:video*`, `<video>`/`<source>`). Pages that hide media behind scripts/DRM fail with a clear message.

### Storage and the index

The Room database is the source of truth. Files follow it:

```
<root>/library/unsorted/<videoId>.<ext>     <root>/thumbnails/<videoId>.jpg
<root>/library/f<folderId>/<videoId>.<ext>  <root>/tmp/<videoId>.part
```

`<root>` is app-specific external storage (no permission needed). Paths are stored relative to
it, so a user-chosen SAF root can be added later without rewriting rows. Folder directories are
keyed by id, so renames never touch files. Moving a video moves its file; deleting a folder moves
its videos to Unsorted; deleting a *linked* (reference) video never touches the user's file.

### Local vs remote rows

`local_videos` holds this device's library (provenance `LOCAL`, including explicit downloads from
peers). `remote_videos`/`remote_folders` cache peers' catalogs (provenance `PEER`), keyed by
peer, and every remote query is scoped to one peer. The two never appear in one list.

### Peers (locked decisions)

1. **Allowlist-only discovery.** Each install advertises `_stillwater._tcp` with a random install
   id in its TXT record. Only allowlisted ids become sources; others are dropped, except while the
   user is on *Settings → Add a device*. Peers are shown and managed by device name, never IP.
   A periodic `/api/v1/info` check confirms the address still belongs to that install id.
2. **Stream by default.** Opening a peer's video streams it from the peer's HTTP endpoint
   (ExoPlayer + OkHttp, range requests for seeking). Nothing is copied on view or browse.
   *Download to this device* is an explicit per-item button on remote items only; it runs the same
   ingestion pipeline as a pasted link and records `stillwater-peer://<installId>/<videoId>` as
   provenance.
3. **Each install serves its own library** read-only over LAN HTTP (`/api/v1/info`, `/library`,
   `/videos/{id}/stream`, `/videos/{id}/thumbnail`). No relaying of other peers' content, no WebRTC.

### Seams for later (not built)

A remote server source would be another `LibrarySource` (plus a `SourceId`/`Provenance` variant
and its own catalog table), following the same stream-by-default / explicit-download rule.
No server UI or configuration exists yet by design.

## Known limits

- Serving and discovery run while the app is in the foreground. A peer is only reachable while
  Stillwater is open on it.
- The LAN endpoint has no authentication ("trusted home network"): any device on the network
  that finds the port can list and stream this device's library. Cleartext HTTP is enabled for that.
- On Android 17+ the app requests `ACCESS_LOCAL_NETWORK` at launch; LAN features need it.
