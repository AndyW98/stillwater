# Scraping third-party video pages (design)

**Why:** pasted links from non-YouTube sites often find nothing, where MeTube does. The owner wants
Add link to find videos on third-party sites.

**Causes found:** the bundled yt-dlp (2025.11.12) never updates itself; the built-in page scanner
runs only after Add (never in the preview); HLS/DASH manifests are treated as files (the playlist
text is saved, not the video); the scanner ignores manifests, `<iframe>` embeds and media URLs in
player scripts.

**Approaches considered:**
1. *Fallback scanner around yt-dlp (chosen):* keep yt-dlp first; when it finds nothing, scan the
   page ourselves and send streams/embeds back through yt-dlp. Small, testable, same pipeline.
2. *Headless browser (WebView) to run page scripts:* catches JS-only players but is slow, fragile
   and hard to test; out of scope (MeTube doesn't either).
3. *Only update yt-dlp:* fixes broken site extractors but not pages yt-dlp's generic scanner misses.

**Design:**
- `LinkResolver` returns direct files, streams (`.m3u8`/`.mpd`, HLS/DASH MIME types), embeds
  (`<iframe>`, minus ads/widgets) and media URLs found in the raw page source (incl. JSON-escaped).
- `ScrapingLinkExtractor` wraps yt-dlp: `inspect` falls back to the scan (one result → single
  video, several → a pick list like a playlist); `download` of a page yt-dlp rejects retries the
  first stream/embed through yt-dlp. Direct files still go through the plain HTTP path.
- Manifests never count as direct media: they go to yt-dlp, which merges segments with ffmpeg.
- yt-dlp updates itself in the background at most once a day; Settings shows when it last checked.

**Non-goals:** pages that build the player only in JavaScript, DRM, sign-in-only videos.
Every ingest still goes through `IngestPipeline`; no locked decision changes.
