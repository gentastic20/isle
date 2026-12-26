# Isle

A Dynamic Island for Android — media, calls, charging, flashlight and live notifications, growing out of your camera cutout.

> Screenshots / screen recordings: coming with v0.1 test build on Galaxy S24.

## Features
- Dynamic Island, exactly Apple-shaped: flat opaque black shell in
  every presentation (idle ~124x37, compact slots either side of the
  camera, detached minimal bubble, expanded/banner 371 wide radius
  44), one spring for shell geometry, icon/text blur morphs,
  tap = open app, touch-and-hold = expand, swipe up = collapse /
  minimal, swipe across = switch activities
- Media (expanded Now Playing with scrubber), timer, calls, live
  activities, notification peeks, charging/flashlight/ringer alerts
- Lockscreen: one silent promoted Live Update while locked only;
  unlocked Isle posts no notification at all
- Liquid glass in-app: Kyant backdrop refraction, fluid tab blob,
  liquid buttons, progressive scroll-edge blur. No screen capture, ever
- Privacy indicators for camera, microphone and location beside the pill
- Assistant: set Isle as default assistant to replace the Gemini pill
  (device commands on-device; questions via your own free Gemini key)
- Settings + About with donate, in-app updater from GitHub Releases

## Install
Download APK from GitHub Releases (or Actions artifact), allow install, then in Isle:
1. Allow display over other apps
2. Allow notification access
3. Start island
4. Battery: set Isle to Unrestricted (Samsung sleeping apps)

## Privacy
Notification content never leaves your phone. Only network use: checking GitHub Releases for updates (can be turned off). No screen capture is used.

## Support
UPI: `gentastic@slc` — QR in app About page.

## Build
GitHub Actions builds debug APK on every push. Local: `./gradlew assembleDebug` (JDK 17, Android SDK 35).

MIT licence.
