# v0.35 perfection loop (code-proof, no S24 device proof)

Branch: `opencode/v035-perfection` (base `main` v0.34.0)
Build proof command (each commit): `:app:testDebugUnitTest :app:assembleDebug` on Windows toolchain (JDK+Android SDK+Gradle from AppData\Local\Temp\opencode\isle-tools).

## Commits
- `8f9bf8d` fix(bubble): keep secondary bubble on right to avoid left ghost crowding — BUILD SUCCESSFUL (31s)
- `131e0c4` fix(stopwatch): show elapsed time in live stopwatch rendering — BUILD SUCCESSFUL (59s)
- `1611003` fix(layout): clamp bubble and location placement to avoid bottom cutoff — BUILD SUCCESSFUL (53s)
- `557933c` fix(maps): show compact instruction fallback when distance missing — BUILD SUCCESSFUL (40s)
- `dad2cef` fix(call): show caller avatar from notification icon — BUILD SUCCESSFUL (1m 22s)

## Item status (honest)

| Item | Status | Code proof |
|---|---|---|
| Ghost circle left focus root fix | Code-fixed (likely root cause) | `IslandPill.kt` DropletNeck side forced to `"right"`; bubble was previously forced left when location pref on. |
| Location droplet left-only + blur-out | Code present | Left DropletNeck+droplet scale+blur; `locationTarget=showLocation&&!big`; pref default off. |
| Waterdrop split/merge focus switch | Code present | Existing droplet bubble + neck; right-side only now. |
| Waveform phase no restart collapse | Code present (prior) | Hoisted wave phase (`LocalMediaWavePhase`/`LocalVoiceWavePhase`). |
| Media art movement/clip | Partial | Shared glide exists; compact art Y nudged to 8f earlier; no device frame proof. |
| Blank cutoff bottom | Mitigated (code) | Bubble/location Y clamped to >=0. |
| Centre right-shift | Audited (no obvious code cause) | Shell centered; location/bubble overlays use absolute layout; no shell offset found. No device pixel proof. |
| Multi-bubble truncation | Partial | Call name no-wrap/clip; timer width tightened; nav compact fallback added. |
| Stopwatch real counting reflected | Code-fixed | Stopwatch Live sets `startedAtMs`; LiveCompact renders `ElapsedText`. Fixed broken key interpolation. |
| Maps instruction / arrow+distance | Partial | Nav parsing fallback prefers instruction/subtext; compact shows distance/ETA/instruction fallback. |
| Call ringing no timer / answered timer | Code present | Incoming no elapsed; elapsed shown only when `startedAtMs>0`. |
| Call avatar photo | Code-fixed (best-effort) | Listener saves notification large icon to cache (no new permission); UI renders bitmap or initial fallback. |
| Recorder Apple rework | NOT FIXED | Existing waveform/elapsed/stop UI only. |
| Torch Apple rework | NOT FIXED | Existing beam/arc/drag implementation; no new rework. |
| Calibration/autofit/preview/recents | NOT PROVEN | Existing controls only. |
| Preview/CI/audit | Partial | Audit/docs updated; no screenshot/heat/RAM proof. |

## Not released
No v0.35.0 tag/release. Recorder/torch full rework and device/visual proofs still missing. No screen capture. No new permissions.
