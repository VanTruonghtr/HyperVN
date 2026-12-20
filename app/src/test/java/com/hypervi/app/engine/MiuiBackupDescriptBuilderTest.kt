package com.hypervi.app.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiuiBackupDescriptBuilderTest {

    @Test
    fun clonesMultiPackageDescriptKeepingOnlyThemeManagerWithUpdatedSizeAndDate() {
        val orig = """
            <?xml version='1.0' encoding='utf-8' standalone='yes'?>
            <MIUI-backup>
                <bakVersion>2</bakVersion>
                <brState>3</brState>
                <autoBackup>false</autoBackup>
                <device>shennong</device>
                <miuiVersion>OS2.0.104.0.VNBCNXM</miuiVersion>
                <date>1700000000000</date>
                <size>9999999</size>
                <packages>
                    <package>
                        <packageName>com.android.contacts</packageName>
                        <bakFile>Contacts(com.android.contacts).bak</bakFile>
                        <pkgSize>1234</pkgSize>
                        <bakFileSize>1234</bakFileSize>
                    </package>
                    <package>
                        <packageName>com.android.thememanager</packageName>
                        <feature>-1</feature>
                        <bakFile>Themes(com.android.thememanager).bak</bakFile>
                        <bakType>1</bakType>
                        <pkgSize>4500000</pkgSize>
                        <bakFileSize>4500000</bakFileSize>
                    </package>
                </packages>
            </MIUI-backup>
        """.trimIndent()

        val out = MiuiBackupDescriptBuilder.buildThemesOnlyDescriptXml(
            origDescriptXml = orig,
            bakFileName = "Themes(com.android.thememanager).bak",
            newBakSizeBytes = 7_654_321L,
            newDateMillis = 1766240000000L
        )

        assertFalse("Other packages must be stripped from Themes-only backup", out.contains("com.android.contacts"))
        assertTrue(out.contains("<packageName>com.android.thememanager</packageName>"))
        assertTrue(out.contains("<device>shennong</device>"))
        assertTrue(out.contains("<miuiVersion>OS2.0.104.0.VNBCNXM</miuiVersion>"))
        assertTrue(out.contains("<date>1766240000000</date>"))
        assertTrue(out.contains("<size>7654321</size>"))
        assertTrue(out.contains("<pkgSize>7654321</pkgSize>"))
        assertTrue(out.contains("<bakFileSize>7654321</bakFileSize>"))
    }

    @Test
    fun buildsFallbackDescriptWhenOriginalMissing() {
        val out = MiuiBackupDescriptBuilder.buildThemesOnlyDescriptXml(
            origDescriptXml = null,
            bakFileName = "Themes(com.android.thememanager).bak",
            newBakSizeBytes = 123_456L,
            newDateMillis = 1766240000000L,
            deviceCode = "mi17promax",
            miuiVersion = "OS4.0.3.0"
        )
        assertTrue(out.contains("<MIUI-backup>"))
        assertTrue(out.contains("<device>mi17promax</device>"))
        assertTrue(out.contains("<miuiVersion>OS4.0.3.0</miuiVersion>"))
        assertTrue(out.contains("<bakFileSize>123456</bakFileSize>"))
    }
}
