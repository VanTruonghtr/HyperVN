package com.hypervi.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.hypervi.app.model.AppIconStyle

/**
 * Dynamically switches HyperVN's launcher icon among the 3 HyperOS 4 concepts
 * (Pearl Azure, Obsidian Cyan, Liquid Blue) using Android activity-aliases.
 */
object DynamicIconManager {

    private const val ALIAS_PACKAGE_PREFIX = "com.hypervi.app"

    fun applyIcon(context: Context, style: AppIconStyle): Boolean {
        return runCatching {
            val pm = context.packageManager
            val appPkg = context.packageName

            // Enable target alias first so the launcher always sees at least one active entry
            val targetName = ComponentName(appPkg, ALIAS_PACKAGE_PREFIX + style.aliasSuffix)
            pm.setComponentEnabledSetting(
                targetName,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )

            // Disable the other aliases
            for (other in AppIconStyle.entries) {
                if (other == style) continue
                val comp = ComponentName(appPkg, ALIAS_PACKAGE_PREFIX + other.aliasSuffix)
                pm.setComponentEnabledSetting(
                    comp,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            true
        }.getOrDefault(false)
    }
}
