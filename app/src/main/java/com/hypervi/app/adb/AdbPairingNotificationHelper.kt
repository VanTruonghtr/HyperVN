package com.hypervi.app.adb

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.hypervi.app.MainActivity
import com.hypervi.app.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Shizuku-style direct-reply notification helper so users can type the 6-digit Wireless Debugging
 * pairing code directly from the notification shade while on the Wireless Debugging screen.
 */
object AdbPairingNotificationHelper {

    const val CHANNEL_ID = "hypervn_adb_pairing"
    const val NOTIFICATION_ID = 2201
    const val KEY_PAIRING_CODE = "hypervn_pairing_code"
    const val ACTION_DISMISS_PAIRING = "com.hypervi.app.action.DISMISS_PAIRING"

    @Volatile
    var lastPairingHost: String? = null
        private set

    @Volatile
    var lastPairingPort: Int? = null
        private set

    @Volatile
    var lastConnectHost: String? = null
        private set

    @Volatile
    var lastConnectPort: Int? = null
        private set

    @Volatile
    var isPairingNotificationActive: Boolean = false
        private set

    private val _pairedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val pairedEvents = _pairedEvents.asSharedFlow()

    fun updateDiscoveredPairing(host: String, port: Int) {
        lastPairingHost = host
        lastPairingPort = port
    }

    fun clearDiscoveredPairing() {
        lastPairingHost = null
        lastPairingPort = null
    }

    fun updateDiscoveredConnect(host: String, port: Int) {
        lastConnectHost = host
        lastConnectPort = port
    }

    fun clearDiscoveredConnect() {
        lastConnectHost = null
        lastConnectPort = null
    }

    fun setPairingNotificationActive(active: Boolean) {
        isPairingNotificationActive = active
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = mgr.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Ghép nối ADB không dây",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Cho phép nhập mã ghép nối 6 số trực tiếp trên thanh thông báo"
                }
                mgr.createNotificationChannel(channel)
            }
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    fun showPairingPrompt(
        context: Context,
        pairingPort: Int? = lastPairingPort,
        statusMessage: String? = null
    ) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        isPairingNotificationActive = true

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("Nhập mã ghép nối 6 số")
            .build()

        val replyIntent = Intent(context, AdbPairingNotificationReceiver::class.java)
        val replyFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            replyIntent,
            replyFlags
        )

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + 1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (pairingPort != null) {
            "Đã tự dò cổng $pairingPort · Nhập mã 6 số"
        } else {
            "Gỡ lỗi không dây · Sẵn sàng nhập mã 6 số"
        }
        val text = statusMessage
            ?: "Mở 'Ghép nối bằng mã', sau đó kéo thanh thông báo để nhập 6 số trực tiếp."

        val action = NotificationCompat.Action.Builder(
            R.drawable.ic_stat_hypervn,
            "Nhập mã 6 số",
            replyPendingIntent
        ).addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val dismissIntent = Intent(context, AdbPairingNotificationReceiver::class.java).apply {
            this.action = ACTION_DISMISS_PAIRING
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 3,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hypervn)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .addAction(action)
            .addAction(R.drawable.ic_stat_hypervn, "Hủy", dismissPendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    fun showPairingResult(
        context: Context,
        success: Boolean,
        message: String
    ) {
        if (success) {
            isPairingNotificationActive = false
            _pairedEvents.tryEmit(Unit)
        }
        if (!canPostNotifications(context)) return
        ensureChannel(context)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID + 2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (!success) {
            showPairingPrompt(
                context = context,
                pairingPort = lastPairingPort,
                statusMessage = message
            )
            return
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hypervn)
            .setContentTitle("Đã kết nối ADB tích hợp (UID 2000)")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .setOngoing(false)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    fun dismiss(context: Context) {
        isPairingNotificationActive = false
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }
}
