# Practise with a score

When you open a MusicXML score, a bar under the music lets you hear it played back and practise
with a metronome. It works offline and never needs AI. Playback is optional: leave the bar alone
and the score is just a score. The score always shows the system bars and a **Back** button at the top;
it never goes full screen (Concert Mode is for PDFs).

## Play it back

- **Play / Pause** plays the first part and voice by default; a piano-style part written on two
  staves plays both staves together. Rests are silent and tied notes sound as one long note. The
  highlight follows the score’s reference voice.
- **Tempo** is set with **− / +** (4 quarter notes per minute a step, 40 to 208), or tap the
  **♩ = 100** and type a number, then press **Done** or **Enter** (or tap elsewhere). A value out of
  range is set to the nearest allowed tempo, a decimal is rounded, and anything that isn't a number
  is ignored; a short note under the bar says what happened, and the click carries on. **− / +** go
  on from the tempo you typed. It starts at the tempo written in the score, or 100 if there is none.
  The metronome and playback always share this one tempo. You can change it while playing: the music
  changes tempo at its next beat and carries on from the same place. Metronome and Notes can be
  switched while playing too.
- **Stop** appears while playing or paused and returns to the start.
- Playback stops when you leave the score, start editing, or send Stillwater to the background.

## Start from a bar or note

While stopped or paused, tap a note to select its onset, or tap the staff between notes to select the
start of its bar. The highlight shows where **Play** will begin. Press **Play** after pausing without
choosing a new position to continue exactly where you paused. Taps while playing leave the music
playing from its current position. **Clear** returns the chosen start to the beginning of the score.

## Loop a few bars

Switch **Loop** on to repeat a range of bars. It starts as the bar you chose and the three after it.
Adjust it with the **− / +** steppers on each end ("Loop bars 5 to 8"), and close it with **×**.

- Playback starts at the loop's first bar and goes round until you press **Stop**. If you chose a
  start bar inside the loop, the first lap begins there and later laps begin at the loop's start.
- **Count-in each time** puts one bar of clicks before every lap (otherwise the **Count-in** chip
  leads the first lap only).
- The Metronome, Notes and tempo work as usual, and you can change the range while playing: playback
  carries on if it is still inside the new range, otherwise it goes to the new start.
- A loop never changes your saved reading position.

## Repeats and D.S. / D.C.

When the score has repeat signs, 1st and 2nd endings, or D.S. / D.C. marks written into the MusicXML
(segno, coda, Fine, To Coda), a **Repeats** chip appears and is on. Playback then plays the bars in
the order a player would: it goes back at `:|`, takes the 1st ending the first time and the 2nd the
second, and follows D.C. / D.S. al Fine or al Coda. The cursor shows the written bar being played,
so it jumps back when the music does. Switch **Repeats** off to hear the bars once, in print order.

- On the way back from a D.C. or D.S. repeats are not taken again, and the last ending is played.
- A loop follows this order within the chosen range. A chosen bar sounds each time it occurs in
  the repeat, and the bars outside the range are left out.
- Marks Stillwater can't find a target for (a D.S. with no segno) are ignored. Only marks written as
  repeat barlines, `<ending>` and `<sound dacapo/dalsegno/fine/tocoda/segno/coda>` are read, not
  text such as "D.C. al Fine" on its own.

## Metronome and count-in

The metronome is independent of playback: switch **Metronome** on and it clicks straight away, whether
the music is stopped, paused or playing, and while you move around the score.

- It clicks every beat of the time signature (a beat is the bottom number's note, so 6/8 clicks six
  eighths), with a higher click on beat 1. Next to the switch it shows the time signature and a dot
  per beat, lit in time. Switch **Accent beat 1** off for even clicks.
- The time signature is the one of the bar where playback will start (4/4 if the score has none).
  While the music plays, the metronome follows its bars, including changes of time signature.
- Pausing or stopping the music doesn't stop the metronome, and switching the metronome off doesn't
  stop the music. Only the **Metronome** switch turns it off (or leaving the score).
- **Playback joins the metronome, never the other way round.** Press **Play** while it ticks and the
  click keeps its beat; the music comes in on the right beat and **Waiting for the beat…** shows
  until it does:
    - from the start of a bar, on the metronome's next beat 1;
    - from a note, on the next beat with the same number in the bar (a note on beat 3 comes in on a
      beat 3; a note between beats comes in that far after the beat);
    - a pickup comes in on the last beats of its bar (a one-beat pickup in 4/4 on beat 4);
    - after a pause, Play comes back in on the beat the music paused in, repeating that beat.
- Change the tempo while it ticks and the click changes at its next beat. While the music plays, it
  and the click change tempo together at the next beat, without a gap.
- **Count-in** plays one bar of clicks before the music starts. With the metronome running, it
  makes the music wait at least one whole bar of the metronome instead.
- With the metronome off, playback starts at once, as before, and clicks only for a count-in or
  for the bar of clicks before an entry after skipped rests.
- Switch **Notes** off to hear only the clicks, with the highlight still moving across the score.

## Skip the bars you don't play

When the part has bars that are only rests (a whole-bar rest, a run of rests or a multi-measure
rest), a **Skip rests** chip appears under the music. Switch it on and playback jumps over those
bars, so a rehearsal goes straight from one entry to the next:

- Before each bar that follows skipped bars you hear **one bar of clicks** at the current tempo, so
  you can count yourself in; the highlight is already on the note you come in on.
- A bar that is still sounding a note tied from the bar before is played, not skipped.
- Tap a note in a rest run (or press Play from one) and playback starts at the next bar you play,
  with the same bar of clicks. Rests at the very end are not played.
- It is off by default and Stillwater remembers your choice. It can only be changed while stopped.
- It works with loops and repeats: a rest bar inside a repeat is skipped every time round, and a
  loop that begins or ends in rest bars gets a bar of clicks before each lap.

## Choose a staff, part or voice

A converted score with alternative lines starts on **Top staff**. To hear the other line, stop
playback and choose **Bottom staff** in the part menu. The original PDF stays intact, and your
selection carries across pages, pauses, seeks and loops for the current practice session.

A grand-staff instrument starts with **Both staves**. An ensemble identified in the MusicXML starts
with **All parts**. For a score with unmarked part grouping, Stillwater starts on the top part and
offers the other parts in the picker. The linked PDF or photo play bar shows the active selection
and has the same choices in **Play-along options**.

**Accompaniment** adds other written voices more softly on scores whose parts can play together. **Skip rests** skips bars where the
chosen selection is silent, and **Notes** mutes both the selection and accompaniment. Secondary
staves are followed by the bar where the score map identifies them.

## Transposing instruments

If the score is for a transposing instrument (set in **Score settings**), playback is at **concert
pitch**, the pitch that actually sounds. Use the **Concert pitch / Written pitch** chip to hear the
notes as written instead. Accompaniment moves to the same key as the selected voice.

### Playback transposition

The **Transpose** chip on the practice bar (or **Transposition** in the play-along options menu) changes only
how the notes *sound*. The notation and the MusicXML file are never changed.

- **In the file** shows what the score says: if it has MusicXML `<transpose>` information, its written
  notes already sound that far from the page (a B♭ clarinet's written C sounds a whole step lower, **−2**).
  Without it, the notes are taken as sounding as written.
- Pick an **instrument** to say what the part is: Concert C (0), B♭ clarinet or trumpet (−2), A clarinet (−3),
  E♭ alto sax (−9), E♭ clarinet (+3), F horn (−7), B♭ tenor sax (−14), E♭ baritone sax (−21). The number is
  always how far the written note *sounds* from the page. Choosing the instrument the file already declares does
  not transpose twice: your choice replaces the file's value rather than adding to it.
- **Adjust** adds up to ±24 semitones on top, for every pitched part.
- The active setting is shown as, for example, **Sounding −2 (B♭)**, so a pitch change is never a surprise.
  Percussion is never transposed. A note moved outside the playable range (MIDI 0 to 127) is left out.
- **Reset to original** puts everything back as the file has it. The setting is remembered for each score on this
  device and is not saved into the score or any backup of it.
- The same dialog lists **Instruments in this score**: for each part its name, instrument, MIDI channel and
  program, the *written* transposition the file states, the *playback* transposition you hear, clef and staves.
  Anything the file leaves out reads **Not set**. Viewing never changes the score. **Edit instrument settings**
  lets you override the sounding transposition and MIDI program for one part; **Reset to imported** undoes it.

Scores play with a simple tone, so the MIDI program is kept and shown but doesn't change the sound yet.
[The score's MIDI](#play-the-scores-midi) and other [MIDI files](midi-files.md) play with instrument sounds.

## Play along on the original page

A PDF or photo you converted with **Convert to MusicXML** stays on the **original page**: your edition,
your page breaks and your pencil marks. A **play bar** along the bottom plays the converted MusicXML, and
a cursor moves across the page in time with it.

![The play bar under a converted part, with bar 17 chosen and marked on its line](../assets/screens/phone-reader-play-along.png)

- **The measures** run along the play bar in order, numbered, with a short tick where a new line starts and
  a tall one where a new page starts. **Tap** a measure, or **drag** along the bar, to choose where to start.
  While paused or stopped, the page turns to the chosen bar without changing the saved reading page.
  While playing, the dot on the bar follows the music.
- You can also **tap a measure on the page** to start there, where Stillwater is sure which measure it is.
  A tap directly on a reliably mapped notehead selects that note. If the map only identifies the line,
  use the play bar to choose a measure.
- **Play / Pause**, **Stop**, **− / +** and the typed tempo (also while playing), **Metronome** and **Loop**
  sit on the bar (on a narrow screen, swipe them sideways for the rest); the metronome works here just as under a MusicXML score. The options button (sliders) has
  **Count-in bar**, **Accent beat 1**, **Play the notes**, **Count-in each loop**, **Follow repeats** and
  **Skip rests** (when the score has them) and the tracking choice. Hiding the play bar stops the music and
  the metronome.
- **Loop:** switch it on and the strip shows the looped bars as a band; **drag** along the strip to set
  its first and last bar (a tap still chooses where to start), or use the steppers that appear below
  ("Loop bars 5 to 8"). The cursor goes round the loop on the page, turning back to the first page of
  the loop when it wraps.
- **Tracking:** **Cursor** (the default) draws a thin line across the staff at the note being played,
  moving smoothly with the beat. **Note highlight** draws a soft box over the note instead. **Tracking off**
  draws nothing. The choice is kept for all your scores.
- **Page / MusicXML / MIDI**, under the top bar, chooses the view, even while playing: the music carries on from
  where it is. A score opens on its page the first time; after that it remembers whether you last used the page or the
  MusicXML. Tap a note in the
  MusicXML view while paused or stopped to start from that note. To correct notes, open the MusicXML file itself (see
  [Fix a score](convert-sheet-music.md#fix-a-score)).
- **Pages turn by themselves** when the music reaches a line that isn't on screen, in every layout. In
  **Half pages**, reaching the bottom half of a page brings the top of the next page in above it. To turn
  sooner, or not at all, see [Turn pages ahead of the music](#turn-pages-ahead-of-the-music).
- The view chooser is always there outside Concert Mode, even with the play bar hidden or while drawing. Without a
  converted score there is a button in its place: **Convert to
  MusicXML** (when the AI assistant is on and the PDF is sheet music) or shows the conversion progress, and while
  Stillwater looks for the score it reads **Finding MusicXML…**. Concert Mode hides it; leaving Concert Mode brings it back.
- **×** hides the play bar for this score. **⋮ → Play along (MusicXML)** brings it back. It's hidden in
  Concert Mode and while you draw (the music keeps playing).

### Play the score's MIDI

Choose **MIDI** to hear the score with instrument sounds, its written tempo changes and its dynamics. Stillwater makes
the MIDI on your device the first time, and again after the score or its transposition changes. It's free and works
offline. A MusicXML file without a PDF has the same choice between **MusicXML** and **MIDI**, and so does a photo.

![The MIDI view of a score, at the bar chosen on its page](../assets/screens/phone-score-midi.png){ .screen .phone }

- The MIDI starts from the place you had chosen in the score.
- The [MIDI controls](midi-files.md#play-it) replace the play bar while the MIDI is in use.
- Switch to **Page** or **MusicXML** while it plays and the music carries on. The cursor or highlight follows it there,
  through repeats, loops and tempo changes, and pages turn as usual, also
  [ahead of the music](#turn-pages-ahead-of-the-music) if you chose that.
- While it's paused, tap a note or bar in the page or the MusicXML to move the MIDI there. In a repeated passage it goes
  to the closest time that bar is played.
- **×** closes the MIDI and goes back to the play bar, at the place the MIDI had reached. Leaving the MIDI view while
  it isn't playing does the same.

The place is marked only when the MIDI plays exactly the notes the score shows. If it doesn't, for example because you
have edits you haven't saved, the MIDI still plays and a line above its controls says that its place isn't marked.

### Turn pages ahead of the music

Open the play bar's options (sliders) and choose **Automatic page turns…**. The choices apply to all your scores.

- **Turn pages with the music** switches automatic turns on or off.
- The slider sets how many **bars before the next page** the turn comes, from 0 (when the music gets there, the
  default) to 8. Bars are counted as they are played, so repeats, D.S. jumps, loops and skipped rests are included,
  and the tempo doesn't matter.

![The coming turn marked with a flag on the page and on the play bar](../assets/screens/phone-reader-page-turn.png)

With a lead set, a **flag** on the page and on the measures shows the bar where the page will turn, and the play bar
says so ("Turns to page 2 at bar 23"). Tap **Auto-turn** beside it to switch automatic turns off at once.

**Your own turns always win**, by pedal, key, tap or scroll:

- Turn back after an early turn and you return to where you were, even across a repeat. That turn then waits until
  the music gets there.
- Turn to a page the music isn't on and automatic turns pause. They start again when the music reaches your page or
  goes back to a repeat or the start of a loop, when you press Play again, or when you tap **Follow the music**.

A page with only a few bars stays for at least half of them, however long the lead. In **Half pages** the early turn
shows the rest of the page being played, and the next page's top comes in when the music reaches the bottom half.
Where Stillwater isn't sure which page or line a bar is on, the page turns only when the music gets there. In Concert
Mode there are no early turns.

### When Stillwater isn't sure

Stillwater never guesses note by note. Where it couldn't match the printed notes to the MusicXML, it
marks the **whole measure** (a soft box), and where it couldn't even find the bar lines, the **whole
line**. The play bar says how much of the score is followed note by note. If you edit the MusicXML so
that a measure's notes change, that measure is followed by the bar from then on; if you add or delete
measures, tracking stops for that score and the bar says to convert the pages again.

Photos work the same way: tap the photo in your library to open it in Stillwater (pinch to zoom,
double-tap to fit), and the play bar appears if it has a converted MusicXML.

## Limits in this version

- Playback uses the tempo you choose. Written tempo changes later in the score are ignored.
- Tapping a note selects it only in the reference voice (the first part's first voice). A tap on another
  voice's note, or anywhere else in a bar, selects the start of that bar.
- Cue notes and grace notes don't sound. Percussion (unpitched) notes are silent.
- A loop is steady on the sound's side (it loops without a gap), but the seam between laps, the
  metronome's steadiness and how quickly it responds (the sound is prepared a few hundredths of a second
  ahead) need checking on a phone.
- The metronome's time signature follows the score; it can't be set to a different one.
- The metronome stops when you leave the score, start editing it, or send Stillwater to the background.
- To follow the other staves on the original page, convert the score again if it was made with an older
  version. Note-by-note highlighting uses the reference staff. Handwritten music still needs close review.
- The sound is a plain tone, meant for pitch and rhythm rather than for listening pleasure.
