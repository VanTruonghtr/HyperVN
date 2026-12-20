package com.hypervi.app.engine

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.hypervi.app.data.LocalizationPackRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeBackupDbPatcherTest {

    @Test
    fun insertsParentAndSubResourceRowsWithoutTouchingExistingStoreTheme() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val catalog = LocalizationPackRepository(context).loadCatalog()
        val bundle = StockVietsubThemeBuilder.buildDataBundle(
            modules = catalog.modulesByProfile["hyperos_2"]!!,
            profile = catalog.profiles.first { it.id == "hyperos_2" },
            includeDarkMode = true
        )

        val dbFile = File.createTempFile("hypervn_theme_db_", ".db")
        try {
            val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
            db.execSQL(
                """
                CREATE TABLE local_resource (
                    _id INTEGER PRIMARY KEY AUTOINCREMENT,
                    local_id TEXT UNIQUE NOT NULL,
                    online_id TEXT,
                    product_id TEXT,
                    assembly_id TEXT,
                    resource_code TEXT NOT NULL,
                    title TEXT NOT NULL,
                    meta_path TEXT NOT NULL,
                    content_path TEXT,
                    rights_path TEXT,
                    hash TEXT NOT NULL,
                    size INTEGER NOT NULL,
                    bought INTEGER NOT NULL,
                    price INTEGER NOT NULL,
                    platform INTEGER NOT NULL,
                    updated_time INTEGER NOT NULL
                )
                """.trimIndent()
            )
            val storeTheme = ContentValues().apply {
                put("local_id", "store-uuid-001")
                put("online_id", "online-store-999")
                put("product_id", "prod-999")
                put("assembly_id", "store-uuid-001")
                put("resource_code", "theme")
                put("title", "Store Original Theme")
                put("meta_path", "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/meta/theme/store-uuid-001.mrm")
                putNull("content_path")
                put("rights_path", "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/rights/theme/store-uuid-001.mra")
                put("hash", "originalhash123")
                put("size", 5_000_000L)
                put("bought", 1)
                put("price", 600)
                put("platform", 16)
                put("updated_time", 1700000000000L)
            }
            val storeSub = ContentValues(storeTheme).apply {
                put("local_id", "store-sub-lock")
                put("resource_code", "lockstyle")
                put("meta_path", "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/meta/lockstyle/store-sub-lock.mrm")
                put("content_path", "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data/content/lockstyle/store-sub-lock.mrc")
                put("size", 2_000_000L)
            }
            db.insert("local_resource", null, storeTheme)
            db.insert("local_resource", null, storeSub)
            db.close()

            val res1 = ThemeBackupDbPatcher.patchDatabaseFile(dbFile, bundle)
            assertTrue(res1.modified)
            assertEquals(1, res1.tablesUpdated)
            assertEquals(21, res1.rowsInserted) // 1 parent + 20 sub-modules

            // Running a second time must be idempotent
            val res2 = ThemeBackupDbPatcher.patchDatabaseFile(dbFile, bundle)
            assertTrue(res2.modified)

            val check = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            try {
                // Total rows: 2 original + 1 parent + 20 sub-modules = 23
                check.rawQuery("SELECT COUNT(*) FROM local_resource", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(23, c.getInt(0))
                }
                // Original Store theme stays 100% untouched
                check.rawQuery(
                    "SELECT online_id, rights_path, price FROM local_resource WHERE local_id = ?",
                    arrayOf("store-uuid-001")
                ).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals("online-store-999", c.getString(0))
                    assertEquals(600, c.getInt(2))
                }
                // New Stock Vietsub theme is Global-safe (online_id/rights_path NULL, bought=1, price=0)
                check.rawQuery(
                    "SELECT online_id, rights_path, bought, price, title FROM local_resource WHERE local_id = ?",
                    arrayOf(bundle.localId)
                ).use { c ->
                    assertTrue(c.moveToFirst())
                    assertTrue(c.isNull(0))
                    assertTrue(c.isNull(1))
                    assertEquals(1, c.getInt(2))
                    assertEquals(0, c.getInt(3))
                    assertEquals(StockVietsubThemeBuilder.STOCK_TITLE_VI, c.getString(4))
                }
                // Sub-resource row has exact hash & size
                val settingsSub = bundle.subModules.first { it.resourceCode == "com.android.settings" }
                check.rawQuery(
                    "SELECT size, hash, content_path FROM local_resource WHERE local_id = ?",
                    arrayOf(settingsSub.subLocalId)
                ).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(settingsSub.mrcBytes.size.toLong(), c.getLong(0))
                    assertEquals(StockVietsubThemeBuilder.sha1Hex(settingsSub.mrcBytes), c.getString(1))
                    assertTrue(c.getString(2).endsWith("${settingsSub.subLocalId}.mrc"))
                }
            } finally {
                check.close()
            }
        } finally {
            dbFile.delete()
        }
    }
}
