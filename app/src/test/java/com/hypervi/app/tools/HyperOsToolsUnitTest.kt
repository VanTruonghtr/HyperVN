package com.hypervi.app.tools

import com.hypervi.app.adb.EmbeddedAdbManager
import com.hypervi.app.data.AppUpdateChecker
import com.hypervi.app.data.XiaomiThemeRepository
import com.hypervi.app.tools.NotificationFixEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsToolsUnitTest {

    @Test
    fun notificationFixBuildsCompleteXiaomiAppOpsAndDozeCommands() {
        val cmds = NotificationFixEngine.buildFixCommandsForPackage("com.zing.zalo")
        assertTrue(cmds.contains("cmd appops set com.zing.zalo 10008 allow"))
        assertTrue(cmds.contains("cmd appops set com.zing.zalo 10021 allow"))
        assertTrue(cmds.contains("cmd appops set com.zing.zalo 10017 allow"))
        assertTrue(cmds.contains("cmd appops set com.zing.zalo RUN_IN_BACKGROUND allow"))
        assertTrue(cmds.contains("cmd appops set com.zing.zalo RUN_ANY_IN_BACKGROUND allow"))
        assertTrue(cmds.contains("dumpsys deviceidle whitelist +com.zing.zalo"))
        assertTrue(cmds.contains("am set-standby-bucket com.zing.zalo active"))
    }

    @Test
    fun googleActivationCommandsIncludeCoreControlAndGmsWhitelist() {
        val cmds = GoogleServicesManager.ENABLE_GMS_COMMANDS
        assertTrue(cmds.contains("settings put secure google_core_control 1"))
        assertTrue(cmds.contains("pm enable --user 0 com.google.android.gms"))
        assertTrue(cmds.contains("pm enable --user 0 com.android.vending"))
        assertTrue(cmds.contains("dumpsys deviceidle whitelist +com.google.android.gms"))
    }

    @Test
    fun hyperOsTweaksCommandsCoverAdsAnimationsRefreshRateAndGboard() {
        assertTrue(HyperOsTweaksEngine.DISABLE_ADS_COMMANDS.any { it.contains("com.miui.systemAdSolution") })
        assertTrue(HyperOsTweaksEngine.FAST_ANIMATION_COMMANDS.contains("settings put global window_animation_scale 0.5"))
        assertTrue(HyperOsTweaksEngine.DEFAULT_ANIMATION_COMMANDS.contains("settings put global window_animation_scale 1.0"))
        assertTrue(HyperOsTweaksEngine.UNLOCK_120HZ_COMMANDS.any { it.contains("com.miui.powerkeeper") })
        assertTrue(HyperOsTweaksEngine.SET_GBOARD_COMMANDS.any { it.contains("com.google.android.inputmethod.latin") })
    }

    @Test
    fun hyperOsTweaksCoverAdGuardDnsTelemetryVietnamTimeAndPerAppLocale() {
        assertTrue(HyperOsTweaksEngine.ENABLE_ADGUARD_DNS_COMMANDS.any { it.contains("dns.adguard-dns.com") })
        assertTrue(HyperOsTweaksEngine.DISABLE_ADGUARD_DNS_COMMANDS.any { it.contains("opportunistic") })
        assertTrue(HyperOsTweaksEngine.DISABLE_TELEMETRY_COMMANDS.any { it.contains("com.miui.daemon") })
        assertFalse(
            "Must never disable com.xiaomi.joyose",
            HyperOsTweaksEngine.DISABLE_TELEMETRY_COMMANDS.any { it.contains("joyose") }
        )
        assertTrue(HyperOsTweaksEngine.VIETNAM_TIME_COMMANDS.any { it.contains("Asia/Ho_Chi_Minh") })
        assertTrue(
            HyperOsTweaksEngine.buildPerAppLocaleCommand("com.android.settings") ==
                "cmd locale set-app-locales com.android.settings --locales vi-VN"
        )
    }

    @Test
    fun notificationAndGmsCoverWakeLockAndGsfWhitelist() {
        val zaloCmds = NotificationFixEngine.buildFixCommandsForPackage("com.zing.zalo")
        assertTrue(zaloCmds.contains("cmd appops set com.zing.zalo WAKE_LOCK allow"))

        val gmsCmds = NotificationFixEngine.buildFixCommandsForPackage("com.google.android.gms")
        assertTrue(gmsCmds.contains("dumpsys deviceidle whitelist +com.google.android.gsf"))

        assertTrue(GoogleServicesManager.ENABLE_GMS_COMMANDS.contains("dumpsys deviceidle whitelist +com.google.android.gsf"))
        assertTrue(GoogleServicesManager.ENABLE_GMS_COMMANDS.contains("cmd appops set com.google.android.gms WAKE_LOCK allow"))
        assertTrue(GoogleServicesManager.ENABLE_GMS_COMMANDS.contains("cmd appops set com.google.android.gsf RUN_ANY_IN_BACKGROUND allow"))
    }

    @Test
    fun statusBarTweaksAndRecommendedBatchProtectJoyose() {
        assertTrue(HyperOsTweaksEngine.ENABLE_STATUSBAR_NOTIF_ICONS.contains("settings put system status_bar_show_notification_icon 1"))
        assertTrue(HyperOsTweaksEngine.ENABLE_NETWORK_SPEED.contains("settings put system status_bar_show_network_speed 1"))
        assertFalse(
            "Recommended batch must never disable com.xiaomi.joyose",
            HyperOsTweaksEngine.RECOMMENDED_CHINA_ROM_COMMANDS.any { it.contains("joyose") }
        )
        assertTrue(HyperOsTweaksEngine.RECOMMENDED_CHINA_ROM_COMMANDS.contains("settings put system status_bar_show_notification_icon 1"))
    }

    @Test
    fun parsesLiveDeviceAndTweaksSnapshotAccurately() {
        val sample = """
            __ANIM__=0.5
            __DNS_MODE__=hostname
            __DNS_HOST__=dns.adguard-dns.com
            __ADS__=0
            __TELEM__=0
            __TIME24__=24
            __NOTIF_ICON__=1
            __NET_SPEED__=1
            __MODEL__=Redmi K50
            __MODEL_FALLBACK__=22011211C
            __OS__=OS2.0.10.0.ULNCNXM
            __REL__=15
            __SDK__=35
            __NIGHT__=0
            __MILLET__=com.zing.zalo,com.google.android.gms
            __ADBINPUT__=1
            __THEME_WRITABLE__=1
            __DOZE_GMS__
            system,com.google.android.gms,10085
            __BAT__
              level: 84
              temperature: 325
              health: 2
            __MEM__
            MemTotal:       12288000 kB
            MemFree:         2048000 kB
            MemAvailable:    6144000 kB
        """.trimIndent()

        val (tweaks, diag) = HyperOsTweaksEngine.parseLiveSnapshot(
            rawOutput = sample,
            storageFreeGb = 120.5f,
            storageTotalGb = 256.0f
        )

        assertTrue(tweaks.fastAnimationsEnabled)
        assertTrue(tweaks.privateDnsAdGuardEnabled)
        assertTrue(tweaks.adsDisabled)
        assertTrue(tweaks.telemetryDisabled)
        assertTrue(tweaks.vietnamTimeApplied)
        assertTrue(tweaks.statusBarNotifIconsEnabled)
        assertTrue(tweaks.statusBarNetworkSpeedEnabled)

        assertEquals("Redmi K50", diag.modelName)
        assertEquals("OS2.0.10.0.ULNCNXM", diag.hyperOsVersion)
        assertEquals("15", diag.androidRelease)
        assertEquals(35, diag.sdkInt)
        assertEquals(84, diag.batteryLevel)
        assertEquals(32.5f, diag.batteryTempC ?: 0f, 0.01f)
        assertEquals("Tốt", diag.batteryHealth)
        assertEquals(12000L, diag.ramTotalMb)
        assertEquals(6000L, diag.ramUsedMb)
        assertTrue(diag.fcmDozeWhitelisted)
        assertTrue(diag.fcmMilletWhitelisted)
        assertTrue(diag.nightSleepDisabled)
        assertTrue(diag.themeDataWritable)
        assertEquals(true, diag.usbSecuritySettingsEnabled)
    }

    @Test
    fun shellOutputGuardRejectsFalsePositiveExitZeroOnXiaomiSecurityException() {
        assertFalse(
            ShellOutputGuard.isCommandSucceeded(
                0,
                "SecurityException: Neither user 2000 nor current process has android.permission.WRITE_SECURE_SETTINGS."
            )
        )
        assertFalse(
            ShellOutputGuard.isCommandSucceeded(
                0,
                "Exception occurred while executing 'set-app-locales': java.lang.SecurityException: Permission denial"
            )
        )
        assertFalse(
            ShellOutputGuard.isCommandSucceeded(
                0,
                "Failure [DELETE_FAILED_INTERNAL_ERROR]"
            )
        )
        assertTrue(ShellOutputGuard.isCommandSucceeded(0, "Success"))
        assertTrue(ShellOutputGuard.isCommandSucceeded(0, ""))
        assertTrue(ShellOutputGuard.isXiaomiSecurityToggleBlocked("java.lang.SecurityException: Injecting input"))
        assertEquals(
            ShellOutputGuard.XIAOMI_USB_SECURITY_HINT_VI,
            ShellOutputGuard.explainFailureOrFallback("Permission denial: adbinput", "fallback")
        )
    }

    @Test
    fun adbMdnsMatchesNormalizedIpv6WithScopeAndPrefersLocalIpv4() {
        val localIps = setOf("127.0.0.1", "::1", "192.168.31.188", "fe80::1a2b:3c4d:5e6f:7788", "2402:800:61c5:1234::9")
        assertTrue(EmbeddedAdbManager.isOwnLocalMdnsAddress("fe80::1a2b:3c4d:5e6f:7788%wlan0", localIps))
        assertTrue(EmbeddedAdbManager.isOwnLocalMdnsAddress("2402:800:61C5:1234::9", localIps))
        assertTrue(EmbeddedAdbManager.isOwnLocalMdnsAddress("192.168.31.188", localIps))
        assertFalse(EmbeddedAdbManager.isOwnLocalMdnsAddress("192.168.31.99", localIps))
        assertFalse(EmbeddedAdbManager.isOwnLocalMdnsAddress("fe80::9999:8888%wlan0", localIps))

        assertEquals(
            "192.168.31.188",
            EmbeddedAdbManager.selectPreferredLocalConnectHost("fe80::1a2b:3c4d:5e6f:7788%wlan0", "192.168.31.188")
        )
        assertEquals(
            "127.0.0.1",
            EmbeddedAdbManager.selectPreferredLocalConnectHost("fe80::1a2b:3c4d:5e6f:7788%wlan0", null)
        )
    }

    @Test
    fun hyperOs4AndAndroid17AutoSelectsHyperOs34Profile() {
        assertEquals("hyperos_3_4", XiaomiThemeRepository.suggestHyperOsProfileId("OS4.0.3.0.WOACNXM", 4, 37))
        assertEquals("hyperos_3_4", XiaomiThemeRepository.suggestHyperOsProfileId("4.0.1.0", null, 37))
        assertEquals("hyperos_3_4", XiaomiThemeRepository.suggestHyperOsProfileId(null, 4, 37))
        assertEquals("hyperos_3_4", XiaomiThemeRepository.suggestHyperOsProfileId(null, null, 36))
        assertEquals("hyperos_2", XiaomiThemeRepository.suggestHyperOsProfileId("OS2.0.10.0.ULNCNXM", 2, 35))
        assertEquals("hyperos_1", XiaomiThemeRepository.suggestHyperOsProfileId("OS1.0.8.0.UMNCNXM", 1, 34))
    }

    @Test
    fun appUpdateCheckerTargetsUserRepoAndPrefersDirectApkAsset() {
        assertEquals(
            "https://api.github.com/repos/VanTruonghtr/HyperVN/releases/latest",
            AppUpdateChecker.DEFAULT_RELEASES_API
        )
        val jsonWithApk = """
            {
              "tag_name": "v2.9.0",
              "html_url": "https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.9.0",
              "body": "Notes",
              "assets": [
                { "name": "hypervn-vi-pack.zip", "browser_download_url": "https://example.com/pack.zip" },
                { "name": "HyperVN-v2.9.0-htr-signed.apk", "browser_download_url": "https://example.com/app.apk" }
              ]
            }
        """.trimIndent()
        val resApk = AppUpdateChecker.parseReleaseJson(jsonWithApk, "2.8.0")
        assertTrue(resApk.hasUpdate)
        assertEquals("2.9.0", resApk.latestVersion)
        assertEquals("https://example.com/app.apk", resApk.releaseUrl)

        val jsonNoAssets = """
            {
              "tag_name": "v2.9.0",
              "html_url": "https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.9.0",
              "assets": []
            }
        """.trimIndent()
        val resFallback = AppUpdateChecker.parseReleaseJson(jsonNoAssets, "2.8.0")
        assertEquals("https://github.com/VanTruonghtr/HyperVN/releases/tag/v2.9.0", resFallback.releaseUrl)
    }
}
