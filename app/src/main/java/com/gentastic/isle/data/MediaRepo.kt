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
 * - Album art is downscaled once to 96px and cached for the current track.
 *   Source art is often 1000px+ (~4MB held in state); 96px is ~36KB.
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
        if (!Prefs(ctx).media) {
            if (IslandStore.state.value is IslandState.Media)
                IslandStore.state.value = IslandState.Idle
            return
        }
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

        val cur = IslandStore.state.value
        if (c == null) {
            if (cur is IslandState.Media) IslandStore.state.value = IslandState.Idle
            artKey = null; artCache = null
            return
        }
        // Higher-priority states keep the island; media resumes after them
        // via the next callback / state change.
        if (cur !is IslandState.Idle && cur !is IslandState.Media) return

        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        val key = "$title|$artist"
        if (key != artKey) {
            artKey = key
            val raw = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            artCache = raw?.let { downscale(it) }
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
        if (next != cur) IslandStore.state.value = next
    }

    private fun downscale(src: Bitmap): Bitmap {
        if (src.width <= 96 && src.height <= 96) return src
        val scale = 96f / maxOf(src.width, src.height)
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
