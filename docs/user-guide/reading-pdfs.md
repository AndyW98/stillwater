# Reading PDFs

Tap a PDF in the library and it opens in Stillwater's own reader. It's meant for things like
sheet music or manuals that you want to keep next to your videos, on this device or on another one.

Use the [sheet-music tools](sheet-music.md) to draw on a PDF, manage versions, print with ink,
or record a performance.

## In the reader

- **Scroll** to move through the pages, top to bottom.
- **Pinch** to zoom, from 1× up to 4×. Once zoomed, drag with one finger to pan; vertical drags
  still move through the document.
- The bar at the top shows the title and **Page 3 of 12**. **Back** returns to the library.
- Pages are drawn as you reach them, so a long document opens quickly.
- Rotating the device keeps your place.

## Turn pages with a pedal or keyboard

A Bluetooth page-turn pedal (AirTurn, PageFlip, Donner and similar) or a keyboard turns pages while
the reader is open. Pedals pair as a Bluetooth keyboard, so pair it in Android's Bluetooth settings first.

| Next page | Previous page |
|---|---|
| Right arrow, Down arrow, Page Down, Space, Enter | Left arrow, Up arrow, Page Up |

Holding a key turns one page, not many, and the first and last page stop where they are. If your pedal
is mounted the other way round, turn on **Swap directions** in **Settings → Library & playback →
Page-turn pedal**. Keys only turn pages while the pages have focus, so they don't interfere with typing
in a dialog.

## Half pages and two pages side by side

By default pages scroll. Open the reader's **⋮ menu** to choose another layout; Stillwater remembers the
choice on this device.

- **Half pages** (best in portrait). The screen shows the top half of a page above the bottom half. Each
  turn replaces the half you have finished: the first turn puts the top of the next page above the bottom of
  the current one, so you can read on while you finish the bottom; the next turn brings in the bottom of the
  next page. Drag the divider between the halves to move it. Each page keeps its own divider position for
  that score, the way forScore does.
- **Two pages** (landscape, or a tablet or foldable that is wider than it is tall). Pages 1 and 2 show
  together, then 3 and 4, and so on; an odd last page is shown on its own. In portrait this falls back to
  scrolling. For one page at a time, choose **Scroll**.

Pedals and keyboard keys turn in these layouts too (including **Swap directions**), and so do taps when
you aren't drawing: tap the left side to go back, anywhere else to go forward. While drawing, use the pedal
or keys. Pinch to zoom as usual. Drawing works in every layout and lands on the page you draw on, and
**Concert Mode** uses the layout you chose. Outside Concert Mode, your place is saved as the page you are on (the left page in
two-page mode, the page you are finishing in half-page mode).

## Repeats, D.S. and D.C.

When a repeat, D.S. or D.C. sends you back to an earlier page (or a coda sends you on), place a link on
the score and the pedal follows it for you.

![A score page with a To Coda link and a D.S. link](../assets/screens/phone-reader-jump-links.png){ .screen }

To add one, open the reader's **⋮ menu** and choose **Repeat and D.S. links**:

1. Choose **Repeat**, **D.S.**, **D.C.** or **To Coda**.
2. Tap the place on the page where it is written.
3. Go to the page it jumps to, with the arrows in the bar or by scrolling, and tap the spot. It has to be on
   another page.

![The bar for adding a link, with Repeat, D.S., D.C. and To Coda](../assets/screens/phone-reader-jump-links-edit.png){ .screen }

Tap a link while the bar is open to remove it. **Done** closes the bar.

While you play, a link shows as a small label such as **D.S. → 2**:

- **Turn forward** (pedal, key, or tap in the half-page and two-page layouts) on a page with a link, and you
  go where it points instead of to the next page. Each link is followed **once**, then fades, so the second time
  round the music carries on. **To Coda** waits until you have taken a D.S. or D.C. If a page has several,
  they are followed from top to bottom. In **Half pages**, a link in the bottom half waits until you have
  finished that half.
- **Tap a link** to jump at any time, whether or not it is due.
- **Back to page 4** appears after a jump and undoes it. Turning back with the pedal does the same, so you
  retrace exactly what you played. In Concert Mode the button hides after a few seconds.
- Scrolling back to page one by hand starts again, with every link due. So does entering Concert Mode, or
  opening the score again. Swiping past a link never jumps.

Links belong to the [version](sheet-music.md) you are looking at, like ink. A new version starts with the links
of the one it was made from, and changing links in one version doesn't change them in another. They are kept in
backups. Links can be placed on scores on this device; they aren't shown when you read the score from another
device, and they aren't printed. In a [concert](concerts.md), each piece follows its own links.

## Concert Mode

For a performance, open the reader's **⋮ menu** and choose **Concert Mode**. The score goes to
page one, and everything else gets out of the way:

- The top bar, drawing tools, annotation handle and banners are hidden, and the system bars go too (swipe in from the
  screen edge to see them for a moment).
- The screen stays on.
- Drawing is off, so a stray stylus or finger can't mark the score.
- Pedals, keyboards, swiping and scrolling still turn pages.

A small handle sits at the top edge of the screen. Tap it to bring back the title and **Exit Concert
Mode**; they hide again after a few seconds. The Back button also leaves Concert Mode (it closes the
controls first, if they are showing) before it does anything else. Concert Mode is for this reading
session only: the next time you open a score it is off.

Leaving Concert Mode takes you back to the page you were practising on. Page turns during the
performance are never saved as your place, so practice always resumes where you left it.

To play several scores in a row, make a [concert](concerts.md): **Start concert** reads its PDF pieces
in Concert Mode as one continuous scroll, each from its page one, so the last page of one piece runs
straight into the next.

## It remembers your page

Stillwater remembers the last page you were on and reopens the file there. This works for a PDF on
this device and for one you read from another device (the place is stored on *this* device).

## Read a PDF aloud

Stillwater can read a PDF to you with the voice on your phone. Nothing is sent anywhere, and it works
offline once the voice is installed.
It's offered for books and for PDFs with no file type set, not for sheet music or programmes
(see [file types](organizing.md#file-types-sheet-music-books-and-programmes)).

1. Turn on AI in **Settings → AI** and set up **Read aloud** there (a one-time voice download).
2. In the reader, open **⋮ → Read aloud**. Reading starts at the page you are on.
3. A bar at the top shows the sentence being read. Use it to **pause and resume**, change the **speed**
   (0.75× to 2×, applied from the next sentence), **skip to the next page**, or **stop**.

Good to know:

- Reading follows its own position, so you can scroll or zoom meanwhile without moving it. It stops when
  you leave the reader or the app goes to the background. **Pause** takes effect at the end of the
  sentence being spoken.
- It reads the PDF's own text, in the order the file stores it. Page numbers and headers or footers that
  repeat on every page are skipped, and words split across lines are joined. Columns, footnotes and
  unusual layouts may be read in an odd order.
- A PDF that is only pictures of pages (a scan) has no text to read, and Stillwater says so rather than
  guessing; it doesn't try to recognise the pictures.
- Reading the text of a PDF needs **Android 15 or later**. On an older phone the PDF still opens and
  displays as usual, and Read aloud explains that it needs a newer Android.
- It also works on a PDF you are viewing from another device. The text is read from the temporary copy
  the reader already has; nothing more is downloaded.

## Viewing a PDF from another device

Open a PDF on one of [your other devices](devices.md) the same way as a local one. Stillwater first
brings a **temporary copy** over Wi-Fi (the reader shows a spinner while it arrives), because the
reader needs the whole file on this device.

- The copy lives in the app's temporary storage, **not in your library**. It's deleted when you
  close the reader, and any left over are cleared the next time the app starts.
- Nothing is added to your library by reading. To keep the PDF, tap **Download to this device** in
  the reader's top bar (it reads **Downloaded** once the copy is in your library), or long-press it
  in the list and tap ⬇.

## Play along with a converted score

If you converted the PDF with **Convert to MusicXML**, a play bar under the pages plays the music while a
cursor follows it on the page, and the pages turn as it goes. See
[Play along on the original page](practise-with-a-score.md#play-along-on-the-original-page).

## Open a file in another app

Tapping a file always opens it inside Stillwater: videos in the player, PDFs in the reader, notes in
the note view, MusicXML in the score viewer and photos (JPEG, PNG, WebP, GIF) in the image viewer, where you
pinch to zoom and double-tap to fit. Stillwater never sends a file to another app on its own.

To use another app, long-press the file to select it and tap **Open with** (↗) in the selection bar.
Android lists the apps that can open it, and you pick one. This works for any single file on this
device. A file Stillwater has no viewer for (`.epub`, `.zip`, `.docx`, …) shows *Select it and choose
Open with* when you tap it.

On another device, an *other* file can only be downloaded: tap it and confirm **Download ‹name› to
this device?** (or long-press it and tap ⬇). Then use **Open with** on the downloaded copy.

## If a PDF won't open

- *Can't open this PDF* when adding: the file is damaged or password-protected. Remove the
  password and add it again.
- *Couldn't load this PDF from the other device*: the device went offline or left the network
  mid-copy. Check it's online, then tap **Try again**.
- *Couldn't open this PDF* in the reader: tap **Try again**. If it keeps failing, the file may have
  been moved or deleted (see [Troubleshooting](troubleshooting.md)).
