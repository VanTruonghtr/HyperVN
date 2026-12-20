package com.hypervi.app.engine

import com.hypervi.app.model.LocalizationEntry
import com.hypervi.app.model.LocalizationModulePack
import com.hypervi.app.shizuku.FileAccessBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MamlThemeTranslatorTest {

    private val translator = MamlThemeTranslator(
        mapOf(
            "向上滑动解锁" to "Vuốt lên để mở khóa",
            "当前电量 %d%%" to "Pin hiện tại %d%%",
            "今天是" to "Hôm nay là",
            "超级星空S" to "Bầu Trời Sao S",
            "轻度污染" to "Ô nhiễm nhẹ"
        )
    )

    @Test
    fun translatesMamlXmlAttributesAndTextExpWhilePreservingVariablesAndComments() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <!-- 中文注释不要改 -->
            <Lockscreen version="1">
                <Text text="向上滑动解锁" src="bg_img.png" />
                <Text text="当前电量 %d%%" />
                <Text textExp="formatDate('今天是',#time_sys)" />
                <Var name="aqi" expression="ifelse(#a==1,'轻度污染','OK')" />
            </Lockscreen>
        """.trimIndent()

        val (out, count) = translator.translateXml(xml)
        assertTrue(count >= 4)
        assertTrue(out.contains("<!-- 中文注释不要改 -->"))
        assertTrue(out.contains("""text="Vuốt lên để mở khóa""""))
        assertTrue(out.contains("""text="Pin hiện tại %d%%""""))
        assertTrue(out.contains("""formatDate('Hôm nay là',#time_sys)"""))
        assertTrue(out.contains("""'Ô nhiễm nhẹ'"""))
        assertTrue(out.contains("""src="bg_img.png""""))
    }

    @Test
    fun handlesMalformedDuplicateAttributeXmlSafely() {
        val brokenXml = """<Text x="0" x="0" text="向上滑动解锁" />"""
        val (out, count) = translator.translateXml(brokenXml)
        assertEquals(1, count)
        assertTrue(out.contains("""text="Vuốt lên để mở khóa""""))
    }

    @Test
    fun translatesMrmMetadataWithoutCorruptingIdsOrSubResources() {
        val mrm = """
            {
              "localId": "799eb21e-2347-4c92-869a-f8aff91daec2",
              "titles": { "zh_CN": "超级星空S", "fallback": "超级星空S" },
              "descriptions": { "zh_CN": "向上滑动解锁", "fallback": "向上滑动解锁" },
              "subResources": [{ "resourceCode": "lockstyle", "localId": "abc" }]
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val (patchedBytes, changed) = translator.translateMrmMetadata(mrm)
        assertTrue(changed)
        val out = patchedBytes.toString(StandardCharsets.UTF_8)
        assertTrue(out.contains("Bầu Trời Sao S"))
        assertTrue(out.contains("Vuốt lên để mở khóa"))
        assertTrue(out.contains("799eb21e-2347-4c92-869a-f8aff91daec2"))
        assertTrue(out.contains("lockstyle"))
    }

    @Test
    fun skipsNonZipBytesGracefully() {
        val jpegFake = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, 0)
        val res = translator.patchMamlMrcBytes(jpegFake)
        assertTrue(res.skippedNonZip)
        assertEquals(0, res.stringsTranslated)
        assertFalse(res.xmlFilesPatched > 0)
    }

    @Test
    fun parsesBatchedMrmAndSizeOutputsAccurately() {
        val mrmRaw = "\n${FileAccessBridge.MRM_BATCH_MARKER}/a/b/1.mrm|1700000001\n{\"localId\":\"1\"}" +
            "\n${FileAccessBridge.MRM_BATCH_MARKER}/a/b/2.mrm|1700000002\n{\"localId\":\"2\"}"
        val mrms = FileAccessBridge.parseBatchedMrmOutput(mrmRaw)
        assertEquals(2, mrms.size)
        assertEquals("/a/b/1.mrm", mrms[0].path)
        assertEquals(1700000001L, mrms[0].mtimeSec)
        assertEquals("{\"localId\":\"1\"}", mrms[0].content)

        val sizeRaw = "/data/content/theme/1.mrc|422094\n/data/content/statusbar/2.mrc|12345\nbadline\n"
        val sizes = FileAccessBridge.parseBatchedSizeOutput(sizeRaw)
        assertEquals(2, sizes.size)
        assertEquals(422094L, sizes["/data/content/theme/1.mrc"])
        assertEquals(12345L, sizes["/data/content/statusbar/2.mrc"])
    }

    @Test
    fun translatesMtzArchiveWithDescriptionMamlAndSystemModules() {
        val lockXml = """<Lockscreen><Text text="向上滑动解锁" /></Lockscreen>""".toByteArray(StandardCharsets.UTF_8)
        val lockZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("manifest.xml"))
                z.write(lockXml)
                z.closeEntry()
            }
        }.toByteArray()
        val emptyZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { }
        }.toByteArray()
        val mtzBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("description.xml"))
                z.write("<theme><title>超级星空S</title></theme>".toByteArray(StandardCharsets.UTF_8))
                z.closeEntry()
                z.putNextEntry(ZipEntry("lockstyle"))
                z.write(lockZip)
                z.closeEntry()
                z.putNextEntry(ZipEntry("com.android.settings"))
                z.write(emptyZip)
                z.closeEntry()
                z.putNextEntry(ZipEntry("miui.systemui.plugin"))
                z.write(emptyZip)
                z.closeEntry()
            }
        }.toByteArray()

        val packs = listOf(
            LocalizationModulePack(
                packageName = "com.android.settings",
                resourceCode = "com.android.settings",
                fallbackSlot = "theme",
                displayName = "Cài đặt",
                entries = listOf(LocalizationEntry("wifi_settings", "Wi-Fi"))
            ),
            LocalizationModulePack(
                packageName = "miui.systemui.plugin",
                resourceCode = "miui.systemui.plugin",
                fallbackSlot = "miui.systemui.plugin",
                displayName = "Trung tâm điều khiển",
                entries = listOf(LocalizationEntry("control_center_edit", "Chỉnh sửa"))
            )
        )

        val res = translator.translateMtzBytes(mtzBytes, packs, includeDarkMode = true)
        assertEquals(2, res.mamlStringsTranslated)
        assertEquals(2, res.systemStringsInjected)
        assertEquals(3, res.patchedModuleCount)
    }
}
