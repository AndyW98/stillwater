# Your other devices

Every install of Stillwater shares its own library with your other installs on the same Wi-Fi.
Their libraries appear in the source rail, and their videos **stream** to the device you're
holding.

## What you need

- Stillwater installed on each device.
- All devices on the **same Wi-Fi network**. Guest networks and some mesh or "AP isolation"
  settings stop devices from seeing each other.
- Stillwater **open** on the device you want to stream from. A device shares its library only
  while the app is in the foreground.
- On Android 17+, the **local network** permission allowed on each device.

## Add a device (once)

1. Open Stillwater on both devices.
2. On the device you're holding, open **Settings** (gear in the rail, or in the drawer on a phone).
3. Under **Add a device**, wait for the other device to appear. It's listed by its **device
   name**, the name set in Android under *Settings → About phone → Device name*.
4. Tap **Add**.

![Settings](../assets/screens/tablet-settings.png){ .screen }

The device moves to **Your devices** and appears in the rail. From then on it connects
automatically whenever both are on the network; there's nothing to pair again. Do the same on
the other device if you also want to browse in the other direction.

!!! info "Only devices you've added"
    Stillwater only looks for devices that are on your list. Other devices on the network are
    shown only while the **Add a device** section is open, and never appear as sources.

## Browse and stream

Tap the device in the rail. Its folders and videos appear, marked **read-only**. Open a video
and it plays straight away, streamed over Wi-Fi. **Nothing is copied to this device just by
browsing or watching.**

The dot next to a device in the rail and in Settings shows its status:

- **Green, "Online · streams on demand"**: reachable; you can browse and play.
- **Grey, "Not on the network right now"**: Stillwater isn't open there, it's on another network,
  or it's off. Its library is hidden until it comes back, which happens automatically.

## Keep a copy: Download to this device

On another device's video, tap **Download to this device**. It downloads into your own library
(in *Unsorted*) with progress shown on the button, then the button reads **On this device**.
The copy belongs to this device: it's playable offline and can be moved, renamed or deleted like
any of your videos. Its info card says **Downloaded from <device>**.

Downloads only happen when you tap the button, one video at a time.

## Remove a device

In **Settings → Your devices**, tap **⊖** next to it and confirm. It disappears from the rail and
its cached video list is forgotten. Videos you downloaded from it stay on this device.

## Privacy on your network

Sharing has no password; it relies on your home network being private. While Stillwater is open,
any device on the same network that finds it can list and stream its videos. Don't use the app's
sharing on public or shared Wi-Fi. Closing the app stops sharing.
