<p align="center">
  <img src="docs/assets/banner.png" alt="isle" width="720">
</p>

<p align="center">
  A fluid live-activity island for Android, growing out of your camera cutout.
</p>

<p align="center">
  <a href="https://github.com/gentastic20/isle/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/gentastic20/isle?label=latest&color=black"></a>
  <a href="https://github.com/gentastic20/isle/releases/latest"><img alt="Downloads" src="https://img.shields.io/github/downloads/gentastic20/isle/total?color=black"></a>
  <img alt="Android 12+" src="https://img.shields.io/badge/Android-12%2B-black">
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-black"></a>
</p>

> **Alpha.** Isle is in active development and tested mainly on a Galaxy S24.
> Expect rough edges, and please report what breaks with your device and
> Android version.

<p align="center">
  <a href="https://github.com/gentastic20/isle/releases/latest"><strong>Download the latest APK</strong></a>
</p>

## Screenshots

<p align="center">
  <img src="docs/assets/media-compact.png" alt="Compact media island" width="720"><br>
  <img src="docs/assets/media-expanded.png" alt="Expanded media card" width="720"><br>
  <img src="docs/assets/timer-expanded.png" alt="Expanded timer card" width="720"><br>
  <img src="docs/assets/recording.png" alt="Screen recording indicator" width="720">
</p>

## Videos

Demo videos are coming soon.

## Features

**Island**

- One solid-black shell that morphs with a single spring system: idle,
  compact, detached minimal bubble, expanded card, and banner states
- Content blur transitions, droplet split and merge for the minimal bubble
- Tap to open, hold to expand, swipe up to collapse, swipe across the compact
  island to cycle to the next task, pull down again on an expanded card to
  see every active card, swipe a stack card sideways to end that task
- Touch area follows the visual shell only, so nearby taps and shade pulls
  from the top edge still work, even with several activities up
- Activity priority you can reorder (calls, recording, timers, flashlight,
  media, live activities), with a one-tap Default reset
- Lockscreen pill with lock state and unlock animation
- Landscape placement stays at the camera area, with a settings toggle

**Live activities**

- Media: square artwork, waveform, progress, and playback controls
- Timer: countdown, expanded controls, and a scrub-ruler timer picker
- Calls, maps directions, charging, flashlight with segmented brightness,
  ringer and silent alerts, and notification peeks
- Screen and voice recording inside the island, with elapsed time and
  stop/pause where the recording app offers them
- Notification peeks queue behind banners and expanded cards instead of
  rendering across them
- Privacy and system indicators for camera, microphone, location, Bluetooth,
  Wi-Fi, airplane mode, Do Not Disturb, battery, and silent mode, each with
  its own toggle

**Customisation**

- Calibration for size and position, with camera auto-fit
- Hairline width and indicator size
- Liquid glass in-app UI, with a toggle
- Outside-tap swallow toggle
- Status-bar replacement and optional accessibility overlay
- Cycling preview scenes that match the real island states, cross-blurring
  with the same transition the island itself uses

**Assistant**

- Set Isle as the default assistant for device commands on-device
- Questions use your own free AI Studio key

## Install

1. Download the APK from the [latest release](https://github.com/gentastic20/isle/releases/latest)
   and install it. Updates after that arrive in-app.
2. Open Isle and grant the permissions it asks for:
   - Display over other apps
   - Notification access
   - Accessibility service (for foreground detection and the optional
     accessibility overlay)
3. If Android blocks a permission as a restricted setting: open
   **Settings → Apps → Isle**, tap the three-dot menu, choose
   **Allow restricted settings**, then return to Isle and grant it.
   Isle prompts on every open until setup is complete.
4. Set Isle's battery usage to **Unrestricted** so the system does not put
   it to sleep (on Samsung, also keep it out of sleeping apps).

Requires Android 12 (API 31) or newer.

## Privacy

- **No screen capture, ever.** Isle never records or reads your screen.
  The recording indicator only shows that a recording is happening.
- Notification content stays on your phone.
- The only network use is checking GitHub Releases for updates, which can
  be turned off, plus assistant questions if you add your own API key.

## Support

If Isle makes your phone a little less annoying, you can
**buy me a chai** over UPI: `gentastic@slc`

A QR code and tap-to-pay link are in the app's About page.

## Build

Requires JDK 17 and the Android SDK.

```sh
./gradlew assembleDebug
```

GitHub Actions builds and screenshot-tests every push, and publishes a
signed APK on version tags. Release notes list what is new, what was
fixed, and anything still awaiting device confirmation.

## Licence

[MIT](LICENSE) © 2026 Gen (gentastic20)
