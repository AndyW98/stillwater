# AI Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An optional, switchable AI assistant: OpenAI-compatible connections with encrypted keys, a context-aware streaming chat panel, and an approvals-gated tool loop with one read-only action.

**Architecture:** New package `app.stillwater.ai`. A small `AiProvider` seam with one `OpenAiCompatibleProvider` (OkHttp + `okhttp-sse` + kotlinx.serialization). Keys encrypted with Tink AEAD under an Android Keystore master key. Room schema 10 holds connections, chats, messages and approvals. An agent loop runs tool calls through an `AiAction` registry and an approvals policy. Everything is gated by one `AiSettings.enabled` switch.

**Tech Stack:** Kotlin 2.4.21, Compose, Room, OkHttp 5.5.1 + okhttp-sse 5.5.1, Tink 1.24.0, mikepenz multiplatform-markdown-renderer 0.46.0, kotlinx.serialization, mockwebserver3, Robolectric.

**Spec:** `docs/superpowers/specs/2026-11-28-ai-foundation-design.md`

## Global Constraints

- Owner's rule: default to public libraries where possible; write as little code as necessary.
- Locked decisions 1–4 and the scope boundary in `AGENTS.md` unchanged; AI is owner-approved scope (GitHub #6).
- New dependencies, exactly: `com.squareup.okhttp3:okhttp-sse:5.5.1`, `com.google.crypto.tink:tink-android:1.24.0`, `com.mikepenz:multiplatform-markdown-renderer:0.46.0` and `com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0`, via `gradle/libs.versions.toml`.
- Database 9 → 10 with `AutoMigration(from = 9, to = 10)`; commit `10.json`; `MigrationTest.LATEST = 10`. Don't touch `MIGRATION_8_9`.
- AI **off by default**. Off: no AI UI composed, no AI work started, `AiClient` refuses to send. Off keeps data.
- API keys: only ciphertext on disk; never logged, never in backups (`BackupModel` unchanged), never sent to peers. `Authorization` header only when a key is set.
- Tool rounds per user message: max `8`. Default tiers: read-only actions `ALLOW`, others `ASK`.
- Provider must follow OpenAI Chat Completions and tolerate: no `[DONE]` line; tool-call arguments split across chunks; tool-call deltas without `index` (match by `id`, else treat as index 0).
- minSdk 26. `Sw.*` colours. `collectAsStateWithLifecycle()`.
- Before every commit: `./gradlew :app:testDebugUnitTest :app:lintDebug` → 0 failures, 0 lint errors (read the report files). Conventional Commits. Never edit `CHANGELOG.md` / `app/version.properties`.

## Review Focus

1. **AI switched off after being used:** no chat button anywhere, no requests even if a chat was mid-reply (it's cancelled). → Task 6 test.
2. **A wrong or unreachable server URL / bad key:** a readable error ("Couldn't reach the server", "The server rejected the API key") instead of a crash or a hang (timeouts set). → Task 3 tests.
3. **A model that answers a tool call as plain text or with a malformed JSON argument:** the loop reports "The model sent an invalid action" to the model once and carries on; never crashes. → Task 4 test.
4. **Process death during "Ask" approval:** nothing runs afterwards without a decision. → Task 4 test (session restored from DB has no pending action).
5. **Delete all AI data:** after it, the connection table, chats, approvals and keystore alias are gone, and a fresh key store works. → Task 2 test.

---

All main paths under `app/src/main/java/app/stillwater/`, tests under `app/src/test/java/app/stillwater/`.

### Task 1: Dependencies, switch and schema 10

**Files:**
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts`, `data/db/StillwaterDatabase.kt`
- Create: `ai/AiSettings.kt`, `ai/data/AiEntities.kt`, `ai/data/AiDao.kt`, `app/schemas/.../10.json`
- Test: `data/MigrationTest.kt`, `ai/AiDaoTest.kt`, `ai/AiSettingsTest.kt`

**Interfaces:**
- Produces:
  - `class AiSettings(context)` (SharedPreferences `"ai"`): `val enabled: StateFlow<Boolean>`, `fun setEnabled(on: Boolean)`.
  - Entities: `AiConnectionEntity(id: String PK, name, providerType: AiProviderType, baseUrl, model, encryptedKey: ByteArray?, canSeeImages: Boolean = false, canUseTools: Boolean = true, isDefault: Boolean, createdAt: Long)`; `AiChatEntity(id: String PK, title, connectionId: String? FK SET_NULL, systemPrompt: String? = null, createdAt, updatedAt)` (+ `AiDao.setSystemPrompt`); `AiSettings.customInstructions: StateFlow<String>` / `setCustomInstructions`; `AiMessageEntity(id: String PK, chatId FK CASCADE, role: AiRole, content: String, toolCallJson: String?, createdAt)`; `AiApprovalEntity(actionId: String PK, tier: AiTier)`.
  - Enums: `AiProviderType { OPENAI_COMPATIBLE }` (more later), `AiRole { SYSTEM, USER, ASSISTANT, TOOL }`, `AiTier { ASK, ALLOW, NEVER }`.
  - `AiDao`: connections (observe all, get, upsert, delete, `setDefault(id)` in one `@Transaction` that clears others; `deleteAndRepairDefault(id)` promotes the newest remaining), chats (observe, create, rename, delete), messages (observe by chat, insert, update content), approvals (get, set, observe all), `wipeAll()` (`@Transaction`).
  - `StillwaterDatabase.ai(): AiDao`.

- [ ] **Step 1: Failing tests:** `MigrationTest` v9 → v10 keeps existing rows, the four `ai_*` tables exist and are empty, `LATEST = 10`. `AiDaoTest`: `setDefault` leaves exactly one default; deleting the default promotes the newest; deleting a chat cascades its messages; `wipeAll` empties all four tables. `AiSettingsTest`: default `false`; toggling persists across a new instance.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement; add the four dependencies; build once to generate 10.json.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): add AI settings switch and storage`.

### Task 2: Encrypted key store and "Delete all AI data"

**Files:**
- Create: `ai/keys/AiKeyStore.kt`, `ai/AiDataWiper.kt`
- Modify: `AppContainer.kt`
- Test: `ai/AiKeyStoreTest.kt`, `ai/AiDataWiperTest.kt`

**Interfaces:**
- Produces:
  - `interface AiKeyStore { fun encrypt(plain: String, connectionId: String): ByteArray; fun decrypt(cipher: ByteArray, connectionId: String): String; fun destroy() }`.
  - `class TinkAiKeyStore(context)`: Tink `AeadConfig.register()`, `AndroidKeysetManager` with keyset prefs `"ai_keyset"`, keyset name `"ai_keys"`, master key `"android-keystore://stillwater_ai_master"`, template `AES256_GCM`; associated data = connection id bytes. `destroy()` clears the keyset prefs and deletes the Keystore alias. Verify the Tink API with `javap` on the jar before writing it.
  - `class AiDataWiper(dao, keyStore, cancelActive: () -> Unit) { suspend fun wipe() }` — cancels in-flight work, `dao.wipeAll()`, `keyStore.destroy()`.
- [ ] **Step 1: Failing tests:** `AiKeyStoreTest` — if Robolectric can't host the Android Keystore, test `TinkAiKeyStore`'s logic through an injectable `Aead` built from an in-memory keyset (`KeysetHandle.generateNew`) and record "Keystore verified on device only" in `docs/developer/testing.md`: round trip; ciphertext ≠ plaintext bytes; decrypt with another connection id fails. `AiDataWiperTest`: wipe cancels (callback called), empties tables, calls `destroy()`; a new store encrypts afterwards (Review Focus 5).
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement; wire in `AppContainer` (`aiKeyStore`, `aiDataWiper`).
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): encrypt API keys at rest`.

### Task 3: OpenAI-compatible provider

**Files:**
- Create: `ai/provider/AiProvider.kt`, `ai/provider/OpenAiCompatibleProvider.kt`, `ai/provider/ChatCompletionsJson.kt`
- Test: `ai/provider/OpenAiCompatibleProviderTest.kt` (mockwebserver3), test resources `app/src/test/resources/ai/` (recorded SSE streams)

**Interfaces:**
- Produces:
  - `data class AiMessage(val role: AiRole, val text: String, val images: List<ByteArray> = emptyList() /* JPEG */, val toolCalls: List<AiToolCall> = emptyList(), val toolCallId: String? = null)`.
  - `data class AiToolCall(val id: String, val name: String, val argumentsJson: String)`; `data class AiToolSpec(val name: String, val description: String, val parametersJsonSchema: String)`.
  - `data class AiRequest(val model: String, val messages: List<AiMessage>, val tools: List<AiToolSpec> = emptyList())`.
  - `sealed interface AiEvent { data class Text(val delta: String); data class ToolCalls(val calls: List<AiToolCall>); data object Done; data class Failed(val message: String) }`.
  - `interface AiProvider { suspend fun listModels(): List<String>; fun chat(request: AiRequest): Flow<AiEvent> }`.
  - `class OpenAiCompatibleProvider(http: OkHttpClient, baseUrl: String, apiKey: () -> String?)`: `GET {base}/models` → `data[].id`; `POST {base}/chat/completions` with `stream: true`, images as `image_url` data URLs (`data:image/jpeg;base64,…`), tools as `type: function`; SSE via `okhttp-sse` `EventSources`; read timeout 120 s, connect 10 s. Error texts: unreachable → `"Couldn't reach the server"`; 401/403 → `"The server rejected the API key"`; 404 on model → `"The server doesn't have this model"`; other → `"The server returned an error (<code>)"`.
- [ ] **Step 1: Failing tests:** model list parsed; a recorded text stream yields concatenated `Text` deltas then `Done`; a stream **without** `[DONE]` still ends with `Done`; tool-call arguments split across 3 chunks assemble into one `AiToolCall`; a delta without `index` is handled; image part serialized as a data URL; `Authorization: Bearer k` only when a key is set; 401 → the key message; closed port → the unreachable message (Review Focus 2).
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement (check `okhttp-sse` 5.5.1 API with `javap`).
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): talk to OpenAI-compatible servers`.

### Task 4: Agent loop, approvals and the first action

**Files:**
- Create: `ai/actions/AiAction.kt`, `ai/actions/SearchLibraryAction.kt`, `ai/agent/AiApprovals.kt`, `ai/agent/AiAgent.kt`, `ai/agent/ChatSession.kt`
- Modify: `AppContainer.kt`
- Test: `ai/agent/AiAgentTest.kt`, `ai/actions/SearchLibraryActionTest.kt`, `ai/agent/ChatSessionTest.kt`

**Interfaces:**
- Consumes: Task 1 DAO, Task 3 provider types.
- Produces:
  - `interface AiAction { val id: String; val description: String; val parametersJsonSchema: String; val readOnly: Boolean; suspend fun run(argumentsJson: String): String }`; `class AiActionRegistry(actions: List<AiAction>)`.
  - `class AiApprovals(dao)`: `suspend fun tierFor(action: AiAction): AiTier` (stored, else `ALLOW` if `readOnly` else `ASK`); `suspend fun alwaysAllow(actionId)`.
  - `SearchLibraryAction(library: LocalLibrary)`: id `search_library`, args `{query: string, kind?: "VIDEO"|"PDF"|"OTHER"}`, returns up to 20 lines `"<id> · <kind> · <title>"` from this device's library only, `"No matches"` otherwise.
  - `class AiAgent(registry, approvals, maxRounds = 8)`: `fun run(provider, model, history: List<AiMessage>, toolsEnabled: Boolean, decide: suspend (AiAction, String) -> Decision): Flow<AgentEvent>` where `Decision { ALLOW_ONCE, ALWAYS_ALLOW, DENY }` and `AgentEvent { Text(delta), ActionStarted(id), ActionResult(id, text), NeedsApproval(action, argsJson), Done, Failed(message) }`. `NEVER` actions are not offered as tools. Unknown tool or invalid JSON → a tool result `"The model sent an invalid action"` and continue (Review Focus 3). After 8 rounds → `Failed("Stopped after 8 steps")`.
  - `class ChatSession(chatId, dao, agent, clientFactory)`: activity-scoped holder; persists user/assistant/tool messages; `send(text, images)`, `stop()`, `pendingApproval: StateFlow<…?>`, `resolve(decision)`; on restore from DB a partial assistant message is marked `"(Stopped)"` and no approval is pending (Review Focus 4).
  - `AiClient` gate: building a provider throws/returns null when `AiSettings.enabled` is false; `ChatSession` cancels in-flight work when the switch turns off.
- [ ] **Step 1: Failing tests:** fake provider scripts — ALLOW tier runs `search_library` and continues to a text answer; ASK emits `NeedsApproval` and waits; DENY sends a refusal result; NEVER omits the tool from the request; ALWAYS_ALLOW persists `ALLOW`; 9th round → stopped; malformed args → invalid-action result; switch off mid-stream cancels and no further provider call happens. `SearchLibraryActionTest` on `TestLibrary`. `ChatSessionTest` restore case.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): run AI actions behind approvals`.

### Task 5: Settings → AI

**Files:**
- Create: `ui/settings/AiSection.kt`, `ui/settings/AiConnectionSheet.kt`, `ui/settings/AiApprovalsScreen.kt` (or a sub-section)
- Modify: `ui/settings/SettingsScreen.kt`, `ui/AppViewModel.kt` (or a small `AiSettingsViewModel`)
- Test: `ui/AiSettingsViewModelTest.kt`

**Interfaces:**
- Produces UI behaviour (copy pinned):
  - Switch "AI assistant" with subtitle "Off: no AI features anywhere in the app." When turning off: dialog "Turn off the AI assistant?" with "Turn off" and a checkbox "Also delete all AI data".
  - When on: connections list ("Add connection"), each with name, model, "Default" badge; sheet fields Name, Server URL, API key (optional, write-only: "Key saved · Replace · Remove"), Model (picker from `listModels()` + free text), "Can see images", "Can use tools", "Make default"; **Test connection** → "Connected · replied in 1.2 s" or the provider error text.
  - "Approvals" → list of registered actions with ASK/ALLOW/NEVER.
  - "Delete all AI data" (destructive confirm).
  - "Custom instructions" multi-line field (applies to every chat).
  - Privacy note: "Messages, and the file details or pages you attach, are sent to the server you configure."
- [ ] **Step 1: Failing tests** (`AiSettingsViewModelTest`): saving a connection stores ciphertext (not the key) and makes the first connection default; test-connection success/failure states; turning off with "delete" checked calls the wiper; with it unchecked keeps rows.
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement with `Sw.*`; render via `scripts/render-screens.sh` if Settings is in the fixtures and look at it.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): configure AI connections in Settings`.

### Task 6: Chat panel

**Files:**
- Create: `ui/ai/ChatPanel.kt`, `ui/ai/ChatViewModel.kt`, `ai/agent/AiContext.kt`
- Modify: `ui/shell/AppShell.kt` (top-bar action + sheet host), `ui/player/PlayerScreen.kt`, `ui/reader/PdfReaderScreen.kt` (current page provider)
- Test: `ui/ai/ChatViewModelTest.kt`, `ai/agent/AiContextTest.kt`, `ui/AppViewModelTest.kt`

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces:
  - `AiContext.systemMessage(builtIn: String, customInstructions: String, chatPrompt: String?): String` — joins the three parts in that order with a precedence line; empty parts skipped.
  - Chat panel menu "Chat instructions" edits `ai_chats.systemPrompt`.
  - `ChatExport.toMarkdown(chat, messages, connectionName: String?, model: String?, customInstructions: String?): String` (pure); panel menu **Export** → "Save to…" (`ActivityResultContracts.CreateDocument("text/markdown")`, default name `<chat title>.md`) or "Share" (`ACTION_SEND`, `text/markdown`); checkbox "Include custom instructions" (off by default). Never includes keys.
  - `AiContext.describe(item: FileDetail?, tags: List<String>, deviceName: String): String` — system note listing title, kind, duration or page count, folder, tags, device ("This device" / peer name). Never file bytes.
  - PDF page attach: `PdfReaderViewModel` exposes `suspend fun renderForAi(page: Int, maxEdge: Int = 1024): ByteArray?` (JPEG) reusing its open document; attached only if the connection `canSeeImages`; removable chip "Attached: page N".
  - Panel: side sheet (expanded width) / bottom sheet (compact); chat list ("New chat", history, delete), streamed Markdown replies (mikepenz m3, `Sw.*` colours), Stop, approval card (Allow once / Always allow / Deny), inline errors with Retry, connection switcher.
  - Chat button (`Icons` "AutoAwesome" or similar existing icon) in library, player and reader top bars **only when `AiSettings.enabled`**.
- [ ] **Step 1: Failing tests:** `ChatExportTest`: a chat with instructions, a user message with an attached page, an action call + result and an assistant reply exports to Markdown containing the title, model, "[page 4 attached]", the action line, and no key; custom instructions appear only when requested. `AiContextTest` for a local video, a peer PDF, an untagged OTHER; `ChatViewModelTest`: sending streams text into the last message; Stop cancels; attach chip only when `canSeeImages`; `AppViewModelTest`/compose check that with AI off the chat action isn't present and turning AI off cancels a streaming reply (Review Focus 1).
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement; render the library with AI on in `ShellRenderTest` fixtures and look at it.
- [ ] **Step 4:** Full suite + lint → PASS.
- [ ] **Step 5:** Commit `feat(ai): chat with the assistant about what you're viewing`.

### Task 7: Docs and guidance

**Files:**
- Modify: `AGENTS.md` ("Where things live": `ai/`; scope: AI features owner-approved in #6, always behind the switch; gotcha: keys only via `AiKeyStore`), `docs/developer/architecture.md`, `docs/developer/decisions.md` (option A, library choices, AI excluded from backups/peers, off by default), `docs/developer/testing.md`, `docs/user-guide/settings.md`, `mkdocs.yml`, `README.md` (one line)
- Create: `docs/user-guide/ai-assistant.md` (local servers, setup, privacy, approvals, off switch, delete data)
- Update: `docs/assets/screens/` if a refreshed screen shows the chat button

- [ ] **Step 1:** Write the docs.
- [ ] **Step 2:** `mkdocs build --strict` → passes.
- [ ] **Step 3:** Commit `docs: describe the AI assistant`.

---

## Device-only checks (report to the owner)

- The owner's local server end to end (streaming, tool calls, images), Android Keystore behaviour, sheet layout on phone and tablet.
