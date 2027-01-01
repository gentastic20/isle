<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/banner-dark.png">
    <img src="docs/assets/banner.png" alt="isle" width="760">
  </picture>
</p>

<p align="center">
  <strong>media, timers, calls and live activities — growing out of your camera cutout.</strong><br>
  one solid-black shell, one spring system, content that blur-resolves into place.
</p>

<p align="center">
  <a href="https://github.com/gentastic20/isle/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/gentastic20/isle?label=latest&color=black"></a>
  <a href="https://github.com/gentastic20/isle/releases/latest"><img alt="Downloads" src="https://img.shields.io/github/downloads/gentastic20/isle/total?color=black"></a>
  <img alt="Android 12+" src="https://img.shields.io/badge/Android-12%2B-black">
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-black"></a>
</p>

<p align="center">
  <a href="https://github.com/gentastic20/isle/releases/latest"><strong>Download the latest APK</strong></a>
  &nbsp;·&nbsp; Android 12+ &nbsp;·&nbsp; No screen capture, ever
</p>

> **Alpha.** Isle is in active development and tested mainly on a Galaxy S24.
> Expect rough edges, and please report what breaks with your device and
> Android version.

## See it move

<p align="center">
  <img src="docs/assets/preview.webp" alt="Isle island cycling through its states: timer, media, charging, flashlight, silent" width="760">
</p>

<p align="center">
  <em>The real island, cycling its states -- same morph, blur and
  rolling digits as the overlay.</em>
</p>

## Features

**Island**

- One solid-black shell that morphs with a single spring system: idle,
  compact, detached minimal bubble, expanded card, stack, and banner states
- Content blur transitions everywhere, droplet split and merge for the
  minimal bubble, subtle progressive shadow
- Tap to open, hold to expand, swipe up or across to switch between
  live activities, pull down again on an expanded
  card to see every active card, swipe a stack card sideways to end it
- Touch area hugs the visual shell only, so nearby taps and shade pulls
  from the top edge still work, even with several activities up
- A finished timer or ringing alarm takes focus expanded, with Stop and
  Snooze where the clock app offers them, until it is dismissed
- Activity priority you can reorder — calls, recording, timers, flashlight,
  media, live activities — with a one-tap Default reset
- Lockscreen pill with padlock state and unlock animation
- Landscape placement stays at the camera area, with a settings toggle

**Live activities**

- Media: square artwork, waveform, progress, and playback controls, with
  metadata that never blanks out mid-track
- Timer: countdown with a clean digit roll, expanded controls, and a
  smooth scrub-ruler timer picker
- Calls, maps directions (arrow and distance compact, banner expanded),
  charging, flashlight with a continuous beam-and-arc brightness control,
  ringer and silent alerts, and notification peeks that queue behind
  banners instead of rendering across them
- Screen and voice recording inside the island, with a live waveform,
  elapsed time and a stop control where the recording app offers one
- Privacy and system indicators for camera, microphone, location,
  Bluetooth, Wi-Fi, airplane mode, Do Not Disturb, battery, and silent
  mode, each with its own toggle

**Customisation**

- Per-device fit: Isle sizes itself to your camera on first setup and
  after every update, with a Fit to This Device button and up to three
  saved size presets; glyphs scale and re-centre with the pill
- Hairline width and indicator size
- Liquid glass in-app UI, off by default, with a toggle
  ([why there is one glass engine](docs/LIQUID-GLASS.md))
- Outside-tap swallow toggle
- Optional accessibility overlay
- Animated preview built from the real island itself, cycling its states
  with the same morph, blur and rolling digits as the overlay


## Install

1. Download the APK from the [latest release](https://github.com/gentastic20/isle/releases/latest)
   and install it. Updates after that arrive in-app.
2. Open Isle and grant the permissions it asks for:
   - Display over other apps
   - Notification access
   - Accessibility service (for foreground detection and the optional
     accessibility overlay)
3. If Android blocks a permission as a restricted setting: close Isle
   completely, open it again, then use the **Allow Restricted Settings**
   shortcut in the app (or **Settings → Apps → Isle**) and tap the
   three-dot menu → **Allow restricted settings**. Return to Isle and
   grant the permission. Isle prompts on every open until setup is
   complete.
4. Set Isle's battery usage to **Unrestricted** so the system does not put
   it to sleep (on Samsung, also keep it out of sleeping apps).

Requires Android 12 (API 31) or newer.

> **Play Protect note:** because Isle needs notification access and an
> accessibility service, Android may block a browser-downloaded APK with
> "App blocked to protect your device". If there is no Install anyway
> option, temporarily turn off Play Store → Play Protect → Scan apps,
> install Isle, then turn scanning back on.

## Privacy

- **No screen capture, ever.** Isle never records or reads your screen.
  The recording indicator only shows that a recording is happening.
- Notification content stays on your phone.
- The only network use is checking GitHub Releases for updates, which can
  be turned off.

## Support

If Isle makes your phone a little less annoying, you can
**buy me a chai** over UPI: `gentastic@slc`

A QR code and tap-to-pay link are in the app's About page.

## Build

Requires JDK 17 and the Android SDK.

```sh
./gradlew assembleDebug
```

GitHub Actions builds and screenshot-tests every push, records the
in-app preview above from the emulator, and publishes a signed APK on
version tags. Release notes list what is new, what was fixed, and
anything still awaiting device confirmation.

## Acknowledgements

The flashlight card's interaction model (relative drag with an axis
dead-zone, gauge arc that grows with power) was studied from
[Arusaky/Dynamic-Island-](https://github.com/Arusaky/Dynamic-Island-).
That project is all-rights-reserved; no code or assets were copied —
Isle's implementation is its own. The same applies to the synced
lyrics line (LRCLIB), compact system-update pills, and the
calibration highlight studied from that project.

## Licence

MIT. See [LICENSE](LICENSE).
