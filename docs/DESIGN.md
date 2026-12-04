# Stillwater — Central Design Contract for Coding Agents

**Status:** Review draft · **Owner-design baseline:** November 30, 2026 discussion with owner and boyfriend · **Updated:** December 1, 2026.
**Scope:** Product requirements and cross-feature behavior. This is not proof of implementation. **Documentation-only branch** `docs/central-design-spec`.

## How agents must use this document

1. The **owner's confirmed decisions from the November 30 design discussion** are the primary product authority. Later explicit owner clarifications, including December 1 decisions, refine them.
2. This contract captures those decisions. Existing issues, older plans, and code are evidence of implementation and technical constraints, **not authority to override product decisions**.
3. Do not promote assistant suggestions, mockups, or unverified assumptions to owner-approved requirements. Label unresolved choices as **OPEN** and ask before implementing them.
4. Preserve security, legal/licensing, data integrity, and platform constraints; if an apparent product decision conflicts with one, flag it for resolution rather than silently bypassing safeguards.
5. Read `AGENTS.md`, relevant existing specifications, issues, and code before changes. Log any conflicts in the reconciliation section; do not silently rewrite or close issues.

## Product identity and priorities

Stillwater is a **private, offline-first, general-purpose file library and peer-to-peer streaming workspace**, with exceptionally capable music/performance workflows. It is **not** a MuseScore clone, a sheet-music-only app, or an AI-first browser. The distinctive foundation is **direct device-to-device access without centralized storage or automatic copying**. The Android phone and tablet experience must both work, with tablet-friendly landscape and portrait layouts.

**Primary musician journey:** import/receive score → classify and organize → annotate/practice (optionally convert to editable MusicXML, play ranges, or record) → build concert program → share with peers → perform reliably offline.

## Core invariants

### Library, provenance, and peers
- General-purpose content remains first-class: PDFs, images, videos, audio, scores, notes, and other files.
- Keep **file format** distinct from **content role**. A PDF may be a book, ordinary document, or sheet music. Ask for type/role at import where appropriate; do not classify every PDF as a score. See #65.
- Search and folder browsing coexist. Support useful default groups and user-defined music groups, instrument metadata/filtering, and separate upcoming/past concerts; adding a piece to a concert does **not** duplicate the underlying file. See #68, #64.
- Local and peer libraries preserve provenance. Peer browsing/streaming is not a download; an explicit **Download to this device** action is required. Do not introduce automatic peer copying, anonymous browsing, or central/cloud storage as a prerequisite. Existing peer allowlist/protocol restrictions in `AGENTS.md` remain in force unless the owner explicitly changes them.
- Version history must preserve originals and annotations. Keep prior/new versions; a PDF visual diff is **not required**. Sharing may include a score alone or score with linked recording. See #19, #67.
- Android share intents and file-provider interoperability should permit practical import/export. See #52.

### Music practice and score editing
- PDF/photo/camera import may produce MusicXML through a **separately optional** conversion path. Preserve the source; do not imply scanned handwritten music can be accurately converted without verification. Handwritten scans may remain display-only initially. See #50, #71.
- Correct conversion mistakes **graphically**: tap a note and choose its replacement. No requirement to type MusicXML or ABC. More advanced editing should build on this interaction. See #72–#73.
- MusicXML playback should support selecting a start/end range, looping, tempo changes, cursor/highlighting, optional metronome, and optional accompaniment where feasible. **Do not impose a practice timer.** See #48–#49.
- Annotations are always visible on the score. Prioritize stylus interaction; keep annotation toolbar hidden until stylus activation or side-edge handle, floating **over** the page rather than shrinking the document. Support general PDF annotations, not just music. See #18, #62–#63.
- Practice may resume reading position; **Concert Mode starts scores at page one**. Recording begins from a menu, not a permanently prominent control. Preserve score-linked recordings and notes. See #22, #28–#33.
- Concert Mode (not Zen/Focus Mode) should minimize chrome, including header/status distractions, avoid interruptions/notifications within Android's permitted controls, and support Bluetooth pedal/manual page turns. Auto-turn features must never compromise reliability; manual override remains available. See #23–#24, #51, #60.
- Concert building uses an **Add to Concert** selection/checkbox flow and drag/drop ordered programs where implemented. Support upcoming/past concert organization. See #28, #64.

### AI and speech
- AI is **optional and unobtrusive**. Master AI switch defaults off and hides AI affordances when disabled. AI should not be a required main navigation destination. Core file/music/concert functions must not depend on AI or network access. See #6, #38.
- Support on-device and user-configured remote AI through provider boundaries. Require explicit consent/approval for actions and protect credentials as specified in `AGENTS.md`.
- Model setup: **recommended default per use case**, one-tap download/use for nontechnical users; **advanced Hugging Face search/import** and compatible file/quantization selection for experts. Public defaults should not require accounts. No silent downloads. Do not imply every Hugging Face model works with every engine. See #36, #74.
- Model item states should be self-explanatory: **Download → progress/cancel → Remove** after successful installation; separate **Use/Selected** only if needed. Avoid redundant green `Installed` badges or duplicate indicators. Confirm deletion and protect models shared by multiple use cases. See #74.
- Voice-call TTS prioritizes **fast first audio while still sounding human**. Kokoro is the existing plan, **not an exclusive mandated engine**. Offer selectable compatible TTS engines/models (candidate Piper, Android TTS baseline), benchmark on actual devices, and stream/synthesize ahead where possible. Do not assert unmeasured latency or quality. See #40–#41, #47.
- Offline read-aloud of text-layer PDFs is optional; do not automatically OCR scanned books. See #66.

### Visual and interaction rules
- Modern, minimal, advanced-but-uncluttered UI. Default visual direction: **charcoal and turquoise**, retaining existing palette/theme customization. Use existing `Sw.*` tokens, not hard-coded colors.
- Contextual controls should appear only where useful; no duplicate state badges when a button already communicates status. Use existing `ProgressButton` for long actions.
- A flowing-wave mark was a preferred **direction**, not a final approved trademark/logo; originality and trademark clearance remain **OPEN**.
- Adapt to Android phones/tablets and both orientations; prioritize performance readability and stylus usability.

## Engineering implementation contract

- Follow `AGENTS.md` for current architecture, locked peer behavior, testing, security, migrations, release conventions, and native-engine isolation.
- Keep model management shared across AI use cases rather than duplicating downloaders per feature.
- Preserve the single ingestion pipeline, source/provenance boundaries, and explicit downloads.
- Changes require tests appropriate to behavior; hardware-dependent claims (stylus, Bluetooth pedal, native AI latency, audio, heat, battery) require device validation. Never claim unrun tests passed.
- Validate third-party code **and model-weight** licenses separately before integration. No unverified license/version/size/performance claims.
- An issue's open/closed state or a named branch does not prove the feature is implemented or tested.

## UX design and screen flows

See [UX_DESIGN.md](UX_DESIGN.md) for the proposed 17-screen inventory, linked visual wireframes, navigation, state transitions, and end-to-end musician/ordinary-file journeys. This is a **review concept**, not approved pixel-perfect UI or proof of implementation.

## Delivery checkpoints and acceptance

The musician-first delivery roadmap, iteration labels for GitHub issues, and human usability gates are defined in [ROADMAP.md](ROADMAP.md). Every scheduled issue should carry exactly one `iteration:*` label. Each candidate milestone requires an installable APK, documented engineering checks, and the musician's feedback using [MUSICIAN_ACCEPTANCE.md](testing/MUSICIAN_ACCEPTANCE.md). The owner approves release; desktop client work remains backlog.

## Issue map (implementation tracking, not product authority)

- Library and peer collaboration: #19, #20, #52, #65, #67, #68.
- Concert, annotation, recording: #18, #22–#33, #60, #62–#64.
- Score import, conversion, playback, editing: #48–#51, #55–#56, #71–#73.
- AI/model/voice: #6, #35–#41, #47, #66, #74.
- Engineering reliability/security: #53–#54, #57–#59.

## Reconciliation register — review before implementation

| Topic | Older source or possible tension | Owner-directed resolution | Follow-up |
| --- | --- | --- | --- |
| App identity | README/AGENTS describe a general-purpose Android file library | #88 prioritizes score and rehearsal workflows. The general library remains directly accessible without the Files tab, and the embedded assistant browser is retired. | Preserve original files and external browser links |
| Platform scope | AGENTS currently forbids desktop clients without sign-off; #20 proposes Kotlin Multiplatform desktop peer | Android phone/tablet is immediate priority; **desktop expansion is OPEN**, not authorized by this document | Do not implement desktop based on issue alone; request scope ruling |
| PDF classification | Older file-kind architecture treats PDF as format; #65 adds content roles | Separate format and role; import can ask role | Design migration/UX before code |
| Score editing | Conversion specs may expose intermediate ABC/MusicXML | GUI note correction is the required user-facing path | Keep intermediate representation internal |
| Reader modes | Older names Zen/Focus | User-visible name **Concert Mode** | Audit labels |
| Model manager | #36 shared infrastructure, #74 advanced browser | Default-simple, advanced-flexible, stateful single-action UI | Coordinate issue scopes |
| TTS | #40 plans Kokoro; roadmap names fixed engine | Retain Kokoro plan but permit engine/model selection; measure naturalness and latency | Benchmark before choosing defaults |
| Visual mockups | Concept images suggest navigation/icons | Treat images as inspiration, not exact implementation contracts | Validate any new navigation/logo with owner |
| Peer collaboration | #67 proposes collaboration features; AGENTS locks allowlisted, read-only peer libraries | Collaboration must not silently bypass allowlist or read-only source contracts | Design explicit protocol/permission changes for owner review |

## Decision register

**Confirmed owner direction (Nov 30, refined Dec 1):** offline-first; general-purpose library and direct peer streaming without automatic download; AI optional/quiet; contextual musician tools; distinct PDF/content roles; stylus-first floating annotations; GUI OMR correction; concert starts first page; Concert Mode name; Android phone/tablet both orientations; configurable music groups/instrument metadata; no mandatory practice timer; no concert notifications; charcoal/turquoise default with theme picker; recommended models with advanced HF choice and minimal state indicators; natural, responsive voice.

**OPEN / not silently decided:** final icon/trademark, exact default AI models and TTS benchmark winner, desktop-client implementation timing, full real-time collaboration protocol, automatic page-turn recognition reliability, scanned-handwriting OMR capability, detailed UX beyond explicitly confirmed interactions.

**Agent rule:** if a design choice is not explicitly confirmed, propose options and ask. Do not turn an inferred suggestion into a requirement.

## Review checklist for future agents

Before work: read this file, `AGENTS.md`, relevant issue and existing code; identify conflicting instructions and unresolved decisions. During work: preserve offline core flows, user-controlled downloads, provenance, and non-intrusive UX. After work: tests/device checks with honest status, update issue links and reconciliation register if owner decisions change.
