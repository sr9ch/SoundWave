package dev.soundwave.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri

internal fun Context.openSoundCloudTrack(url: String) {
    val uri = url.toUri()
    if (uri.scheme != "https" || uri.host !in setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com") ||
        uri.userInfo != null || uri.pathSegments.size < 2
    ) {
        Toast.makeText(this, "Ссылка на трек недоступна", Toast.LENGTH_SHORT).show()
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
        Toast.makeText(this, "Установите SoundCloud или браузер", Toast.LENGTH_SHORT).show()
    }
}
