# Handoff: on-device AI (isolation shipped; speech and LLM in progress) — 2026-11-30

For whoever continues (Codex or Claude). Everything you need is in the repo and the GitHub issues
listed below; the controller's private work log isn't committed, so this file carries its state.

## Where things stand

- **Branch:** `feat/part-isolation` carries all current work. The owner asked to fast-forward
  `main` after the remaining issues are complete so the release workflow builds an APK.
- **Shipped to `main`:** "Isolate your part" end to end (MVSep Mega 53 Stems, public MIT checkpoint
  downloaded from GitHub and converted to a q8_0 GGUF on the phone by our C++ converter — byte-identical
  to BSRoformer.cpp's Python converter on the real file; BSRoformer.cpp + ggml via NDK; worker,
  player entry, Settings use case), its final-review fix wave, and the legacy-compatibility removal
  (peer protocol v2, backups write one `files` list). Releases 1.13–1.15 built on CI with the NDK;
  the compat change ships as 2.0.0.
- **Phase 0+1 — model groundwork and Whisper speech to text (#39):** implemented in commits from
  `29fff1a` onward. The review pass took the shared audio-code split from `wip/on-device-speech`,
  pinned both public Whisper downloads by revision, byte count and SHA-256, and made model loading
  release the engine even if cancellation happens during the blocking open. Shipped in v2.1.1.
  Phone verification remains open.
- **Phase 2 — Kokoro read aloud (#40):** TTS.cpp is MIT at `c04c77a`. Its pinned ggml fork is
  isolated in the Kokoro JNI library and does not include eSpeak. The default 206,432,608-byte
  Kokoro Q8 GGUF is public and ships with built-in English phonemization. Chat and Markdown note
  playback, the voice picker, and the native build still need a phone check.
- **Phase 3 — on-device LLM (#35):** committed on `feat/part-isolation` (from the
  `wip/part-isolation-local-chat` snapshot plus one review pass). It adds the "On this device"
  connection, the llama.cpp v1.1.0 JNI bridge, a RAM guard with a message naming needed and free
  memory, and the existing approval flow for local library actions (tool calls only when the
  model's template supports them). The review kept the model loaded between replies
  (`LocalChatModel`) and frees it 15 s after the chat closes or the app is backgrounded, at once
  when AI turns off. Google Gemma 4 E2B QAT Q4_0 (ungated) and compact Qwen3.5 0.8B Q4_K_M are
  pinned by revision, size and SHA-256. armv7 disables the llamafile kernels (FP16 NEON).
  **Native build not re-verified in the review session:** that container's proxy refused GitHub
  source downloads (codeload.github.com, HTTP 403), so the Kokoro and llama ExternalProjects
  couldn't fetch and `assembleDebug` stopped there. The snapshot had linked arm64-v8a and
  armeabi-v7a, but the review's JNI change (separate load/chat, `nativeLoad`/`nativeReset`) and
  x86_64 are uncompiled: run `./gradlew :app:assembleDebug` and check every APK contains the four
  `libstillwater_*.so` libraries with JNI-only exports before merging. No inference ran on a phone.
- **Not started:** Phase 4 voice conversation (#41), tabbed Settings (#42), single-file
  compressed backups (#37).

## Read these

- Roadmap and owner decisions: `docs/superpowers/specs/2026-11-30-on-device-speech-and-llm-roadmap.md`
- Phases plan (exact versions, URLs, use cases): `docs/superpowers/plans/2026-11-30-on-device-speech-and-llm.md`
- Isolation design and plans: `docs/superpowers/specs/2026-11-30-part-isolation-design.md`,
  `docs/superpowers/plans/2026-11-30-part-isolation-iteration-{1,2}.md`, benchmarks in
  `scripts/separation-spike/README.md`, engine patches in `app/src/main/cpp/bsroformer/PATCHES.md`.
- `AGENTS.md` (conventions, gotchas, native build), `docs/developer/building.md` (NDK 30.0.16248370,
  CMake 3.31.6).

## Owner direction (standing)

- Build features fully and fix on the device afterwards; no more benchmarks or per-task review
  loops. Keep `./gradlew :app:testDebugUnitTest :app:lintDebug` green (release CI runs it). One
  review per phase, one fix wave, then merge to `main`.
- Push after every commit. The owner asked to merge the remaining work together at the end.
- Default models: public downloads with no account, sign-up or gated terms; never self-hosted.
  Nothing leaves the phone. Everything behind the AI master switch (off by default).
- Text to speech: TTS.cpp with Kokoro "no_espeak" (no GPL espeak-ng). LLM default: Gemma 4 E2B
  (QAT Q4_0, Google's repo) only if ungated, else Qwen3.5-2B; Qwen3.5-0.8B on phones under ~6 GB RAM.
- Backward compatibility with older installs isn't needed while the owner is the only user — but
  keep Room migrations (the installed database needs them).

## Rulings made by the controller (check them; each says what it costs if wrong)

1. R1–R6 (isolation iteration 1): cancellation test lives with the worker; codec/separator
   overridable on the container for tests; full suite before every commit; work-folder name includes
   the separator's identity (and, after the fix wave, the model file); per-chunk `ensureActive`;
   a vacuous AI-off test was promoted to a required fix.
2. R7: `GgufStemSeparator` runs one model window per 22 s segment (engine patch 5) instead of the
   model's two-window default — halves the work; seams handled by our crossfade.
3. R8: compat removal — peer protocol v2 without `/api/v1/videos/*`; backups write only `files` but
   still READ old backups' `videos` list (owner's data).
4. R9: the isolation fix wave was merged without a scoped re-review (owner direction); it carried
   its own tests (626 green ×4).

## Known gaps (device-only; owner to check)

Real separation speed, memory and heat on the Fold; that the single-stem load (patch 6) sounds the
same as the full model; set-up download resume and on-phone conversion; notifications; a recording
started mid-job pauses separation; arm64 phones without dot-product (pre-2018) may crash at load; a
malformed custom `.gguf` can abort the process (upstream asserts). Whisper/Kokoro/LLM native code has
never run on a device either.
