# Checkpoint 1: usable digital music stand

Filled in from the [acceptance template](../MUSICIAN_ACCEPTANCE.md). The engineering sections are done; the musician's
assessment and the owner's decision are still to be recorded.

## Candidate
- Checkpoint / iteration label: `iteration:1-music-stand`
- Candidate commit and APK download: [v2.10.0](https://github.com/AndyW98/stillwater/releases/tag/v2.10.0) (code from merge `05df2ae`). For the Fold or a recent tablet use `stillwater-2.10.0-arm64-v8a.apk`.
- Device(s), Android version, tablet orientation, stylus/pedal: to record at the session (Galaxy Z Fold unfolded and folded; stylus; Bluetooth pedal)
- Evaluator:
- Date:
- Features included:
  - Import PDFs, photos and MusicXML; say what a PDF is (sheet music, book, concert programme, other) on import or later (#65)
  - Music library inside the Library: groups, instrument and genre filters, Music details on selected scores (#68)
  - Reader: drawing with stylus, partial and whole-stroke erasers, versions per device, print, record while playing (#18, #62)
  - Floating annotation toolbar with an edge handle (#63)
  - Bluetooth pedal and keyboard page turns, with a swap setting (#23)
  - Half-page turns with a movable divider; two pages side by side in landscape (#31)
  - Share files with other apps, receive files from them, save a copy (#52)
- Excluded and known limitations:
  - The toolbar doesn't appear when the stylus is taken out: Android has no public API for that, so it opens from the handle (#63)
  - Concert Mode keeps the current page; starting each score at page one comes with checkpoint 2 (#24)
  - Music labels aren't shared with other devices yet; no custom metadata fields yet (#68)
  - No setlists or Add to Concert yet (checkpoint 2: #28, #64)
  - Sheet music conversion to MusicXML is checkpoint 4 work, though it's in the build (#71, #50)

## Independent usability tasks
Let the musician do these without coaching, on the tablet or the unfolded Fold.

| Task | Expected behavior | Observed behavior | Pass / fail | Friction / severity |
| --- | --- | --- | --- | --- |
| 1. Add three PDF scores from the Files app and mark them as sheet music | They appear in the library; the app asks what they are once, and Skip is allowed | | | |
| 2. Share a PDF score from another app (email, Drive or Files) into Stillwater | It's added to the library as a copy | | | |
| 3. Make a group "Spring recital", put two scores in it, tag one Clarinet and Video Game Music | The group shows its two scores; Clarinet + Video Game Music shows the tagged one | | | |
| 4. Find a score again a different way: search by title, then by the instrument filter | Both find it; nothing else needs to be set | | | |
| 5. Open a score and mark it up with the stylus: a pen line, a highlight, erase part of a stroke, undo | Marks appear where drawn and stay after closing and reopening | | | |
| 6. Play through a score turning pages with the Bluetooth pedal, then with half-page turns | Every press turns once, in the right direction; half-page turns show the next system early | | | |
| 7. Turn the tablet to landscape and switch to two pages | Pages show in pairs; drawing still lands where the stylus touches | | | |
| 8. Print the marked-up score (or save it as a PDF) | The printout shows the markings | | | |
| 9. Record a run-through from the reader, then find the recording | The recording is saved and linked to the score | | | |
| 10. Share a score and its recording with someone | The app asks whether to include the recording; nothing is added silently | | | |

## Reliability and engineering evidence
- Automated tests / lint / build: [CI on 05df2ae](https://github.com/AndyW98/stillwater/actions/runs/46800614425) passed (full test suite and lint), and the release build passed; each feature branch also ran its affected tests and lint with 0 errors.
- Offline operation: all checkpoint 1 tasks work without network (AI is off by default and not needed).
- Data safety / recovery: originals are never changed; markings are versions; labels and file types are kept in backups.
- Stylus, pedal, recording and device checks: not yet done on a device. Check ink in scroll, half-page and two-page layouts (including near the divider and zoomed), both erasers, the toolbar handle, real pedals, the recording, and sharing to and from real apps.
- Known issues, linked GitHub issues: the built issues (#23, #31, #52, #62, #63, #65, #68) are closed as done; problems found here get new issues. Still open: #18 (umbrella), #78 (music library follow-ups), #77 (Concert Mode page one, checkpoint 2).

## Decision
- Musician assessment: **Accept / Needs changes / Defer** and explanation
- Owner release decision: **Go / Fix / Defer**
- Required fixes and issue links:
- Deferred scope and justification:
- Retest date / notes:

**Gate:** automated success alone is not usability acceptance; musician feedback and owner release approval must be recorded before the checkpoint is accepted.
