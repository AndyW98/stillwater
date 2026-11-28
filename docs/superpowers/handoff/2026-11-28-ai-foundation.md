# Handoff: AI foundation (plan in progress)

Branch `feat/ai-foundation`. Spec: `docs/superpowers/specs/2026-11-28-ai-foundation-design.md`. Plan: `docs/superpowers/plans/2026-11-28-ai-foundation.md` (7 tasks).

## Status

- Task 1 (switch, schema 10): done, reviewed.
- Task 2 (encrypted key store, Tink, encrypted-only keyset): done, reviewed after 2 fix rounds.
- Task 3 (OpenAI-compatible provider): done; one fix (fc048d2, lossless stream buffer) was **awaiting its re-review** when work stopped. Re-check: `.buffer(Channel.UNLIMITED)` on the chat flow + the 500-delta slow-collector test.
- Tasks 4–7: not started.

## Notes the next tasks must apply

### Task 4


1. `AppContainer.cancelActiveAi` is a placeholder the `AiDataWiper` (Task 2) calls on "Delete all AI data". Wire it so it cancels every in-flight chat/agent request (and the switch turning off must do the same).

### Task 5


1. `AiDao.upsertConnection` currently uses `OnConflictStrategy.REPLACE`, which deletes and re-inserts the row; because `ai_chats.connectionId` is `ON DELETE SET NULL`, editing a connection silently unlinks its chats. Change it to Room `@Upsert` (or insert-IGNORE + update) and add a test: create a chat on a connection, save an edited copy of that connection, assert the chat's `connectionId` is unchanged.
2. `AiConnectionEntity` has no `equals`/`hashCode` (it holds a `ByteArray`). Either give it equals/hashCode using `contentEquals`/`contentHashCode` for the key, or map it to a UI model without the key before it reaches Compose/Flow diffing.
3. Key store recovery (from Task 2 review): if encrypting a key fails because the stored keyset can no longer be decrypted (Keystore master key lost), show "Saved keys can no longer be read on this device. Re-enter your API keys." and offer "Reset saved keys" which destroys only the key material (AiKeyStore.destroy()) and clears every connection's encryptedKey, keeping chats.
4. AiKeyStore can throw IllegalStateException (prefs commit failed) as well as GeneralSecurityException; catch both when saving/using keys and show a readable error.
5. Validate the Server URL field before saving/testing (must parse as http(s) URL); the provider throws IllegalArgumentException on a malformed base URL.

## Full progress log (rulings, deferred minor findings)

    # SDD ledger — plan: docs/superpowers/plans/2026-11-28-ai-foundation.md
    
    Spec: docs/superpowers/specs/2026-11-28-ai-foundation-design.md
    Branch: feat/ai-foundation (from main d6aef69). Plan commit: 96ba4b2.
    Ruling: execute on the feature branch without a worktree, pushing after each reviewed task — container is ephemeral and the branch is dedicated — cost if wrong: none.
    Ruling: owner said "implement" without naming the local server; build to the Chat Completions spec plus the three tolerated quirks in Global Constraints; real-server behaviour is a device check — cost if wrong: a follow-up fix for that server's quirk.
    Ruling: execution method = subagent-driven (owner's stated preference "step by step" for the previous plans; "implement" taken as plan approval) — cost if wrong: owner can redirect.
    Baseline: main's last full check (d9a5c6f, merged) was 241 tests / 0 failures / 0 lint errors; d6aef69 adds only a release chore. Task 1's implementer runs the full suite before its first commit.
    
    ## Pre-flight scan
    
    | Tasks | Shared file/interface | Produced vs consumed | Finding |
    |---|---|---|---|
    | 1→2 | AiDao.wipeAll | 2's wiper calls it | consistent |
    | 1→4 | AiDao messages/approvals, enums | 4's ChatSession/AiApprovals | consistent |
    | 1→5,6 | AiSettings.enabled | gates UI | consistent |
    | 2→5 | AiKeyStore.encrypt/decrypt | 5 saves ciphertext | consistent |
    | 3→4 | AiProvider/AiRequest/AiEvent/AiMessage | 4 consumes | consistent |
    | 3→5 | listModels, error texts | 5's test connection | consistent |
    | 4→6 | ChatSession, AgentEvent, Decision | 6 UI | consistent |
    | 4→5 | AiActionRegistry for approvals list | 5 lists actions | consistent |
    | 4 "AiClient gate" | not defined in Task 1–3 | 4 introduces `AiClient` (provider factory gated by the switch) | R1 |
    | 6 PDF page render | PdfReaderViewModel.renderForAi | existing reader | consistent |
    | each task self | tests vs code | agree | ok |
    
    - R1: `AiClient` (Task 4) = small factory `fun provider(connection): AiProvider?` that returns null when AI is off and decrypts the key lazily via AiKeyStore — first defined in Task 4 — cost: none.
    
    ## Progress
    Task 1: dispatched (base 96ba4b2)
    Owner addition: custom instructions (global) + per-chat system prompt; folded into Task 1 (schema/settings, sent to running implementer), Task 5 (Settings field), Task 6 (panel + systemMessage). Spec+plan updated.
    Owner addition: conversation export (Markdown; Save to… / Share) folded into Task 6. Spec+plan updated (commit after 8a9c687).
    Owner request: WIP snapshot of in-progress Task 1 pushed to wip/ai-foundation-step1 (97c33ac) without touching the working tree.
    Task 1: implementer DONE 6ae5219 (254 tests, 0 lint errors); review dispatched
    Task 1: complete (commits a7e28ab..6ae5219, review clean)
    Task 1: minor (→ carry to Task 5, load-bearing for editing connections): AiDao.upsertConnection uses REPLACE → delete+insert nulls ai_chats.connectionId (SET_NULL). Switch to @Upsert; test that editing a connection keeps its chats linked.
    Task 1: minor (→ carry to Task 5): AiConnectionEntity lacks equals/hashCode (ByteArray) — add contentEquals-based equals or map to a UI model without the key.
    Task 1: minor (deferred): hand-written copy() omits id/createdAt; @Transaction on single-statement setDefault redundant.
    Task 1: minor (deferred): JetBrains Compose multiplatform artifacts arrive transitively with the markdown renderer — check APK size / duplicate classes at final review (./gradlew :app:dependencies).
    Task 2: dispatched (base 6ae5219)
    Task 2: implementer DONE_WITH_CONCERNS a66118b (259 tests, 0 lint)
      Carry to Task 4: AppContainer.cancelActiveAi placeholder var must be wired by ChatSession/agent so Delete-all cancels in-flight work.
    Task 2 review (opus): Needs fixes — Critical 1: Tink AndroidKeysetManager fails open (writes cleartext keyset) when Keystore unusable; Important 2: real key-material code (keystoreAead, clearKeystoreMaterial) untested.
    Task 2: minor (→ Task 5): after master key loss, encrypt keeps failing until full wipe — reset only key material and surface it in connection UI.
    Task 2: minor (deferred): encrypt/destroy race (harmless); deleteKey failure unlogged; cancelActiveAi public var (wired in Task 4); add @VisibleForTesting to internal ctor.
    Task 2: fix round 1/5 (Important 2 + VisibleForTesting addressed; Critical 1 narrowed to 1 open: cleartext keyset left by write-then-clear window is silently accepted later; commits a66118b..7b845d5)
    Task 2: fix round 2/5 implemented (1db9d59: AndroidKeysetManager dropped; encrypted-only keyset; 264 tests); re-review dispatched
    Task 2: fix round 2/5 (1 addressed, 0 open — encrypted-only keyset; commits 7b845d5..1db9d59)
    Task 2: complete (commits 6ae5219..1db9d59, review clean after 2 fix rounds)
    Task 2: minor (→ Task 5): AiKeyStore prefs commit failure throws IllegalStateException (not GeneralSecurityException) — UI must catch both.
    Task 2: minor (deferred): hex keyset from pre-fix dev builds fails closed until Delete all AI data (unreleased only).
    Task 3: dispatched (base 1db9d59)
    Task 3: implementer DONE 1c3e2d8 (274 tests, 0 lint); review dispatched
    Task 3 review (sonnet): Needs fixes — Important 1: callbackFlow default 64 buffer + trySend drops deltas and the terminal Done/Failed under a slow collector.
      ⚠️ checked: okhttp-sse in libs.versions.toml (Task 1); AppContainer.http has no logging interceptor — no key leak via newBuilder().
    Task 3: minor (deferred): in-stream server error.message shown verbatim (may echo a masked key) — use fixed text.
    Task 3: minor (deferred): listModels execute() not cancelled with the coroutine.
    Task 3: minor (→ Task 5): malformed base URL / bad tool schema throw IllegalArgumentException outside Failed — Settings must validate URL.
    Task 3: minor (deferred): 200 with wrong content-type and mid-stream failures read as "Couldn't reach the server"; no tests for cancellation / html 200 / in-stream error; tool name appended per chunk.
