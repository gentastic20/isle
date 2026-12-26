package com.gentastic.isle.data
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.gentastic.isle.service.IsleNotificationListener
/** Reads active media sessions (requires notification-listener grant). */
class MediaRepo(private val ctx: Context) {
    fun refresh() {
        val mgr = ctx.getSystemService(MediaSessionManager::class.java) ?: return
        val sessions = try {
            mgr.getActiveSessions(ComponentName(ctx, IsleNotificationListener::class.java))
        } catch (e: SecurityException) { emptyList() }
        val c: MediaController? = sessions.firstOrNull()
        if (c == null) return
        val md = c.metadata
        IslandStore.state.value = IslandState.Media(
            md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "",
            md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            c.playbackState?.state == PlaybackState.STATE_PLAYING, md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART))
    }
}
