# Isle

A liquid-glass dynamic island for Android — media, calls, charging, flashlight and live notifications, growing out of your camera cutout.

> Screenshots / screen recordings: coming with v0.1 test build on Galaxy S24.

## Features
- v0.8.1: opt-in **true liquid glass** — with your screen-capture
  grant (Android asks every session), Isle refracts/frosts the real
  backdrop behind the island and Search card via MediaProjection +
  AGSL. Only the top strip is used, on-device only, never stored or
  sent. Off by default; fallback is the black shell + glass rim
- v0.5: Apple auto-collapse tiers (expanded -> compact -> minimal),
  touch pass-through outside the island, horizontal camera-fit idle,
  updater Download/Install always visible; tap expand/collapse and
  tier changes blur-morph icon+text (spring cross-blur), perf pass:
  one blur layer instead of two stacked, glass clock/shader only
  while expanded, equalizer + morph in draw phase
- v0.3: auto-update from GitHub Releases + Updates tab, app logo,
  Apple-like liquid-glass app design, black camera-fit idle (or normal
  Dynamic Island size), long-press Search-or-Ask glass card, Siri-blob
  AGSL refraction rim on assistant state
- Overlay pill centred on punch-hole: under-damped spring size morphs,
  icon+text blur crossfade between states, tap media/peeks to expand
- Notification peeks + call state via NotificationListenerService
- Charging / flashlight alerts
- Settings page + About page with donate
- Assistant blob opt-in stub (VoiceInteractionService) — set Isle as default assistant to replace the Gemini pill

## Install
Download APK from GitHub Releases (or Actions artifact), allow install, then in Isle:
1. Allow display over other apps
2. Allow notification access
3. Start island
4. Battery: set Isle to Unrestricted (Samsung sleeping apps)

## Privacy
Notification content never leaves your phone. Only network use: checking GitHub Releases for updates (can be turned off). True liquid glass is opt-in and uses Android's screen-capture consent; captured frames are processed on-device for refraction only, never stored or transmitted.

## Support
UPI: `gentastic@slc` — QR in app About page.

## Build
GitHub Actions builds debug APK on every push. Local: `./gradlew assembleDebug` (JDK 17, Android SDK 35).

MIT licence.
