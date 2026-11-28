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

Only the server's own `READY` videos.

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
  ]
}
```

Unknown fields are ignored by clients, so fields can be added without bumping the version.

### `GET /api/v1/videos/{id}/stream`

The media bytes. Always sends `Accept-Ranges: bytes`.

| Request `Range` | Response |
|---|---|
| none, malformed, or multi-range | `200`, whole file |
| `bytes=a-b`, `bytes=a-`, `bytes=-n` | `206` with `Content-Range: bytes a-b/total` |
| start ≥ length | `416` with `Content-Range: bytes */total` |
| unknown or not-ready id | `404` |

### `GET /api/v1/videos/{id}/thumbnail`

JPEG, or `404`.

### `GET /api/v1/videos/{id}/subtitles/{lang}`

SubRip text (`application/x-subrip`) for a language listed in the video's `subtitles`, or `404`.
Added without a version bump: older peers simply don't list subtitles.

## Client behaviour

- The catalog is fetched every 30 s while a screen is showing that peer, and stored in
  `remote_files` (with `remote_video_details`) / `remote_folders` (replaced atomically).
- Playback hands the stream URL to ExoPlayer, which seeks with range requests; subtitle URLs are
  attached as side-loaded SRT tracks.
- Resume positions for peer videos are stored locally under `peer/<installId>/<videoId>`.
- Download uses the same URL through the normal ingestion pipeline. It records provenance as
  `stillwater-peer://<installId>/<videoId>`, so a peer's changing IP is never persisted.
