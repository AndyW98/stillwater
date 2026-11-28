# Backup & storage

## Why back up

Videos copied or downloaded into Stillwater live in the app's own storage, which **Android deletes
when the app is uninstalled**. A backup lets you move to a new phone or reinstall without losing
your library.

## Back up

**Settings → Backup & restore → Back up now**:

1. Choose whether to **Include video files** (the size is shown). Without them, the backup is
   small: folders, titles, links, tags, favourites, watch progress, subscriptions and your device list.
   Videos that came from a link can then be downloaded again on restore.
2. **Choose folder**: any folder you can pick, such as an SD card, a USB drive, or a folder your cloud
   app syncs. Stillwater creates `Stillwater backup <date>` inside it:

```
Stillwater backup 2026-11-28 0310/
  stillwater-backup.json          everything except the videos
  videos/Trips/Beach day.mp4      (if included) readable names, by folder
  videos/Unsorted/…
```

Progress shows in Settings and in a notification. The last backup's date and place are shown there.

## Restore

**Settings → Backup & restore → Restore…** and pick a `Stillwater backup …` folder. Before anything
happens you see what will be done:

- **copied from the backup**: videos whose file is in the backup;
- **downloaded again from their links**: no file in the backup, but it came from a link
  (switch **Re-download videos without a file** off to skip these);
- **linked files reconnected**: videos you'd kept in place, if the file is still readable;
- **skipped**, with the reason: already in your library, downloaded from another device
  (download it again from there), or no file and no link.

Restored videos keep their titles, dates, folders, tags, favourites and watch progress, and appear in
**Downloads** while they're copied back in. Nothing already in your library is replaced, so
restoring twice is harmless.

## Storage

**Settings → Library storage → Manage storage** shows:

- how much the library uses, next to other apps and free space on the device;
- usage **by folder** and the **biggest videos** (with 🗑 to delete);
- **Clean up**: **Delete watched videos** (copied/downloaded ones you've finished; linked files are
  never touched) and **Clear failed downloads**.
