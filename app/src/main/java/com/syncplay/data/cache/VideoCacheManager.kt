package com.syncplay.data.cache

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

object VideoCacheManager {
    private var simpleCache: SimpleCache? = null
    private val CACHE_SIZE_BYTES: Long = 500 * 1024 * 1024 // 500MB

    fun initialize(context: Context) {
        if (simpleCache == null) {
            val cacheDir = File(context.cacheDir, "media")
            val evictor = LeastRecentlyUsedCacheEvictor(CACHE_SIZE_BYTES)
            val databaseProvider = StandaloneDatabaseProvider(context)
            
            // Clean up any existing cache if it got stuck from a crash
            cacheDir.deleteRecursively()
            
            simpleCache = SimpleCache(cacheDir, evictor, databaseProvider)
        }
    }

    fun getCache(): SimpleCache? {
        return simpleCache
    }

    fun release() {
        simpleCache?.release()
        simpleCache = null
    }
}
