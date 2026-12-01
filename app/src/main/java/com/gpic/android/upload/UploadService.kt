package com.gpic.android.upload

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.gpic.android.MainActivity
import com.gpic.android.data.progress.NotificationSummary
import com.gpic.android.data.progress.UploadUiState
import com.gpic.android.ui.navigation.AppRoutes
import com.gpic.android.util.Constants

/**
 * Foreground service to keep uploads alive when app is backgrounded.
 * Actual upload work runs in HomeViewModel coroutines; service holds the notification,
 * which HomeViewModel refreshes from [UploadUiState] so counts, percent, and ETA match the in-app bar.
 */
class UploadService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must reach startForeground even when the batch already ended, or the system crashes us.
        startForeground(Constants.NOTIF_ID, buildNotification(this, UploadUiState().notificationSummary()))
        running = true
        holdLocks()
        if (stopRequested) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        releaseLocks()
        super.onDestroy()
    }

    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    /**
     * A long run (thousands of WhatsApp photos) with the screen off: without these the CPU naps between
     * network replies and WiFi drops to power-save, which stretches every round trip. Held only while running.
     */
    private fun holdLocks() {
        if (wakeLock?.isHeld != true) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "GPic:upload")
                .apply { setReferenceCounted(false); acquire(MAX_LOCK_MS) }
        }
        if (wifiLock?.isHeld != true) {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager)
                .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GPic:upload")
                .apply { setReferenceCounted(false); runCatching { acquire() } }
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        wifiLock = null
    }

    // Android 15+ caps dataSync services (~6 h/day); drop background protection instead of crashing.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    companion object {
        const val EXTRA_EXPAND_PROGRESS_SHEET = "expand_progress_sheet"

        // Main-thread only (ViewModel + service callbacks), so no locking needed.
        private var running = false
        /** Safety net if a run never ends cleanly. */
        private const val MAX_LOCK_MS = 6 * 60 * 60 * 1000L
        private var stopRequested = false

        fun start(context: Context) {
            stopRequested = false
            ContextCompat.startForegroundService(context, Intent(context, UploadService::class.java))
        }

        /** Safe before onStartCommand has run: the service then stops itself right after startForeground. */
        fun stop(context: Context) {
            stopRequested = true
            if (running) context.stopService(Intent(context, UploadService::class.java))
        }

        /** Replace the ongoing notification directly from [UploadUiState] (single source of truth). */
        fun update(context: Context, state: UploadUiState) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            NotificationManagerCompat.from(context).notify(
                Constants.NOTIF_ID,
                buildNotification(context, state.notificationSummary()),
            )
        }

        private fun buildNotification(context: Context, summary: NotificationSummary): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(Intent.ACTION_VIEW, Uri.parse(AppRoutes.DEEP_LINK_ACTIVITY_EXPAND), context, MainActivity::class.java)
                    .putExtra(EXTRA_EXPAND_PROGRESS_SHEET, true)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, Constants.NOTIF_CHANNEL_ID)
                .setContentTitle(summary.title)
                .setContentText(summary.text)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(summary.max, summary.progress, summary.indeterminate)
                .build()
        }
    }
}
