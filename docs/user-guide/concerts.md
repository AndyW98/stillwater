# Concerts

A concert is an ordered programme of your sheet music. Build it before the performance, then play it
in **Concert Mode**: the PDF scores read as one continuous scroll, each from its page one, and the pedal
moves straight on from one piece into the next. Concerts live on this device and work offline.

A score can be in any number of concerts. Adding it to a concert links the file in your library; it is
never copied. Taking a piece out of a programme, or deleting a concert, never deletes the score.

## Find your concerts

Open the folders sidebar (on a phone, the **☰** menu) and choose **Concerts**, just under
**Favourites**. When the sidebar is hidden on a tablet, **Concerts** is also one of the chips above the
library. It isn't shown while you browse another device.

Concerts are split into **Upcoming** (soonest first, then concerts without a date) and **Past** (most
recent first). A concert becomes past the day after its date.

![The Concerts view on a tablet: upcoming and past concerts](../assets/screens/tablet-concerts.png){ .screen }

## Make a concert

Tap **New concert** and give it a name. The date, venue and notes are optional; you can add or change
them later from the concert's **⋮** menu (**Edit details**). The same menu deletes the concert.

## Add scores

There are two ways in:

- **From the library.** Long-press a score, tap any other scores you want, and tap **Add to concert**
  in the selection bar. Tick every concert the scores should be in, or type a name under **New
  concert** to make one straight away. A box shows a dash when only some of the selected scores are
  in that concert. Files that aren't sheet music (videos, books) are left out.
  The checked box confirms the scores are in the concert. Newly added scores wait in its **Unordered** list.
- **From the concert.** Tap **Add pieces**, tick the scores (search narrows the list by title, composer, instrument or tag) and tap **Add**.
  They go to the end of the performance order.

Sheet music PDFs, imported MusicXML scores and [MIDI files](midi-files.md) can be added, in any mix. For a MusicXML draft generated from a PDF,
add its original PDF. The draft is still available from the original score. The same goes for a MIDI file
Stillwater made from a score: add the score.

## Put them in order

A concert has two lists: the **Performance order** and, under a line, **Unordered**. Long-press a
piece's handle (the **≡** on the left) and drag it to a new place. Drag it across the line to move it
between the two lists. The order is saved when you lift your finger.

Each piece's **⋮** menu does the same without dragging: **Move up**, **Move down**, **Add to
performance order** or **Move to Unordered**, and **Remove from concert** (the score stays in your
library).

![A concert's programme: the performance order above, Unordered below](../assets/screens/tablet-concert-programme.png){ .screen }

The programme is only edited here. Nothing in Concert Mode can reorder it.

## Check before playing

Tap the check or warning icon in the programme header to open **Pre-concert check**. It checks the
pieces in **Performance order** and shows which scores have a readable copy stored on this device. A score streamed from another device, or a temporary view of one, is never counted as a copy and won't survive losing that device. A linked
file can depend on another app or storage provider. Open it offline to verify it, or import a copy.
The check also flags recent PDF annotations that depend on another device and missing local version
files. To add a score from another device, first use **Download to this device** in that device’s
library, then add the local copy to your programme.

The checklist shows battery, Do Not Disturb and possible pedal or keyboard input. Press the pedal
while the checklist is open to verify that it sends a page-turn key. Enter your expected recording
length to compare free space with the estimate at your current recording quality. Use 0 if you won’t
record. If you won’t need Wi-Fi on stage, you can turn it off in Android Quick Settings. Tap **Check
again** after making changes. The checklist is available from the programme before you start playing.

## Play the concert

Tap **Start concert**. The first piece of the performance order opens in Concert Mode at page one
(pieces still in Unordered aren't played).

- **One continuous scroll.** PDF pieces that follow each other in the performance order read as one
  document: after the last page of a piece comes page one of the next, with no title, divider or extra
  gap in between. Scroll, or turn with your pedal or keys, straight across; turning or scrolling back
  from page one of a piece goes to the last page of the piece before it. Each piece keeps its own
  annotations on its own pages.
- [Repeat and D.S. links](reading-pdfs.md#repeats-ds-and-dc) work here too, each piece following its own.
- Turning back on the very first page stays where you are, so a stray press can't lose your place.
- Tap the handle at the top edge to bring the controls back for a few seconds: the piece you're in and
  where it is in the concert (**2 / 7 · Next: …**), **Previous piece**, and **Next piece**. Previous
  and next jump to page one of that piece.
- To go straight to any other piece, tap the title in those controls and pick it from the list. It opens at page
  one. The controls stay up while the list is open.
- The back arrow at the top stays visible. Tap it once to end the performance and return to the
  concert. Android Back also works once the controls are closed.

![Choosing another piece in Concert Mode](../assets/screens/phone-concert-pieces.png){ .screen }

**MusicXML pieces** open on their own in the score viewer, with the same previous / next / end
controls above the score. The scroll stops before one: turning forward on the last page before it opens
it, and turning forward at its end opens the next piece (and the scroll of PDFs after it) at page one.
The same happens around a score that can't be opened.

**MIDI pieces** also open on their own, as a [piano roll](midi-files.md#look-through-the-notes) with the play bar
under it. Nothing sounds until you tap **Play**: not when the piece opens, and not from the pedal. The position,
speed, metronome and loop work as they do outside a concert, and each piece starts at its beginning at its own
speed. A MIDI file has no pages, so turning forward goes straight to the next piece and stops the music if it is
still playing. Turning back stays where you are.

![A MIDI piece in Concert Mode, with the piece controls at the top and the play bar below](../assets/screens/tablet-concert-midi.png){ .screen }

**Half pages and Two pages.** These layouts turn through one score's own pages, so with either of them
chosen each piece is played on its own: turning forward on its last page opens the next piece at page
one, and turning back on page one stays. Choose **Scroll** in the reader's options before the concert
for the continuous scroll. (Two pages only applies on a wide screen; on a narrow one the reader scrolls,
and so does the concert.)

Playing a concert never changes where you were practising: each score still reopens at your practice
page when you open it from the library.

## Backups

Backups include your concerts and their programmes. Restoring matches concerts by name, so restoring
twice doesn't make duplicates, and only pieces whose scores were restored come back.
