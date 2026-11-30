# Part isolation, iteration 2: MVSep on device, models, release

> Owner direction (2026-11-30): build the full feature now and fix on the device afterwards. No
> more benchmarks or per-task review loops; keep the existing suite green (release CI runs it) and
> add cheap unit tests for pure logic; one whole-branch review before merging to `main`. No
> "only while charging" gate.

**Spec:** `docs/superpowers/specs/2026-11-30-part-isolation-design.md` (model: MVSep "Mega 53 Stems"
via BSRoformer.cpp + GGUF; defaults first; no accounts or gated downloads).
**Builds on:** iteration 1 (`app.stillwater.isolation`: `PartSeparator`, `PartIsolator`,
`AndroidAudioCodec`, `PartIsolationWorker`/`PartIsolationScheduler`, `LocalLibrary.addPart`).

## Fixed facts

- Engine: BSRoformer.cpp (MIT) revision `a7b9625f0f4146cacf3c46080d1139833cd4d4c2`, vendored
  (src/, include/, LICENSE; not the CLI, tests or dr_libs) under `app/src/main/cpp/bsroformer/`.
  ggml (MIT) fetched by CMake `FetchContent` at commit `bb877c0c51f38c52ee2d5e41d58e3d0c20f3fed4`
  from `https://github.com/ggml-org/ggml.git`, CPU backend only (no CUDA/Vulkan/Metal), static.
- NDK `30.0.16248370`, CMake `3.31.6`, ABIs `arm64-v8a`, `armeabi-v7a`, `x86_64` (the app's
  splits).
- Model: MVSep Mega 53 Stems, BS-RoFormer, 44 100 Hz stereo, 53 stems; config
  inference chunk 882 000 samples (20 s), num_overlap 2. Stem order (0-based):
  `accordion, acoustic-guitar, back-vocal, banjo, bass, bassoon, bells, bowed_strings, brass,
  cello, clarinet, congas, digital-piano, dobro, double-bass, drums, electric-guitar, flute,
  french-horn, glockenspiel, guitar, harmonica, harp, harpsichord, hh, keys, kick, lead-vocal,
  mandolin, marimba, oboe, organ, percussion, piano, saxophone, sitar, snare, strings, synth,
  tambourine, timpani, toms, triangle, trombone, trumpet, tuba, ukulele, viola, violin, vocal,
  wind, wind-chimes, woodwind` (clarinet = 10).
- Default model file: GGUF `q8_0` converted with BSRoformer.cpp's `scripts/convert_to_gguf.py --arch bs
  --dtype q8_0` from the v1.0.21 release checkpoint. Hosted by the owner in a public Hugging Face
  repository (downloads need no account):
  `https://huggingface.co/AndyW98/stillwater-models/resolve/main/mvsep-53stems-q8_0.gguf`
  (owner decision 2026-11-30; the URL lives only in the model registry data). Size and SHA-256 are
  filled in later; until then the size shown is "about 350 MB" and the checksum check is skipped
  (nullable fields in the model registry). Downloads follow redirects (Hugging Face redirects
  `resolve/` to a CDN).

## Tasks

### N1: Native engine and separator
- `app/src/main/cpp/CMakeLists.txt` (FetchContent ggml; vendored bsroformer as a static lib; a
  shared JNI library `stillwater_stems`), `app/build.gradle.kts` (`ndkVersion`,
  `externalNativeBuild { cmake { path; version } }`, `ndk { abiFilters }` matching the splits).
- Patch the vendored engine so one stem can be selected and only its mask estimator runs
  (document the patch in `app/src/main/cpp/bsroformer/PATCHES.md`); threads configurable.
- JNI: `StemEngine` (Kotlin, `isolation`): `open(modelPath: String, threads: Int): StemEngine`,
  `stemCount()`, `sampleRate()`, `separate(stereoInterleaved: FloatArray, stem: Int): FloatArray`
  (blocking; uses the engine's `Process` with the model's default chunk and overlap), `close()`.
  Loads the library lazily; a load/model failure is an `IOException` with a clear message.
- `GgufStemSeparator(modelFile: File, threads: Int) : PartSeparator`: sampleRate 44 100,
  chunkSeconds 20, overlapSeconds 2, isPlaceholder false; `prepare(Instrument)` maps the name to a
  stem (fails with a clear message if none); `separate` duplicates mono to stereo, calls the
  engine, averages back to mono; closes the engine when the job ends (add `close()` to
  `PartSeparator` with a default no-op if needed).
- `MvsepStems` (pure Kotlin): the 53 names; `stemFor(instrument: String): Int?` with aliases
  (bass clarinet, e-flat clarinet → clarinet; piccolo, alto flute → flute; cor anglais, english
  horn → oboe; contrabassoon → bassoon; soprano/alto/tenor/baritone sax(ophone) → saxophone;
  horn → french-horn; voice, singer, vocals → vocal; double bass, upright bass → double-bass;
  case- and hyphen-insensitive); `suggestions` for the sheet (winds first). Unit-tested.
- Threads: `min(4, availableProcessors)` by default.

### N2: Use cases, default download, custom file
- `isolation/ModelRegistry`: data for the default model (id, name, url, file name, size bytes?,
  sha256?) and the use case "Isolate your part in recordings".
- `isolation/ModelStore`: where model files live (`filesDir/models/`, never in the library, peers
  or backups), `state(useCase): StateFlow<ModelState>` (Missing | Downloading(progress) |
  Ready(file, isCustom) | Failed(message)), `download()` via a WorkManager worker with OkHttp,
  resumable with `Range`, Wi-Fi only by default (setting), sha256 verified when known,
  `useCustom(uri)` copying a picked file (".gguf"), `backToDefault()`, `delete()`.
- Settings → AI (only when AI is on): "What do you want to use it for?" with the use case checkbox,
  size, **Download** / progress / **Delete**, and **Customise models ›** (use a file from this
  device, back to default). Unticking offers to delete the file.
- Container: `partSeparator` factory returns `GgufStemSeparator(modelFile)` when the model is
  ready; otherwise the worker fails with "Set up Isolate your part first".
- Unit tests for pure pieces (registry, state transitions, resume offset); keep the suite green.

### N3: "Isolate a part…" in the player, docs
- Iteration-1 Task 6 as planned, with these changes: **no Debug-mode gate** (AI on only); labels
  without "(test copy)" when the separator isn't a placeholder; the sheet's suggestions come from
  `MvsepStems.suggestions` plus history; if the model isn't ready the sheet's button is
  **Set up (about 350 MB)**, which starts the default download; an estimate line is optional.
- Docs: user guide page "Isolate your part" (what it does, the download, how long it takes, that
  it runs on the phone, that it's slow: minutes per minute of music), settings page, developer
  architecture (native engine, patch, model store), `AGENTS.md` (`isolation`, native build), and
  `docs/developer/building.md` (NDK/CMake requirement).
- Release CI: `.github/workflows/release.yml` must be able to build the NDK code (check how the
  runner provides the SDK; install `ndk;30.0.16248370` and `cmake;3.31.6` with sdkmanager if
  needed).

### Finish
Whole-branch review (most capable model), fix wave, merge to `main` (owner's standing approval).
Owner to-do after merge: upload the q8_0 GGUF to the Hugging Face repository above (Codex has
converted one on the desktop); size and SHA-256 can be added to the registry later.
