# Convert sheet music to MusicXML

Stillwater can turn printed sheet music into a **MusicXML draft**. You can open the draft in MuseScore or another
notation app to play it back, transpose it or edit it. Conversion uses your own AI connection, so it needs
an AI model that can see images (see [Connect a provider](ai-assistant.md#connect-a-provider)).

!!! warning "It's a draft"
    AI models misread notes, rhythms and accidentals. Check the draft against the page before you rely on
    it, especially for a performance.

## Convert a score

1. Turn on the AI assistant and add a connection that can see images: OpenRouter, Gemini, ChatGPT or Claude.
2. Open the PDF in Stillwater and tap **Convert to MusicXML** under the top bar (or choose **⋮ → Convert to MusicXML…**).
3. Choose **This page** or **All pages**, then **Convert**. Keep reading, switch to another file, or
   leave the app. When you return, tap the conversion status in the reader to see how much of the
   score Stillwater has read. The percentage measures the printed music read so far.
   The conversion is also listed under **Downloads → Conversions**
   (see [Conversions](downloads.md#conversions)).
4. When the draft is ready, **"‹title› (MusicXML)"** appears next to the original. If Android
   notifications are enabled for Stillwater, the completion notification opens the original score.
   **MusicXML draft ready** in the reader options shows the conversion warnings and can open the draft.
5. Back on the PDF, a play bar appears under the pages. You can play along on the original page
   (see [Play along on the original page](practise-with-a-score.md#play-along-on-the-original-page)).

**Stop…** stops the local job after you confirm. Your provider may still complete and bill a request it
already received. If Android or the connection interrupts a submitted conversion, Stillwater shows the outcome
as uncertain and waits for you to approve a new conversion that may be billed again. When the draft was
already downloaded, **Finish saving** tries adding it to the library without another provider request.

While converting, Stillwater also notes where each line, bar and note is on the page, by looking for bar
lines and noteheads in each straightened line and matching them to the music the AI read. This needs no
extra AI requests. The map is saved inside the MusicXML file, so it is backed up with it.

The first staff request on a page with multiple staves also includes a small page overview. If the
model can identify alternative lines, a grand staff, or an ensemble with up to eight staves
per system, the draft keeps the staves
separate and checks that their bars line up across systems. The draft flags uncertain grouping for
review. If the transcribed staves disagree on bar boundaries or durations, conversion stops with an
error.

## Convert several scores

With the AI assistant on, you can convert many PDFs in one go:

- **Some of them:** long-press a score in the library, tap the others, then choose **⋮ More actions → Convert to
  MusicXML…**. **Select all** is in the same menu.
- **All of them:** choose **⋮ Actions → Convert all PDFs…** at the top of the library.

![Convert all PDFs](../assets/screens/tablet-convert-all.png){ .screen }

Nothing is sent until you confirm. The review lists each score with its pages, and says how many pages go to which
provider:

- **Not yet converted** is the default list. Scores that already have a complete MusicXML draft aren't in it.
- **Outdated only** lists scores marked **Update available**
  (see [See how a score was converted](#see-how-a-score-was-converted)). Scores with an unknown version aren't counted
  as outdated.
- **All scores** shows everything. Scores that are already converted start unticked. Converting one again makes a new
  draft and keeps the old one, but note corrections and transposition aren't copied to the new draft.
- **Convert all PDFs** leaves files whose type was never set unticked, because they may not be music. Set the type with
  **More actions → File type…**, or tick them.
- **Draft ready to save** means an earlier conversion already finished reading. It's only saved, and nothing is sent.
- **Can't be converted** lists files that aren't sheet music, are missing or are already in the queue.

Stillwater doesn't know what your provider charges. A page usually takes one request per line of music, so if you're
not sure, convert one score first and check the cost with your provider.

**Convert N scores** starts the batch and opens **Downloads → Conversions**, where you can follow, cancel or retry each
score (see [Conversions](downloads.md#conversions)). Every converted score works like one converted from the reader:
the original PDF, its annotations and its concerts don't change.

## See how a score was converted

Stillwater remembers how each score was converted: its own version, the AI model and the version of the
conversion. To see it, select one score in the library and choose **⋮ → Music details…**. Under
**MusicXML conversion** you see one of these:

- **Up to date**: nothing to do.
- **Older, still compatible**: an earlier version made it, and everything still works with it.
- **Update available**: converting again may add something newer features use. The reason is shown.
- **Conversion version unknown**: it was converted before Stillwater kept track. It may be fine as it is.

Stillwater never converts a score again by itself. **Convert again…** shows which AI connection it will use and
warns that your provider may charge, then waits for you to confirm. It needs the original PDF and the AI
assistant turned on. To convert a photo again, add the photo again.

Your original, its drawings and its place in concerts stay as they are. If the new conversion fails or you stop it,
the score keeps using the current MusicXML. Note corrections and transposition you made in the current MusicXML
aren't copied to the new one.

## Open MusicXML files

Tap a `.musicxml` or compressed `.mxl` file in your library to view the score offline. To open the
original file in a notation app such as MuseScore, tap **Open with another app** in the viewer,
or select the file in the library and tap **Open with**.


## Fix a score

In the score viewer, tap **Edit** (✎), then tap a note or rest to select it (it turns blue). A panel
under the score has two tabs:

**Note**
- **Pitch:** tap a letter (C–B); use **Octave − / +** to move it; **Accidental** writes ♭, ♮ or ♯, or
  **From key** goes back to what the key signature says.
- **Length:** whole through 32nd, plus **Dotted** or **Double-dotted**.
- **Marks:** **Tie to next**, **Staccato**, **Accent**, **Tenuto**, **Fermata**.
- **Dynamic:** pp, p, mp, mf, f or ff, written just before the note.
- **Change:** **Make a rest** (or **Make a note**), **Insert before** or **after** (a copy), **Delete**
  (leaves a rest of the same length, so the measure still adds up).

**Measure** (the selected note's measure)
- **Insert before** or **after** an empty measure, or **Delete measure**.
- **Barline at the end:** single, double or final; **Repeat from here** and **Repeat back at the end**.
- **From this measure on:** change the key, time signature or clef.

**Score settings** (the sliders icon in the top bar) covers what's global: title, composer, instrument,
transposition (for example *B♭ (clarinet, trumpet)*), key, time signature, clef and tempo. Correcting a
misread key re-spells the notes that have no written accidental, so they follow the new key.

Undo and redo are under the panel. A red line names any measure that no longer adds up to the time
signature. **Save version** keeps your changes as a new version; the earlier ones, including the
original draft, stay, and the viewer opens the newest. Leaving with unsaved changes asks whether to save.

Editing covers one staff and one voice. Anything else in the file (other parts, lyrics, slurs) is kept
but can't be edited here.

## Convert to MIDI

A MIDI file holds the notes, tempo and instruments of a score, for a sequencer, a keyboard or a practice app.
Stillwater makes it from the score's MusicXML **on your device**: it's free, needs no AI and works offline.

1. Open the score:
    - A PDF: **⋮ → Convert to MIDI…**
    - A MusicXML score, or a photo with a converted score: the piano button in the top bar.
2. When **MIDI file ready** appears, tap **Play** to hear it, **Save a copy…** to put the `.mid` file in a
   folder you choose, **Share…** to send it, or **Open with…** to open it in another app.

![MIDI file ready](../assets/screens/phone-midi-export.png){ .screen .phone }

If a PDF has no MusicXML yet, Stillwater offers to convert it first. That step uses your AI provider and may cost
money, so it shows the details and asks before sending anything.

The MIDI file belongs to its score, so the library doesn't list it separately. Converting an unchanged score again
gives you the same file; after you save an edit or change the transposition, a new file replaces it.

What you hear:

- Every part is on its own track, at concert pitch, with your playback transposition if you set one.
- Repeats, endings and D.C./D.S. jumps are written out in full.
- Written tempo changes, time signatures and dynamics are followed.
- Grace notes are left out, and trills play as plain notes. Gradual changes (ritardando, crescendo), staccato and
  fermatas aren't played. A part with no instrument sound in the file plays as piano in most apps.

The dialog lists the main things that were left out of your score. A MIDI file is only as accurate as the MusicXML,
so check a converted draft first.

## Convert a photo

1. Choose **+** (Add files). With the AI assistant on, **Sheet music to MusicXML** appears at the bottom.
2. Choose **Choose a photo** to pick one from your gallery, or **Take a photo** to use the camera. Hold the
   phone level over a flat, well-lit page and fill the frame with the music.
3. Choose **Convert**. Stillwater whitens the table around the page, evens out shadows and straightens each
   line of music along its own slope or curve, then reads it like a PDF page.
4. If it works, the photo and **"‹title› (MusicXML)"** are added to the folder chosen in the sheet, linked
   together. If you cancel, or nothing could be read, the photo isn't kept.

How it works: Stillwater finds each line of music on the page, straightens it, and sends it to your AI
connection as two overlapping halves, so the model sees the notes larger. It asks for the notes in ABC
notation, then builds and checks the MusicXML on your phone. The key, time signature and note length carry
over from line to line. If no lines of music can be found on a page that has music on it, the whole page is
sent at once instead, with a warning to check it closely: that is less accurate than line by line.

## What works best

- **Clear printed music**, with staves that are easy to identify. Check the result closely for piano and
  ensemble scores. During conversion only the first note of each chord is kept, and lyrics and grace notes
  are omitted.
- **A strong vision model.** In published tests the largest models read music much better than small or
  "flash" ones.
- **Photos that fill the frame with the music.** Tilt, a slight angle and page curl are straightened out line
  by line, and shadows are evened out. A small page in a big photo, with lots of table around it, is harder:
  lines can be missed. Compare the draft with the page.

Requests are billed by your AI provider. A page usually takes one request per line of music. Keep the screen
open while a **photo** is converted; PDFs are converted in the background.
