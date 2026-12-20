package com.hypervi.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MrmFileParserTest {

    @Test
    fun parsesRealXiaomiHyperOsNestedMrmSchema() {
        val mrm = """
            {
              "localId": "hyper_obsidian_01",
              "titles": {
                "zh_CN": "曜石黑",
                "en_US": "Obsidian Dark",
                "vi_VN": "Đá Obsidian"
              },
              "authors": {
                "zh_CN": "Xiaomi Theme Team"
              },
              "version": "2.1",
              "uiVersion": 17,
              "subResources": [
                { "resourceCode": "com.android.settings" },
                { "resourceCode": "statusbar" }
              ]
            }
        """.trimIndent()

        val record = MrmFileParser.parse(
            jsonText = mrm,
            mrmPath = "/sdcard/.data/meta/theme/hyper_obsidian_01.mrm",
            dataRoot = "/sdcard/.data",
            fileSizeResolver = { 4096L }
        )

        assertNotNull(record)
        assertEquals("hyper_obsidian_01", record!!.localId)
        assertEquals("Đá Obsidian", record.title)
        assertEquals("Xiaomi Theme Team", record.author)
        assertEquals(17, record.uiVersion)
        assertEquals(2, record.modules.size)
        assertEquals("com.android.settings", record.modules[0].packageName)
        assertEquals("com.android.systemui", record.modules[1].packageName)
        assertEquals("/sdcard/.data/content/statusbar/hyper_obsidian_01.mrc", record.modules[1].mrcPath)
    }

    @Test
    fun parsesFlatMockAvdMrmSchema() {
        val mrm = """
            {
              "localId": "mock_default",
              "title": "HyperOS Default (Mock)",
              "author": "Xiaomi",
              "version": "2.0",
              "modulePath": "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data/content/theme/mock_settings.mrc"
            }
        """.trimIndent()

        val record = MrmFileParser.parse(
            jsonText = mrm,
            mrmPath = "/sdcard/.../mock_default.mrm",
            dataRoot = "/sdcard/Android/data/com.android.thememanager/files/MIUI/theme/.data",
            fileSizeResolver = { 2048L }
        )

        assertNotNull(record)
        assertEquals("HyperOS Default (Mock)", record!!.title)
        assertEquals(1, record.modules.size)
        assertEquals("com.android.settings", record.modules[0].packageName)
        assertEquals(2048L, record.modules[0].sizeBytes)
    }

    @Test
    fun rejectsPathTraversalLocalId() {
        val badMrm = """{ "localId": "../etc/passwd", "title": "Evil" }"""
        val record = MrmFileParser.parse(badMrm, "/a.mrm", "/data") { 0L }
        assertNull(record)
    }
}
