# MIDI files

A MIDI file (`.mid`, `.midi`) holds the notes of a piece rather than a recording of it. Add one like any
other file: [pick it, paste a link to it](adding-videos.md), share it to Stillwater from another app, or open it
with Stillwater from a file manager.

A MIDI file you add is listed in your library like any other file. One that Stillwater
[made from a score](convert-sheet-music.md#convert-to-midi) isn't listed separately: it's a view of that score, next to
its page and its MusicXML ([Play the score's MIDI](practise-with-a-score.md#play-the-scores-midi)). If you open such a
file from **Downloads**, **Open score** takes you to the score. If you delete the score, its MIDI file appears in the
library.

Tap the file to see what it holds:

![A MIDI file with its tracks on the left and its notes on a piano roll](../assets/screens/tablet-midi.png)

- **Length**, **Tempo**, **Meter** and **Key**, with how often each changes during the piece. The meter and key
  appear only when the file states them.
- Every **track**: its name, channel, instrument, number of notes and range (middle C is C4). Channel 10 is drums.

## Look through the notes

The **piano roll** shows every note against time: higher notes are higher up, longer notes are wider, and each track
has its own colour. The numbers along the top are bars, or minutes and seconds when the file has no bars. On a phone,
switch between **Piano roll** and **Tracks** at the top.

- **Drag** to look around, and **pinch** or use the zoom buttons to see more or less time at once.
- **Tap a note** to see its track, pitch, bar, time, length and velocity (how hard it is struck). **Start here** moves
  playback to it. The buttons with arrows go to the previous and next note.
- **Tap anywhere else**, or on the numbers along the top, to move playback there.
- **The eye beside a track** hides its notes, so you can see the others better. A hidden track still plays.

The roll follows the music while it plays. If you look somewhere else meanwhile, it stays there until you tap
**Follow the music**.

It shows the notes exactly as the file has them. It isn't sheet music: a MIDI file doesn't say how its notes were
written down.

## Play it

Tap **Play** at the bottom. Every track plays with its own instrument, and channel 10 with drums. The first time you
play a file, its sounds take a moment to load. Playing needs no connection and no other app.

- **Position:** drag the slider to move through the piece, while it plays or while it's paused.
- **Speed:** **−** and **+** change it in steps of 10%, from 25% to 200%, without changing the pitch. The file's own
  tempo changes are kept, and the tempo you hear is shown beside the speed. Tap the number for the original speed.
  While the piece plays, a new speed starts on the next beat.
- **Metronome** clicks along with the beats, including tempo and meter changes. If it's already clicking when you
  press Play, the music comes in on the right beat.
- **Loop** repeats four bars from where you are. Use the buttons beside the bar numbers to change them.

A phone call pauses the music and it carries on afterwards. Leaving the app pauses it too, and keeps your place.

A file timed by the clock instead of by beats has no bars, so it has no metronome or loop. If the file doesn't state
a meter, the bars are counted in 4/4. Playback is mono.

## Play it in a concert

Long-press a MIDI file in the library and tap **Add to concert**, or use **Add pieces** in the concert. It can sit
between PDF and MusicXML scores; see [Play the concert](concerts.md#play-the-concert).

## Share it or save a copy

With the file open, use the buttons at the top:

- **Share** sends it to another app.
- **Save a copy** puts it in a folder you choose, on the device or in a cloud app such as Drive.
- **Open with another app** opens it in a sequencer or notation program.

The file goes out under its title and is exactly the file you added, byte for byte. Stillwater never rewrites it:
speed, loops and the metronome only change what you hear.

On another of your devices you can view its MIDI files without
copying them; **Download to this device** keeps a copy, which you can then share or save.

## If a file is damaged

When part of a file can't be read, Stillwater shows the rest and says which track is affected. A file that
isn't MIDI, or has nothing readable in it, isn't added: **Downloads** shows the reason. Files over 16 MB or
with more than a million events are too large to open.

Some files hold several separate patterns instead of one piece (MIDI "format 2"). Stillwater lists each
pattern with its own length, and plays the one you choose beside the speed.
