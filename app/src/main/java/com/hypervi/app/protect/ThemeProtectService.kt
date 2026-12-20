package com.hypervi.app.protect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.hypervi.app.MainActivity
import com.hypervi.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional foreground guard service that monitors Xiaomi Theme Manager trial/check broadcasts
 * and keeps the user informed via a persistent low-priority notification.
 */
class ThemeProtectService : Service() {

    companion object {
        private const val CHANNEL_ID = "hypervi_anti_reset"
        private const val NOTIFICATION_ID = 2049

        private val WATCHED_ACTIONS = listOf(
            "miui.intent.action.CHECK_THEME_UPDATE",
            "miui.intent.action.CHECK_TIME_UP",
            "miui.intent.action.CLEAR_THEME_RUNTIME_DATA",
            "com.android.thememanager.action.TRIAL_START_ACTIVITY"
        )

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _blockedCount = MutableStateFlow(0L)
        val blockedCount: StateFlow<Long> = _blockedCount.asStateFlow()
    }

    private val trialReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action in WATCHED_ACTIONS) {
                _blockedCount.value = _blockedCount.value + 1
                updateNotification()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val filter = IntentFilter().apply {
            WATCHED_ACTIONS.forEach { addAction(it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(trialReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(trialReceiver, filter)
        }
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgsType)
            true
        }.recoverCatching {
            startForeground(NOTIFICATION_ID, buildNotification())
            true
        }.getOrDefault(false)
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(trialReceiver) }
        _isRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bảo vệ chủ đề HyperVN",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Giám sát tín hiệu kiểm tra đặt lại chủ đề từ Xiaomi Theme Store"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val count = _blockedCount.value
        val content = if (count > 0) {
            "Đã ghi nhận $count tín hiệu kiểm tra chủ đề"
        } else {
            "Đang giữ trạng thái bảo vệ chủ đề đã Việt hóa"
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_hypervn)
            .setContentTitle("HyperVN đang bảo vệ chủ đề")
            .setContentText(content)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun updateNotification() {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            manager.notify(NOTIFICATION_ID, buildNotification())
        }
    }
}
