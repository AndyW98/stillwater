# Adding videos

Tap **Add video** while *This device* is selected. One sheet covers both ways of adding.

At the top, **Folder** chooses where the new videos go. It defaults to the folder you're
currently viewing, or *Unsorted*.

## From a link

1. Paste the address into **Video link**, or tap the clipboard icon to paste what you've copied.
2. Tap **Add link** (or the keyboard's done key).

The video appears in the grid immediately with a progress bar and is downloaded into the library.

**Which links work**

| Works | Doesn't work |
|---|---|
| Direct links to a video file (`…/clip.mp4`, `.webm`, `.mkv`, `.mov`, …) | Big streaming sites that load video through scripts or DRM |
| Web pages that openly publish their video (Open Graph `og:video`, or an HTML `<video>` / `<source>` tag) | Links that need you to be signed in |

If a link can't be used, the card says **Couldn't add** and the reason is shown when you open it,
for example *"No downloadable video found on that page. Paste a direct link to a video file instead."*

## From files on the device

1. Choose whether to turn on **Keep files where they are**:
    - **Off (default): copy.** The video is copied into Stillwater's library. The original stays
      untouched, and you can delete it later if you like.
    - **On: link.** Nothing is copied. Stillwater indexes the file where it is and plays it from
      there. This saves space, but if you move or delete the original, the video stops playing.
2. Tap **Choose files** and pick one or more videos in the system file picker.

## While a video is being added

- The card shows **Adding… 42%** with a progress bar (a spinner when the size isn't known yet),
  then **Reading metadata…** while the duration and thumbnail are read.
- It continues in the background with a notification, even if you leave the app.
- When it's done, the card shows the thumbnail, duration and size.

## If adding fails

The card turns red with **Couldn't add · tap for details**. Tap it to see the reason, then
**Retry**. Partial downloads are cleaned up automatically. Delete the card if you don't want it.
