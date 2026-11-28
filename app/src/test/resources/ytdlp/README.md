# yt-dlp JSON fixtures

- `generic-single.json`, `generic-playlist.json`, `direct-file.json`: real output of
  `yt-dlp --dump-single-json --flat-playlist` (2026.11.23) against local test pages
  (an `og:video` page, a page with two `<video>` tags, and a direct `.mp4`).
- `site-video.json`, `site-playlist.json`: **hand-written**, shaped like a YouTube response using
  yt-dlp's documented info-dict fields (`formats[].height`, `uploader`, `duration`, flat playlist
  entries with `_type: "url"`). Real site responses weren't reachable when these were made.
