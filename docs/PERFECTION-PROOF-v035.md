# v0.35 perfection loop (code-proof, no S24 device proof)

Branch: `opencode/v035-perfection` (base `main` v0.34.0)
Build proof command (each commit): `:app:testDebugUnitTest :app:assembleDebug` on Windows toolchain (JDK+Android SDK+Gradle from AppData\Local\Temp\opencode\isle-tools).

## Commits
- `8f9bf8d` fix(bubble): keep secondary bubble on right to avoid left ghost crowding — BUILD SUCCESSFUL (31s)
- `131e0c4` fix(stopwatch): show elapsed time in live stopwatch rendering — BUILD SUCCESSFUL (59s)
- `1611003` fix(layout): clamp bubble and location placement to avoid bottom cutoff — BUILD SUCCESSFUL (53s)
- `557933c` fix(maps): show compact instruction fallback when distance missing — BUILD SUCCESSFUL (40s)

## Item status (honest)

| Item | Status | Code proof |
|---|---|---|
| Ghost circle left focus root fix | Code-fixed (likely root cause) | `IslandPill.kt` DropletNeck side forced to `"right"`; bubble was previously forced left when location pref on. |
| Location droplet left only / blur-out | Code present | Left DropletNeck+droplet scale+blur; `locationTarget=showLocation&&!big`; pref default off. |
| Waterdrop split/merge focus switch | Code present | Existing droplet bubble + neck; right-side only now. |
| Waveform phase no restart collapse | Code present (prior) | Hoisted wave phase (`LocalMediaWavePhase`/`LocalVoiceWavePhase`). |
| Media art movement/clip | Partial | Shared glide exists; compact art Y nudged to 8f earlier; no device frame proof. |
| Blank cutoff bottom | Code mitigated | Bubble/location Y clamped to >=0. |
| Centre right-shift | Not proven | No repro; no S24 pixel proof. |
| Multi-bubble truncation | Partial | Call name no-wrap/clip; timer width tightened; nav compact fallback added. |
| Stopwatch real counting reflected | Code-fixed | Stopwatch Live sets `startedAtMs`; LiveCompact renders `ElapsedText`. |
| Maps instruction / arrow+distance | Partial | Nav parsing fallback prefers instruction/subtext; compact shows distance/ETA/instruction fallback. |
| Call ringing no timer, answered timer | Code present | Incoming has no elapsed; elapsed only when `startedAtMs>0`. |
| Call avatar photo | Not fixed (no permission-safe source) | Initial avatar shown; no contact photo pipeline. |
| Recorder Apple rework | Not fixed | Existing waveform/timer/stop UI only. |
| Torch Apple rework | Not fixed | Existing beam/arc/drag implementation; no new rework. |
| Calibration/autofit/preview/recents | Not proven | Existing controls only. |
| Preview/CI/audit | Partial | Audit/docs updated; no screenshot/heat/RAM proof. |

## Not released
No v0.35.0 tag/release. Many items lack device/visual proof and some NOT FIXED. No screen capture. No new permissions.
