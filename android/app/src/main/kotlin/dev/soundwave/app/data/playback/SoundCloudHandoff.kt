package dev.soundwave.app.data.playback

import android.app.Activity
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.net.toUri
import dev.soundwave.app.data.publicTrackLink
import java.lang.ref.WeakReference

/** Only the currently visible SoundWave activity can initiate a cross-app track link. */
internal object SoundCloudHandoff {
    private var foreground: WeakReference<Activity>? = null
    private var resumeCount = 0L

    fun resumed(activity: Activity) {
        resumeCount++
        foreground = WeakReference(activity)
    }

    fun paused(activity: Activity) {
        if (foreground?.get() === activity) foreground = null
    }

    private fun Activity.canDisplay() = !isFinishing && !isDestroyed &&
        getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** Return a one-shot callback for the originating task. Never fall through to a browser. */
    fun open(url: String): (() -> Unit)? {
        val source = foreground ?: return null
        val activity = source.get()?.takeIf { it.hasWindowFocus() && it.canDisplay() } ?: return null
        val link = publicTrackLink(url) ?: return null
        val intent = Intent(Intent.ACTION_VIEW, link.toUri())
            .setPackage("com.soundcloud.android")
        val sourceResume = resumeCount
        val started = SystemClock.elapsedRealtime()
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        return {
            // Do not reopen a dismissed activity or interrupt the user after a slow response.
            val origin = source.get()
            if (resumeCount == sourceResume && foreground?.get() == null && origin?.canDisplay() == true &&
                SystemClock.elapsedRealtime() - started < 5_000L
            ) {
                try {
                    @Suppress("DEPRECATION")
                    val task = origin.getSystemService(ActivityManager::class.java).appTasks
                        .firstOrNull { it.taskInfo.id == origin.taskId }
                    task?.moveToFront()
                } catch (_: IllegalArgumentException) {
                    // The original task was dismissed during the handoff.
                } catch (_: SecurityException) {
                    // The device can decline foreground changes. Audio is still controllable.
                }
            }
        }
    }
}
