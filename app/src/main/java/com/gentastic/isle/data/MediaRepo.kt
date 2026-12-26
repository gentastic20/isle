package com.gentastic.isle.data

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import com.gentastic.isle.service.IsleNotificationListener

/** Transport controls for the session [MediaRepo] is currently mirroring. */
object MediaControls {
    @Volatile private var controller: MediaController? = null

    internal fun register(controller: MediaController?) { this.controller = controller }
    internal fun clear() { controller = null }

    fun playPause() {
        val c = controller ?: return
        try {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else {
                c.transportControls.play()
            }
        } catch (e: Exception) { }
    }

    fun next() {
        try { controller?.transportControls?.skipToNext() } catch (e: Exception) { }
    }

    fun prev() {
        try { controller?.transportControls?.skipToPrevious() } catch (e: Exception) { }
    }

    fun seekTo(ms: Long) {
        try { controller?.transportControls?.seekTo(ms.coerceAtLeast(0)) }
        catch (e: Exception) { }
    }
}

/**
 * Live media sessions -> island Media state (requires notification-listener grant).
 *
 * Fast / low RAM:
 * - Event-driven only (session + controller callbacks); zero polling.
 * - Album art is downscaled once to 192px and cached for the current track.
 *   Source art is often 1000px+ (~4MB held in state); 192px is ~147KB.
 * - Priority guard: media never stomps Call/Search/Assistant/Alert/Peek/Timer,
 *   and only clears back to Idle if the island is currently showing Media.
 */
class MediaRepo(private val ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var artKey: String? = null
    private var artCache: Bitmap? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    fun start() {
        val mgr = ctx.getSystemService(MediaSessionManager::class.java) ?: return
        try {
            mgr.addOnActiveSessionsChangedListener(
                sessionsListener,
                ComponentName(ctx, IsleNotificationListener::class.java),
                handler,
            )
        } catch (e: SecurityException) {
            // Notification access not granted yet; peeks still work.
        }
        refresh()
    }

    fun stop() {
        val mgr = ctx.getSystemService(MediaSessionManager::class.java)
        try { mgr?.removeOnActiveSessionsChangedListener(sessionsListener) }
        catch (e: Exception) { }
        controller?.unregisterCallback(controllerCallback)
        controller = null
        MediaControls.clear()
    }

    fun refresh() {
        if (!Prefs(ctx).media) { IslandStore.removeActivity("media"); return }
        val mgr = ctx.getSystemService(MediaSessionManager::class.java)
        if (mgr == null) { MediaControls.clear(); return }
        val sessions = try {
            mgr.getActiveSessions(ComponentName(ctx, IsleNotificationListener::class.java))
        } catch (e: SecurityException) { emptyList() }
        // Prefer a playing session; otherwise the first (most recent) one.
        val c = sessions.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: sessions.firstOrNull()

        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(controllerCallback)
            controller = c
            controller?.registerCallback(controllerCallback, handler)
        }
        // Register (or clear, when there is no session) even if a
        // higher-priority state currently owns the island.
        MediaControls.register(c)

        if (c == null) {
            IslandStore.removeActivity("media"); artKey = null; artCache = null
            return
        }
        // Queue handles priority: media is an activity, call/timer/transient
        // preempt it and it returns automatically (Apple minimal/compact).

        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val key = "$title|$artist"
        if (key != artKey) {
            artKey = key
            val raw = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            artCache = raw?.let { downscale(it) }
                // Many players (BitChord/YT Music) publish art only as
                // a URI; without this the island showed the grey
                // placeholder while the app had real artwork.
                ?: artFromUri(md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
                    ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI))
        }
        val next = IslandState.Media(
            title, artist,
            c.playbackState?.state == PlaybackState.STATE_PLAYING,
            artCache,
            pkg = c.packageName ?: "",
            positionMs = (c.playbackState?.position ?: 0L).coerceAtLeast(0),
            durationMs = (md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                .coerceAtLeast(0),
        )
        IslandStore.setActivity(next)
    }

    /** Local-scheme art URIs only (content/file/android.resource):
     * an https URI would mean network on the main thread. Decoded
     * sampled straight to the cache size, never full-res. */
    private fun artFromUri(uri: String?): Bitmap? {
        if (uri.isNullOrBlank()) return null
        val parsed = try { android.net.Uri.parse(uri) } catch (e: Exception) { return null }
        if (parsed.scheme !in listOf("content", "file", "android.resource")) return null
        return try {
            val bounds = android.graphics.BitmapFactory.Options()
                .apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(parsed)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 192) sample *= 2
            val opts = android.graphics.BitmapFactory.Options()
                .apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(parsed)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, opts)
            }?.let { downscale(it) }
        } catch (e: Exception) { null }
    }

    private fun downscale(src: Bitmap): Bitmap {
        // 192px: crisp at the expanded 56dp art size on a 3x display,
        // still only ~147KB held for the current track.
        if (src.width <= 192 && src.height <= 192) return src
        val scale = 192f / maxOf(src.width, src.height)
        return try {
            Bitmap.createScaledBitmap(
                src,
                (src.width * scale).toInt().coerceAtLeast(1),
                (src.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } catch (e: Exception) { src }
    }
}
