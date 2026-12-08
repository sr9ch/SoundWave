package dev.soundwave.app.playback

/**
 * Connects MediaSession / notification / Bluetooth transport controls to the
 * ViewModel, which owns the queue and track like state.
 *
 * The service and UI live in the same process, so this is a direct handoff.
 */
object PlaybackCommandBridge {
    @Volatile
    var onNext: (() -> Unit)? = null

    @Volatile
    var onPrevious: (() -> Unit)? = null

    @Volatile
    var onToggleLike: (() -> Unit)? = null

    @Volatile
    var onLikeStateChanged: ((Boolean) -> Unit)? = null

    @Volatile
    var lastKnownLiked: Boolean = false
        private set

    fun notifyLikedState(isLiked: Boolean) {
        lastKnownLiked = isLiked
        onLikeStateChanged?.invoke(isLiked)
    }

    const val ACTION_NEXT = "dev.soundwave.app.action.NEXT"
    const val ACTION_PREVIOUS = "dev.soundwave.app.action.PREVIOUS"
    const val ACTION_TOGGLE_LIKE = "dev.soundwave.app.action.TOGGLE_LIKE"
    const val EXTRA_OPEN_NOW_PLAYING = "open_now_playing"
}
