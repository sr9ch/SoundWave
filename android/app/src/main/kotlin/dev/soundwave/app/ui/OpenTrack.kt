package dev.soundwave.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import dev.soundwave.app.R

internal fun Context.openSoundCloudTrack(url: String, resources: android.content.res.Resources) {
    val uri = url.toUri()
    if (uri.scheme != "https" || uri.host !in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com") ||
        uri.userInfo != null || uri.port != -1 || uri.pathSegments.size < 2
    ) {
        Toast.makeText(this, resources.getString(R.string.track_link_unavailable), Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val intent = Intent(Intent.ACTION_VIEW, uri)
        if (this === applicationContext) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val appIntent = Intent(intent).setPackage("com.soundcloud.android")
        if (appIntent.resolveActivity(packageManager) != null) {
            startActivity(appIntent)
            return
        }
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, resources.getString(R.string.install_browser), Toast.LENGTH_SHORT).show()
    }
}
