package com.applemusicktv.media

import androidx.media3.session.MediaSession

/**
 * The one live [MediaSession], published by whichever ViewModel currently owns playback.
 *
 * Playback is not a service in this app: it lives in `PlayerViewModel`, right next to the
 * ExoPlayer the UI drives. The system, however, can only hand media-button events to a
 * `MediaSessionService` - a service cannot reach into a ViewModel. This holder is that one
 * hand-off point, and [PlaybackService] is the only reader.
 */
internal object PlaybackSessionBridge {

    @Volatile
    var session: MediaSession? = null
        private set

    fun publish(session: MediaSession) {
        this.session = session
    }

    /** Clears only if [session] is still the published one; a rebuild may already have won. */
    fun clear(session: MediaSession?) {
        if (session == null || this.session === session) {
            this.session = null
        }
    }
}
