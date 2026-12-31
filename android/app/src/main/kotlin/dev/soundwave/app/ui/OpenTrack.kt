package dev.soundwave.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import dev.soundwave.app.R
import java.net.URI

/** Check the original authority and the decoded path before handing a link to another app. */
internal fun soundCloudTrackUri(url: String): URI? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (uri.scheme != "https" || host !in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com") ||
        (uri.rawAuthority != host && uri.rawAuthority != "$host:443")) return null
    val path = uri.path
    if (path.count { it == '/' } != uri.rawPath.count { it == '/' } ||
        path.any { it.isISOControl() || it == '\\' }) return null
    val parts = path.removePrefix("/").removeSuffix("/").split('/')
    return uri.takeIf { parts.size >= 2 && parts.none { it.isBlank() || it == "." || it == ".." } }
}

internal fun Context.openSoundCloudTrack(url: String, resources: android.content.res.Resources) {
    if (soundCloudTrackUri(url) == null) {
        Toast.makeText(this, resources.getString(R.string.track_link_unavailable), Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        if (this === applicationContext) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val appIntent = Intent(intent).setPackage("com.soundcloud.android")
        if (appIntent.resolveActivity(packageManager) != null) {
            startActivity(appIntent)
            return
        }
        startActivity(intent)
    } catch (_: SecurityException) {
        Toast.makeText(this, resources.getString(R.string.track_link_unavailable), Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, resources.getString(R.string.install_browser), Toast.LENGTH_SHORT).show()
    }
}
