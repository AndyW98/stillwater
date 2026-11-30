# Hear just my part: on-device instrument isolation (design)

GitHub #34 (isolate instruments or voice), building on #22 (concert and live recording) and the
model manager idea in #36. **Status: for the owner's approval.** The separation model is still
open: iteration 1 (everything that doesn't depend on it) is built now, while the model test runs.

## Intent

The owner's partner plays clarinet and most of the wind instruments, and records his concerts with
Stillwater. After a concert he wants to **listen back to just his own part**, to judge how he
played, as close to live as the phone allows. The instrument changes from concert to concert, so
the feature must work for any instrument, not a fixed list.

Everything runs on the phone: the recording never leaves the device. AI features stay behind the
AI master switch (#6), which defaults to off.

**Owner's standing rule:** default to public libraries; write as little code as necessary.

## Goals

1. On a recording in the library: **Isolate a part…** → say which instrument → a new library file,
   "‹recording title› — clarinet", holding just that part.
2. Any instrument. How he says which one depends on the model (see "The model is open"): by name,
   or by a short sample of his instrument such as his sound check.
3. Runs on device, in the background, with progress and cancel. A two-hour concert must not run out
   of memory.
4. The result is linked to its recording and opens in the normal player. The original is never
   changed.
5. **Defaults first, minimal setup** (owner decision): turning AI on asks which uses he wants, and
   ticking "Isolate your part" downloads its default model. No model picking is needed. Changing the
   file, or choosing another model from Hugging Face, is optional under **Customise models**.
6. **As near-live as possible** (owner decision): the part should be ready as soon after the
   concert as the phone allows. How close depends on the model's speed (iteration 4).

## Non-goals (later, or other issues)

- Isolating a part of **another device's** recording. Download it to this device first (locked
  decision 2: nothing is copied from a peer without an explicit download).
- Removing a part ("everything except me"): a small step on top of this, kept out of the first
  version.
- The Hugging Face browser itself (#36). This design builds the use-case and default-model frame
  #36 plugs into, with "use a file from this device" as the first customisation.
- Fixed-part models (Demucs and similar). They put clarinet, flute and saxophone into "other".
- Separating from a PDF score (score-informed separation). It's the most reliable approach in the
  research, but needs the score as notes (MIDI/MusicXML); a later design if the models fall short.

## Anti-goals

- Changing or deleting the original recording.
- Audio leaving the device, or a model download he didn't start.
- Running out of memory or being killed on a long concert recording, losing the work.
- **A separator that invents notes he didn't play.** A generative model is only acceptable if it
  passes the hallucination check (near silence when his instrument isn't in the mix).
- Putting the recording at risk during a concert: separation never competes with a running
  recording on the same phone unless iteration 4 shows it's safe (heat, battery, CPU).

## Constraints

- Locked decisions 1–4 are unchanged. The result is an ordinary local file: peers can stream it
  like any other, and it goes into backups like any other.
- Every result goes through `IngestPipeline`, the same way `ScoreRecorder` adds a recording
  (`LocalLibrary` submits a staged file and links it with `file_links`).
- minSdk 26, targetSdk 37. UI colours come from `Sw.*` tokens. Read `StateFlow`s with
  `collectAsStateWithLifecycle()`. Tests come with every behaviour change.
- The phone's CPU and memory are the real limits; the model test and iteration 2 measure them.
- **Usable by an average person** (owner decision, 2026-11-30): the default model must download
  with no account, sign-up, access request or gated terms. Gated models (such as SAM Audio) can
  only ever be an optional "use a file from this device" choice, never the default.

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| 1 | Measure candidate models first, then build | Safest; delays anything in the app | Not chosen |
| 2 | **Build straight into the app, with a model slot** | Fastest to a usable feature; the model could turn out too slow or poor | **Chosen by the owner** |
| 3 | Pipeline with Demucs first, then a text-prompted model | Demucs doesn't cover his instruments | Rejected |

After the first model failed (below), the owner chose to build the model-independent part now
(iteration 1) while a second model test runs, then plug in the winner.

## The model is open

**Tested: AudioSep (text-prompted mask model), 2026-11-30.** On Bach10 (Bach chorales by violin,
clarinet, saxophone and bassoon, with separate tracks), it did not separate one instrument from
another at all: no improvement on quartets or duets. It separated a clarinet from non-musical noise
very well (+20 dB) and was fast (real-time factor 0.175 on 4 CPU threads). Ruled out. Details:
`scripts/separation-spike/README.md`.

**Tested: Banquet (separates by example), 2026-11-30, on the owner's desktop.** Clarinet from the
quartet came out 14 dB *worse* than the untouched mix, at 4.7× slower than real time on 4 CPU
threads; weights are CC BY-NC-SA. Ruled out.

**Ruled out without testing: SAM Audio.** Its weights are gated behind Meta's terms and a Hugging
Face account, which breaks the "average person" constraint above.

**Candidate default: MVSep "Mega 53 Stems"** (BS-RoFormer, ZFTurbo's Music-Source-Separation-Training
v1.0.21; MIT code and weights; anonymous GitHub download; 1.27 GiB, 682M parameters). Tested
2026-11-30 on the owner's desktop: clarinet from the clean Bach10 quartet improved on all ten pieces
(mean +7.3 dB), duets +8.9 to +12.8 dB, near-silent (−25 dB) when the clarinet is absent; the
phone-style condition scored −3.1 dB (being re-checked: the reference kept the hall echo, and it
ran 2 s chunks where the model's config uses 20 s). Speed: real-time factor ~3 on 4 desktop CPU
threads (int8: ~2.2, −0.8 dB); ~4.5 GB peak RAM. A whole-model ONNX export failed on the complex STFT.

**Owner decision (2026-11-30): speed may be traded away, but it must run on the phone.** So
near-live (goal 6, iteration 4) is no longer a requirement for the first release: results ready
later the same night or the next morning are acceptable. Adopting MVSep depends on:
1. the phone-style re-check holding up;
2. an ONNX export of the network with the STFT/iSTFT done outside it (in the app's own code, as
   the pipeline already plans), running in ONNX Runtime on CPU, ideally int8;
3. memory fitting a phone (a few GB at most), with chunk length tuned for memory;
4. a test build on the Fold confirming speed, memory and heat.
A 2-hour concert may need more than Android's 6 hours per 24 of `mediaProcessing` time; the job
resumes from its last chunk the next day and says so.

**What the winner decides** (iteration 2 settles these, nothing in iteration 1 depends on them):
- the query: an instrument name, or an audio example;
- sample rate, chunk length and overlap;
- the runtime: ONNX Runtime for Android (`com.microsoft.onnxruntime:onnxruntime-android`; 1.27.0
  was the newest found, so check before pinning) is the default choice, being a public library
  with no NDK build of our own; another runtime only if the winner can't run on it;
- the default model's files, URLs, sizes and checksums;
- how near to live it can get.

If no candidate is good enough, iteration 1 stays behind Debug mode, and the owner decides between
waiting for better models and a score-informed design.

## Design

### The pieces

```
Recording (local m4a/mp3/wav/video)
  → AudioDecoder      MediaExtractor + MediaCodec → PCM, mixed to mono, resampled to the separator's rate
  → Chunker           overlapping chunks (length and overlap from the separator), streamed: never the whole file in memory
  → PartSeparator     port: prepare(query) once per job, then separate(chunk) → chunk
  → OverlapAdd        crossfaded stitching
  → AudioEncoder      MediaCodec AAC + MediaMuxer → .m4a in a staging file
  → LocalLibrary.addPart(recordingId, stagedFile, label)  → IngestPipeline + file_links(part, recording, 'part_of')
```

- **`PartSeparator`** is the model slot. It declares its sample rate, its chunk length and overlap,
  and which **query** it takes: `PartQuery.Instrument(name)` or `PartQuery.Example(audioFile)`.
  Iteration 1 builds `Instrument` only and a pass-through separator; `Example` arrives with a model
  that needs it.
- **`prepare(query)`** does the per-job work once (for example turning a name into an embedding).
- **Output** is mono AAC at the separator's rate. That's fine for listening back; the original stays
  for anything else.

### Running it

- A WorkManager job (`PartIsolationWorker`), one at a time, unique per recording and query.
  Long-running, with a progress notification and **Cancel**.
  - Foreground type `mediaProcessing` on Android 15+ (6 hours per 24, then `onTimeout`;
    [docs](https://developer.android.com/about/versions/15/changes/foreground-service-types)).
  - `dataSync` below Android 15, as `IngestWorker` and `BackupWorker` already do.
- Progress is stored per chunk, so after a kill or timeout the job resumes from the last finished
  chunk, not from the start. Finished chunks are kept in a work folder until the job completes or
  is cancelled.
- It doesn't start while `ScoreRecorder` is recording; a queued job waits until recording stops.
  (Iteration 4 may relax this for near-live.)
- Turning AI off cancels running jobs and hides the entry points. Existing parts stay, as ordinary
  files.

### Use cases and default models (owner decision: minimal, defaults first)

- A **use case** is something AI does for him ("Isolate your part in recordings"; later "Chat on
  this device", #35). Each use case has a **default model** listed in the app: name, files, URLs,
  sizes and SHA-256s, kept as data so a release can change a default without code changes.
- Turning AI on shows the use cases as checkboxes, with the total download size:

  ```
  AI assistant                                  [ on ]
    What do you want to use it for?
    [x] Isolate your part in recordings     ___ MB · on this device
    [ ] Chat with a server                  (add a connection)
    Downloads on Wi-Fi · ___ MB             [ Download ]
    Customise models ›
  ```

  Ticking a use case and tapping **Download** fetches its default model: one tap, no model choice.
  The download is resumable, Wi-Fi only by default, checked against the SHA-256, and runs in the
  background with a notification. Unticking a use case offers to delete its files.
- **Customise models ›** (optional) lists each use case's model with **Use a file from this device**
  (system picker) and **Back to default**. Choosing a model from Hugging Face plugs in here later
  (#36). A file without a known checksum is accepted with a warning.
- Model files live in the app's own storage, outside the library. They're never in the library,
  in peer catalogs or in backups.
- Iteration 2 builds this, once the default model is known.

### Which files, and where parts appear (my call)

- **Isolate a part…** is offered on any READY local file of kind `VIDEO` (audio counts as video),
  copied or linked (reference mode), not only on `ScoreRecorder` recordings. A video's soundtrack
  is isolated the same way.
- The part has one link: `file_links(fromId = part, toId = recording, relation = 'part_of')`.
- In the reader's "Recordings of this score", each recording lists its parts beneath it, found by
  following `part_of` from the score's `recording_of` recordings. No second link is stored.

### What he sees

- On a recording's card menu, in the player, and in the reader's "Recordings of this score":
  **Isolate a part…** (only when AI is on).
- A sheet with an instrument field. Suggestions: the instruments used before, then common ones
  (clarinet, bass clarinet, flute, oboe, bassoon, saxophone, trumpet, horn, voice, piano, violin…).
  Plus how long it's expected to take, based on the last job's measured speed on this phone. (If
  the winning model takes an example instead, the sheet asks for one: for instance his sound check
  from that concert.)
- If the use case isn't set up yet, the sheet's only button is **Set up (size)**, which ticks the
  use case and starts the default download.
- While running: a progress notification and an "Isolating clarinet… 35%" row on the recording.
- When done: the new file appears next to the recording, titled "‹recording› — clarinet". The
  recording's details list its parts, and the part links back to its recording.
- In the player, a **Compare** toggle switches between the recording and the part at the same
  position. Nice to have; it may slip to a later iteration.

## Iterations

Each iteration ends in something testable, merged to `main`.

0. **Model test, off-device.** AudioSep done (ruled out). SAM Audio and Banquet running on the
   owner's desktop with the same test (`scripts/separation-spike/`). Ends in a model choice, or a
   decision to stop.
1. **Audio plumbing with a pass-through separator (now).** Decoder, resampler, chunker, overlap-add
   and encoder; `PartSeparator` with `PartQuery.Instrument`; the worker with progress, cancel and
   resume; parts linked through `IngestPipeline`; the sheet and entry points. Hidden behind **Debug
   mode** (and the AI switch), so on a phone the whole flow can be tried, producing an unchanged copy
   labelled as a test.
2. **The chosen model, use cases and default download.** The model's `PartSeparator` on its runtime;
   the use-case checkboxes when AI is on; the default model download; **Customise models ›** with
   "use a file from this device". Measure speed and memory on the Fold and record them in the docs.
3. **Release it.** Remove the debug gate. Estimates from measured speed. Instrument suggestions and
   history. User guide page.
4. **Near-live.** Depending on measured speed and heat: start isolating the moment recording stops,
   piece by piece, or process chunks while recording if it proves safe.
5. **Later (separate designs):** Compare toggle if it slipped; "everything except my part";
   score-informed separation; choosing models from Hugging Face (#36).

## Left to the builder

Window function; the resampling method (a small polyphase or linear resampler, or a public
library); where the work folder lives; the notification's wording; the sheet layout within `Sw.*`;
pass-through chunk length for iteration 1 (e.g. 10 s with 1 s overlap).

## Testing

- **Pure JVM:** chunking and overlap-add (a pass-through separator reproduces the input within
  rounding); resampling; the resume bookkeeping; the instrument history.
- **Robolectric:** the worker with a fake separator and fake codecs (progress, cancel, resume after
  a kill, AI off cancels, no start during recording); the part linked to its recording; the sheet
  and entry points hidden when AI or Debug mode is off.
- **Device only (say so):** real decoding and encoding of his recordings, separation quality, speed
  and memory on the Fold, behaviour under battery management and the foreground-service time limit.
