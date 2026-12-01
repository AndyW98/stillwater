# Sheet music

Open a PDF score in the reader. Stillwater keeps your notes in separate ink layers and saves each
version with its date, device, and optional name. The PDF you added stays intact.

![A sheet-music PDF with the ink toolbar and the selected Concert version on a tablet](../assets/screens/tablet-reader-ink.png){ .screen }

## Draw and save a version

1. Tap **Draw** to open the toolbar. Choose one of the three pens, the highlighter, or the eraser.
2. Use **Undo** and **Redo** for draft edits. You can erase an earlier version's ink while making
   a new version. The earlier version keeps its original markings.
3. Tap **Save version** to name this branch of the score. Leave the name blank for an unnamed
   version. Stillwater also saves unnamed drafts after two minutes without drawing, when you
   leave the reader, and when the app goes into the background.

### Erase ink

The toolbar has one eraser. Its menu (the arrow beside the eraser, which names the mode in use)
switches between two modes, and Stillwater remembers the one you used last:

- **Stroke eraser** removes the whole stroke you touch.
- **Partial eraser** removes only the part you rub over and keeps the rest, splitting a stroke in
  two when you erase its middle. Choose **Small**, **Medium** or **Large** for how much each pass
  removes. The size is the same on the page at any zoom.

Both modes erase ink only, never the PDF or its printed markings, and the remaining ink does not
move. **Undo** and **Redo** work in both modes. Erasing earlier versions' ink works the same way in either mode:
the earlier version keeps its markings, and the new version records what you erased.

Keep drawing mode on and close the toolbar to draw with a stylus while using a finger to turn
pages. Reopen the toolbar to draw with a finger.

## Pick a version

Use the version picker on the reader's top bar to open **Original** or a saved version. When a score
opens, Stillwater chooses the newest version from this device or an online peer. That selection stays
fixed while you play.
Choose an earlier version and draw to start another branch from it.

Stillwater matches identical original PDFs by SHA-256, even when the copies have different
names. Your allowlisted devices share the version tree while online. A version that needs
ink from an offline device shows **Needs** and the device's name. Peer ink is streamed into
memory. Draw on a score in **This device** to save a new layer, including when its parent
version lives on another device.

## Print

Pick the version you want in the reader. Open **Reader options → Print**. Android shows your
printers and **Save as PDF**. The printed pages include the chosen version's saved ink.

## Record while you play

1. Open a score in **This device** and tap the microphone. Allow microphone access when Android
   asks. A red timer shows while the microphone is recording.
2. Tap **Stop recording**, leave the reader, or put the app in the background to finish the recording.
3. Open **Reader options → Recordings of this score** to play it. Stillwater stores the AAC audio
   in the score's folder as `<score title> — recording <yyyy-MM-dd HH:mm>`.

Backups include the local version layers. Restoring the score brings its layers back. A recording
link is restored when both the score and the recording are in the library.
