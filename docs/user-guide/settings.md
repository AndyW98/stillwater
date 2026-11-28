# Settings

Open with the gear at the bottom of the rail (tablet) or in the drawer (phone).

| Section | What it does |
|---|---|
| **Appearance** | Pick a colour theme. It applies instantly and is remembered on this device. |
| **Your devices** | The devices you've added, with online status, and **⊖** to remove one. See [Your other devices](devices.md). |
| **Add a device** | Lists Stillwater installs found on your network that you haven't added yet, with **Add**. Also shows the name *this* device is visible as. |
| **Link downloader** | The installed yt-dlp version, and **Update yt-dlp** to fetch the latest release (from the yt-dlp project on GitHub). Update when links from a site stop working. |
| **Library storage** | Where the library's files are kept on this device, and how many videos and folders you have. |

## Colour themes

![Theme picker](../assets/screens/tablet-settings.png){ .screen }

| Theme | Look |
|---|---|
| **Still Water** (default) | Slate greys with a calm teal accent |
| **Midnight Indigo** | Deep blue with periwinkle |
| **Plum** | Dark purple with pink |
| **Forest** | Dark green with fresh green |
| **Ember** | Warm charcoal with orange |
| **AMOLED Black** | True black surfaces (saves power on OLED screens) with soft blue |
| **Daylight** | Light theme with deep teal |

<div class="grid-2" markdown>
![Daylight](../assets/screens/tablet-daylight.png){ .screen }

![Plum on a phone](../assets/screens/phone-plum.png){ .screen }
</div>

The library folder is the app's own storage, typically
`/storage/emulated/0/Android/data/app.stillwater/files`. It contains:

```
library/unsorted/…   videos not in a folder
library/f<number>/…  videos in a folder (one directory per folder)
thumbnails/…         generated thumbnails
```

Folders are kept in the app's database, so the directory names are numbers rather than folder
names. Manage your videos from inside the app rather than by editing these files.
