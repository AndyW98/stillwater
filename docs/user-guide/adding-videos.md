# Adding videos

Tap **Add video** while *This device* is selected. One sheet covers both ways of adding.

At the top, **Folder** chooses where the new videos go. It defaults to the folder you're
currently viewing, or *Unsorted*.

## From a link

Stillwater reads links the way [MeTube](https://github.com/alexta69/metube) does, using
[yt-dlp](https://github.com/yt-dlp/yt-dlp), so it works with YouTube, Vimeo and
[most video sites](https://github.com/yt-dlp/yt-dlp/blob/master/supportedsites.md), plus direct
links to video files.

1. Paste the address into **Video link**, or tap the clipboard icon to paste what you've copied.
2. After a moment, a **preview** appears: thumbnail, title, channel/uploader, length and site.
3. Pick a **quality** if offered (**Best**, or a cap such as 1080p or 720p). Only sizes the video
   actually has are shown. Lower quality means smaller files.
4. Tap **Add video** (or the keyboard's done key).

The video appears in the grid immediately with a progress bar. It's downloaded into the library
with the site's title and thumbnail.

**Playlists and channels.** If the link is a playlist, the preview says **Playlist · N videos**
with the first few titles. **Add N videos** adds each one as a separate item, all at the quality
you chose, into the selected folder.

**If the preview says it couldn't read the link,** you can still tap **Add link**. Stillwater
then also tries the page's own video tags, and the card shows the reason if that fails too.

| Works | Doesn't work |
|---|---|
| Video pages on sites yt-dlp supports, including playlists | Videos behind DRM (most paid streaming services) |
| Direct links to video files (`.mp4`, `.webm`, `.mkv`, `.mov`, …) | Private videos or ones that need you to be signed in |
| Other pages that publish their video openly (`og:video`, `<video>`) | |

!!! tip "When a site stops working"
    Video sites change often, which breaks downloaders until they're updated. Go to
    **Settings → Link downloader → Update yt-dlp**, then retry the failed video.

!!! note
    Only download videos you have the right to keep. Some sites' terms don't allow downloading.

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
