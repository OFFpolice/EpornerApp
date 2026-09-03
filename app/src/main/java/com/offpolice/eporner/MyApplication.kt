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
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            try {
                createAttributionContext("default")
            } catch (e: Exception) {
                // Ignore if attribution context cannot be created
            }
        }
        EpornerClient.initCache(this)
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
                    .maxSizeBytes(25 * 1024 * 1024L) // 25 MB
                    .build()
            }
            .okHttpClient { EpornerClient.okHttpClient }
            .crossfade(true)
            .build()
    }
}
