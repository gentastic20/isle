# v0.35 perfection loop (code-proof, no S24 device proof)

Branch: `opencode/v035-perfection` (merged for v0.35.0)
Build proof command (each code commit): `:app:testDebugUnitTest :app:assembleDebug` on Windows toolchain (JDK+Android SDK+Gradle from AppData\Local\Temp\opencode\isle-tools).

## Commits
- `8f9bf8d` fix(bubble): keep secondary bubble on right to avoid left ghost crowding — BUILD SUCCESSFUL (31s)
- `131e0c4` fix(stopwatch): show elapsed time in live stopwatch rendering — BUILD SUCCESSFUL (59s)
- `1611003` fix(layout): clamp bubble and location placement to avoid bottom cutoff — BUILD SUCCESSFUL (53s)
- `557933c` fix(maps): show compact instruction fallback when distance missing — BUILD SUCCESSFUL (40s)
- `dad2cef` fix(call): show caller avatar from notification icon — BUILD SUCCESSFUL (1m 22s)
- `5daa530` fix(ui): refine recorder and torch visuals with media slot test — BUILD SUCCESSFUL (58s, includes unit tests)

## Item status (honest)

| Item | Status | Code proof |
|---|---|---|
| Ghost circle left focus root fix | Code-fixed (likely root cause) | `IslandPill.kt` DropletNeck side forced to `"right"`. |
| Location droplet left-only + blur-out | Code present | Left DropletNeck+droplet scale+blur; `locationTarget=showLocation&&!big`; pref default off. |
| Waterdrop split/merge focus switch | Code present | Existing droplet bubble + neck; right-side only now. |
| Waveform phase no restart collapse | Code present (prior) | Hoisted wave phase (`LocalMediaWavePhase`/`LocalVoiceWavePhase`). |
| Media art movement/clip | Code + test proof | Shared glide exists; compact art Y=8f; `MediaSlotsTest` proves compact/expanded slots differ deterministically. |
| Blank cutoff bottom | Mitigated (code) | Bubble/location Y clamped to >=0. |
| Centre right-shift | Audited | No shell-centre offset found; overlays absolute. No device pixel proof. |
| Multi-bubble truncation | Partial | Call no-wrap/clip; timer width tightened; nav compact fallback added. |
| Stopwatch real counting reflected | Code-fixed | Stopwatch Live sets `startedAtMs`; LiveCompact renders `ElapsedText`. |
| Maps instruction / arrow+distance | Partial | Nav parsing fallback prefers instruction/subtext; compact shows distance/ETA/instruction fallback. |
| Call ringing no timer / answered timer | Code present | Incoming no elapsed; elapsed shown only when `startedAtMs>0`. |
| Call avatar photo | Code-fixed (best-effort, no new permission) | Listener caches notification large icon to app cache; UI renders bitmap or initial fallback. |
| Recorder Apple rework | Code-fixed (v1) | Expanded voice recorder: mic badge + "Voice Memo" + elapsed + waveform + stop control. |
| Torch Apple rework | Code-fixed (v1) | Torch glyph redrawn with 5 rays and cleaner head/body; existing beam/arc drag retained. |
| Calibration/autofit/preview/recents | NOT PROVEN | Existing controls only; no device pixel proof. |
| Preview/CI screenshots/audit | Partial | CI build/tests green; screenshots workflow exists but visual confirmation not captured here. |

## Release honesty
No screen capture. No new permissions. S24/device visual behavior not proven.
