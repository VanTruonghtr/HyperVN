package com.hypervi.app.adb

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

/**
 * Opens Android / HyperOS Wireless Debugging directly and requests adjacent split-screen placement
 * when multi-window mode is supported by the system.
 */
object WirelessDebuggingLauncher {

    enum class LaunchOutcome {
        LAUNCHED_SPLIT,
        LAUNCHED_DIRECT,
        FAILED
    }

    fun openInSplitScreen(activity: Activity): LaunchOutcome {
        val splitFlags = Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
            Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_MULTIPLE_TASK

        val highlightBundle = Bundle().apply {
            putString(":settings:fragment_args_key", "toggle_adb_wireless")
        }

        val candidates = listOf(
            // Direct Wireless Debugging activity on AOSP & HyperOS
            Intent().apply {
                component = ComponentName(
                    "com.android.settings",
                    "com.android.settings.Settings\$WirelessDebuggingActivity"
                )
                addFlags(splitFlags)
            },
            // SubSettings fragment fallback for MIUI / HyperOS variants
            Intent().apply {
                component = ComponentName(
                    "com.android.settings",
                    "com.android.settings.SubSettings"
                )
                putExtra(
                    ":settings:show_fragment",
                    "com.android.settings.development.WirelessDebuggingFragment"
                )
                addFlags(splitFlags)
            },
            // Developer Options scrolled & highlighted to Wireless Debugging
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                putExtra(":settings:show_fragment_args", highlightBundle)
                addFlags(splitFlags)
            },
            // Final universal fallback
            Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(splitFlags)
            }
        )

        val options = runCatching { ActivityOptions.makeBasic().toBundle() }.getOrNull()
        for (intent in candidates) {
            // Try startActivity directly inside runCatching because HyperOS 3/4 may filter resolveActivity()
            // on unexported Settings sub-activities even when launching them succeeds.
            val started = runCatching {
                activity.startActivity(intent, options)
                true
            }.getOrDefault(false)
            if (started) {
                return if (activity.isInMultiWindowMode) {
                    LaunchOutcome.LAUNCHED_SPLIT
                } else {
                    LaunchOutcome.LAUNCHED_DIRECT
                }
            }
        }
        return LaunchOutcome.FAILED
    }
}
