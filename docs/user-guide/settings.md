# Settings

Open with the gear at the bottom of the rail (tablet) or in the drawer (phone).

| Section | What it does |
|---|---|
| **Your devices** | The devices you've added, with online status, and **⊖** to remove one. See [Your other devices](devices.md). |
| **Add a device** | Lists Stillwater installs found on your network that you haven't added yet, with **Add**. Also shows the name *this* device is visible as. |
| **Library storage** | Where the library's files are kept on this device, and how many videos and folders you have. |

The library folder is the app's own storage, typically
`/storage/emulated/0/Android/data/app.stillwater/files`. It contains:

```
library/unsorted/…   videos not in a folder
library/f<number>/…  videos in a folder (one directory per folder)
thumbnails/…         generated thumbnails
```

Folders are kept in the app's database, so the directory names are numbers rather than folder
names. Manage your videos from inside the app rather than by editing these files.
