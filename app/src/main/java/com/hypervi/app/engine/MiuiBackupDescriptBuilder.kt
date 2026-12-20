package com.hypervi.app.engine

/**
 * Builds or clones a Themes-only MIUI Local Backup `descript.xml` manifest
 * matching a newly generated `.bak` file size and timestamp.
 */
object MiuiBackupDescriptBuilder {

    private val PACKAGE_BLOCK_REGEX = Regex("""<package>[\s\S]*?</package>""")
    private val THEME_PKG_NAME_REGEX = Regex("""<packageName>\s*com\.android\.thememanager\s*</packageName>""")
    private val PACKAGES_SECTION_REGEX = Regex("""<packages>[\s\S]*?</packages>""")

    fun buildThemesOnlyDescriptXml(
        origDescriptXml: String?,
        bakFileName: String,
        newBakSizeBytes: Long,
        newDateMillis: Long,
        deviceCode: String = "xiaomi",
        miuiVersion: String = "OS2.0.0.0"
    ): String {
        val escBakFile = FormatPlaceholderValidator.escapeXmlEntities(bakFileName)
        if (!origDescriptXml.isNullOrBlank()) {
            val themePkgBlock = PACKAGE_BLOCK_REGEX.findAll(origDescriptXml)
                .map { it.value }
                .firstOrNull { THEME_PKG_NAME_REGEX.containsMatchIn(it) }

            if (themePkgBlock != null && PACKAGES_SECTION_REGEX.containsMatchIn(origDescriptXml)) {
                var updatedPkg = themePkgBlock
                updatedPkg = replaceTagValue(updatedPkg, "bakFile", escBakFile)
                updatedPkg = replaceTagValue(updatedPkg, "bakFileSize", newBakSizeBytes.toString())
                updatedPkg = replaceTagValue(updatedPkg, "pkgSize", newBakSizeBytes.toString())

                val pkgMatch = PACKAGES_SECTION_REGEX.find(origDescriptXml)!!
                var headerPart = origDescriptXml.substring(0, pkgMatch.range.first)
                val footerPart = origDescriptXml.substring(pkgMatch.range.last + 1)

                headerPart = replaceTagValue(headerPart, "date", newDateMillis.toString())
                headerPart = replaceTagValue(headerPart, "size", newBakSizeBytes.toString())

                return buildString {
                    append(headerPart)
                    append("<packages>\n        ")
                    append(updatedPkg.trim())
                    append("\n    </packages>")
                    append(footerPart)
                }
            }
        }

        val escDevice = FormatPlaceholderValidator.escapeXmlEntities(deviceCode.ifBlank { "xiaomi" })
        val escMiuiVer = FormatPlaceholderValidator.escapeXmlEntities(miuiVersion.ifBlank { "OS2.0.0.0" })
        return """
            <?xml version='1.0' encoding='utf-8' standalone='yes'?>
            <MIUI-backup>
                <bakVersion>2</bakVersion>
                <brState>3</brState>
                <autoBackup>false</autoBackup>
                <device>$escDevice</device>
                <miuiVersion>$escMiuiVer</miuiVersion>
                <date>$newDateMillis</date>
                <size>$newBakSizeBytes</size>
                <supportReconnect>true</supportReconnect>
                <packages>
                    <package>
                        <packageName>com.android.thememanager</packageName>
                        <feature>-1</feature>
                        <bakFile>$escBakFile</bakFile>
                        <bakType>1</bakType>
                        <pkgSize>$newBakSizeBytes</pkgSize>
                        <sdSize>0</sdSize>
                        <state>0</state>
                        <completedSize>0</completedSize>
                        <error>0</error>
                        <progType>0</progType>
                        <bakFileSize>$newBakSizeBytes</bakFileSize>
                    </package>
                </packages>
            </MIUI-backup>
        """.trimIndent() + "\n"
    }

    private fun replaceTagValue(xml: String, tagName: String, newValue: String): String {
        val regex = Regex("<$tagName>[^<]*</$tagName>")
        return if (regex.containsMatchIn(xml)) {
            regex.replaceFirst(xml, "<$tagName>$newValue</$tagName>")
        } else {
            xml
        }
    }
}
