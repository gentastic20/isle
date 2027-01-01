package com.gentastic.isle.data

import android.app.SearchManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore

/** Torch via the first camera that has a flash unit, with
 * strength levels where the hardware exposes them (the
 * strength API and its characteristics arrived in API 33;
 * older devices and plain flash units are on/off only, which
 * the state reports as maxLevel 1). Every change publishes
 * to IslandStore.torch so the island renders one truth; the
 * service's platform torch callback publishes external
 * changes (quick-settings tile, another app) the same way. */
object TorchState {
    @Volatile var on: Boolean = false
    @Volatile var level: Int = 0
    @Volatile var maxLevel: Int = 1
    @Volatile private var cameraId: String? = null

    private fun publish() {
        IslandStore.setTorch(TorchInfo(on, if (on) level else 0, maxLevel))
    }

    /** Platform callback entry point: an external change (or
     * our own, echoed back) updates the shared state. A
     * strength of -1 means "not reported", keeping the level
     * already known. */
    fun onPlatformChanged(enabled: Boolean, strength: Int = -1) {
        on = enabled
        if (strength > 0) level = strength
        if (!enabled) level = 0
        publish()
    }

    private fun camera(mgr: CameraManager): String? {
        cameraId?.let { return it }
        val id = mgr.cameraIdList.firstOrNull { camId ->
            try {
                mgr.getCameraCharacteristics(camId)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } catch (e: Exception) { false }
        } ?: return null
        cameraId = id
        // Strength range is a fixed hardware property; read it
        // once with the camera id.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                val chars = mgr.getCameraCharacteristics(id)
                maxLevel = (chars.get(
                    CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL
                ) ?: 1).coerceAtLeast(1)
                if (level <= 0) level = (chars.get(
                    CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL
                ) ?: 1).coerceIn(1, maxLevel)
            } catch (e: Exception) { maxLevel = 1 }
        }
        return id
    }

    /** Flips the torch; returns the new state (unchanged on failure). */
    fun toggle(ctx: Context): Boolean {
        try {
            val mgr = ctx.getSystemService(CameraManager::class.java) ?: return on
            val id = camera(mgr) ?: return on
            val next = !on
            if (next) level = applyLevel(mgr, id, if (level > 0) level else 1)
            else mgr.setTorchMode(id, false)
            on = next
            if (!next) level = 0
            publish()
        } catch (e: Exception) {
            // No flash / camera busy / permission: leave state as-is.
        }
        return on
    }

    /** Turns the torch on at [target] (clamped to the hardware
     * range), or off when [target] is 0. On hardware without
     * strength levels any positive target is plain on. Returns
     * the level actually applied, 0 when off or on failure. */
    fun setLevel(ctx: Context, target: Int): Int {
        try {
            val mgr = ctx.getSystemService(CameraManager::class.java)
                ?: return if (on) level else 0
            val id = camera(mgr) ?: return 0
            if (target <= 0) {
                mgr.setTorchMode(id, false)
                on = false; level = 0; publish()
                return 0
            }
            val applied = applyLevel(mgr, id, target)
            on = true; level = applied; publish()
            return applied
        } catch (e: Exception) {
            return if (on) level else 0
        }
    }

    private fun applyLevel(mgr: CameraManager, id: String,
        target: Int): Int {
        val clamped = target.coerceIn(1, maxLevel)
        if (android.os.Build.VERSION.SDK_INT >= 33 && maxLevel > 1) {
            mgr.turnOnTorchWithStrengthLevel(id, clamped)
            return clamped
        }
        mgr.setTorchMode(id, true)
        return 1
    }

    /** Hardware strength ceiling (1 = on/off only). Probing it
     * also caches the camera id, so a settings surface can ask
     * before the torch is ever lit. */
    fun probeMaxLevel(ctx: Context): Int {
        try {
            val mgr = ctx.getSystemService(CameraManager::class.java)
                ?: return maxLevel
            camera(mgr)
        } catch (e: Exception) { }
        // Publish so surfaces reading the shared state see
        // the real strength range before the torch is lit.
        publish()
        return maxLevel
    }
}

/** Device quick actions. All best-effort. */
object DeviceActions {

    fun torch(ctx: Context): Boolean = TorchState.toggle(ctx)

    /** Torch strength: 0 = off, 1..maxLevel where the hardware
     * supports levels. Returns the level applied. */
    fun torchLevel(ctx: Context, level: Int): Int =
        TorchState.setLevel(ctx, level)

    fun torchMaxLevel(ctx: Context): Int =
        TorchState.probeMaxLevel(ctx)

    /** Opens the clock app at its timers screen, falling back to
     * the alarms screen when no timers handler is present. Used
     * for a compact timer tap when the timer carries neither an
     * open intent nor a launchable package. */
    fun openClock(ctx: Context): Boolean = openClockTab(ctx, false)

    /** Opens the clock app on the timer or stopwatch tab.
     * AlarmClock has a timers screen but no stopwatch screen,
     * so the stopwatch route tries the known clock packages'
     * stopwatch activities first, then a tab extra on the
     * package launch intent, then the timers screen. Every
     * candidate is resolve-checked before launch so a missing
     * activity never throws into the island tap handler. */
    fun openClockTab(ctx: Context, stopwatch: Boolean): Boolean {
        fun launch(intent: Intent): Boolean {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(ctx.packageManager) == null)
                return false
            return try { ctx.startActivity(intent); true }
            catch (e: Exception) { false }
        }
        if (stopwatch) {
            val pkgs = listOf(
                "com.sec.android.app.clockpackage",
                "com.google.android.deskclock",
                "com.android.deskclock")
            val activities = listOf(
                ".stopwatch.StopwatchActivity",
                ".StopwatchActivity",
                ".stopwatch.activity.StopwatchActivity",
                ".deskclock.StopwatchActivity")
            for (pkg in pkgs) for (act in activities) {
                if (launch(Intent().setClassName(pkg, pkg + act)))
                    return true
            }
            for (pkg in pkgs) {
                val base = ctx.packageManager
                    .getLaunchIntentForPackage(pkg) ?: continue
                base.putExtra("tab", 2)
                base.putExtra("selected_tab", 2)
                base.putExtra("clock_tab", "stopwatch")
                if (launch(base)) return true
            }
        }
        for (action in listOf(
            AlarmClock.ACTION_SHOW_TIMERS,
            AlarmClock.ACTION_SHOW_ALARMS,
        )) {
            if (launch(Intent(action))) return true
        }
        return false
    }

}
