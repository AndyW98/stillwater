# File versions and sheet-music tools (design draft)

GitHub #19 (branch-style versions, all file types) and #18 (draw on PDFs, print, record while
playing). Research notes are on #19. **Status: draft for the owner's approval.** Decisions marked
*(proposed)* are the controller's suggestions, open to change.

## Intent

The owner's partner plays from PDF sheet music in Stillwater. He wants to draw on the music while
playing, keep versions of those markings (several can grow from the same original, like git
branches), let the owner's other devices see the versions and pick one (newest by default), print
the marked-up music, and record himself playing. The owner wants the version system to work for
other file types too.

**Owner's standing rule:** default to public libraries; write as little code as necessary.

## Goals (this project)

1. **A version tree for any library file** (#19): the original never changes; each version records
   its parent, the device, the time and an optional name. Versions branch freely; no merging.
2. **First version kind: PDF ink** (#18): pen, highlighter, eraser and undo over the PDF reader,
   saved as an ink layer on an untouched PDF.
3. **Other devices see the tree** and pick which version to open; **the newest is the default**
   (owner decision). Viewing another device's version streams it; branching from it stores only the
   new ink and references the parent.
4. **Print** the chosen version (ink flattened onto the pages) through Android's print system,
   which also offers "Save as PDF".
5. **Record while playing:** a record button in the PDF reader saves an audio file to the library,
   linked to that score.

## Non-goals (later)

Merging branches. Versions for videos, images, Markdown and text (the data model allows them; the
UI and storage come later). Annotating another device's PDF without its base streaming (needs the
peer online). Audio editing. MIDI.

## Anti-goals

- Changing or overwriting an original file, or losing a version.
- Copying a peer's PDF to this device without an explicit download (locked decision 2).
- Ink lag that makes drawing mid-performance frustrating.
- Recording without a visible indicator, or recording after leaving the reader.

## Constraints

- Locked decisions 1–4 unchanged. Versions live in their own local table, and peers' versions in a
  separate remote table (decision 4). Each device serves its own versions read-only (decision 3).
- **New dependency (verified):** Jetpack Ink `androidx.ink:*` **1.0.0** (stable; minSdk 23) for
  low-latency stylus/finger ink and stroke serialization. Printing uses the platform
  `PrintManager`/`PdfDocument`; recording uses the platform `MediaRecorder` (AAC in `.m4a`).
  `RECORD_AUDIO` is already declared (voice calls).
- **Database:** 12 → 13 with `AutoMigration(12, 13)` (new tables only).
- **Peer protocol:** additive (`FileDto.versions` list, new route for a version's ink); VERSION
  stays 1; old peers just don't see versions.
- **Backups:** additive (`files`/`videos` entries gain `versions`); FORMAT stays 1.

## Design (proposed)

### Version tree (generic)

- Table `file_versions(id PK, fileId → local_files CASCADE, parentId (null = the original),
  kind ('PDF_INK'), name (nullable), deviceName, createdAt, payloadPath)`.
- Remote: `remote_file_versions(peerId, remoteFileId, versionId, parentPeerId?, parentVersionId?,
  name, deviceName, createdAt)`; filled from the peer catalog.
- A version made on top of **another device's** version stores `parentPeerId` + `parentVersionId`;
  opening it needs that peer online to stream the base ink (shown as "Needs <device>" when offline).
- "Newest" = latest `createdAt` across this device's and online peers' versions of the same root.
  *(proposed)* A root is identified by the original file's content hash, so the same PDF on two
  devices shares one tree.

### PDF ink

- Ink layer per version = the strokes for each page, stored with `androidx.ink` serialization in
  `<root>/versions/<versionId>.ink`. Rendering = PDF page + every ancestor's ink + this version's
  ink, in order.
- Reader toolbar (toggle with one tap or a stylus button): pen (3 colours), highlighter, eraser,
  undo/redo, **Save version** (asks for an optional name). *(proposed)* Unsaved ink is kept as a
  draft and saved automatically as an unnamed version after 2 minutes of no drawing, so nothing is
  lost mid-performance.
- Finger drawing only while the toolbar is open; stylus always draws in ink mode so page turns by
  finger keep working.

### Versions UI

- Reader top bar: "Original ▾" picker listing the tree (indented by parent), each with name,
  device and time; the newest is selected when opening. Versions from offline devices are greyed.
- Library card shows a small "3 versions" badge.

### Print

- Reader menu → **Print**: renders each page of the chosen version (PDF + ink) into a
  `PdfDocument` and hands it to `PrintManager` (printers or "Save as PDF").

### Record while playing

- Reader top bar mic button → records AAC `.m4a`; a red "● 1:23" indicator stays visible; stops on
  tap, on leaving the reader, or when the app goes to the background.
- The recording goes through the normal ingest pipeline into the score's folder, titled
  "<score title> — recording <date time>", and is linked in a new `file_links(fromId, toId,
  relation='recording_of')` table; the reader lists "Recordings of this score".

## Left to the builder

Toolbar layout within `Sw.*`; ink colours and widths; draft timer details; page caching with ink.

## Testing

Version-tree logic (parents, newest, offline bases) as pure tests; DB migration 12 → 13; ink
layer save/load round trip (Ink's serialization on JVM if possible, otherwise through a port with a
fake); print document page count; recording through a recorder port with a fake; peer catalog
round trip with versions; backup round trip with versions. Device-only: ink latency and stylus
feel, real printing, real microphone.

## Open questions for the owner

1. Auto-save unnamed versions after 2 minutes idle, or only on **Save version**?
2. Identify "the same file" across devices by content hash (proposed), or only versions made from a
   peer's copy?
3. Recordings: in the score's folder (proposed) or a "Recordings" folder?
