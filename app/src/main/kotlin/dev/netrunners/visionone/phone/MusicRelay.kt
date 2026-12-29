package dev.netrunners.visionone.phone

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.session.Controller
import dev.netrunners.visionone.session.MusicAction

/** Follows the music player that is in use. Works while the user allows notification access. Runs on the main thread. */
class MusicRelay(context: Context, private val controller: Controller) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, NotificationRelay::class.java)
    private var player: MediaController? = null

    private val changes = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.isPlaying == true) update() else follow(sessions.getActiveSessions(listener))
        }

        override fun onSessionDestroyed() = follow(emptyList())
    }

    fun start() {
        sessions.addOnActiveSessionsChangedListener(changes, listener)
        follow(sessions.getActiveSessions(listener))
    }

    fun stop() {
        sessions.removeOnActiveSessionsChangedListener(changes)
        follow(emptyList())
    }

    /** Works on the player that the glasses show. Returns false when there is none. */
    fun control(action: MusicAction): Boolean {
        val controls = player?.transportControls ?: return false
        when (action) {
            MusicAction.Play -> controls.play()
            MusicAction.Pause -> controls.pause()
            MusicAction.Next -> controls.skipToNext()
            MusicAction.Previous -> controls.skipToPrevious()
        }
        return true
    }

    /** Sessions come with the most recently used one first. One that is playing wins. */
    private fun follow(active: List<MediaController>) {
        val next = active.firstOrNull { it.playbackState?.isPlaying == true } ?: active.firstOrNull()
        if (next?.sessionToken != player?.sessionToken) {
            player?.unregisterCallback(callback)
            player = next
            next?.registerCallback(callback)
        }
        update()
    }

    private fun update() {
        val data = player?.metadata
        val title = data?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (data == null || title.isNullOrBlank()) return controller.setMusic(null)
        val state = player?.playbackState
        val playing = state?.isPlaying == true
        var position = state?.position ?: 0
        if (playing) position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        val artist = data.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: data.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val duration = data.getLong(MediaMetadata.METADATA_KEY_DURATION)
        controller.setMusic(
            PhoneMessage.Music(playing, (position.coerceAtLeast(0) / 1000).toInt(), (duration.coerceAtLeast(0) / 1000).toInt(), artist.orEmpty(), title),
        )
    }

    private val PlaybackState.isPlaying get() = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
}
