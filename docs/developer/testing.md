# Testing

All tests are JVM unit tests under `app/src/test/`. Tests that need Android APIs (Room,
`ContentResolver`, Compose rendering) run on **Robolectric**, so no emulator or device is needed.

```sh
./gradlew :app:testDebugUnitTest
```

Run a single class or test:

```sh
./gradlew :app:testDebugUnitTest --tests 'app.stillwater.peer.PeerManagerTest'
./gradlew :app:testDebugUnitTest --tests '*IngestPipelineTest.*retry*'
```

## What's covered

| Area | Tests | Highlights |
|---|---|---|
| Ingestion | `IngestPipelineTest`, `NormalizerAndMediaTypesTest`, `LinkResolverTest`, `HttpLinkAcquirerTest`, `ContentUriAcquirerTest` | Links and files share one pipeline. Copy vs. reference. Title priority. Failures clean up partial files. `og:video` pages. HTTP errors. |
| Link extraction | `YtDlpJsonTest`, `QualityTest`, `SmartLinkAcquirerTest` | Parsing real yt-dlp output (fixtures in `src/test/resources/ytdlp/`). Relative thumbnails. Playlists. Quality caps offered only for real stream heights. Format selectors validated against yt-dlp. Routing between direct, yt-dlp and the fallback parser. Site thumbnails. Progress throttling. |
| Themes | `ThemeStoreTest` | Persistence, unknown-id fallback, unique palette ids. |
| Storage | `LibraryStorageTest` | Folder layout, moves, extension sanitizing, path-escape guard. |
| Database & library | `LocalLibraryTest`, `MigrationTest` | Folder filters and search (wildcards matched literally). Moving files with rows. Deleting never touches referenced files. Unique folder names. Migration v1 → latest keeps data. |
| Sources | `LocalLibrarySourceTest`, `PeerStreamingIntegrationTest` | Playback URIs. A real server on a socket, with browse, range-request stream and explicit download. **Viewing never creates a local copy.** Offline peers list nothing. |
| Peers | `PeerManagerTest`, `LibraryServerTest`, `ByteRangeTest`, `LocalServedLibraryTest` | **Only allowlisted devices become sources.** Health check rejects a different install id at the same address. 206/416 range handling. Only ready videos are served. |
| UI state | `AppViewModelTest` | Back stack. Source switching resets folder and search. Falls back to *This device* when a peer is removed. Invalid links show a message. |

`app/src/test/.../testing/TestLibrary.kt` is a shared fixture: an in-memory Room database, a real
`LocalLibrary` and pipeline, and a fake acquirer and prober.

## Coverage

```sh
./gradlew :app:koverHtmlReportDebug    # app/build/reports/kover/htmlDebug/index.html
./gradlew :app:koverLogDebug           # prints "application line coverage: N%"
```

- Generated Room code and Compose singletons are excluded.
- Logic packages (ingest, storage, source, peer server and protocol) are well covered.
- Compose UI code is exercised only by the render test (below), not counted.
- `NsdPeerDiscovery` wraps Android's NSD service, which Robolectric can't simulate. Its filtering
  logic is covered through `PeerManagerTest`.

CI publishes the latest test and coverage reports with the docs: see
[Test & coverage reports](../reports/index.md).

## Screenshot renders

`ShellRenderTest` renders the real app shell, with seeded sample data, to PNGs in
`app/build/shell-renders/`. Those PNGs are the screenshots in this documentation. Robolectric's
native graphics can't share a JVM with the other tests or run under the coverage agent, so the
test is opt-in:

```sh
./scripts/render-screens.sh   # renders every screen and copies them into docs/assets/screens/
```

Robolectric's native graphics sometimes abort the test JVM during start-up
(`JniConstants: Class not found: java/nio/…Buffer`), which looks like a race inside its native
runtime. The script runs each render in its own Gradle invocation and retries up to four times.

## Not covered by automated tests

These need real devices on a real network:

- yt-dlp itself (it runs only on Android, via the bundled Python): downloading from real sites,
  merging with ffmpeg, and self-update;
- mDNS discovery between two phones;
- `MediaMetadataRetriever` on real files;
- ExoPlayer rendering video.

Before a release, check by hand:

- Add a YouTube link at 720p, a small playlist, a direct `.mp4` link, a copied file and a linked file.
- Add a second device, stream from it, seek, and download from it.
- Switch themes, including Daylight.
