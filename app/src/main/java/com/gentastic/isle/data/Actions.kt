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

/** Device quick actions used by the assistant. All best-effort. */
object DeviceActions {

    fun torch(ctx: Context): Boolean = TorchState.toggle(ctx)

    /** Torch strength: 0 = off, 1..maxLevel where the hardware
     * supports levels. Returns the level applied. */
    fun torchLevel(ctx: Context, level: Int): Int =
        TorchState.setLevel(ctx, level)

    fun torchMaxLevel(ctx: Context): Int =
        TorchState.probeMaxLevel(ctx)

    fun camera(ctx: Context): Boolean = try {
        ctx.startActivity(
            Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) { false }

    /** Opens the clock app at its timers screen, falling back to
     * the alarms screen when no timers handler is present. Used
     * for a compact timer tap when the timer carries neither an
     * open intent nor a launchable package. */
    fun openClock(ctx: Context): Boolean {
        for (action in listOf(
            AlarmClock.ACTION_SHOW_TIMERS,
            AlarmClock.ACTION_SHOW_ALARMS,
        )) {
            try {
                ctx.startActivity(
                    Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return true
            } catch (e: Exception) {
                // No handler for this screen; try the next one.
            }
        }
        return false
    }

    fun timer(ctx: Context, minutes: Int = 5): Boolean = try {
        ctx.startActivity(
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, minutes.coerceAtLeast(1) * 60)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Timer")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (e: Exception) { false }

    fun music(ctx: Context, pkg: String? = null): Boolean {
        if (!pkg.isNullOrBlank()) return launchApp(ctx, pkg)
        return try {
            ctx.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_APP_MUSIC)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Exception) { false }
    }

    fun clipboardText(ctx: Context): String? = try {
        val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
        if (clip == null || clip.itemCount == 0) null
        else clip.getItemAt(0)?.coerceToText(ctx)?.toString()
            ?.takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }

    fun openLinkOrSearch(ctx: Context, q: String): Boolean {
        val query = q.trim()
        if (query.isEmpty()) return false
        if (isUrl(query)) {
            val url = if (query.startsWith("http://", true) ||
                query.startsWith("https://", true)
            ) query else "https://$query"
            return try {
                ctx.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            } catch (e: Exception) { false }
        }
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_WEB_SEARCH)
                    .putExtra(SearchManager.QUERY, query)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return true
        } catch (e: Exception) {
            // No web-search handler; fall through to a browser search URL.
        }
        return try {
            ctx.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Exception) { false }
    }

    fun launchApp(ctx: Context, pkg: String): Boolean = try {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) false else { ctx.startActivity(intent); true }
    } catch (e: Exception) { false }

    fun voice(ctx: Context): Boolean {
        try {
            ctx.startActivity(
                Intent(Intent.ACTION_VOICE_COMMAND)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return true
        } catch (e: Exception) {
            // No voice-command handler; try the assist entry point.
        }
        return try {
            ctx.startActivity(
                Intent(Intent.ACTION_ASSIST)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (e: Exception) { false }
    }

    @Volatile private var appsCache: List<Pair<String, String>>? = null

    /** Launchable apps as (label, package), sorted by label; cached. */
    fun installedApps(ctx: Context): List<Pair<String, String>> {
        appsCache?.let { return it }
        return synchronized(this) {
            appsCache?.let { return@synchronized it }
            val apps = try {
                val pm = ctx.packageManager
                val intent = Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, 0)
                    .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
                    .filter { it.first.isNotBlank() && it.second.isNotBlank() }
                    .distinctBy { it.second }
                    .sortedBy { it.first.lowercase() }
            } catch (e: Exception) { emptyList() }
            // Only cache a real result so a transient failure can retry.
            if (apps.isNotEmpty()) appsCache = apps
            apps
        }
    }

    private fun isUrl(q: String): Boolean {
        if (q.any { it.isWhitespace() }) return false
        return URL_REGEX.matches(q)
    }

    private val URL_REGEX = Regex(
        """(?i)^(https?://)?([\w-]+\.)+[a-z]{2,}(:\d+)?([/?#]\S*)?$"""
    )
}
