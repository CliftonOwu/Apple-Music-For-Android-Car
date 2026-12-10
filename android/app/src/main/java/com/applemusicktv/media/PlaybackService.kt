package com.applemusicktv.media

import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * The way the system reaches playback once the app is in the background.
 *
 * While the activity is up, media keys arrive as ordinary key events and
 * `MainActivity.dispatchKeyEvent` handles them. In the background that route is gone: the
 * system resolves a hardware play/pause or next/previous (steering-wheel buttons, the head
 * unit's media bar, Bluetooth AVRCP) to the app's media session, and it can only do that
 * through a service it is allowed to start. Without this service the keys went to whichever
 * app had played last, so this one exists purely to hand out the live session.
 *
 * There is no player of its own here. [onGetSession] returns the session the ViewModel built,
 * which is the same object already driving playback, so a key press lands on the real queue
 * instead of a second, empty one.
 *
 * Returning null is deliberate: it makes the service stop. A service the system started for
 * an idle player would otherwise never enter the foreground and be killed five seconds later,
 * which is exactly what an earlier `MediaSessionService` with a dummy player used to do.
 */
class PlaybackService : MediaSessionService() {

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        val session = PlaybackSessionBridge.session ?: return null
        val player = session.player
        // Something must have been loaded: an idle, empty player has no commands to offer and
        // no notification to build.
        if (player.mediaItemCount == 0 && player.playbackState == Player.STATE_IDLE) return null
        return session
    }

    /**
     * Background playback is a user setting. With it on and audio actually running, swiping the
     * task away must not stop the music - the activity is gone but the ViewModel that owns the
     * player is still alive behind this service. With it off the activity has already paused
     * everything on `onStop`, and the default (pause + stop the service) is the right outcome.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = PlaybackSessionBridge.session?.player
        if (player != null && player.mediaItemCount > 0 && player.playWhenReady) return
        super.onTaskRemoved(rootIntent)
    }
}
