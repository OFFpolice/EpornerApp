package com.offpolice.eporner

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.util.DebugLogger
import com.offpolice.eporner.network.EpornerClient

class MyApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(30 * 1024 * 1024L) // 30 MB
                    .build()
            }
            .okHttpClient { EpornerClient.okHttpClient }
            .allowRgb565(true)
            .bitmapConfig(android.graphics.Bitmap.Config.RGB_565)
            .crossfade(150)
            .respectCacheHeaders(false)
            .build()
    }
}
