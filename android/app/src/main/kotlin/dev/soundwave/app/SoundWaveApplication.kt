package dev.soundwave.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.size.Precision
import dev.soundwave.app.data.WebMutationClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Application entry point. Does zero synchronous work in [onCreate] so cold
 * start stays fast; Coil builds its ImageLoader lazily on first image request.
 */
class SoundWaveApplication : Application(), SingletonImageLoader.Factory {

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
