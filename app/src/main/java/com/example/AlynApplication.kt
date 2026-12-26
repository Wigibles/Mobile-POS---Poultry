package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.SupabasePOSRepository
import com.example.data.ThemePreferences

/**
 * Process-scoped application holder:
 * - Prevents leaking a new [SupabasePOSRepository] (scopes, network callbacks, sync loops)
 *   whenever [MainActivity] is recreated on rotation, dark-mode toggle, or multi-window resize.
 * - Configures a memory-conscious Coil [ImageLoader] tuned for budget POS phones/tablets.
 */
class AlynApplication : Application(), ImageLoaderFactory {

    val themePreferences: ThemePreferences by lazy { ThemePreferences(applicationContext) }

    val repository: SupabasePOSRepository by lazy {
        SupabasePOSRepository(applicationContext).also { repo ->
            // Secondary Google Sheets mirror (primary source of truth is Supabase).
            repo.sheetSyncManager.sheetWebAppUrl =
                "https://script.google.com/macros/s/AKfycbziH2otpVqq9HoZW3UePz9ZjiHXP-IWUW9vzpr7_SQWTgYbyi_gfYlCoFOM3eDjS_9C/exec"
        }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.15) // Leaner than Coil's 25% default to avoid GC pauses on 2-4 GB devices
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(40L * 1024L * 1024L) // 40 MB vs 250 MB default
                .build()
        }
        .respectCacheHeaders(false) // Product image URLs use immutable UUID paths
        .crossfade(false) // Instant paint with less overlapping drawable allocation during fast scroll
        .build()
}
