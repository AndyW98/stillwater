# On-device speech and language models (roadmap draft)

**Status:** roadmap; owner decisions recorded below; each phase gets its own design and plan when it starts.
Follows the part-isolation work (#34) and uses the same frame: **use cases with a default model,
downloaded with one tap, from public sources needing no account; optional "Customise models ›"
(a file from this device, later a Hugging Face model, #36); everything runs on the phone; all
behind the AI master switch (off by default).** Related: #35 (local LLMs), #36 (model manager).

## What the owner asked for (2026-11-30)

On-device speech to text, text to speech and an LLM, "configured similarly to the audio isolation".
Named models: **Whisper** (speech to text), **Kokoro** (text to speech), **Gemma 3n E2B** (LLM;
later broadened to "the best low-power open-weight model for most Android phones").

## Research (2026-11-30; verify versions before building)

| Need | Engine | Model and default | Licence | Gated? |
|---|---|---|---|---|
| Speech to text | [whisper.cpp](https://github.com/ggml-org/whisper.cpp) (ggml) | Whisper ggml files on Hugging Face (`ggerganov/whisper.cpp`); e.g. base q5_1 ≈ 57 MB, small q5_1 ≈ 190 MB ([sizes](https://huggingface.co/ggerganov/whisper.cpp/blob/main/README.md)) | MIT (code and converted models) | No |
| Text to speech | [TTS.cpp](https://github.com/mmwillet/TTS.cpp) (ggml) | Kokoro GGUF "no_espeak" variant ([mmwillet2/Kokoro_GGUF](https://huggingface.co/mmwillet2/Kokoro_GGUF)) with built-in phonemisation | Kokoro-82M Apache-2.0; TTS.cpp licence to confirm | No (to confirm) |
| Text to speech (alt.) | [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (ONNX Runtime; official AAR ~50 MB) | Kokoro ONNX + espeak-ng | **espeak-ng is GPL-3.0**, statically linked ([report](https://github.com/muxable/rtchat/issues/1502), [Kokoro issue](https://github.com/hexgrad/kokoro/issues/247)) | No |
| LLM | [llama.cpp](https://github.com/ggml-org/llama.cpp) (ggml) | Gemma 3n E2B instruct GGUF ([ggml-org](https://huggingface.co/ggml-org/gemma-3n-E2B-it-GGUF), [unsloth](https://huggingface.co/unsloth/gemma-3n-E2B-it-GGUF), [bartowski](https://huggingface.co/bartowski/google_gemma-3n-E2B-it-GGUF)) | Gemma Terms of Use | Google's own repos are gated; whether the community GGUF repos are gated is **unverified** |

Notes:
- ggml-based engines (whisper.cpp, llama.cpp, TTS.cpp, BSRoformer.cpp) fit the native setup the
  isolation work adds. Each pins its own ggml (TTS.cpp even patches it), so **each engine gets its
  own JNI library with ggml linked statically and its symbols kept private**, rather than one
  shared ggml.
- Speech goes through Whisper rather than the LLM's own audio input (Gemma 3n's wasn't supported
  in llama.cpp GGUFs; revisit for whichever model is chosen).

## Owner decisions (2026-11-30)

1. **Text to speech: TTS.cpp** with Kokoro's "no_espeak" GGUF (no GPL code).
2. **The four use cases below are right.**
3. **LLM: the best open-weight, low-power model for most Android phones** (not necessarily Gemma
   3n), still ungated and permissively licensed.

## LLM choice (research 2026-11-30; verify at phase 3)

| Model | Licence | Size (4-bit GGUF) | Notes |
|---|---|---|---|
| **Gemma 4 E2B-it** | Apache 2.0 (per Google's model cards) | Google publishes an official QAT Q4_0 GGUF ([google/gemma-4-E2B-it-qat-q4_0-gguf](https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf)); about 1.5 GB reported | Successor to Gemma 3n; image input via a separate projector file; llama.cpp command on the card. Whether Google's repo is gated is **unverified**. |
| **Qwen3.5-2B** | Apache 2.0 | about 1.1–1.2 GB (community Q4_K_M; [unsloth](https://huggingface.co/unsloth/Qwen3.5-2B-GGUF)) | March 2026; multimodal; native XML tool-call format (llama.cpp with `--jinja`). |
| **Qwen3.5-0.8B** | Apache 2.0 | about 1 GB of RAM reported | For low-memory phones. |
| Phi-4-mini (3.8B) | MIT | larger | Strong tool use, but too big for "most" phones. |
| Llama 3.2 1B/3B | Llama licence, gated upstream | — | Ruled out (gated). |
| LFM2.5/LFM3 | LFM Open License (not OSI) | — | Ruled out (licence). |

**Recommendation:** default to **Gemma 4 E2B-it (QAT Q4_0, from Google's own repository)** if it
downloads without an account; otherwise **Qwen3.5-2B (Q4_K_M)**. On phones with under ~6 GB of
RAM, default to **Qwen3.5-0.8B** instead. Customise › can switch between them. Pick the tool-calling
path per model (Gemma's and Qwen's chat templates through llama.cpp's Jinja support); fall back to
plain chat if tool calls aren't reliable on the phone.

## Proposed use cases (each with a default model, like "Isolate your part")

- **Speak to the assistant** (Whisper base): the mic button in the chat transcribes on the phone.
  Replaces the server-based speech input for people without a server (`SpeechBackend` gains
  `ON_DEVICE`).
- **Transcribe recordings** (Whisper small): a recording or video gets a transcript as a Markdown
  note linked to it (`file_links` relation `transcript_of`), searchable, editable as a note version.
- **Read aloud** (Kokoro): assistant replies (`SpeechBackend.ON_DEVICE` output) and Markdown notes.
- **Chat on this device** (Gemma 4 E2B or Qwen3.5, see "LLM choice"): an "On this device" connection type next to
  OpenAI-compatible, behind the existing provider layer, so chats, actions and approvals work
  unchanged (#35). Tool calling only if the model handles it reliably; otherwise plain chat.

## Phases (after the isolation work is merged to main)

0. **Shared groundwork.**
   - Generalise the isolation work's use-case/model store into an app-wide **model manager**:
     several use cases, each with a default; one download/verify/convert pipeline; Customise ›.
   - Settings → AI lists all use cases with sizes.
   - Native build conventions: one JNI library per engine, private ggml, Release flags, ABI rules.
   - Licence notices screen (Settings → About) for bundled engines and downloaded models.
1. **Speech to text (Whisper).** whisper.cpp JNI; "Speak to the assistant" in the chat; then
   "Transcribe recordings" as a background job reusing the isolation job's decode/resume
   machinery (Whisper needs 16 kHz mono, which the existing decoder already produces).
2. **Text to speech (Kokoro).** TTS.cpp (or sherpa-onnx per decision 1) JNI; voices picker;
   "read replies aloud" and "read this note"; streams sentence by sentence so speech starts fast.
3. **LLM (Gemma 4 E2B / Qwen3.5).** llama.cpp JNI; "Chat on this device" provider; model loaded only while
   a chat is open; streaming tokens; stop; memory guard (refuse to load on phones without enough
   RAM, with a clear message).
4. **Voice conversation.** Whisper → LLM → Kokoro hands-free mode in the chat (push-to-talk
   first; voice activity detection later).
5. **Later:** Hugging Face browser in Customise › (#36); the LLM's image input (Gemma 4 and
   Qwen3.5 are multimodal); more Whisper languages and Kokoro voices.

## Constraints carried over

Locked decisions 1–4; AI master switch, default off; nothing leaves the device; no gated or
account-requiring default downloads; models outside the library, peers and backups; device-only
behaviour (speed, memory, audio quality) checked on the owner's phone; builds keep the test suite
green for the release workflow.
