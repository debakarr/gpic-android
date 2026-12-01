@file:OptIn(coil.annotation.ExperimentalCoilApi::class)

package com.gpic.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.gpic.android.data.auth.CredentialStore
import com.gpic.android.data.cache.AccountState
import com.gpic.android.data.dji.DjiScanner
import com.gpic.android.data.thumb.CameraThumbFetcher
import com.gpic.android.data.thumb.LocalPhotoFetcher
import com.gpic.android.data.thumb.ThumbKeyer
import com.gpic.android.data.thumb.VideoFrameFetcher
import com.gpic.android.util.Constants
import kotlinx.coroutines.Dispatchers
import java.io.File

class GpicApp : Application() {
    lateinit var credentialStore: CredentialStore
    lateinit var djiScanner: DjiScanner
    lateinit var imageLoader: ImageLoader

    // Simple container; no Hilt for v1
    override fun onCreate() {
        super.onCreate()
        credentialStore = CredentialStore(this)
        AccountState.from(this).migrateIfNeeded(credentialStore.getActiveCredential()?.accountId)
        djiScanner = DjiScanner(this)
        val thumbDispatcher = Dispatchers.IO.limitedParallelism(4)
        imageLoader = ImageLoader.Builder(this)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "thumbs"))
                    .maxSizeBytes(256L * 1024L * 1024L)
                    .build()
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .dispatcher(thumbDispatcher)
            .bitmapFactoryMaxParallelism(4)
            .components {
                add(ThumbKeyer())
                add(CameraThumbFetcher.Factory())
                add(VideoFrameFetcher.Factory())
                add(LocalPhotoFetcher.Factory())
            }
            .build()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                Constants.NOTIF_CHANNEL_ID,
                "GPic Uploads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows upload progress for DJI files"
                setShowBadge(false)
            }
            val mgr = getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(channel)
        }
    }
}
