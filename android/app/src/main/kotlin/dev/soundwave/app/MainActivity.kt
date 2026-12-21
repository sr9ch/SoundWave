package dev.soundwave.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.content.ContextCompat
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.data.playback.SoundCloudHandoff
import dev.soundwave.app.playback.PlaybackCommandBridge
import dev.soundwave.app.ui.SoundWaveApp
import dev.soundwave.app.ui.theme.SoundWaveTheme

class MainActivity : ComponentActivity() {

    private var notificationPermissionRequested = false
    private val openNowPlayingSignal = mutableIntStateOf(0)

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationPermissionRequested = savedInstanceState?.getBoolean(KEY_PERMISSION_REQUESTED) == true

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        // Ultra-fast init: stores appContext & lightweight boolean hint only;
        // Keystore decryption, OkHttp, and CookieManager stay off the main thread.
        WebMutationClient.init(this)

        if (savedInstanceState == null &&
            intent?.getBooleanExtra(PlaybackCommandBridge.EXTRA_OPEN_NOW_PLAYING, false) == true
        ) {
            openNowPlayingSignal.intValue++
        }

        setContent {
            SoundWaveTheme {
                SoundWaveApp(
                    startWithLogin = BuildConfig.DEBUG && intent?.getBooleanExtra("open_login", false) == true,
                    openNowPlayingSignal = openNowPlayingSignal.intValue,
                    onPlaybackStarted = ::ensureNotificationPermission,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SoundCloudHandoff.resumed(this)
    }

    override fun onPause() {
        SoundCloudHandoff.paused(this)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_PERMISSION_REQUESTED, notificationPermissionRequested)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(PlaybackCommandBridge.EXTRA_OPEN_NOW_PLAYING, false)) {
            openNowPlayingSignal.intValue++
        }
    }

    private fun ensureNotificationPermission() {
        if (notificationPermissionRequested) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequested = true
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private companion object {
        const val KEY_PERMISSION_REQUESTED = "notificationPermissionRequested"
    }
}
