# Handoff: file versions and sheet-music tools (plan in progress)

Branch `feat/versions-and-sheet-music`. Spec: `docs/superpowers/specs/2026-11-29-versions-and-sheet-music-design.md` (owner-approved). Plan: `docs/superpowers/plans/2026-11-29-versions-and-sheet-music.md` (7 tasks). GitHub: #19 (versions), #18 (sheet music), #17 (black browser, separate).

## Status

- Task 1 (version tree, content hashes, schema 13): done, reviewed.
- Task 2 (ink layers, composed rendering): done, reviewed after 1 fix round (ink file format versioned, damaged files rejected).
- Task 3 (drawing in the reader, drafts, version picker): done, reviewed after 1 fix round. Ink format is now VERSION 2 with erasure records; saved versions stay immutable.
- Task 4 (versions across devices + backups): **started, not finished**. An unfinished, unreviewed snapshot of its first edits is on branch `wip/versions-step4` (only a test file had changed). Start Task 4 fresh from `feat/versions-and-sheet-music` (1d28efa).
- Tasks 5–7 (print, record while playing, docs): not started.

## Owner decisions

- Newest version is the default; it is resolved once when a score opens, so nothing switches mid-performance.
- Unsaved ink auto-saves as an unnamed version after 2 minutes idle, and also when the app goes to the background.
- The same PDF on two devices shares one tree by SHA-256 content hash.
- Recordings go in the score's folder, titled "<score title> — recording <yyyy-MM-dd HH:mm>".
- **When the whole plan is complete and the final review is clean, merge onto `main`** (pre-approved; pushing to main starts the release workflow).

## Notes Task 4 must apply


1. Ink file format is now VERSION 2 (Task 3): layers carry erasure records `StrokeRef(versionId, index)` per page. Serve and back up the .ink payload bytes as-is; a remote version's erasures may reference strokes in the peer's ancestor layers, so streaming a remote chain must fetch every ancestor layer of that chain from the peer(s).
2. `PdfReaderViewModel` resolves "newest" once on the first emission of the version list; merged remote versions must not change an already-open score's selection.
3. A version made on top of a remote version stores `parentPeerId` + `parentVersionId` (never also `parentId`; FileVersionEntity enforces this).

## Full progress log (rulings, deferred minor findings)

    # SDD ledger — plan: docs/superpowers/plans/2026-11-29-versions-and-sheet-music.md
    
    Spec: docs/superpowers/specs/2026-11-29-versions-and-sheet-music-design.md (owner-approved 2026-11-29)
    Branch: feat/versions-and-sheet-music (from main 3ab8383). Plan commit: 8cf1839.
    Ruling: subagent-driven, owner standing preference; owner said "work on all the tickets" — cost if wrong: owner redirects.
    Baseline: 409 tests / 0 failures / 0 lint errors at 3ab8383.
    
    ## Pre-flight
    Tasks chain 1→2→3→4/5/6→7 by the Interfaces blocks; no contradictions found. Note: Task 2 may need a thin InkStroke wrapper if androidx.ink types do not load under Robolectric (plan allows it).
    
    ## Progress
    Task 1: dispatched (base 8cf1839)
    Owner pre-approved: merge feat/versions-and-sheet-music onto main once the whole plan is complete and the final review is clean (2026-11-29).
    Task 1: implementer DONE bc774ac (422 tests, 0 lint); review dispatched
    Task 1: complete (commits 8cf1839..bc774ac, review clean)
    Task 1: minor (→ Task 3): version ids must be random UUIDs (parent matching is by id only); define precedence: a version has at most one parent — local parentId XOR (parentPeerId+parentVersionId); inserts use REPLACE (revisit if FKs added).
    Task 2: dispatched (base bc774ac)
    Task 2: implementer DONE_WITH_CONCERNS c18bba2 (427 tests; Ink native lib doesn't load on JVM — generic InkStore<S>/InkPageRenderer<S>, String fakes; real round trip device-only); review dispatched
    Task 2 review (sonnet): Needs fixes — I1 ink file format has no version field; I2 truncated/corrupt files fail with unclear exceptions (EOF, NegativeArraySize, possible OOM).
    Task 2: minor (→ fix round): rename fallback can lose the previous layer; partial .tmp left on failure; "replaces previous layer" test is weak.
    Task 2: minor (→ Task 3): renderPage bitmap must be mutable for Canvas (check real PdfDoc / copy); cache decoded layers instead of re-reading every page turn; drop or use unused `pages` param; device check of real ink round trip.
    Task 2: fix round 1/5 (4 addressed, 0 open; commits c18bba2..92c7c67)
    Task 2: complete (commits bc774ac..92c7c67, review clean after 1 fix round)
    Task 2: minor (deferred): blob-length and truncated-body tests stop at the count check (fixtures too short); readBytes loads whole file (layers small).
    Task 3: dispatched (base 92c7c67)
    Task 3: implementer DONE_WITH_CONCERNS ba43396 (454 tests); concerns: eraser can't erase saved ink, draft lost on process death, silent save failure, +ink-geometry dep; review dispatched
    Task 3 review (opus): Needs fixes — I1 saved ink can't be erased/undone after an autosave; I2 failed saves are silent (ink lost on close, misparented on select, named save no feedback).
      Ruling: I1 — add erasure records to the ink layer format (FORMAT VERSION 2, additive: a version's layer lists erased ancestor strokes as (versionId, page, index)); renderer drops erased strokes along the chain; undo/redo cover erasing; saved versions stay immutable — cost if wrong: format change, but no files exist in the wild yet.
      Ruling: process death — also save the draft as an unnamed version on lifecycle ON_STOP (extends the owner's "never lose ink" auto-save decision) — cost: extra unnamed versions.
      Ruling: resolve "newest" once on first non-empty list (no switching mid-performance when a peer saves later).
    Task 3: minor (deferred): Room entity require() can break a whole flow on a bad row; layer cache unbounded; highlighter double strength for ~2 s; black pen dot low contrast; pinch blocked while toolbar open; device: InProgressStrokesView (SurfaceView) under graphicsLayer zoom alignment, palm rejection.
      Ruling: "newest" resolves on the first emission of the version list (empty = original), not the first non-empty one, so a score opened as the original never switches when a peer version appears — cost: none.
    Task 3: minor (→ final review): a failed save-on-leave loses that ink (logged only).
    Task 3: fix round 1/5 (2 Important + 4 rulings addressed, 0 open; commits ba43396..1d28efa)
    Task 3: complete (commits 92c7c67..1d28efa, review clean after 1 fix round)
    Task 3: minor (deferred): ON_STOP flush while the name dialog is open drops the name; extra render after erase-then-save; Pick id not yet listed briefly falls back to newest (another branch's ink flashes); no test for out-of-range/unknown StrokeRef.
    Task 4: dispatched (base 1d28efa)
