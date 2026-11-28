# Troubleshooting & FAQ

## My other device doesn't show up under "Add a device"

Work through these in order:

1. Stillwater is **open** (on screen) on **both** devices.
2. Both are on the **same Wi-Fi network**: not one on Wi-Fi and one on mobile data, not a guest
   network.
3. On Android 17+, the **local network** permission is allowed on both
   (*Android Settings → Apps → Stillwater → Permissions*).
4. A **VPN** on either device can hide the local network. Pause it and try again.
5. Some routers block devices from seeing each other ("AP/client isolation", common on guest and
   mesh networks). Check the router's settings.

## A device I added always shows offline (grey)

The same checks as above apply. A device is only online while Stillwater is open on it. Its
status updates automatically within about 15 seconds of it coming back.

## A video from another device won't play or stops

The other device went offline: it was locked, Stillwater was closed, or it left the Wi-Fi.
Re-open Stillwater there and tap **Try again**. For something you'll watch away from home, use
**Download to this device** first.

## A link won't add

Open the failed card to see the reason.

- **A site that used to work fails:** go to **Settings → Link downloader → Update yt-dlp**, then
  tap **Retry** on the video. Sites change often, and yt-dlp updates keep up with them.
- *"Video unavailable"*, *"Private video"*, *"Sign in to confirm…"*: the video isn't publicly
  available, so it can't be downloaded.
- *"No video found at that link"* / *"No downloadable video found on that page"*: neither yt-dlp
  nor the page's own tags expose a video.
- *"That link isn't a video"*: the address points to something else, such as an image or a document.
- *"Server responded 403/404"*: the link is private, expired or wrong.

Tap **Retry** after fixing a temporary problem such as a lost connection.

## The preview takes a long time the first time

On first launch Stillwater unpacks the link downloader (Python and yt-dlp) in the background.
Previews are quicker afterwards. Big playlists also take longer to list.

## A linked video ("Keep files where they are") stopped playing

The original file was moved, renamed or deleted, or its storage (for example an SD card) was
removed. Delete the entry and add the file again.

## Where are my videos stored? Are they backed up?

See [Settings → Library storage](settings.md). They're stored only on the device, with no cloud
backup, and **uninstalling the app deletes them**. To keep something, copy it elsewhere first,
or add it with *Keep files where they are* so it stays in your own folders.

## Does watching another device's video use storage on mine?

No. It streams. Only **Download to this device** stores a copy.

## Can I use it away from home?

Your own library: yes. Other devices: only when you're on the same network as them.
