# Peer protocol

This is the entire contract between installs. It is versioned by `PeerProtocol.VERSION` (now `1`),
defined in `peer/protocol/Protocol.kt`.

## Discovery (mDNS / DNS-SD)

| Field | Value |
|---|---|
| Service type | `_stillwater._tcp` |
| Instance name | the device name (Android may append ` (2)` on conflicts) |
| Port | ephemeral; whatever the server bound to |
| TXT `id` | the install id (random UUID, generated once per install) |
| TXT `v` | protocol version |

Peers are identified by install id, never by name or IP. A device is a source only if its id is in
the local `peers` table.

## HTTP endpoints

All responses are JSON unless noted. Plain HTTP on the LAN, no authentication.

### `GET /api/v1/info`

```json
{ "protocol": 1, "installId": "3f6c…", "name": "Living-room Tablet" }
```

Used as the health check. The `installId` must match the one advertised over mDNS.

### `GET /api/v1/library`

Only the server's own `READY` files. `videos` holds **only videos**, exactly as before files of
other kinds existed, so an older client never sees something it would try to play. `files` holds
**every** ready file, videos included, with its `kind` (`VIDEO`, `PDF` or `OTHER`) and the fields
that kind has (`durationMs`/`width`/`height`/`subtitles` for videos, `pageCount` for PDFs).

```json
{
  "installId": "3f6c…",
  "folders": [ { "id": 1, "name": "Trips" } ],
  "videos": [
    {
      "id": "8d2e…", "title": "Lisbon sunset walk", "folderId": 1,
      "durationMs": 83000, "sizeBytes": 48000000, "mimeType": "video/mp4",
      "width": 1920, "height": 1080, "addedAt": 1764288000000, "hasThumbnail": true,
      "subtitles": ["en", "de"]
    }
  ],
  "files": [
    {
      "id": "8d2e…", "title": "Lisbon sunset walk", "kind": "VIDEO", "folderId": 1,
      "sizeBytes": 48000000, "mimeType": "video/mp4", "addedAt": 1764288000000, "hasThumbnail": true,
      "durationMs": 83000, "width": 1920, "height": 1080, "subtitles": ["en", "de"], "pageCount": null
    },
    {
      "id": "51ac…", "title": "Bach - Prelude in C", "kind": "PDF", "folderId": null,
      "sizeBytes": 210000, "mimeType": "application/pdf", "addedAt": 1764291600000, "hasThumbnail": true,
      "durationMs": null, "width": null, "height": null, "subtitles": [], "pageCount": 4
    }
  ]
}
```

Unknown fields are ignored by clients, so fields can be added without bumping the version.
Typed entries can include `sha256` for the original file and a `versions` list. Each version
includes its id, kind, device name, creation time, optional name and optional parent. A parent
on another device names that device's install id in `parentPeerId`. These fields default to
null or an empty list for older peers.

### `GET /api/v1/files/{id}/stream`

The bytes of a file of **any** kind, with the same range handling as the video stream below. A
missing or generic stored type is sent as the kind's (`application/pdf` for a PDF), else
`application/octet-stream`. When the server knows the file's name it sends
`Content-Disposition: inline; filename=…`, so a download keeps the extension.

### `GET /api/v1/files/{id}/thumbnail`

JPEG, or `404`. Any kind.

### `GET /api/v1/files/{id}/versions/{versionId}/ink`

Returns the version's original ink bytes, including version 2 erasure records. A device serves
only layers it owns. A missing version, a missing payload, or a version belonging to a different
file returns `404`. The reader fetches each required ancestor from its owning device and
decodes the layers in memory. Remote version metadata stays in `remote_file_versions`.

### `GET /api/v1/videos/{id}/stream`

The media bytes of a **video** (a generic type is sent as `video/*`). Always sends
`Accept-Ranges: bytes`. Every `/api/v1/videos/…` route answers `404` for an id that isn't a video.

| Request `Range` | Response |
|---|---|
| none, malformed, or multi-range | `200`, whole file |
| `bytes=a-b`, `bytes=a-`, `bytes=-n` | `206` with `Content-Range: bytes a-b/total` |
| start ≥ length | `416` with `Content-Range: bytes */total` |
| unknown or not-ready id (or, here, not a video) | `404` |

### `GET /api/v1/videos/{id}/thumbnail`

JPEG, or `404`.

### `GET /api/v1/videos/{id}/subtitles/{lang}`

SubRip text (`application/x-subrip`) for a language listed in the video's `subtitles`, or `404`.
Added without a version bump: older peers simply don't list subtitles.

## Compatibility

The typed catalog was added without bumping `PeerProtocol.VERSION` (still `1`):

| Server | Client | What happens |
|---|---|---|
| older (videos only) | newer | `files` is absent, so the client reads `videos` as `VIDEO` rows and uses the `/videos` routes |
| newer | older | the client ignores `files` and sees only the videos in `videos`; `/videos` routes 404 for other kinds |
| newer | newer | the client reads `files` only (never merged with `videos`) |

A client maps a `kind` it doesn't know to `OTHER` (download-only). It keeps using the `/videos`
routes to play videos and show their thumbnails, which every version serves.

## Client behaviour

- The catalog is fetched every 30 s while a screen is showing that peer, and stored in
  `remote_files` (with `remote_video_details` / `remote_pdf_details`) and `remote_folders`
  (replaced atomically). An offline peer shows nothing.
- Playback hands the video stream URL to ExoPlayer, which seeks with range requests; subtitle URLs
  are attached as side-loaded SRT tracks.
- **Viewing a peer's PDF** streams it from `/api/v1/files/{id}/stream` into a temporary copy in the
  app's cache (`cacheDir/peer-view/`), because `PdfRenderer` needs a seekable file. The copy is
  deleted when the reader closes, and any leftovers when the app starts. It is never added to the
  library.
- A peer's `OTHER` file has no Open: it can only be downloaded.
- Resume positions for peer videos, and the last page of peer PDFs, are stored locally under
  `peer/<installId>/<id>`.
- **Download to this device** fetches `/api/v1/files/{id}/stream` (an older peer's videos:
  `/api/v1/videos/{id}/stream`) through the normal ingestion pipeline, with the kind the catalog
  gave, so a file served with a generic type keeps its kind. It records provenance as
  `stillwater-peer://<installId>/<id>`, so a peer's changing IP is never persisted.
