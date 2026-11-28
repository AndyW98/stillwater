# Design decisions

## Locked decisions

These need explicit sign-off from the owner before they change.

1. **Peers come only from an allowlist.**
    - Discovery is automatic (mDNS), but only installs added in Settings become sources.
    - No anonymous LAN browsing, and no per-session pairing.
2. **Streaming is the default for anything remote.**
    - Browsing or viewing a peer's video never copies it.
    - **Download to this device** is explicit and per item.
    - The same rule will apply to a future server source.
3. **Each install serves its own library over LAN HTTP.**
    - That's the whole P2P mechanism: no relaying, WebRTC or cloud.

## Other decisions

| Decision | Why |
|---|---|
| Room is the source of truth; files follow it | Fast queries for browsing and search. Folders can be renamed without touching files. |
| Local and remote rows in separate tables | Makes it structurally impossible to mix them into one list. |
| One ingestion pipeline; the only branch is the acquirer | Links, files and peer downloads behave identically downstream. |
| App-specific storage as the library root | No storage permission needed. Paths are relative, so a user-chosen root (SAF) can be added later. |
| Serve and discover only while the app is in the foreground | No always-on service or notification. A trade-off: a device must be open to be streamed from. |
| No authentication on the LAN endpoint | Single user on a trusted home network. Cleartext HTTP is enabled for that. |
| Manual DI (`AppContainer`) instead of Hilt | Small graph, less build machinery. |
| Current toolchain (AGP 9, compileSdk 37) | Current AndroidX releases require it. |
| yt-dlp (via youtubedl-android) for pasted links | The same engine MeTube uses, covering thousands of sites. The cost is about 50 MB of native runtime per ABI, so APKs are split per ABI. Users can update yt-dlp in Settings. |
| Built-in `og:video` parser kept as a fallback | Covers simple pages if yt-dlp doesn't recognise them or can't start. |

## Non-goals (for now)

- Web or desktop clients.
- Accounts, cloud sync, or multi-user features.
- Server / Docker offload (deferred; the `LibrarySource` seam is ready for it).
- Circumventing DRM.
