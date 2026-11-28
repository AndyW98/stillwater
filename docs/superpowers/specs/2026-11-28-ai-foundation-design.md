# AI foundation (design)

Sub-project 1 of the AI integration epic (GitHub #6, this sub-project #8).

## Intent

The owner wants an optional AI assistant inside Stillwater: chat about what they're viewing, and
later (sub-projects 2–7) act on the library, watch videos together, work with images, edit text,
run code in a sandbox and write plugins. This sub-project builds the base the rest stand on:
settings, connections to models, encrypted keys, a chat panel, the approvals system and a
provider layer. Local network models come first; cloud providers (ChatGPT, Claude, OpenRouter)
must fit in later without rework.

**Owner's standing rule:** default to public libraries wherever one fits; write as little code as
necessary.

## Goals

1. **One switch** (Settings → AI) turns every AI feature on or off.
2. **Connections** to OpenAI-compatible servers (local LAN servers first), with a model picker.
3. **API keys encrypted at rest** using an Android Keystore-backed key.
4. **A chat panel** reachable from every screen, aware of the open file, with streamed replies,
   saved locally.
5. **Approvals** with three tiers per action, like Claude Code, and one real read-only action
   ("search my library") so the whole tool loop is exercised.
6. **A provider layer** where ChatGPT, Claude and OpenRouter can be added as provider types later.

## Non-goals (later sub-projects)

Library-changing actions (#9), video frames/vision in the player (#10), images (#11), text
editing (#12), sandbox and code execution (#13), plugins (#14). Cloud provider types themselves
(only the seam is built). Voice. Sharing chats or AI settings with other devices.

## Anti-goals

- With AI **off**, any trace of AI in the UI, any AI background work, or any network call to a
  model endpoint.
- An API key readable in plain text anywhere on disk, in logs, in backups, in crash reports, or
  sent to a peer.
- The AI performing any action the approvals system didn't allow.
- AI data mixed into the library tables, the peer catalog, or backups.
- Breaking locked decisions (in particular: nothing is copied from peers without an explicit
  per-item download).

## Constraints

- Locked decisions 1–4 and the scope boundary in `AGENTS.md` unchanged. AI is owner-approved new
  scope (epic #6); talking to a model endpoint is the only new kind of outbound traffic.
- **Database:** version 9 → **10** with `AutoMigration(9, 10)` (new tables only); commit
  `10.json`; `MigrationTest.LATEST = 10`. *Conflict noted:* the parked images + Markdown plan
  (#7) also targets schema 10; when it resumes it moves to 11 (update that plan then).
- **New dependencies (verified on Maven Central):**
  - `com.squareup.okhttp3:okhttp-sse` **5.5.1** (same version as the app's OkHttp) for streamed
    replies (server-sent events).
  - `com.google.crypto.tink:tink-android` **1.24.0** for encrypting keys with an Android
    Keystore master key (no hand-written crypto).
  - `com.mikepenz:multiplatform-markdown-renderer` + `-m3` **0.46.0** to show formatted replies
    (the same library the images + Markdown plan adopts).
  - JSON with the existing kotlinx.serialization; HTTP with the existing OkHttp client.
- Cleartext HTTP to LAN hosts is already allowed by the app; keep it that way. HTTPS works too.
- minSdk 26. `Sw.*` colours. `collectAsStateWithLifecycle()`. Tests with every behaviour change,
  using a fake server (`mockwebserver3`, already a test dependency).

## Approaches considered

| | Approach | Trade-off | Outcome |
|---|---|---|---|
| A | **Own small provider layer** on the app's OkHttp + kotlinx.serialization, with `okhttp-sse` for streaming and Tink for keys | No second HTTP stack, full control over local-server quirks, approvals and plugins fit naturally; we write the OpenAI-format messages and the agent loop | **Chosen by the owner** |
| B | `com.aallam.openai:openai-client` 4.2.0 | Less parsing code; adds Ktor client next to OkHttp; OpenAI-shaped only; agent loop still ours | Rejected |
| C | Agent framework (JetBrains Koog 1.3.0 / LangChain4j 1.24.1) | Providers, tools and loop built in; heavy and opinionated; approvals, the off switch and plugins would bend to it; larger APK | Rejected |

Later, the Claude provider type should prefer Anthropic's official SDK
(`com.anthropic:anthropic-java`, 3.14.0 at the time of writing) per the owner's library rule,
unless it conflicts with the app's networking.

## Design (decided)

### The switch: "off means gone"

- `AiSettings.enabled` (SharedPreferences, like the app's other settings; default **off**). Every AI entry point
  (chat button, AI settings beyond the switch, any AI worker) reads it; when off, none are
  composed or started and the AI client refuses to send.
- Turning it off **keeps** connections, keys and chats (owner's choice). The switch-off prompt
  offers "Also delete all AI data". A **Delete all AI data** button (shown only when AI is on)
  wipes connections, the encrypted key store (Tink keyset **and** its Keystore master key alias),
  chats and approval settings, cancelling any request in flight first.
- "Off" means no AI behaviour: the AI tables still exist (created by the migration) but nothing
  reads or writes them while off. *(Controller's call.)*

### Connections and models

- A connection: name, provider type (`OPENAI_COMPATIBLE` only for now; enum leaves room for
  `OPENAI`, `ANTHROPIC`, `OPENROUTER`), base URL (e.g. `http://192.168.1.20:1234/v1`),
  optional API key (stored encrypted, see below), chosen model id.
- **Model picker** lists `GET {base}/models`; the owner can also type a model id.
- Per connection+model flags the owner sets: **Can see images**, **Can use tools** (OpenAI-compatible
  servers don't report these reliably). Default: tools on, images off.
- **Test connection** sends a one-line chat and reports success, the model's reply time, or the
  error (unreachable, 401, unknown model…).
- Exactly one connection is the **default** (kept in one transaction). Deleting the default makes
  the most recently created remaining connection the default. A chat whose connection was deleted
  uses the default. The panel can switch connection per chat. *(Controller's call.)*

### Keys encrypted at rest

- Tink AEAD keyset protected by an Android Keystore master key (`AndroidKeysetManager`); each
  API key encrypted with the connection id as associated data; ciphertext stored in the
  connection row. Decrypted in memory only when building a request.
- Keys are write-only in the UI ("Key saved · Replace · Remove"). Never logged (OkHttp logging, if
  any, must redact `Authorization`). AI tables and the key store are not part of Stillwater
  backups (`BackupModel` gains nothing; a test pins that the exported manifest has no AI data).
  Android's own backup is already off (`android:allowBackup="false"`), so nothing more is needed.

### Chat panel

- A chat button in the top bar of the library, player and PDF reader when AI is on. It opens a
  panel: a side sheet on wide screens, a bottom sheet on phones.
- **Context:** the panel knows the open screen. The first message of a chat includes a short
  system note with the current item's title, kind and details (duration / page count, folder,
  tags from `tags`/`file_tags`) — never file bytes. On another device's file the note carries the
  same metadata from that peer's catalog (metadata only); for a peer PDF the attached page comes
  from the reader's temporary copy, so nothing extra is fetched or kept. *(Controller's call.)* In the PDF reader, if the model **can see images**, the current page
  is rendered (long edge 1024 px, JPEG) and attached to the user's message; the owner sees an
  "Attached: page 4" chip they can remove before sending.
- Streamed replies (SSE), rendered as Markdown; a Stop button cancels the request.
- **Chats saved on this device** (`ai_chats`, `ai_messages`), listed in the panel ("New chat",
  history, delete one). Not shared with peers, not in backups.
- Errors show inline with Retry.
- **Export a conversation** (owner request): from the chat's menu, **Export** writes the chat as
  a Markdown file: title, date, connection name and model, the chat instructions (if any), then
  each message in order (actions shown as "Action: search_library(…) → result"; attached pages
  as "[page 4 attached]"). The owner picks **Save to…** (system file picker) or **Share** (share
  sheet). Never includes API keys or custom instructions from Settings unless the owner ticks
  "Include custom instructions". Export works with AI on only (the panel is hidden when off).

### System prompt and custom instructions (owner request)

- **Custom instructions** (Settings → AI): one free-text field applied to every chat
  (`AiSettings.customInstructions`, default empty).
- **Per-chat instructions**: each chat has an optional system prompt (`ai_chats.systemPrompt`),
  edited from the chat panel's menu ("Chat instructions"); empty for a new chat.
- The system message sent with every request is built in this order: the app's built-in note
  (role, the open item's context, available actions), then the custom instructions, then the
  chat's instructions, with a line telling the model the later parts take precedence.

### Agent loop and approvals

- If the model **can use tools**, requests include tool definitions; when the reply asks for a
  tool call, the app checks the action's tier, runs it (or asks / refuses), sends the result back,
  and continues, up to **8** tool rounds per user message.
- **Tiers** per action: **Ask every time** (an inline card: action, arguments in plain words,
  Allow once / Always allow / Deny), **Allow**, **Never** (the tool isn't offered to the model at
  all). Stored in `ai_approvals` (action id → tier). Settings → AI → Approvals lists every action.
- Defaults: read-only actions **Allow**; anything that changes data **Ask every time** (none in
  this sub-project). On the card, **Always allow** stores `Allow` for that action; **Allow once**
  stores nothing; Settings → AI → Approvals can change any tier back.
- **Where the loop runs:** in an activity-scoped chat session holder (survives rotation and the
  panel being closed; no service). A request keeps running if the panel closes; if the process
  dies, the in-progress reply is saved as "Stopped" and a pending approval card is dropped
  (nothing runs without a decision). *(Controller's calls.)*
- Actions are registered through one interface (`AiAction`: id, description, JSON schema, `readOnly`,
  `suspend fun run(args): String`) so sub-projects 2–7 and plugins add actions without touching
  the loop.
- The one action shipped: **`search_library`** (args: `query`, optional `kind`) → titles, kinds
  and ids of matching **local** files (this device only; peers are not searched by the AI in this
  sub-project).

### Provider layer

- `interface AiProvider { suspend fun listModels(): List<String>; fun chat(request): Flow<AiEvent> }`
  with `AiEvent` = text delta / tool call / done / error. `OpenAiCompatibleProvider` implements
  it with OkHttp + `okhttp-sse` + kotlinx.serialization (Chat Completions format, including
  image parts and tool calls). New provider types implement the same interface.

### Database (v10, auto-migration)

| Table | Columns |
|---|---|
| `ai_connections` | `id` PK, `name`, `providerType`, `baseUrl`, `model`, `encryptedKey` (BLOB, nullable), `canSeeImages`, `canUseTools`, `isDefault`, `createdAt` |
| `ai_chats` | `id` PK, `title`, `connectionId` (nullable, SET NULL), `systemPrompt` (nullable), `createdAt`, `updatedAt` |
| `ai_messages` | `id` PK, `chatId` → `ai_chats` CASCADE, `role` (user/assistant/tool/system), `content`, `toolCallJson` (nullable), `createdAt` |
| `ai_approvals` | `actionId` PK, `tier` |

Images attached to messages are not stored (only a note "page 4 attached").

### Docs and guidance

User guide page "AI assistant" (local servers, setup, privacy note that content goes to the
configured endpoint, approvals, the off switch and deleting data). Developer guide: architecture
(AI package, provider layer, agent loop, approvals), decisions (option A; library choices; AI
excluded from backups/peers). `AGENTS.md` "Where things live" gains `ai/`, and its scope section
records that AI features are owner-approved (epic #6) and must stay behind the switch.

## Left to the builder

- Package layout under `app/src/main/java/app/stillwater/ai/`, composable structure, sheet
  visuals within `Sw.*`.
- Exact JSON models for Chat Completions (only the fields used).
- How the chat title is chosen (first user message, truncated).

## Testing

- Provider against `mockwebserver3`: model list; streamed text deltas assembled; a tool-call
  reply parsed; HTTP 401 / connection refused → readable errors; `Authorization` header present
  only when a key is set.
- Agent loop with a fake provider: Allow runs the action and continues; Ask waits for the
  decision; Never omits the tool; stops after 8 rounds.
- Key store: round trip encrypt/decrypt (Robolectric with Tink; if the Keystore can't run under
  Robolectric, test through a key-store port with a fake and say so); ciphertext ≠ plaintext.
- Switch: with AI off, no chat button is composed and the client refuses to send; turning it back
  on restores connections; Delete all AI data empties the tables and key store.
- `MigrationTest` 9 → 10.
- Backups: an exported manifest contains no AI data.
- Device-only: a real local server (LM Studio / llama.cpp / Ollama OpenAI-compatible endpoints),
  real Keystore behaviour, streaming feel.
