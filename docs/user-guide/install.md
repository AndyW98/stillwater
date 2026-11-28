# Install

Stillwater isn't in an app store. You install the APK file directly ("sideloading").

**Requirements:** Android 8.0 or newer. For streaming between devices, all of them need to be on
the same Wi-Fi network.

## 1. Get the APK

=== "From CI (easiest)"

    Every pipeline on the project's default branch builds a debug APK.

    1. In GitLab, open **Build → Pipelines** and pick the latest successful pipeline.
    2. Open the **assemble-apk** job and use **Download artifacts** (right-hand panel).
    3. Inside the archive, in `app/build/outputs/apk/debug/`, pick the APK for your device (below).

    Artifacts are kept for 30 days.

=== "Build it yourself"

    See [Building](../developer/building.md). In short, with JDK 17+ and the Android SDK installed:

    ```sh
    ./gradlew :app:assembleDebug
    # → app/build/outputs/apk/debug/app-<abi>-debug.apk
    ```

### Which APK?

There's one APK per processor type, because the built-in video-site downloader bundles a Python
runtime and ffmpeg for each (about 80 MB per APK):

| File | For |
|---|---|
| `app-arm64-v8a-debug.apk` | **Almost every phone and tablet from the last ~8 years.** Pick this if unsure. |
| `app-armeabi-v7a-debug.apk` | Older 32-bit devices. |
| `app-x86_64-debug.apk` | Emulators and Chromebooks with Intel/AMD chips. |

Installing the wrong one fails with *"App not installed"*, which is harmless; just try the other.

## 2. Install it on the phone or tablet

1. Copy the APK to the device (USB, a download link, or a cloud folder you already use),
   or install over USB with `adb install app-arm64-v8a-debug.apk`.
2. Open the file. Android asks you to allow installs from that app (your browser or file
   manager): allow it, then tap **Install**.
3. Repeat on each device you want in your library network.

!!! note "Updating"
    Install a newer APK over the old one. Your library is kept. Uninstalling is different:
    see the warning below.

!!! warning "Uninstalling deletes the library"
    Videos copied or downloaded into Stillwater live in the app's own storage
    (`Android/data/app.stillwater/files`). Android **deletes that folder when the app is
    uninstalled**, and the app doesn't use cloud backup. Videos you added with
    **Keep files where they are** stay where they were.

## 3. First launch

The first launch takes a few extra seconds in the background while the link downloader unpacks.

- **Android 17 and newer** ask to let Stillwater find and connect to **devices on your local
  network**. Allow it, or your other devices won't be able to find each other.
- **Android 13 and newer** ask for **notifications** the first time you add a video. They show
  progress while a video is downloading or copying, and let long downloads keep running in the
  background.

Next: [Tour of the app](tour.md).
