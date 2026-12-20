package com.hypervi.app.data

import android.content.Context
import com.hypervi.app.model.AppIconStyle
import com.hypervi.app.model.AppThemeMode

/**
 * Lightweight SharedPreferences store so user preferences, fixed notification packages,
 * last ADB pairing status, theme mode, and selected HyperOS 4 icon survive app restarts.
 */
class AppPreferencesStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        "hypervn_settings_v2",
        Context.MODE_PRIVATE
    )

    fun getSelectedProfileId(): String? = prefs.getString(KEY_PROFILE_ID, null)
    fun setSelectedProfileId(id: String) = prefs.edit().putString(KEY_PROFILE_ID, id).apply()

    fun getDisabledModules(): Set<String> =
        prefs.getStringSet(KEY_DISABLED_MODULES, emptySet())?.toSet().orEmpty()
    fun setDisabledModules(pkgs: Set<String>) =
        prefs.edit().putStringSet(KEY_DISABLED_MODULES, pkgs.toSet()).apply()

    fun getIncludeDarkModeXml(): Boolean = prefs.getBoolean(KEY_INCLUDE_DARK_XML, true)
    fun setIncludeDarkModeXml(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_INCLUDE_DARK_XML, enabled).apply()

    fun getAutoApplyLocale(): Boolean = prefs.getBoolean(KEY_AUTO_LOCALE, true)
    fun setAutoApplyLocale(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_AUTO_LOCALE, enabled).apply()

    fun getCreateMissingModules(): Boolean = prefs.getBoolean(KEY_CREATE_MISSING_MRC, true)
    fun setCreateMissingModules(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_CREATE_MISSING_MRC, enabled).apply()

    fun getTranslateMamlAndMeta(): Boolean = prefs.getBoolean(KEY_TRANSLATE_MAML, true)
    fun setTranslateMamlAndMeta(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_TRANSLATE_MAML, enabled).apply()

    fun getUseOnlineTranslate(): Boolean = prefs.getBoolean(KEY_USE_ONLINE_TRANSLATE, true)
    fun setUseOnlineTranslate(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_USE_ONLINE_TRANSLATE, enabled).apply()

    fun getFixedNotifPackages(): Set<String> =
        prefs.getStringSet(KEY_FIXED_NOTIF_PKGS, emptySet())?.toSet().orEmpty()
    fun setFixedNotifPackages(pkgs: Set<String>) =
        prefs.edit().putStringSet(KEY_FIXED_NOTIF_PKGS, pkgs.toSet()).apply()

    fun isGuardServicePreferred(): Boolean = prefs.getBoolean(KEY_GUARD_PREFERRED, false)
    fun setGuardServicePreferred(enabled: Boolean) =
        prefs.edit().putBoolean(KEY_GUARD_PREFERRED, enabled).apply()

    fun hasEverPairedAdb(): Boolean = prefs.getBoolean(KEY_ADB_EVER_PAIRED, false)
    fun markAdbPaired(lastConnectPort: Int?) {
        prefs.edit()
            .putBoolean(KEY_ADB_EVER_PAIRED, true)
            .apply {
                if (lastConnectPort != null && lastConnectPort in 1..65535) {
                    putInt(KEY_ADB_LAST_PORT, lastConnectPort)
                }
            }
            .apply()
    }
    fun getLastAdbConnectPort(): Int? {
        val p = prefs.getInt(KEY_ADB_LAST_PORT, -1)
        return p.takeIf { it in 1..65535 }
    }

    fun getAppThemeMode(): AppThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, AppThemeMode.SYSTEM.name)
        return runCatching { AppThemeMode.valueOf(raw ?: AppThemeMode.SYSTEM.name) }
            .getOrDefault(AppThemeMode.SYSTEM)
    }
    fun setAppThemeMode(mode: AppThemeMode) =
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()

    fun getAppIconStyle(): AppIconStyle {
        val raw = prefs.getString(KEY_ICON_STYLE, AppIconStyle.PEARL.name)
        return runCatching { AppIconStyle.valueOf(raw ?: AppIconStyle.PEARL.name) }
            .getOrDefault(AppIconStyle.PEARL)
    }
    fun setAppIconStyle(style: AppIconStyle) =
        prefs.edit().putString(KEY_ICON_STYLE, style.name).apply()

    fun getLastGeneratedBackupDir(): String? =
        prefs.getString(KEY_LAST_GENERATED_BACKUP_DIR, null)?.takeIf { it.isNotBlank() }

    fun setLastGeneratedBackupDir(path: String?) {
        val editor = prefs.edit()
        if (path.isNullOrBlank()) {
            editor.remove(KEY_LAST_GENERATED_BACKUP_DIR)
        } else {
            editor.putString(KEY_LAST_GENERATED_BACKUP_DIR, path)
        }
        editor.apply()
    }

    companion object {
        private const val KEY_PROFILE_ID = "selected_profile_id"
        private const val KEY_DISABLED_MODULES = "disabled_modules"
        private const val KEY_INCLUDE_DARK_XML = "include_dark_xml"
        private const val KEY_AUTO_LOCALE = "auto_locale_vi"
        private const val KEY_CREATE_MISSING_MRC = "create_missing_mrc"
        private const val KEY_TRANSLATE_MAML = "translate_maml_and_meta"
        private const val KEY_USE_ONLINE_TRANSLATE = "use_online_translate"
        private const val KEY_FIXED_NOTIF_PKGS = "fixed_notif_packages"
        private const val KEY_GUARD_PREFERRED = "guard_service_preferred"
        private const val KEY_ADB_EVER_PAIRED = "adb_ever_paired"
        private const val KEY_ADB_LAST_PORT = "adb_last_connect_port"
        private const val KEY_THEME_MODE = "app_theme_mode"
        private const val KEY_ICON_STYLE = "app_icon_style"
        private const val KEY_LAST_GENERATED_BACKUP_DIR = "last_generated_backup_dir"
    }
}
