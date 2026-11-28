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
./gradlew :app:testDebugUnitTest --tests '*ShellRenderTest' -Pstillwater.render=true
cp app/build/shell-renders/*.png docs/assets/screens/
```

## Not covered by automated tests

These need real devices on a real network:

- mDNS discovery between two phones;
- `MediaMetadataRetriever` on real files;
- ExoPlayer rendering video.

Before a release, check by hand: add a link, a copied file and a linked file. Then add a second
device, stream from it, seek, and download from it.
