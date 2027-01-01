package dev.soundwave.app

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.size.Precision
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.ui.state.SoundWaveViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Application entry point. Does zero synchronous work in [onCreate] so cold
 * start stays fast; Coil builds its ImageLoader lazily on first image request.
 */
class SoundWaveApplication : Application(), SingletonImageLoader.Factory, ViewModelStoreOwner {
    // The queue and MediaController must outlive a dismissed activity while the
    // service plays. No Activity references are retained by the playback graph.
    override val viewModelStore = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cleanup: Job? = null
    private var lastModel: SoundWaveViewModel? = null
    private var clients = 0

    fun attachClient(model: SoundWaveViewModel) {
        lastModel = model
        clients++
        cleanup?.cancel()
        cleanup = null
    }

    fun applyPendingIconIfIdle() {
        val model = lastModel ?: return
        if (!model.uiState.value.pendingIconRestart || model.uiState.value.isPlaying) return
        scope.launch { model.applyPendingIconIfNeeded() }
    }

    fun detachClient(model: SoundWaveViewModel) {
        lastModel = model
        if (--clients != 0) return
        cleanup = scope.launch {
            // Allow recreation, track changes and temporary interruptions to settle.
            do {
                model.uiState.first { !it.isPlaying }
                delay(30_000L)
            } while (model.uiState.value.isPlaying)
            model.applyPendingIconIfNeeded()
            viewModelStore.clear()
            lastModel = null
            cleanup = null
        }
    }


    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = {
                            WebMutationClient.sharedHttpClient()
                                .newBuilder()
                                .connectTimeout(5, TimeUnit.SECONDS)
                                .readTimeout(8, TimeUnit.SECONDS)
                                .build()
                        },
                    ),
                )
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "artwork_cache").toOkioPath())
                    .maxSizeBytes(64L * 1024L * 1024L)
                    .build()
            }
            .precision(Precision.INEXACT)
            .crossfade(false)
            .build()
    }
}
