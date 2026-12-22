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
| Ingestion | `IngestPipelineTest`, `NormalizerAndMediaTypesTest`, `LinkResolverTest`, `HttpLinkAcquirerTest`, `ContentUriAcquirerTest`, `PdfProberTest`, `FileDetailsTest` | Links and files share one pipeline. Copy vs. reference. Title priority. Failures clean up partial files. `og:video` pages. HTTP errors. Streams, player-script URLs, embeds and widgets in pages; manifests never saved as files. The prober is chosen by kind: PDFs get a page count and first-page thumbnail, other files neither; an unreadable PDF fails the item. Direct PDF links download; web pages never do. |
| Link extraction | `YtDlpJsonTest`, `QualityTest`, `SmartLinkAcquirerTest`, `PageScanningExtractorTest`, `YtDlpUpdatePolicyTest` | Parsing real yt-dlp output (fixtures in `src/test/resources/ytdlp/`). Relative thumbnails. Playlists. Quality caps offered only for real stream heights. Format selectors validated against yt-dlp. Routing between direct, yt-dlp and the fallback parser. Site thumbnails. Progress throttling. Streaming playlists routed to yt-dlp. Page scanning: one video, several, a lone embed, yt-dlp errors kept, stream fallback on download. Daily update policy. |
| MIDI | `MidiParserTest`, `MidiTimelineTest`, `MidiRoundTripTest`, `MidiImportTest`, `MidiScreenTest` | Formats 0, 1 and 2, running status, long times, every channel message, SMPTE, tempo, meter and key, percussion, SysEx, text encodings. Damaged, cut-off, oversized and 20,000 randomly corrupted files never crash the reader. Exact tick and time conversion. Import, sharing and saving a copy keep the bytes; corrupt files fail with a reason. Reading and rewriting keeps every event and its time. Files are built byte by byte in `testing/MidiBytes.kt`. |
| Themes | `ThemeStoreTest` | Persistence, unknown-id fallback, unique palette ids. |
| Storage | `LibraryStorageTest` | Folder layout, moves, extension sanitizing, path-escape guard. |
| Database & library | `LocalLibraryTest`, `MigrationTest` | Folder filters and search (wildcards matched literally). Moving files with rows. Deleting never touches referenced files. Unique folder names. Migration v1 → latest keeps data; v8 → v9 moves every row into `local_files` + `video_details` with tags, positions and peer catalogs intact. |
| Sources | `LocalLibrarySourceTest`, `PeerStreamingIntegrationTest` | Playback URIs. A real server on a socket, with browse, range-request stream and explicit download. **Viewing never creates a local copy.** Offline peers list nothing. |
| Peers | `PeerManagerTest`, `LibraryServerTest`, `ByteRangeTest`, `LocalServedLibraryTest` | **Only allowlisted devices become sources.** Health check rejects a different install id at the same address. 206/416 range handling. Only ready files are served: videos on the `/videos` routes (others 404 there), every kind on `/files`. |
| Playback | `ResumePolicyTest`, `PlaybackStoreTest`, `PlayerPrefsTest` | Resume rules, watched at the end, peer keys, card progress, play-next order, prefs. |
| Downloads | `DownloadGateTest`, `QueueStatusTextTest`, `LocalLibraryTest` (queue) | Concurrency limit (incl. a dip-and-rebound wake-up bug the test found), pause keeps partial data, cancel records "Cancelled", network constraints for links vs files. |
| Subtitles & subscriptions | `SubtitleFilesTest`, `SmartLinkAcquirerTest`, `SubscriptionManagerTest`, `LibraryServerTest` | Subtitle files stored per video and served to peers; subscribe without backfill, only new entries, errors recorded. |
| Library extras | `LibraryExtrasTest`, `WatchFoldersTest`, `ListOptionsTest` | Tags (cascade), favourites, duplicates by pasted or canonical URL and by name+size, storage report and "delete watched" never touching linked files, watched-folder scanning (videos and PDFs only), sort/filter (incl. a Long/Int comparator crash the test found). |
| Backup | `BackupPlanningTest`, `BackupRoundTripTest` | Naming, every restore decision, manifest compatibility, full export → fresh-library restore with real file copies, ids, tags and progress. |
| Lock & sharing | `AppLockTest`, `SharingPrefsTest`, `SharedTextTest` | Lock timing, share-intent link extraction, background-sharing default off. |
| AI | `AiDaoTest`, `AiKeyStoreTest`, `AiDataWiperTest`, `OpenAiCompatibleProviderTest`, `AiAgentTest`, `ChatSessionTest`, `AiSettingsViewModelTest`, `ChatViewModelTest`, `ChatExportTest` | Encrypted keys and recovery with fake key material, connection edits preserving chats, HTTP and SSE with MockWebServer, approvals, cancellation, partial replies, attachment metadata, audio request formats, context estimates and Markdown export. |
| Piano roll | `PianoRollTest`, `MidiScreenTest` | Notes placed across tempo changes, one pattern at a time; notes in view against a brute-force search; touch reach and overlaps; exact time and pixel conversion an hour in; zoom, scroll and follow limits; bar and second marks; colour contrast in every theme; picking, seeking, hiding tracks and stepping through notes on tablet and phone, also without bars. |
| MIDI in concerts | `ConcertMidiTest`, `SetlistTest`, `ConcertLibraryTest`, `AppViewModelTest` | Mixed PDF, MIDI and MusicXML programmes keep their order and open the right screen. Pieces open silent; the pedal moves on, stops the music and never starts it, also while sounds are loading or when a file can't be read. The screen stays on while paused. |
| MIDI export | `ScoreToMidiTest`, `MidiWriterTest`, `MidiExportsTest`, `MidiExportWorkerTest`, `MidiExportDialogTest` | Exact bytes, and a round trip through the parser. Triplets, ties, repeats, pickup bars, tempo changes, percussion, transposition, runaway repeats. One file per score, replaced only when the new one is ready. Runs with AI off. |
| Score views | `MidiScoreMapTest`, `ScoreViewsTest`, `MusicXmlActionTest` | MIDI time to written place and back, across repeats and tempo changes. A changed pitch, rhythm, repeat, tempo or length, a damaged file or a file from elsewhere is never matched. Through the real queue: the MIDI starts from the score's place, moves with a tap, plays on behind the page and gives the place back. |
| UI state | `AppViewModelTest` | Back stack; source switching; fallback when a peer is removed; invalid links; playlists and duplicates; bulk actions; shared links; grouped cross-device search (offline devices skipped). |

`app/src/test/.../testing/TestLibrary.kt` is a shared fixture: an in-memory Room database, a real
`LocalLibrary` and pipeline, and a fake acquirer and prober.

## Check MIDI export on a device

Android's synthesizer and other apps can't be tested on the JVM. After changing MIDI export:

1. Turn AI off, open a MusicXML score with repeats and at least two parts, and choose **Convert to MIDI**.
2. **Play**: the tempo, repeats and parts match the score. Leaving the app or closing the dialog stops it.
3. **Share…** to Drive, and **Save a copy…** to a folder: the file is named after the score and ends in `.mid`.
4. Open the file in MuseScore or a sequencer: bar lines, tempo and track names are right.
5. Edit and save the score, then convert again: the new file has the edit.
6. Start a PDF conversion to MusicXML, then a MIDI export of another score: the export finishes first.
7. Import a `.mid` made by another program, open it and choose **Save a copy**. The copy and the original have the
   same checksum. Do it again for a file kept in place, and once with Drive as the destination.
8. **Share** and **Open with another app** from the MIDI screen: the other app shows the piece's title and plays it.

## Check the score views on a device

The JVM tests can't draw the MusicXML page or hear the sound. After changing the views or MIDI playback, use a converted
PDF of at least two pages with a repeat and a tempo change:

1. Open the score: the page is shown, and no MIDI file is made until **MIDI** is chosen.
2. Choose bar 5, then **MIDI**, then **Play**: it starts at bar 5.
3. Switch to **Page** and **MusicXML** while it plays. The sound doesn't stop or skip, and the cursor and highlight are on
   the note you hear, also in the repeat and after the tempo change. Pages turn.
4. Pause, tap a note in the MusicXML, then play: it starts there. Close the MIDI: the play bar is at that place.
5. Open the MusicXML file, change a note and don't save. **MIDI** plays and says its place isn't marked. After saving,
   choosing **MIDI** again marks it.
6. Turn the device, take a call and leave the app while the MIDI plays behind the page. It pauses as in the MIDI screen.
7. With TalkBack, the view chooser reads each view and which is selected, and the MIDI controls read their state.
8. The library lists the score once, and the folder's count agrees.

## Coverage

```sh
./gradlew :app:koverHtmlReportDebug    # app/build/reports/kover/htmlDebug/index.html
./gradlew :app:koverLogDebug           # prints "application line coverage: N%"
```

- Generated Room code and Compose singletons are excluded.
- Logic packages (ingest, storage, source, peer server and protocol) are well covered.
- Robolectric UI tests exercise Compose through normal test runs. The opt-in screenshot runs use separate, uninstrumented JVMs.
- `NsdPeerDiscovery` wraps Android's NSD service, which Robolectric can't simulate. Its filtering
  logic is covered through `PeerManagerTest`.

CI publishes the latest test and coverage reports with the docs: see
[Test & coverage reports](../reports/index.md). The [Iteration 4 baseline](../testing/checkpoints/iteration-4.md) records the review scope and device checks.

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
  merging with ffmpeg, subtitles, and self-update;
- picture-in-picture, double-tap gestures, the biometric prompt, and the background sharing
  service under real battery management;
- mDNS discovery between two phones;
- `MediaMetadataRetriever` on real files;
- `PdfRenderer`: Robolectric can't run it, so PDF probing is tested with a fake `PdfPages`; real
  rendering verified on device only (`src/test/resources/pdf/three-pages.pdf` is a small valid PDF
  for trying it);
- ExoPlayer rendering video;
- Jetpack Ink drawing feel, stylus lag, zoom alignment and palm rejection on a Galaxy Z Fold.
  Unit tests use fake ink layers and a fake PDF renderer;
- Android printing and Save as PDF, and microphone capture while reading a score;
- selecting and branching versions shared by two real devices, including offline ancestors;
- the AI assistant with a real local model server, including streaming, model listing, tools and
  image attachments;
- real Android Keystore key creation, restart, recovery and deletion. Robolectric tests use the
  key-store port and an in-memory Tink AEAD;
- the compact bottom chat sheet on a phone and expanded side sheet on a tablet, including the
  keyboard and PDF attachment flow;
- the offline Python worker in Android System WebView, including timeouts and file outputs;
- video frame capture from the Media3 surface during local and LAN playback;
- microphone input, playback, and hands-free call timing with the device's Android speech
  services and a real OpenAI-compatible audio server.
- whisper.cpp on a phone (`libstillwater_whisper.so`): the JVM tests can't load the native library, so
  they use a fake `SpeechToText`. On a device, check for each ABI that the library loads and the CPU check
  passes, and that the default Whisper models download and pass their pinned size and SHA-256 checks.
  Check recognition quality and language detection, how long
  a spoken question and a long recording take, memory use, cancelling mid-transcription, the transcription
  notification, a job pausing while recording and resuming, and "On this device" speech to text in a
  chat and voice mode.

Before a release, check by hand:

- Add a YouTube link at 720p, a small playlist, a direct `.mp4` link, a direct PDF link, a copied file and a linked file.
- Import a `.mid` file from the picker, from **Share** and from **Open with** in a file manager, and compare the tempo, length
  and tracks with a notation app. Try one large file and one renamed `.txt`; the second should fail with a reason.
- Add a second device, stream from it, seek, and download from it.
- Switch themes, including Daylight.
- Share a YouTube link into the app; pause/resume a download; subscribe to a small playlist.
- Back up with files to a folder, uninstall, reinstall, restore.
- Turn on app lock; check picture-in-picture and background sharing with the screen off.
- Upgrade an existing install with AI enabled. Open the library, an existing PDF and an offline
  MusicXML score. Check the phone's chat sheet and tablet's docked chat, then sign in to OpenRouter
  through the system browser.

Verified on device only: the Android Keystore master key behind the AI key store (`TinkAiKeyStore`).
Robolectric has no Keystore, so tests exercise the same class through an in-memory Tink keyset.

- **Kokoro** needs an Android device. Check the public Read aloud download, the voice menu, sound from
  a chat and a Markdown note version, the time to first sound, and memory through repeated reads.
  Stop mid-sentence, leave the screen, and turn off AI to check that playback stops and the model
  is released. JVM tests use the synthesis and playback ports.

- **Bulk conversion** (the queue, review and worker are tested with fakes, and E2E-07 on an emulator): on a phone with
  a real provider, convert at least three scores, turn the screen off after the first, and check whether Android lets
  the next ones start or they show *Waiting to start…* until you return. Turn on airplane mode mid-batch: scores not
  yet sent must wait, not fail.

- **Streaming read-aloud** (`SpeechChunker`, `speakPipelined` are tested with fakes): on a phone, check the
  time to first sound while a reply streams, gaps between sentences, and that Stop, a new message and
  interrupting in voice mode silence it at once, with Kokoro, Android speech and a server voice.
- **Voice mode** (`VoiceConversation` is tested with fake listen, ask and speak): on a phone, check the
  round trip from the end of a question to the first sound, push to talk (**Done talking**), **Interrupt**
  while speaking, the pause while an approval is pending, AI off, airplane mode with on-device speech and
  chat, and battery use over a few minutes of conversation.
- **Voice waveform** (`audioLevel` and `waveformBars` are pure; `VoiceWaveformTest` checks the states on
  Robolectric): on a phone, check that the bars follow the microphone and each backend's playback (Kokoro,
  Android, server; the server needs `Visualizer`, which some devices refuse), that they return to rest, and
  that they stay still with animations off.

- **Local chat** needs a device for native loading, model RAM, cancellation during generation, and
  Gemma and Qwen tool parsing. Check text streaming while offline, low-RAM errors, repeated replies,
  the approval flow for opening a local file, and that the model is freed after closing the chat,
  leaving the app and turning AI off. JVM tests use the local chat engine port (`LocalTextEngine`).

- **App updates** need a sideloaded, release-signed app on a phone to check the APK upgrade end
  to end. Check the unknown-app permission prompt, Android's separate install confirmation,
  version and data after restarting, and a store-managed or restricted device. JVM tests use
  mocked releases, downloads and package identity checks.
- MIDI piano roll (#100). The JVM tests cover the layout, taps and buttons, but not real gestures or drawing speed. On a
  phone and a tablet check:
    - dragging both ways, flinging and pinching feel right, and a pinch doesn't pick a note;
    - scrolling and zooming stay smooth in a dense orchestral file, also zoomed out and while it plays;
    - the playhead matches what you hear, the roll moves on with it, and **Follow the music** works after looking around;
    - with TalkBack, the roll says what it holds and where it is, and **Next note** reads each note out.
- MIDI playback (#101). The JVM tests run the real synthesizer, player and mixer
  with generated samples, but not Android's Vorbis decoder or audio output. On a phone and a tablet check:
    - every instrument in a multi-part piece sounds, held notes don't stop early, and the first play of a piece
      starts within a few seconds (its samples are decoded then);
    - no crackle in a dense orchestral piece, with the screen on and while scrolling;
    - the click stays with the music through tempo changes, a new speed, a loop and a seek;
    - leaving the app, also while the sounds are loading, stops the sound and keeps the place;
    - a phone call or alarm pauses the music and gives it back, and another music app stops it for good.

- MIDI in concerts (#103). The JVM tests play a mixed concert with key presses over a silent output. On a phone and a
  tablet, with a real Bluetooth pedal and a concert of PDF, MIDI, MusicXML and MIDI pieces, check:
    - nothing sounds when a piece opens or when the pedal is pressed, and the music stops at once when you move on;
    - the pedal works right after opening a piece, and after tapping Play, the slider and the roll;
    - the system bars stay hidden from a PDF into a MIDI piece and back, and come back after the concert;
    - the screen stays on for longer than its timeout with the music paused;
    - a phone call during a MIDI piece pauses it, and ending the call after moving on starts nothing.

- **Automatic page turns** (#60): the JVM tests count late, too early and false turns against the player's own position,
  not against what is heard. On a phone and a tablet, with the metronome on, check that a turn lands on the marked bar by
  ear in each layout and at slow and fast tempos, through a repeat and a loop. Check that a real Bluetooth pedal takes an
  early turn back at once, also after the pedal has disconnected and reconnected during playback. Ask the musician
  which lead they prefer; the default is 0.

## End-to-end and usability tests

On-device journeys and the AI usability harness are described in [End-to-end tests](e2e-tests.md).
