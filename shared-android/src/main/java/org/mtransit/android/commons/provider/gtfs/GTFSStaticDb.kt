package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.system.ErrnoException
import android.system.Os
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import org.mtransit.commons.FeatureFlags
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.InflaterInputStream

object GTFSStaticDb : MTLogK.Loggable {

    private val LOG_TAG = GTFSStaticDb::class.java.simpleName

    private const val DEPLOYED_TABLE = "static_deployed"
    private const val DEPLOYED_KEY = "key"
    private const val DEPLOYED_VALUE = "value"
    private const val DEPLOYED_HASH = "sha256"
    private const val DEPLOYED_DATA_VERSION = "data_version"
    private const val DEPLOYED_RUNTIME_VERSION = "runtime_version"
    private const val BUFFER_SIZE = 32 * 1024

    override fun getLogTag() = LOG_TAG

    @JvmStatic
    fun deployIfNeeded(context: Context, dbName: String, dbVersion: Int): GTFSStaticBundleManifest? {
        if (!FeatureFlags.F_USE_GTFS_STATIC_DB) return null
        val resources = context.resources
        val fileBase = when {
            GTFSCurrentNextProvider.isNextData(context) -> "next_"
            GTFSCurrentNextProvider.hasCurrentData(context) -> "current_"
            else -> ""
        }
        @Suppress("DiscouragedApi")
        val dbResourceId = resources.getIdentifier(
            GTFSCommons.getStaticDBResourceName(fileBase),
            "raw",
            context.packageName,
        )
        @Suppress("DiscouragedApi")
        val manifestResourceId = resources.getIdentifier(
            GTFSCommons.getStaticDBManifestFileName(fileBase),
            "raw",
            context.packageName,
        )
        if (dbResourceId == 0 || manifestResourceId == 0) return null
        val manifest = try {
            resources.openRawResource(manifestResourceId).use { input ->
                sharedJson.decodeFromString<GTFSStaticBundleManifest>(input.bufferedReader().readText())
            }
        } catch (e: IOException) {
            MTLogK.w(this, "Cannot read packaged GTFS static DB manifest.", e)
            return null
        } catch (e: SerializationException) {
            MTLogK.w(this, "Invalid packaged GTFS static DB manifest.", e)
            return null
        }
        if (!isManifestValid(manifest, fileBase)) return null
        val target = context.getDatabasePath(dbName)
        if (isDeployed(target, manifest, dbVersion)) return manifest
        val databaseDir = target.parentFile
        if (databaseDir == null || (!databaseDir.isDirectory && !databaseDir.mkdirs())) {
            MTLogK.w(this, "Cannot create GTFS database directory; use legacy raw resources.")
            return null
        }
        val temp = File(databaseDir, "${target.name}.static.tmp")
        temp.delete()
        return try {
            copyAndValidate(context, dbResourceId, temp, manifest)
            setRuntimeDbVersion(temp, dbVersion)
            Os.rename(temp.absolutePath, target.absolutePath)
            manifest
        } catch (e: IOException) {
            MTLogK.w(this, "Cannot deploy packaged GTFS static DB; use legacy raw resources.", e)
            temp.delete()
            null
        } catch (e: SQLiteException) {
            MTLogK.w(this, "Packaged GTFS static DB failed SQLite validation; use legacy raw resources.", e)
            temp.delete()
            null
        } catch (e: ErrnoException) {
            MTLogK.w(this, "Cannot atomically deploy packaged GTFS static DB; use legacy raw resources.", e)
            temp.delete()
            null
        } catch (e: IllegalStateException) {
            MTLogK.w(this, "Packaged GTFS static DB failed verification; use legacy raw resources.", e)
            temp.delete()
            null
        }
    }

    @JvmStatic
    fun onOpenStaticDb(
        db: SQLiteDatabase,
        manifest: GTFSStaticBundleManifest?,
        runtimeDbVersion: Int,
    ) {
        manifest ?: return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $DEPLOYED_TABLE(" +
                "$DEPLOYED_KEY TEXT PRIMARY KEY,$DEPLOYED_VALUE TEXT NOT NULL)"
        )
        db.execSQL(
            "INSERT OR REPLACE INTO $DEPLOYED_TABLE($DEPLOYED_KEY,$DEPLOYED_VALUE) VALUES " +
                "('$DEPLOYED_HASH','${manifest.sha256}')"
        )
        db.execSQL(
            "INSERT OR REPLACE INTO $DEPLOYED_TABLE($DEPLOYED_KEY,$DEPLOYED_VALUE) VALUES " +
                "('$DEPLOYED_DATA_VERSION','${manifest.dbVersion}')"
        )
        db.execSQL(
            "INSERT OR REPLACE INTO $DEPLOYED_TABLE($DEPLOYED_KEY,$DEPLOYED_VALUE) VALUES " +
                "('$DEPLOYED_RUNTIME_VERSION','$runtimeDbVersion')"
        )
    }

    @JvmStatic
    fun openPayload(db: SQLiteDatabase, table: String, id: Long): InputStream? {
        if (!FeatureFlags.F_USE_GTFS_STATIC_DB) return null
        val idColumn = when (table) {
            GTFSCommons.T_SCHEDULE_STOP -> GTFSCommons.T_SCHEDULE_STOP_K_ID
            GTFSCommons.T_FREQUENCY_ROUTE -> GTFSCommons.T_FREQUENCY_ROUTE_K_ID
            else -> return null
        }
        return try {
            db.query(
                table,
                arrayOf(GTFSCommons.T_SCHEDULE_STOP_K_ENCODING, GTFSCommons.T_SCHEDULE_STOP_K_PAYLOAD),
                "$idColumn=?",
                arrayOf(id.toString()),
                null,
                null,
                null,
                "1",
            ).use { cursor ->
                cursor.decodePayload()
            }
        } catch (_: SQLiteException) {
            null
        }
    }

    @JvmStatic
    fun isLfsPointer(input: InputStream): Boolean = BufferedInputStream(input, 128).use { stream ->
        val header = ByteArray(128)
        val count = stream.read(header)
        count > 0 && header.copyOf(count).decodeToString().startsWith("version https://git-lfs.github.com/spec/")
    }

    private fun Cursor.decodePayload(): InputStream? {
        if (!moveToFirst()) return null
        val encoding = getInt(0)
        val payload = getBlob(1) ?: return null
        return decodePayload(payload, encoding)
    }

    internal fun decodePayload(payload: ByteArray, encoding: Int): InputStream? = when (encoding) {
        GTFSCommons.PAYLOAD_ENCODING_RAW -> ByteArrayInputStream(payload)
        GTFSCommons.PAYLOAD_ENCODING_DEFLATE -> InflaterInputStream(ByteArrayInputStream(payload))
        else -> null
    }

    private fun isManifestValid(
        manifest: GTFSStaticBundleManifest,
        fileBase: String,
    ): Boolean {
        val generation = fileBase.removeSuffix("_").ifBlank { "default" }
        return if (
            manifest.formatVersion != GTFSCommons.STATIC_DB_FORMAT_VERSION ||
            manifest.schemaVersion != GTFSCommons.STATIC_DB_SCHEMA_VERSION ||
            manifest.generation != generation ||
            manifest.dbVersion <= 0 ||
            manifest.firstDepartureInSec <= 0 ||
            manifest.lastDepartureInSec < manifest.firstDepartureInSec ||
            manifest.byteLength <= 0L ||
            manifest.sha256.length != 64 ||
            (manifest.tableCounts[GTFSCommons.T_ROUTE] ?: 0L) <= 0L ||
            (manifest.tableCounts[GTFSCommons.T_STOP] ?: 0L) <= 0L ||
            ((manifest.tableCounts[GTFSCommons.T_SCHEDULE_STOP] ?: 0L) +
                (manifest.tableCounts[GTFSCommons.T_FREQUENCY_ROUTE] ?: 0L)) <= 0L
        ) {
            MTLogK.w(this, "Packaged GTFS static DB manifest is invalid for '$generation'.")
            false
        } else {
            true
        }
    }

    private fun isDeployed(
        dbFile: File,
        manifest: GTFSStaticBundleManifest,
        runtimeDbVersion: Int,
    ): Boolean {
        if (!dbFile.isFile) return false
        return try {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val deployedHash = db.readDeployedValue(DEPLOYED_HASH)
                val deployedDataVersion = db.readDeployedValue(DEPLOYED_DATA_VERSION)?.toIntOrNull()
                val deployedRuntimeVersion = db.readDeployedValue(DEPLOYED_RUNTIME_VERSION)?.toIntOrNull()
                deployedHash == manifest.sha256 &&
                    deployedDataVersion == manifest.dbVersion &&
                    deployedRuntimeVersion == runtimeDbVersion
            }
        } catch (_: SQLiteException) {
            false
        }
    }

    private fun SQLiteDatabase.readDeployedValue(key: String): String? =
        rawQuery(
            "SELECT $DEPLOYED_VALUE FROM $DEPLOYED_TABLE WHERE $DEPLOYED_KEY=?",
            arrayOf(key),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    private fun copyAndValidate(
        context: Context,
        resourceId: Int,
        target: File,
        manifest: GTFSStaticBundleManifest,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var byteCount = 0L
        FileOutputStream(target).use { fileOutput ->
            BufferedOutputStream(fileOutput, BUFFER_SIZE).use { output ->
                context.resources.openRawResource(resourceId).use { resource ->
                    if (isLfsPointer(resource)) {
                        throw IOException("GTFS static DB resource is an unresolved Git LFS pointer")
                    }
                    DigestInputStream(
                        BufferedInputStream(context.resources.openRawResource(resourceId), BUFFER_SIZE),
                        digest,
                    ).use { input ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            byteCount += count
                        }
                    }
                }
            }
        }
        check(byteCount == manifest.byteLength) { "GTFS static DB byte length mismatch" }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        check(hash == manifest.sha256) { "GTFS static DB SHA-256 mismatch" }
        validateSqlite(target, manifest)
    }

    private fun validateSqlite(file: File, manifest: GTFSStaticBundleManifest) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok") {
                    "GTFS static DB integrity check failed"
                }
            }
            db.rawQuery("PRAGMA user_version", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == manifest.dbVersion) {
                    "GTFS static DB user version mismatch"
                }
            }
            db.query(
                GTFSCommons.T_SCHEDULE_STOP,
                arrayOf(GTFSCommons.T_SCHEDULE_STOP_K_ID),
                null,
                null,
                null,
                null,
                null,
                "1",
            ).use { }
            db.query(
                GTFSCommons.T_FREQUENCY_ROUTE,
                arrayOf(GTFSCommons.T_FREQUENCY_ROUTE_K_ID),
                null,
                null,
                null,
                null,
                null,
                "1",
            ).use { }
        }
    }

    private fun setRuntimeDbVersion(file: File, runtimeDbVersion: Int) {
        SQLiteDatabase.openDatabase(
            file.absolutePath,
            null,
            SQLiteDatabase.OPEN_READWRITE,
        ).use { db ->
            db.version = runtimeDbVersion
        }
    }
}
