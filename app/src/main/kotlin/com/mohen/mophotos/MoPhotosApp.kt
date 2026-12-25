package com.mohen.mophotos

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.video.VideoFrameDecoder
import com.mohen.mophotos.data.VaultRepository
import com.mohen.mophotos.data.db.AppDatabase
import com.mohen.mophotos.data.prefs.AppPreferences
import com.mohen.mophotos.data.storage.VaultStorageManager
import okio.Path.Companion.toOkioPath
import java.io.File

class MoPhotosApp : Application(), SingletonImageLoader.Factory {

    lateinit var database: AppDatabase
        private set

    lateinit var storageManager: VaultStorageManager
        private set

    lateinit var preferences: AppPreferences
        private set

    lateinit var repository: VaultRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        storageManager = VaultStorageManager(this).also { it.clearStaleTempFiles() }
        preferences = AppPreferences(this)
        repository = VaultRepository(database.vaultDao(), storageManager)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        // 严格限定图片磁盘缓存只位于内部私有 cacheDir，绝不泄露到外部存储
        val privateCacheDir = File(cacheDir, "coil_private_cache").apply { mkdirs() }
        return ImageLoader.Builder(context)
            .components {
                add(AnimatedImageDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(privateCacheDir.toOkioPath())
                    .maxSizeBytes(128L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
