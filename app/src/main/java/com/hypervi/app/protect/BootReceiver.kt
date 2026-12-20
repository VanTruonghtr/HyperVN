package com.hypervi.app.protect

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hypervi.app.data.AppPreferencesStore

/**
 * Automatically restores ThemeProtectService after device reboot if the user enabled
 * the HyperVN anti-reset guard and granted notification permission on Android 13+.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val appCtx = context.applicationContext
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(appCtx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val prefs = AppPreferencesStore(appCtx)
            if (prefs.isGuardServicePreferred()) {
                runCatching {
                    ContextCompat.startForegroundService(
                        appCtx,
                        Intent(appCtx, ThemeProtectService::class.java)
                    )
                }
            }
        }
    }
}
