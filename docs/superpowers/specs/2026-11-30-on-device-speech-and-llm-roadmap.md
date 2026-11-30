# On-device speech and language models (roadmap draft)

**Status:** roadmap for the owner's review; each phase gets its own design and plan when it starts.
Follows the part-isolation work (#34) and uses the same frame: **use cases with a default model,
downloaded with one tap, from public sources needing no account; optional "Customise models ›"
(a file from this device, later a Hugging Face model, #36); everything runs on the phone; all
behind the AI master switch (off by default).** Related: #35 (local LLMs), #36 (model manager).

## What the owner asked for (2026-11-30)

On-device speech to text, text to speech and an LLM, "configured similarly to the audio isolation".
Named models: **Whisper** (speech to text), **Kokoro** (text to speech), **Gemma 3n E2B** (LLM).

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
- Gemma 3n's audio input is not supported by llama.cpp's GGUF yet (per the ggml-org card), so
  speech goes through Whisper, not the LLM.

## Owner decisions needed

1. **Kokoro's phonemiser.** The ggml route (TTS.cpp, "no_espeak") avoids GPL code but is less
   proven. The sherpa-onnx route is mature but links espeak-ng (GPL-3.0); shipping the APK
   publicly would then carry GPL obligations for the app. Recommendation: TTS.cpp no-espeak first.
2. **If the Gemma 3n GGUF downloads turn out to be gated** (account + accepting terms), the
   "average user" rule says it can't be the default. Fallback: an ungated, permissively licensed
   small model chosen at that phase (candidates to check then, none verified here).
3. **What the voice features are for.** Proposed use cases below; confirm or change.

## Proposed use cases (each with a default model, like "Isolate your part")

- **Speak to the assistant** (Whisper base): the mic button in the chat transcribes on the phone.
  Replaces the server-based speech input for people without a server (`SpeechBackend` gains
  `ON_DEVICE`).
- **Transcribe recordings** (Whisper small): a recording or video gets a transcript as a Markdown
  note linked to it (`file_links` relation `transcript_of`), searchable, editable as a note version.
- **Read aloud** (Kokoro): assistant replies (`SpeechBackend.ON_DEVICE` output) and Markdown notes.
- **Chat on this device** (Gemma 3n E2B): an "On this device" connection type next to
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
3. **LLM (Gemma 3n E2B).** llama.cpp JNI; "Chat on this device" provider; model loaded only while
   a chat is open; streaming tokens; stop; memory guard (refuse to load on phones without enough
   RAM, with a clear message).
4. **Voice conversation.** Whisper → Gemma → Kokoro hands-free mode in the chat (push-to-talk
   first; voice activity detection later).
5. **Later:** Hugging Face browser in Customise › (#36); Gemma 3n audio/image input once llama.cpp
   supports it; more Whisper languages and Kokoro voices.

## Constraints carried over

Locked decisions 1–4; AI master switch, default off; nothing leaves the device; no gated or
account-requiring default downloads; models outside the library, peers and backups; device-only
behaviour (speed, memory, audio quality) checked on the owner's phone; builds keep the test suite
green for the release workflow.
