# On-device speech and LLM — implementation plan (phases 0–4)

**Spec:** `docs/superpowers/specs/2026-11-30-on-device-speech-and-llm-roadmap.md` (owner decisions:
TTS.cpp with Kokoro "no_espeak"; four use cases; LLM default Gemma 4 E2B if ungated, else
Qwen3.5-2B, Qwen3.5-0.8B under ~6 GB RAM). Owner direction (2026-11-30): build fully, fix on the
device later, merge each phase to `main` so a release APK builds; keep the suite green; one review
per phase; push often.

## What exists (build on it, don't duplicate)

- `app.stillwater.isolation`: `ModelRegistry` / `ModelStore` / `ModelSetupWorker` (use cases as
  data, one-tap default download with Range resume, SHA-256, free-space check, optional on-device
  conversion, "use a file from this device", delete; AI-off cancels), `AiModelsSection` in
  Settings → AI ("What do you want to use it for?"), native code under `app/src/main/cpp`
  (`libstillwater_stems.so`: BSRoformer.cpp + private static ggml, Release flags, NDK 30.0.16248370,
  CMake 3.31.6), the decode/resample/encode pipeline (`AndroidAudioCodec`, `StreamingResampler`),
  resumable WorkManager jobs (`PartIsolationWorker` pattern).
- `app.stillwater.ai.speech`: `SpeechBackend { OFF, ANDROID, SERVER }`, `SpeechSettings`,
  `AiSpeech.listen(settings, connection)` / `speak(text, settings, connection)`, `recordSpeech()`
  (WAV), `playSpeech(bytes)`, `speechChunks(text)`, `VoiceConversation`.
- AI provider layer (connections of type OpenAI-compatible), chat, actions, approvals.

## Phase 0 — shared groundwork (with phase 1)
- Move the generic model pieces out of `isolation` into `app.stillwater.ai.models`
  (`UseCase`, `ModelRegistry`, `ModelStore`, `ModelSetupWorker`, `AiModelsSection`) with
  isolation-specific bits (converter step) staying as a per-model "prepare" hook. Keep behaviour and
  tests; update imports.
- Registry gains use cases: `SPEAK_TO_ASSISTANT`, `TRANSCRIBE_RECORDINGS`, `READ_ALOUD`,
  `CHAT_ON_DEVICE` (+ existing `ISOLATE_PART`), each with a default model (several files allowed per
  model), sizes, nullable SHA-256, licence name + URL. Use cases that share a model share the file.
- Native convention: one JNI library per engine (`stillwater_stems`, `stillwater_whisper`,
  `stillwater_tts`, `stillwater_llama`), each with its own pinned ggml linked statically with hidden
  symbols (`-fvisibility=hidden`, export only JNI); one top-level CMakeLists including per-engine
  subdirectories.
- Settings → About → "Open-source licences": engines (BSRoformer.cpp, ggml, whisper.cpp, TTS.cpp,
  llama.cpp — MIT unless verified otherwise) and downloaded models (licence + link).

## Phase 1 — speech to text (whisper.cpp)
- whisper.cpp pinned to tag `v1.9.6` (latest on 2026-11-30), FetchContent; its own ggml.
- Models (Hugging Face `ggerganov/whisper.cpp`, MIT, ungated):
  `https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base-q5_1.bin` (≈57 MB) for
  SPEAK_TO_ASSISTANT and `…/ggml-small-q5_1.bin` (≈190 MB) for TRANSCRIBE_RECORDINGS (sizes/SHA
  nullable until verified on device).
- `WhisperEngine` (JNI): open(model, threads), `transcribe(pcm16kMono: FloatArray, language: String?,
  onSegment)` → segments with timestamps, cancel, close.
- `SpeechBackend.ON_DEVICE("On this device")`: `AiSpeech.listen` records with `recordSpeech()`,
  converts to 16 kHz float, transcribes with the SPEAK_TO_ASSISTANT model; if the model isn't ready,
  a clear error that points to Settings → AI.
- "Transcribe recordings": entry next to "Isolate a part…" in the player (AI on); a resumable worker
  (decode via `AndroidAudioCodec` at 16 kHz, chunks of 30 s with whisper's own context, progress,
  cancel, one at a time, waits while recording — same rules as isolation); output a Markdown note
  "‹title› — transcript" with `[mm:ss]` timestamps, ingested via `LocalLibrary.ingest`, linked
  `file_links(note, recording, 'transcript_of')`; shown under the recording like parts.

## Phase 2 — text to speech (TTS.cpp + Kokoro "no_espeak")
- TTS.cpp (`github.com/mmwillet/TTS.cpp`, HEAD `c04c77a` on 2026-11-30 — confirm its licence first;
  if it isn't permissive, stop that phase and record it) with its own (patched) ggml.
- Model: Kokoro GGUF "no_espeak" from `huggingface.co/mmwillet2/Kokoro_GGUF` (Apache-2.0); pick the
  file name from the repo at build time (record it in the registry).
- `KokoroEngine` (JNI): open, voices list, `synthesize(text, voice, speed)` → PCM; play through
  `AudioTrack`, sentence by sentence via `speechChunks` so speech starts quickly; stop.
- `SpeechBackend.ON_DEVICE` for output; a voice picker in the speech settings; "Read aloud" in the
  Markdown note viewer.

## Phase 3 — LLM (llama.cpp)
- llama.cpp pinned to a release tag (latest at build time), JNI `LlamaEngine`: load GGUF, chat with
  the model's Jinja template, stream tokens, stop, unload; memory guard from
  `ActivityManager.MemoryInfo` (refuse below the model's requirement with a clear message).
- Default model: Gemma 4 E2B-it QAT Q4_0 from `google/gemma-4-E2B-it-qat-q4_0-gguf` **only if it
  downloads without an account** (check the repo's API `gated` field at build time; record it);
  otherwise Qwen3.5-2B Q4_K_M (Apache-2.0, unsloth); on phones under ~6 GB RAM, Qwen3.5-0.8B.
- Provider: connection type "On this device" next to OpenAI-compatible, behind the existing provider
  interface, so chats, actions and approvals work; tool calls through llama.cpp's tool-call parsing
  for the model's template; if a model can't do tools, plain chat.

## Phase 4 — voice conversation
- With all three on device, `VoiceConversation` works hands-free with ON_DEVICE input and output
  and the on-device chat connection; push-to-talk first. Mostly settings and wiring; check the
  existing flow end to end.

## Each phase
Build (`assembleDebug`, all ABIs) → full suite + lint → docs (user guide, settings, developer
architecture, AGENTS.md, licences) → `mkdocs build --strict` → one review (most capable model) →
one fix wave → merge to `main`. Device-only checks listed in the docs for the owner.
