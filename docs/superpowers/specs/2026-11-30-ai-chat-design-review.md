# Stillwater assistant design review

Research and follow-up approved by the owner, 2026-11-30.

## Patterns to borrow

| Reference | What matters for Stillwater |
| --- | --- |
| Open WebUI documents editing and regenerating messages, branching, and finding conversations by their contents. | Make it easy to revise a request and compare answers while preserving the original. [Chat features](https://docs.openwebui.com/features/chat-conversations/chat-features/) · [History and search](https://docs.openwebui.com/features/chat-conversations/chat-features/history-search/) |
| ChatGPT provides chat search and can start a separate conversation from a selected point. | Use an explicit **Branch in new chat** action and make old conversations easy to find. [Finding your chats](https://help.openai.com/en/articles/10056348-finding-your-chats-projects-and-files-in-chatgpt) · [Projects and branching](https://help.openai.com/en/articles/10169521-projects-in-chatgpt) |
| Claude uses project knowledge and instructions and gives users control over chat search and memory. | If Stillwater adds reusable context, let the owner see and choose the files and instructions that go with the next request. [Claude projects](https://support.claude.com/en/articles/9519177-how-can-i-create-and-manage-projects) · [Claude search and memory](https://support.claude.com/en/articles/11817273-use-claude-s-chat-search-and-memory-to-build-on-previous-context) |

Use the existing Stillwater palette and native Material controls. Android recommends purpose-based
accessibility labels and at least 48 dp touch targets. Its adaptive list–detail guidance fits
searchable chat history on a phone and side-by-side work on a tablet or unfolded device. Microsoft’s
human–AI guidelines also support visible context and easy correction. [Android accessibility](https://developer.android.com/guide/topics/ui/accessibility/apps) · [Android list–detail layouts](https://developer.android.com/develop/adaptive-apps/guides/list-detail) · [Microsoft HAX guidelines](https://www.microsoft.com/en-us/haxtoolkit/ai-guidelines/)

## Approved improvements

| Priority | Where there is room for improvement | Proposed change and acceptance check |
| --- | --- | --- |
| 1 | The assistant is usually a narrow companion panel, even when reading a long answer is the main task. | Add a full-screen conversation mode and a return to the player or reader. On a phone, tablet and Galaxy Z Fold, switch modes while drafting and verify the draft, scroll position and attached context are preserved. |
| 2 | A page or frame can already be attached, but there is little room to inspect what will go with a message. | Add a composer attachment tray with removable PDF pages and video timestamp previews. Identify the active connection and which context will be sent. Verify that removing an item removes it from the actual provider request, including during voice turns. |
| 3 | The context wheel mainly estimates text, while images and tool definitions also consume context. | Show known and estimated usage separately, show what was omitted if trimming is added, and keep the full local transcript searchable. Test with a long chat on a deliberately small model. |
| 4 | Related chats can become hard to find once there are many files or branches. | Add pins and an optional file or folder association. Prototype a local library collection with an explicit list of files and instructions. Verify that switching collections cannot silently add context from the previous collection. |
| 5 | Long structured answers, code, and repeated tool results compete for space in a narrow panel. | Evaluate copyable code blocks and a compact action history tied to each turn. Keep approval prompts visible when a response is waiting on the owner. Test at larger font sizes and with TalkBack. |

Collections are selected per chat and stored locally as file IDs. New requests resolve the current
selection to library titles. Chat instructions provide optional guidance for that collection.
File content remains subject to the attachment and approval flow. Context accounting preserves the
full transcript and reports measured input usage when the compatible server supplies it.
