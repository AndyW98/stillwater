# Hear just my part: on-device instrument isolation (design draft)

GitHub #34 (isolate instruments or voice), building on #22 (concert and live recording) and the
model manager idea in #36. **Status: draft for the owner's review.**

> **Update 2026-11-30, iteration 0 result:** AudioSep **cannot** separate one instrument from
> another (Bach10 quartet and duets: no improvement), though it separates music from noise very
> well and is fast (real-time factor 0.175 on 4 CPU threads). See `scripts/separation-spike/`.
> The model choice below is being re-evaluated (SAM Audio small next); the rest of the design
> (pipeline, defaults per use case, iterations) stands with another model in the `PartSeparator`
> slot. The owner also asked for **near-live** results, as close as possible.

## Intent

The owner's partner plays clarinet and most of the wind instruments, and records his concerts with
Stillwater. After a concert he wants to **listen back to just his own part**, to judge how he
played. The instrument changes from concert to concert, so the feature must work for any
instrument he names, not a fixed list.

Everything runs on the phone: the recording never leaves the device. AI features stay behind the
AI master switch (#6), which defaults to off.

**Owner's standing rule:** default to public libraries; write as little code as necessary.

## Goals

1. On a recording in the library: **Isolate a part…** → type or pick the instrument ("clarinet") →
   a new library file, "‹recording title› — clarinet", holding just that part.
2. Any instrument, described in words. The last instruments used are offered first.
3. Runs on device, in the background, with progress and cancel. A two-hour concert must not run
   out of memory.
4. The result is linked to its recording and opens in the normal player. The original is never
   changed.
5. **Defaults first, minimal setup** (owner decision): turning AI on asks which uses he wants, and
   ticking "Isolate your part" downloads its default model. No model picking is needed. Changing the
   file, or choosing another model from Hugging Face, is optional under **Customise models**.

## Non-goals (later, or other issues)

- Real-time isolation while recording or playing.
- Isolating a part of **another device's** recording. Download it to this device first (locked
  decision 2: nothing is copied from a peer without an explicit download).
- Generative separators (SAM Audio) and using his sound check as the hint instead of words. The
  design leaves a slot for them.
- Removing a part ("everything except me"). It's a small step on top of this, kept out to keep the
  first version small.
- The Hugging Face browser itself (#36). This design builds the use-case and default-model frame
  #36 plugs into, with "use a file from this device" as the first customisation.
- Demucs and other fixed-part models. They put clarinet, flute and saxophone into "other", so they
  wouldn't help him.

## Anti-goals

- Changing or deleting the original recording.
- Audio leaving the device, or a model download he didn't start.
- Running out of memory or being killed on a long concert recording, losing the work.
- A separator that invents notes he didn't play. A mask-based model can only keep or remove what's
  in the recording, which is why it comes first.
- Draining the battery during a concert: separation never starts while a recording is running.

## Constraints

- Locked decisions 1–4 are unchanged. The result is an ordinary local file: peers can stream it
  like any other, and it goes into backups like any other.
- Every result goes through `IngestPipeline`, the same way `ScoreRecorder` adds a recording
  (`LocalLibrary` submits a staged file and links it with `file_links`).
- minSdk 26, targetSdk 37. UI colours come from `Sw.*` tokens. Read `StateFlow`s with
  `collectAsStateWithLifecycle()`. Tests come with every behaviour change.
- The phone's CPU and memory are the real limits, and nobody has measured them for this use case.
  The iterations below put measuring early.

## How text-prompted isolation works (for the reader)

AudioSep ([paper](https://arxiv.org/pdf/2308.05037), [code](https://github.com/Audio-AGI/AudioSep)),
about 239M parameters at 32 kHz:

1. A text encoder (CLAP) turns the prompt ("clarinet") into an embedding. Once per prompt.
2. The audio is cut into chunks and turned into spectrograms (STFT).
3. A separation network (ResUNet), conditioned on the embedding, predicts a mask: how much of each
   time-frequency point belongs to the clarinet.
4. Mask × mixture, then inverse STFT, gives the part. The chunks are joined with overlap-add.

It can't add sound that isn't in the recording. Its weakness is bleed: other instruments playing
the same notes leak through.

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| 1 | Measure candidate models on his real recordings first, then build | Safest; delays anything in the app | Not chosen |
| 2 | **Text-prompted model, built straight into the app** | Fastest to a usable feature; the model could turn out too slow or poor, which iteration 2 checks early | **Chosen by the owner** |
| 3 | Pipeline with Demucs first, then a text-prompted model | Proven model first, but Demucs doesn't cover his instruments | Rejected |

**Model files (found 2026-11-30):** the ailia-models collection publishes AudioSep already converted
to ONNX ([folder](https://github.com/ailia-ai/ailia-models/tree/master/audio_processing/audiosep),
MIT licence credited to AudioSep's author), on public storage:

| File | Role | Size |
|---|---|---|
| `https://storage.googleapis.com/ailia-models/audiosep/audiosep_resunet.onnx` | separator | 102,583,411 bytes |
| `https://storage.googleapis.com/ailia-models/audiosep/audiosep_text.onnx` | text encoder (CLAP-based) | 501,433,356 bytes |

So no conversion of our own is needed and nothing is re-hosted by us. The ailia collection notes that
individual models may carry extra terms, and the CLAP text encoder's own licence is still to
confirm (iteration 0). The ONNX files probably leave the STFT/iSTFT to the caller (their Python
script does it), which this design already plans.

**Runtime (my call):** ONNX Runtime for Android (`com.microsoft.onnxruntime:onnxruntime-android`;
1.27.0 was the newest found on Maven Central, so check before pinning), with AudioSep exported to
ONNX ahead of time. It's a public library with a Kotlin/Java API: no NDK build, no C++ of our own,
and its JVM artifact can run a tiny test model in unit tests (verify). Rejected:
- a ggml/C++ port: none exists for AudioSep, so we'd write and maintain one;
- PyTorch on the phone: much larger, and no lighter path was found.

llama.cpp (#35) stays a separate, later piece.

## Design

### The pieces

```
Recording (local m4a/mp3/wav/video)
  → AudioDecoder      MediaExtractor + MediaCodec → PCM, mixed to mono, resampled to 32 kHz
  → Chunker           overlapping chunks (e.g. 10 s, 1 s overlap), streamed: never the whole file in memory
  → PartSeparator     port: separate(chunk, prompt) → chunk   (OnnxAudioSep implements it; FakeSeparator in tests)
  → OverlapAdd        crossfaded stitching
  → AudioEncoder      MediaCodec AAC + MediaMuxer → .m4a in a staging file
  → LocalLibrary.addPart(recordingId, stagedFile, prompt)  → IngestPipeline + file_links(part, recording, 'part_of')
```

- **`PartSeparator`** is the slot for later models (generative, or a sound-check hint). It reports
  which prompts it supports: "any text" for AudioSep.
- **Embeddings** for a prompt are computed once per job and reused for every chunk.
- **Output** is mono AAC at the model's rate (32 kHz). That's fine for listening back; the original
  stays for anything else. Whether to upsample to 44.1/48 kHz is left to the builder.

### Running it

- A WorkManager job (`PartIsolationWorker`), one at a time, unique per recording and prompt.
  Long-running, with a progress notification and **Cancel**.
  - Foreground type `mediaProcessing` on Android 15+ (6 hours per 24, then `onTimeout`;
    [docs](https://developer.android.com/about/versions/15/changes/foreground-service-types)).
  - `dataSync` below Android 15, as `IngestWorker` and `BackupWorker` already do.
- Progress is stored per chunk, so after a kill or timeout the job resumes from the last finished
  chunk, not from the start. Finished chunks are kept in a work folder until the job completes or
  is cancelled.
- It doesn't start while `ScoreRecorder` is recording; a queued job waits until recording stops.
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
    [x] Isolate your part in recordings     103 MB · on this device
    [ ] Chat with a server                  (add a connection)
    Downloads on Wi-Fi · 103 MB             [ Download ]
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

**The isolation use case's default (my call):**
- It downloads only the **separator** (103 MB).
- The prompt fingerprints for a built-in instrument list (clarinet, bass clarinet, E-flat clarinet,
  flute, piccolo, oboe, cor anglais, bassoon, soprano/alto/tenor/baritone saxophone, trumpet, horn,
  trombone, tuba, voice, piano, violin, viola, cello, double bass, guitar, …) are computed once on
  a computer with the text encoder and shipped in the app as small files. A script in `scripts/`
  regenerates them.
- Typing an instrument that isn't on the list offers a one-time extra download of the text encoder
  (501 MB). After that, any wording works.
- This keeps the default download small for the common case, and still lets him name anything.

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
  Plus how long it's expected to take, based on the last job's measured speed on this phone.
- If the use case isn't set up yet, the sheet's only button is **Set up (103 MB)**, which ticks the
  use case and starts the default download.
- While running: a progress notification and a "Isolating clarinet… 35%" row on the recording.
- When done: the new file appears next to the recording, titled "‹recording› — clarinet". The
  recording's details list its parts, and the part links back to its recording.
- In the player, a **Compare** toggle switches between the recording and the part at the same
  position. Nice to have; it may slip to a later iteration.

## Iterations

Each iteration ends in something testable, merged to `main` behind the AI switch.

0. **Model check, off-device (a day or so).** Confirm the CLAP text encoder's licence. Run the
   ailia ONNX files with ONNX Runtime on a computer, on a clarinet-in-ensemble recording, listen,
   and time it. Generate the built-in instrument fingerprints. **Stop and report** if the licence
   or the quality rules it out: the rest of the design is unchanged with another model in the slot.
1. **Audio plumbing with a fake separator.** Decoder, chunker, overlap-add and encoder; the worker
   with progress, cancel and resume; parts linked through `IngestPipeline`; the sheet and entry
   points. The fake "separator" passes the audio through, so the whole flow can be tried on a phone
   before any model exists. Hidden behind **Debug mode** until iteration 3.
2. **Use cases, default download and the ONNX separator.** The use-case checkboxes when AI is on;
   the default model download; **Customise models ›** with "use a file from this device"; ONNX
   Runtime; `OnnxAudioSep` with the built-in fingerprints and the optional text encoder. Measure speed and memory on the Fold (minutes of processing per minute
   of audio) and record them in the docs.
3. **Release it.** Remove the debug gate. Estimates from measured speed. Instrument suggestions and
   history. User guide page.
4. **Next (separate designs):** Compare toggle in the player if it slipped; "everything except my
   part"; a generative model in the same slot; using his sound check as the hint; choosing models from
   Hugging Face (#36).

## Left to the builder

Chunk length and overlap; window function; the resampling method (a small polyphase or linear
resampler, or a public library); exact ONNX export settings (fp16 or int8 quantisation if they keep
quality); where the work folder lives; the notification's wording; the sheet layout within `Sw.*`.

## Testing

- **Pure JVM:** chunking and overlap-add (a pass-through separator reproduces the input within
  rounding); resampling; the resume bookkeeping; the instrument history.
- **Robolectric:** the worker with a fake separator and fake codecs (progress, cancel, resume after
  a kill, AI off cancels, no start during recording); the part linked to its recording; the sheet
  and entry points hidden when AI is off.
- **ONNX on the JVM:** if ONNX Runtime's JVM artifact works in unit tests, run a tiny identity model
  through `OnnxAudioSep` to test tensor shapes and the prompt path.
- **Device only (say so):** real decoding of his recordings, separation quality, speed and memory on
  the Fold, behaviour under battery management and the foreground-service time limit.
