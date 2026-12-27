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

    fun stop() {
        try { controller?.transportControls?.stop() } catch (e: Exception) { }
    }

    fun pause() {
        try { controller?.transportControls?.pause() } catch (e: Exception) { }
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
 * - Priority guard: media is a queued activity, so call/timer/transient
 *   preempt it and it returns automatically.
 *
 * Initially-missing media / waveform-only fixes (v0.13):
 * - Sessions-listener registration is retried on every refresh until
 *   it succeeds: if notification access was granted after start(),
 *   the first registration threw and media stayed missing until the
 *   service restarted.
 * - Art is no longer keyed-and-forgotten: the old cache stored the
 *   track key even when art was still null (session callback race --
 *   metadata/art land after the session appears), so that track
 *   showed the waveform with no art forever. A null art result now
 *   retries on metadata/playback callbacks, on the listener's
 *   existing 20s rescan (via [refreshActive]), and on a bounded
 *   4-step re-query while title/art are incomplete. No polling loop.
 * - Art fallbacks: album-art/art/display-icon bitmaps, the same as
 *   local-scheme URIs, the transport notification's large icon (fed
 *   by the listener via [noteNotificationArt] -- several players put
 *   art there but not in session metadata), and an https art URI
 *   fetched once per track on a background thread, size-capped.
 */
class MediaRepo(private val ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var controller: MediaController? = null
    private var sessionsRegistered = false
    /** Track identity the cached art belongs to (pkg|title|artist|artUri). */
    private var artKey: String? = null
    private var artCache: Bitmap? = null
    private var lastUriAttemptMs = 0L
    private var lastUriAttempted: String? = null
    private var httpsAttemptedFor: String? = null
    /** Bounded re-query budget for the current incomplete track. */
    private var retryKey: String? = null
    private var retryCount = 0
    private val retry = Runnable { refresh() }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { refresh() }

    fun start() {
        active = this
        ensureSessionsListener()
        refresh()
    }

    /** Register once, but keep trying until it sticks (access may be
     * granted after start; a thrown registration used to be final). */
    private fun ensureSessionsListener() {
        if (sessionsRegistered) return
        val mgr = ctx.getSystemService(MediaSessionManager::class.java) ?: return
        try {
            mgr.addOnActiveSessionsChangedListener(
                sessionsListener,
                ComponentName(ctx, IsleNotificationListener::class.java),
                handler,
            )
            sessionsRegistered = true
        } catch (e: SecurityException) {
            // Notification access not granted yet; next refresh retries.
        } catch (e: Exception) { }
    }

    fun stop() {
        if (active === this) active = null
        handler.removeCallbacks(retry)
        sessionsRegistered = false
        val mgr = ctx.getSystemService(MediaSessionManager::class.java)
        try { mgr?.removeOnActiveSessionsChangedListener(sessionsListener) }
        catch (e: Exception) { }
        controller?.unregisterCallback(controllerCallback)
        controller = null
        IslandStore.removeActivity("media")
        MediaControls.clear()
    }

    fun refresh() {
        if (!Prefs(ctx).media) { IslandStore.removeActivity("media"); return }
        ensureSessionsListener()
        val mgr = ctx.getSystemService(MediaSessionManager::class.java)
        if (mgr == null) { IslandStore.removeActivity("media"); MediaControls.clear(); return }
        // No-access is not "no sessions": a transient
        // SecurityException (listener rebind) must keep the
        // current media activity, not vanish it.
        val sessions = try {
            mgr.getActiveSessions(ComponentName(ctx, IsleNotificationListener::class.java))
        } catch (e: SecurityException) { return }
        fun titleOf(c: MediaController) =
            c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        fun isPlaying(c: MediaController) =
            c.playbackState?.state == PlaybackState.STATE_PLAYING ||
                c.playbackState?.state == PlaybackState.STATE_BUFFERING
        // Prefer playing-with-metadata (a just-created session with no
        // metadata yet must not shadow the real playing one), then any
        // playing, then any with metadata, then the most recent.
        // BUFFERING counts as playing: it is a transient playback
        // state, and treating it as paused flickered the pill dormant.
        val prevPkg = controller?.packageName
        val c = sessions.firstOrNull { isPlaying(it) && titleOf(it).isNotBlank() }
            ?: sessions.firstOrNull { isPlaying(it) && it.packageName == prevPkg }
            ?: sessions.firstOrNull { isPlaying(it) }
            ?: sessions.firstOrNull { titleOf(it).isNotBlank() }
            ?: sessions.firstOrNull()

        if (c?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(controllerCallback)
            controller = c
            // Register BEFORE reading metadata below; the bounded
            // re-query covers metadata that landed in between (no
            // onMetadataChanged fires for an already-set value).
            controller?.registerCallback(controllerCallback, handler)
        }
        // Register (or clear, when there is no session) even if a
        // higher-priority state currently owns the island.
        MediaControls.register(c)

        if (c == null) {
            IslandStore.removeActivity("media")
            artKey = null; artCache = null; retryKey = null; retryCount = 0
            return
        }
        // Queue handles priority: media is an activity, call/timer/
        // transient preempt it and it returns automatically.

        val md = c.metadata
        val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty()
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val artUri = md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
        val pkg = c.packageName ?: ""
        val key = "$pkg|$title|$artist|${artUri.orEmpty()}"
        if (key != artKey) {
            // New track, or the art URI finally appeared: drop the
            // old art rather than showing the previous cover.
            artKey = key; artCache = null; httpsAttemptedFor = null
        }
        if (artCache == null) {
            // Retry until art actually lands -- never cache the
            // null (that was the waveform-only-forever bug).
            val raw = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            artCache = raw?.let { downscale(it) }
                ?: notificationArt(pkg, title)
                // Many players (BitChord/YT Music) publish art only
                // as a URI; without this the island showed the grey
                // placeholder while the app had real artwork.
                ?: artFromUri(artUri)
            if (artCache == null) fetchHttpsArt(artUri, key)
        }
        // A blank, artless, paused session is not an activity:
        // publishing it put a generic note tile on the island
        // over real states (locked/picker demos, Gen's generic
        // Now Playing card). Playing blank still publishes;
        // the store merge keeps the last good metadata.
        val pbState=c.playbackState?.state
        if (pbState==PlaybackState.STATE_STOPPED||pbState==PlaybackState.STATE_ERROR||pbState==PlaybackState.STATE_NONE) {
            IslandStore.removeActivity("media"); return
        }
        if (title.isBlank() && artCache == null && !isPlaying(c)) {
            IslandStore.removeActivity("media")
            return
        }
        IslandStore.setActivity(IslandState.Media(
            title, artist, isPlaying(c), artCache,
            pkg = pkg,
            positionMs = (c.playbackState?.position ?: 0L).coerceAtLeast(0),
            durationMs = (md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
                .coerceAtLeast(0),
        ))
        // Session/metadata race: title or art may land a beat after
        // the session appears with no further callback. Re-query a
        // bounded number of times for THIS track, then stop -- the
        // listener rescan and real callbacks remain as backstops.
        if (title.isBlank() || artCache == null) {
            if (retryKey != key) { retryKey = key; retryCount = 0 }
            if (retryCount < 4) {
                retryCount++
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, 350L * retryCount)
            }
        } else {
            retryKey = null; retryCount = 0
            handler.removeCallbacks(retry)
        }
    }

    /** Transport-notification large icon for this package/track, if
     * the listener has seen one (see [noteNotificationArt]). */
    private fun notificationArt(pkg: String, title: String): Bitmap? {
        val f = fallbackArt ?: return null
        if (f.first != pkg) return null
        if (f.second.isNotBlank() && title.isNotBlank() && f.second != title) return null
        return f.third
    }

    /** https art URI (some players publish only that): one bounded
     * background fetch per track, size-capped, applied only if the
     * same track is still current. Never on the main thread. */
    private fun fetchHttpsArt(uri: String?, key: String) {
        if (uri.isNullOrBlank() || httpsAttemptedFor == key) return
        val parsed = try { android.net.Uri.parse(uri) } catch (e: Exception) { return }
        if (parsed.scheme != "https" && parsed.scheme != "http") return
        httpsAttemptedFor = key
        Thread {
            val bmp = try {
                val conn = java.net.URL(uri).openConnection()
                    .apply { connectTimeout = 3_000; readTimeout = 3_000 }
                conn.getInputStream().use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(16_384)
                    while (buf.size() <= 3_000_000) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        buf.write(chunk, 0, read)
                    }
                    val bytes = buf.toByteArray()
                    val bounds = android.graphics.BitmapFactory.Options()
                        .apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 192)
                        sample *= 2
                    val opts = android.graphics.BitmapFactory.Options()
                        .apply { inSampleSize = sample }
                    android.graphics.BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size, opts)
                }
            } catch (e: Exception) { null }
            if (bmp != null) handler.post {
                if (artKey == key && artCache == null) {
                    artCache = downscale(bmp)
                    refresh()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    /** Local-scheme art URIs only (content/file/android.resource):
     * an https URI would mean network on the main thread. Decoded
     * sampled straight to the cache size, never full-res. */
    private fun artFromUri(uri: String?): Bitmap? {
        if (uri.isNullOrBlank()) return null
        val parsed = try { android.net.Uri.parse(uri) } catch (e: Exception) { return null }
        if (parsed.scheme !in listOf("content", "file", "android.resource")) return null
        // Throttle: a permanently broken URI must not re-decode on
        // every callback/rescan while art stays null.
        val now = System.currentTimeMillis()
        if (uri == lastUriAttempted && now - lastUriAttemptMs < 4_000) return null
        lastUriAttempted = uri; lastUriAttemptMs = now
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

    companion object {
        @Volatile private var active: MediaRepo? = null
        /** (pkg, title, art) from the latest transport notification. */
        @Volatile private var fallbackArt: Triple<String, String, Bitmap>? = null

        /** Listener rescan / transport post: re-query the live repo
         * (cheap, main-thread) so media appears even if the session
         * callback raced or access was granted after start. */
        fun refreshActive() {
            val repo = active ?: return
            repo.handler.post { repo.refresh() }
        }

        /** The listener saw a transport notification with a large
         * icon: keep it as the art fallback for that track and
         * refresh so a waveform-only pill gains its cover. */
        fun noteNotificationArt(pkg: String, title: String, art: Bitmap?) {
            if (art == null || pkg.isBlank()) return
            val prev = fallbackArt
            if (prev != null && prev.first == pkg && prev.second == title) {
                refreshActive(); return
            }
            fallbackArt = Triple(pkg, title, downscale(art))
            refreshActive()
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
}
