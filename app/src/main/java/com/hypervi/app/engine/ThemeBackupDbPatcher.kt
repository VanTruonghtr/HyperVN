package com.hypervi.app.engine

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File

/**
 * Schema-aware SQLite patcher for `apps/com.android.thememanager/db/<name>.db` inside a MIUI Backup.
 * Clones an existing theme (and sub-resource) row as a template so HyperOS Theme Manager's
 * own database schema, default flags, and NOT NULL constraints are respected across OS versions.
 */
object ThemeBackupDbPatcher {

    private const val DEFAULT_DATA_ROOT =
        "/storage/emulated/0/Android/data/com.android.thememanager/files/MIUI/theme/.data"

    data class DbPatchResult(
        val modified: Boolean,
        val tablesUpdated: Int,
        val rowsInserted: Int
    )

    private data class ColumnSpec(
        val name: String,
        val lowerName: String,
        val type: String,
        val notNull: Boolean,
        val hasDefault: Boolean,
        val primaryKeyIndex: Int
    )

    private val LOCAL_ID_CANDIDATES = setOf(
        "local_id", "localid", "unique_id", "uniqueid", "resource_id", "resourceid"
    )

    private val METADATA_SIGNAL_COLS = setOf(
        "title", "titles", "name", "local_title",
        "meta_path", "metapath", "content_path", "contentpath", "file_path", "filepath",
        "resource_code", "resourcecode", "online_id", "onlineid",
        "assembly_id", "assemblyid", "hash"
    )

    private data class DbSubRecord(
        val subLocalId: String,
        val resourceCode: String,
        val mrcSize: Long,
        val mrcSha1: String
    )

    private data class DbThemeRecord(
        val localId: String,
        val title: String,
        val author: String,
        val version: String,
        val parentSha1: String,
        val totalMrcSize: Long,
        val subRecords: List<DbSubRecord>
    )

    fun patchDatabaseFile(
        dbFile: File,
        bundle: StockVietsubThemeBuilder.StockThemeBuildResult,
        defaultDataRoot: String = DEFAULT_DATA_ROOT
    ): DbPatchResult {
        val subs = bundle.subModules.map { sub ->
            DbSubRecord(
                subLocalId = sub.subLocalId,
                resourceCode = sub.resourceCode,
                mrcSize = sub.mrcBytes.size.toLong(),
                mrcSha1 = StockVietsubThemeBuilder.sha1Hex(sub.mrcBytes)
            )
        }
        val record = DbThemeRecord(
            localId = bundle.localId,
            title = bundle.title,
            author = StockVietsubThemeBuilder.STOCK_AUTHOR,
            version = StockVietsubThemeBuilder.STOCK_VERSION,
            parentSha1 = StockVietsubThemeBuilder.sha1Hex(bundle.mrmJsonBytes),
            totalMrcSize = subs.sumOf { it.mrcSize },
            subRecords = subs
        )
        return patchDatabaseFileInternal(dbFile, record, defaultDataRoot)
    }

    fun patchDatabaseFile(
        dbFile: File,
        bundle: StockVietsubThemeBuilder.StagedThemeBundle,
        defaultDataRoot: String = DEFAULT_DATA_ROOT
    ): DbPatchResult {
        val subs = bundle.subModules.map { sub ->
            DbSubRecord(
                subLocalId = sub.subLocalId,
                resourceCode = sub.resourceCode,
                mrcSize = sub.mrcSize,
                mrcSha1 = sub.mrcSha1
            )
        }
        val record = DbThemeRecord(
            localId = bundle.localId,
            title = bundle.title,
            author = bundle.author,
            version = bundle.version,
            parentSha1 = bundle.mrmSha1,
            totalMrcSize = bundle.totalMrcSize,
            subRecords = subs
        )
        return patchDatabaseFileInternal(dbFile, record, defaultDataRoot)
    }

    private fun patchDatabaseFileInternal(
        dbFile: File,
        bundle: DbThemeRecord,
        defaultDataRoot: String
    ): DbPatchResult {
        if (!dbFile.isFile || dbFile.length() == 0L) {
            return DbPatchResult(false, 0, 0)
        }
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            runCatching {
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)?.use { it.moveToFirst() }
            }

            val tables = listUserTables(db)
            var tablesUpdated = 0
            var rowsInserted = 0
            val nowMillis = System.currentTimeMillis()
            val totalThemeSize = bundle.totalMrcSize
            val parentSha1 = bundle.parentSha1
            val titlesJson = JSONObject().apply {
                put("vi_VN", bundle.title)
                put("en_US", bundle.title)
                put("zh_CN", bundle.title)
                put("fallback", bundle.title)
            }.toString()

            db.beginTransaction()
            try {
                for (table in tables) {
                    val cols = readTableColumns(db, table)
                    if (cols.isEmpty()) continue
                    val localIdCol = cols.firstOrNull { it.lowerName in LOCAL_ID_CANDIDATES } ?: continue
                    val hasMetaSignal = cols.any { it.lowerName in METADATA_SIGNAL_COLS }
                    if (!hasMetaSignal) continue

                    val resourceCodeCol = cols.firstOrNull { it.lowerName == "resource_code" || it.lowerName == "resourcecode" }
                    val metaPathCol = cols.firstOrNull {
                        it.lowerName == "meta_path" || it.lowerName == "metapath" ||
                            it.lowerName == "file_path" || it.lowerName == "filepath"
                    }
                    val contentPathCol = cols.firstOrNull { it.lowerName == "content_path" || it.lowerName == "contentpath" }

                    val parentTemplate = findTemplateRow(
                        db = db,
                        table = table,
                        cols = cols,
                        preferTheme = true,
                        resourceCodeCol = resourceCodeCol,
                        metaPathCol = metaPathCol
                    ) ?: continue

                    val inferredDataRoot = inferDataRoot(parentTemplate, metaPathCol, contentPathCol) ?: defaultDataRoot

                    val parentValues = buildRowValues(
                        template = parentTemplate,
                        cols = cols,
                        localIdCol = localIdCol,
                        localId = bundle.localId,
                        resourceCode = "theme",
                        assemblyId = bundle.localId,
                        title = bundle.title,
                        titlesJson = titlesJson,
                        author = bundle.author,
                        version = bundle.version,
                        hash = parentSha1,
                        sizeBytes = totalThemeSize,
                        metaPath = "$inferredDataRoot/meta/theme/${bundle.localId}.mrm",
                        contentPath = null,
                        nowMillis = nowMillis
                    )

                    db.delete(table, "${quoteIdent(localIdCol.name)} = ?", arrayOf(bundle.localId))
                    val parentRes = db.insertWithOnConflict(table, null, parentValues, SQLiteDatabase.CONFLICT_REPLACE)
                    if (parentRes != -1L) {
                        rowsInserted++
                    }

                    // If table also tracks sub-resource rows, clone a sub-resource row template for all modules
                    val subTemplate = findTemplateRow(
                        db = db,
                        table = table,
                        cols = cols,
                        preferTheme = false,
                        resourceCodeCol = resourceCodeCol,
                        metaPathCol = metaPathCol
                    )
                    if (subTemplate != null && (resourceCodeCol != null || metaPathCol != null)) {
                        for (sub in bundle.subRecords) {
                            val subTitlesJson = JSONObject().apply {
                                val label = "${bundle.title} (${sub.resourceCode})"
                                put("vi_VN", label)
                                put("en_US", label)
                                put("zh_CN", label)
                                put("fallback", label)
                            }.toString()
                            val subValues = buildRowValues(
                                template = subTemplate,
                                cols = cols,
                                localIdCol = localIdCol,
                                localId = sub.subLocalId,
                                resourceCode = sub.resourceCode,
                                assemblyId = bundle.localId,
                                title = "${bundle.title} (${sub.resourceCode})",
                                titlesJson = subTitlesJson,
                                author = bundle.author,
                                version = bundle.version,
                                hash = sub.mrcSha1,
                                sizeBytes = sub.mrcSize,
                                metaPath = "$inferredDataRoot/meta/${sub.resourceCode}/${sub.subLocalId}.mrm",
                                contentPath = "$inferredDataRoot/content/${sub.resourceCode}/${sub.subLocalId}.mrc",
                                nowMillis = nowMillis
                            )
                            db.delete(table, "${quoteIdent(localIdCol.name)} = ?", arrayOf(sub.subLocalId))
                            val subRes = db.insertWithOnConflict(table, null, subValues, SQLiteDatabase.CONFLICT_REPLACE)
                            if (subRes != -1L) {
                                rowsInserted++
                            }
                        }
                    }

                    if (rowsInserted > 0) {
                        tablesUpdated++
                    }
                }
                if (tablesUpdated > 0) {
                    db.setTransactionSuccessful()
                }
            } finally {
                db.endTransaction()
            }

            DbPatchResult(
                modified = tablesUpdated > 0 && rowsInserted > 0,
                tablesUpdated = tablesUpdated,
                rowsInserted = rowsInserted
            )
        } catch (_: Throwable) {
            DbPatchResult(false, 0, 0)
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun listUserTables(db: SQLiteDatabase): List<String> {
        val tables = mutableListOf<String>()
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' " +
                "AND name != 'android_metadata' " +
                "AND name NOT LIKE 'room_%'",
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) tables.add(name)
            }
        }
        return tables
    }

    private fun readTableColumns(db: SQLiteDatabase, table: String): List<ColumnSpec> {
        val cols = mutableListOf<ColumnSpec>()
        db.rawQuery("PRAGMA table_info(${quoteIdent(table)})", null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                val type = cursor.getString(2).orEmpty().uppercase()
                val notNull = cursor.getInt(3) != 0
                val hasDefault = !cursor.isNull(4)
                val pk = cursor.getInt(5)
                cols.add(ColumnSpec(name, name.lowercase(), type, notNull, hasDefault, pk))
            }
        }
        return cols
    }

    private fun findTemplateRow(
        db: SQLiteDatabase,
        table: String,
        cols: List<ColumnSpec>,
        preferTheme: Boolean,
        resourceCodeCol: ColumnSpec?,
        metaPathCol: ColumnSpec?
    ): ContentValues? {
        val qTable = quoteIdent(table)
        val queries = mutableListOf<String>()
        if (preferTheme) {
            if (resourceCodeCol != null) {
                queries.add("SELECT * FROM $qTable WHERE LOWER(${quoteIdent(resourceCodeCol.name)}) = 'theme' LIMIT 1")
            }
            if (metaPathCol != null) {
                queries.add("SELECT * FROM $qTable WHERE ${quoteIdent(metaPathCol.name)} LIKE '%/meta/theme/%' LIMIT 1")
            }
            queries.add("SELECT * FROM $qTable LIMIT 1")
        } else {
            if (resourceCodeCol != null) {
                queries.add("SELECT * FROM $qTable WHERE LOWER(${quoteIdent(resourceCodeCol.name)}) != 'theme' LIMIT 1")
            }
            if (metaPathCol != null) {
                queries.add(
                    "SELECT * FROM $qTable WHERE ${quoteIdent(metaPathCol.name)} LIKE '%/meta/%' " +
                        "AND ${quoteIdent(metaPathCol.name)} NOT LIKE '%/meta/theme/%' LIMIT 1"
                )
            }
        }

        for (sql in queries) {
            val found = runCatching {
                db.rawQuery(sql, null)?.use { c ->
                    if (c.moveToFirst()) readRowToContentValues(c, cols) else null
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun readRowToContentValues(cursor: Cursor, cols: List<ColumnSpec>): ContentValues {
        val values = ContentValues()
        for (col in cols) {
            val idx = cursor.getColumnIndex(col.name)
            if (idx < 0) continue
            when (cursor.getType(idx)) {
                Cursor.FIELD_TYPE_NULL -> values.putNull(col.name)
                Cursor.FIELD_TYPE_INTEGER -> values.put(col.name, cursor.getLong(idx))
                Cursor.FIELD_TYPE_FLOAT -> values.put(col.name, cursor.getDouble(idx))
                Cursor.FIELD_TYPE_STRING -> values.put(col.name, cursor.getString(idx))
                Cursor.FIELD_TYPE_BLOB -> values.put(col.name, cursor.getBlob(idx))
            }
        }
        return values
    }

    private fun inferDataRoot(
        template: ContentValues,
        metaPathCol: ColumnSpec?,
        contentPathCol: ColumnSpec?
    ): String? {
        val candidates = listOfNotNull(
            metaPathCol?.let { template.getAsString(it.name) },
            contentPathCol?.let { template.getAsString(it.name) }
        )
        for (raw in candidates) {
            val norm = raw.replace('\\', '/')
            val idx = norm.indexOf("/.data/")
            if (idx >= 0) {
                return norm.substring(0, idx + "/.data".length)
            }
        }
        return null
    }

    private fun buildRowValues(
        template: ContentValues,
        cols: List<ColumnSpec>,
        localIdCol: ColumnSpec,
        localId: String,
        resourceCode: String,
        assemblyId: String,
        title: String,
        titlesJson: String,
        author: String,
        version: String,
        hash: String,
        sizeBytes: Long,
        metaPath: String,
        contentPath: String?,
        nowMillis: Long
    ): ContentValues {
        val values = ContentValues(template)

        for (col in cols) {
            val isAutoIntPk = col.primaryKeyIndex > 0 &&
                col.type.contains("INT") &&
                (col.lowerName == "_id" || col.lowerName == "id")
            if (isAutoIntPk) {
                values.remove(col.name)
                continue
            }

            when (col.lowerName) {
                localIdCol.lowerName -> values.put(col.name, localId)
                "online_id", "onlineid", "product_id", "productid", "rights_path", "rightspath" -> {
                    if (col.notNull) values.put(col.name, "") else values.putNull(col.name)
                }
                "assembly_id", "assemblyid", "parent_id", "parentid" -> values.put(col.name, assemblyId)
                "resource_code", "resourcecode" -> values.put(col.name, resourceCode)
                "title", "name", "local_title" -> values.put(col.name, title)
                "titles" -> values.put(col.name, titlesJson)
                "author", "designer" -> values.put(col.name, author)
                "version" -> values.put(col.name, version)
                "hash", "md5", "sha1" -> values.put(col.name, hash)
                "size", "file_size", "filesize" -> values.put(col.name, sizeBytes)
                "meta_path", "metapath", "file_path", "filepath" -> values.put(col.name, metaPath)
                "content_path", "contentpath" -> {
                    if (contentPath != null) {
                        values.put(col.name, contentPath)
                    } else if (col.notNull) {
                        values.put(col.name, "")
                    } else {
                        values.putNull(col.name)
                    }
                }
                "bought", "is_bought", "check_bought" -> values.put(col.name, 1)
                "price", "product_price" -> values.put(col.name, 0)
                "applied", "is_applied", "current", "using" -> values.put(col.name, 0)
                "download_time", "updated_time", "modify_time", "create_time", "update_time" -> {
                    values.put(col.name, nowMillis)
                }
            }

            if (col.notNull && !col.hasDefault && (!values.containsKey(col.name) || values.get(col.name) == null)) {
                when {
                    col.type.contains("INT") -> values.put(col.name, 0L)
                    col.type.contains("REAL") || col.type.contains("FLOA") || col.type.contains("DOUB") -> values.put(col.name, 0.0)
                    col.type.contains("BLOB") -> values.put(col.name, ByteArray(0))
                    else -> values.put(col.name, "")
                }
            }
        }
        return values
    }

    private fun quoteIdent(name: String): String {
        return "\"" + name.replace("\"", "\"\"") + "\""
    }
}
