# Downloads

Everything that's on its way into your library (links you added, files being copied, videos
downloaded from your other devices, new uploads from subscriptions) appears on the
**Downloads** screen: the ⬇ button above Settings in the rail (tablet) or in the top bar (phone).
The badge shows how many items are waiting.

![Downloads](../assets/screens/tablet-downloads.png){ .screen }

## The queue

| State | Meaning | Buttons |
|---|---|---|
| **Downloading 42%** / Reading metadata… | In progress | ⏸ Pause · ✕ Cancel |
| **Queued** | Waiting for a free slot (or for Wi-Fi, see below) | ⏸ · ✕ |
| **Paused at 18%** | Stopped by you | ▶ Resume · ✕ |
| **Failed: …** | With the reason | ↻ Retry · ✕ |

- **Retry failed** / **Clear failed** at the top act on all failed items at once.
- Pausing a site download keeps what was downloaded; resuming continues from there. Direct-file
  downloads restart.
- ✕ cancels and removes the item.
- How many run at once: **Settings → Downloads → Simultaneous downloads** (1–4, default 2).

## Conversions

The **Conversions** tab on the same screen lists every score conversion, whether you started it from a
score or for several scores at once. The badge counts unfinished conversions along with downloads.

- Conversions to MusicXML run **one at a time** in the background. You can leave the screen or the app.
- MIDI files are made on your device, so they don't wait for those and never cost anything.
- A conversion of several scores shows its overall progress; tap it to see each score. A failure in one
  score doesn't stop or undo the others.
- ✕ cancels a conversion. One that hasn't started yet is removed from the queue without sending anything.
- ↻ retries a failed or cancelled conversion. If the draft was already downloaded, it's only saved, with no
  new request. If pages were already sent, Stillwater asks first, because your provider may charge again.
- Open a finished conversion to see its MusicXML draft or MIDI file.
- When a batch has ended, **Retry N not finished** starts its failed and cancelled scores again. If some were already
  sent, you can retry **Only the others**.
- If the device goes offline, or Android doesn't let the next score of a batch start in the background, that score
  shows *Waiting to start…* and Stillwater tries again every few minutes. Nothing has been sent for it. If a long batch
  keeps waiting, open Stillwater, or let it run in the background in Android's battery settings.
- **Clear finished** empties the list. Your scores and their MusicXML drafts stay in the library.

## Download settings

In **Settings → Downloads**:

- **Wi-Fi only**: downloads from links wait for Wi-Fi (shown as *Queued · waits for Wi-Fi*).
  Copying files from the device never waits. Applies to newly queued items.
- **Default quality**: pre-selected in the add sheet (Best, 2160p … 360p).
- **Download subtitles**: see below.

## Subtitles

With **Download subtitles** on, videos added from sites also save captions in your device's
language and in English, when the site has them (including auto-generated captions). They're
converted to SRT and offered by the player's **CC** button. Your other devices see and stream them
too.

## Subscriptions (new uploads, automatically)

When you paste a **playlist or channel**, the preview offers **Keep checking for new videos**:

- **Subscribe** (default): from now on, new uploads are added automatically, at the chosen quality,
  into the chosen folder. Turn on **Also add the N current videos** to grab the existing ones too.
- Stillwater checks every few hours (respecting *Wi-Fi only*) and adds each video once.
- Subscriptions are listed at the top of **Downloads** with when they were last checked, **↻ Check
  now**, **Check all now**, and **⊖ Unsubscribe** (downloaded videos stay).

Subscriptions only apply to links you subscribed to. **Nothing from your other devices is ever
downloaded automatically.**
