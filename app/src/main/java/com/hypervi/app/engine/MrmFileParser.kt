package com.hypervi.app.engine

import com.hypervi.app.model.ThemeModuleTarget
import com.hypervi.app.model.ThemeRecord
import org.json.JSONObject

/**
 * Parses Xiaomi Theme Manager .mrm JSON metadata files.
 * Supports both:
 * 1) Real HyperOS nested JSON schema (localId, titles.{vi_VN,en_US,zh_CN,fallback}, authors, designers, subResources[])
 * 2) Flat mock/custom JSON schema (localId, title, author, version, modulePath)
 */
object MrmFileParser {

    val RESOURCE_CODE_TO_PACKAGE: Map<String, String> = mapOf(
        "theme" to "com.android.settings",
        "com.android.settings" to "com.android.settings",
        "statusbar" to "com.android.systemui",
        "com.android.systemui" to "com.android.systemui",
        "miui.systemui.plugin" to "miui.systemui.plugin",
        "launcher" to "com.miui.home",
        "com.miui.home" to "com.miui.home",
        "com.miui.securitycenter" to "com.miui.securitycenter",
        "framework" to "framework-res",
        "framework-res" to "framework-res",
        "framework-miui-res" to "framework-miui-res",
        "contact" to "com.android.contacts",
        "com.android.contacts" to "com.android.contacts",
        "com.android.incallui" to "com.android.incallui",
        "mms" to "com.android.mms",
        "com.android.mms" to "com.android.mms",
        "com.android.thememanager" to "com.android.thememanager",
        "com.android.deskclock" to "com.android.deskclock",
        "com.miui.gallery" to "com.miui.gallery",
        "com.android.fileexplorer" to "com.android.fileexplorer",
        "com.miui.notes" to "com.miui.notes",
        "com.miui.weather2" to "com.miui.weather2",
        "com.miui.calculator" to "com.miui.calculator",
        "com.android.calendar" to "com.android.calendar",
        "com.android.updater" to "com.android.updater",
        "com.android.providers.downloads.ui" to "com.android.providers.downloads.ui",
        "lockscreen" to "lockscreen",
        "lockstyle" to "lockscreen"
    )

    fun parse(
        jsonText: String,
        mrmPath: String,
        dataRoot: String,
        fileSizeResolver: (String) -> Long
    ): ThemeRecord? {
        val json = runCatching { JSONObject(jsonText.trimStart('\uFEFF')) }.getOrNull() ?: return null
        val filenameStem = mrmPath.replace('\\', '/').substringAfterLast('/').removeSuffix(".mrm").trim()
        val localId = (optNonBlank(json, "localId")
            ?: optNonBlank(json, "onlineId")
            ?: optNonBlank(json, "id")
            ?: filenameStem)
            .trim()
        if (localId.isEmpty() || localId.contains("..") || localId.contains('/') || localId.contains('\\')) {
            return null
        }

        val titlesObj = json.optJSONObject("titles")
        val firstAnyTitle = titlesObj?.let { obj ->
            val keys = obj.keys()
            var found: String? = null
            while (keys.hasNext() && found == null) {
                found = optNonBlank(obj, keys.next())
            }
            found
        }
        val title = optNonBlank(titlesObj, "vi_VN")
            ?: optNonBlank(titlesObj, "en_US")
            ?: optNonBlank(titlesObj, "zh_CN")
            ?: optNonBlank(titlesObj, "fallback")
            ?: firstAnyTitle
            ?: optNonBlank(json, "title")
            ?: optNonBlank(json, "name")
            ?: "Theme $localId"

        val authorsObj = json.optJSONObject("authors")
        val designersObj = json.optJSONObject("designers")
        val author = optNonBlank(authorsObj, "vi_VN")
            ?: optNonBlank(authorsObj, "en_US")
            ?: optNonBlank(authorsObj, "zh_CN")
            ?: optNonBlank(authorsObj, "fallback")
            ?: optNonBlank(designersObj, "zh_CN")
            ?: optNonBlank(designersObj, "fallback")
            ?: optNonBlank(json, "author")
            ?: "Không rõ tác giả"

        val version = optNonBlank(json, "version") ?: "1.0"
        val uiVersion = json.optInt("uiVersion", json.optInt("platform", 16))

        val modules = mutableListOf<ThemeModuleTarget>()
        val subResources = json.optJSONArray("subResources")
        if (subResources != null && subResources.length() > 0) {
            for (i in 0 until subResources.length()) {
                val sub = subResources.optJSONObject(i) ?: continue
                val code = sub.optString("resourceCode").trim()
                if (code.isEmpty()) continue
                val subLocalId = sub.optString("localId").trim().ifEmpty { localId }
                val mrcPath = "$dataRoot/content/$code/$subLocalId.mrc"
                val pkg = RESOURCE_CODE_TO_PACKAGE[code] ?: code
                modules.add(
                    ThemeModuleTarget(
                        resourceCode = code,
                        packageName = pkg,
                        mrcPath = mrcPath,
                        sizeBytes = fileSizeResolver(mrcPath)
                    )
                )
            }
        }

        // Flat mock schema support: { "modulePath": ".../content/theme/mock_settings.mrc" }
        val directModulePath = optNonBlank(json, "modulePath")
        if (directModulePath != null && modules.none { it.mrcPath == directModulePath }) {
            val inferredCode = inferResourceCodeFromPath(directModulePath)
            val pkg = RESOURCE_CODE_TO_PACKAGE[inferredCode] ?: "com.android.settings"
            modules.add(
                ThemeModuleTarget(
                    resourceCode = inferredCode,
                    packageName = pkg,
                    mrcPath = directModulePath,
                    sizeBytes = fileSizeResolver(directModulePath)
                )
            )
        }

        // Fallback default module slot if neither subResources nor modulePath was provided
        if (modules.isEmpty()) {
            val defaultPath = "$dataRoot/content/theme/$localId.mrc"
            modules.add(
                ThemeModuleTarget(
                    resourceCode = "theme",
                    packageName = "com.android.settings",
                    mrcPath = defaultPath,
                    sizeBytes = fileSizeResolver(defaultPath)
                )
            )
        }

        return ThemeRecord(
            localId = localId,
            title = title,
            author = author,
            version = version,
            uiVersion = uiVersion,
            mrmPath = mrmPath,
            dataRoot = dataRoot,
            modules = modules
        )
    }

    private fun inferResourceCodeFromPath(path: String): String {
        val normalized = path.replace('\\', '/')
        val idx = normalized.indexOf("/content/")
        if (idx >= 0) {
            val after = normalized.substring(idx + "/content/".length)
            val slot = after.substringBefore('/')
            if (slot.isNotBlank()) return slot
        }
        return "theme"
    }

    private fun optNonBlank(obj: JSONObject?, key: String): String? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key, "").trim()
        if (value.isEmpty() || value.equals("null", ignoreCase = true)) return null
        return value
    }
}
