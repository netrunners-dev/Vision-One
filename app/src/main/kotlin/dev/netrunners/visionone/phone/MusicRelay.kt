package dev.netrunners.visionone.phone

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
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
    private var players = emptyMap<MediaSession.Token, MediaController>()
    private var player: MediaController? = null

    /** Android tells here that players come and go, but not always that another one starts to play. So all of them are watched. */
    private val changes = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = update()
        override fun onPlaybackStateChanged(state: PlaybackState?) = follow(active())
        override fun onSessionDestroyed() = follow(active())
    }

    fun start() {
        sessions.addOnActiveSessionsChangedListener(changes, listener)
        follow(active())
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

    /** None when the user has just taken the access away. */
    private fun active() = try {
        sessions.getActiveSessions(listener)
    } catch (_: SecurityException) {
        emptyList()
    }

    /** Sessions come with the most recently used one first. One that is playing wins. */
    private fun follow(active: List<MediaController>) {
        val before = players
        players = active.associate { it.sessionToken to (before[it.sessionToken] ?: it.apply { registerCallback(callback) }) }
        (before - players.keys).values.forEach { it.unregisterCallback(callback) }
        player = players.values.firstOrNull { it.playbackState?.isPlaying == true } ?: players.values.firstOrNull()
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
