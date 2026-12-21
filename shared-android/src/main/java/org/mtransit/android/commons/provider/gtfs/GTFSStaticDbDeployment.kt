package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.system.ErrnoException
import android.system.Os
import androidx.core.database.sqlite.transaction
import kotlinx.serialization.SerializationException
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.commons.FeatureFlags
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import org.mtransit.commons.sql.SQLCreateBuilder
import org.mtransit.commons.sql.SQLUtils
import java.io.File
import java.io.IOException

internal const val DEPLOYED_TABLE = "static_deployed"
internal const val DEPLOYED_KEY = "key"
internal const val DEPLOYED_VALUE = "value"
internal const val DEPLOYED_HASH = "sha256"
internal const val DEPLOYED_DATA_VERSION = "data_version"
internal const val DEPLOYED_RUNTIME_VERSION = "runtime_version"

private val DEPLOYED_TABLE_SQL_CREATE = SQLCreateBuilder.getNew(DEPLOYED_TABLE).apply {
    appendColumn(DEPLOYED_KEY, SQLUtils.TXT_PK)
    appendColumn(DEPLOYED_VALUE, SQLUtils.TXT)
}.build()

private const val DEPLOYED_UPSERT_SQL =
    "INSERT OR REPLACE INTO $DEPLOYED_TABLE (`$DEPLOYED_KEY`, `$DEPLOYED_VALUE`) VALUES (?, ?), (?, ?), (?, ?)"

private const val RAW_RESOURCE_TYPE = "raw"

private val SQLITE_SIDECAR_SUFFIXES = listOf("-journal", "-wal", "-shm")

internal fun deployStaticDbIfNeeded(
    context: Context,
    dbName: String,
    dbVersion: Int,
    canPublish: () -> Boolean = { true },
): GTFSStaticBundleManifest? {
    if (!FeatureFlags.F_GTFS_STATIC_DB || !canPublish()) return null
    val packagedDb = findPackagedDb(context)?.takeIf { canPublish() } ?: return null
    val manifest = readManifest(context, packagedDb.manifestResourceId) ?: return null
    val target = context.getDatabasePath(dbName)
    return when {
        !canPublish() -> null
        !isManifestValid(manifest, packagedDb.fileBase) -> null
        !isManifestMatchingResources(context, manifest, packagedDb.fileBase) -> null
        isDeployed(target, manifest, dbVersion) -> manifest.takeIf { canPublish() }
        !ensureDatabaseDirectory(target) -> null
        else -> deployValidatedDb(context, packagedDb.dbResourceId, target, manifest, dbVersion, canPublish)
    }
}

private fun findPackagedDb(context: Context): PackagedStaticDb? {
    val fileBase = when {
        GTFSCurrentNextProvider.isNextData(context) -> "next_"
        GTFSCurrentNextProvider.hasCurrentData(context) -> "current_"
        else -> ""
    }
    val resources = context.resources

    @Suppress("DiscouragedApi")
    val dbResourceId = resources.getIdentifier(
        GTFSCommons.getStaticDBResourceName(fileBase),
        RAW_RESOURCE_TYPE,
        context.packageName,
    )

    @Suppress("DiscouragedApi")
    val manifestResourceId = resources.getIdentifier(
        GTFSCommons.getStaticDBManifestResourceName(fileBase),
        RAW_RESOURCE_TYPE,
        context.packageName,
    )
    return PackagedStaticDb(fileBase, dbResourceId, manifestResourceId)
        .takeIf { it.dbResourceId != 0 && it.manifestResourceId != 0 }
}

private fun readManifest(context: Context, manifestResourceId: Int): GTFSStaticBundleManifest? =
    try {
        context.resources.openRawResource(manifestResourceId).use { input ->
            sharedJson.decodeFromString<GTFSStaticBundleManifest>(input.bufferedReader().readText())
        }
    } catch (e: IOException) {
        MTLogK.w(GTFSStaticDb, "Cannot read packaged GTFS static DB manifest.", e)
        null
    } catch (e: SerializationException) {
        MTLogK.w(GTFSStaticDb, "Invalid packaged GTFS static DB manifest.", e)
        null
    }

private fun ensureDatabaseDirectory(target: File): Boolean {
    val databaseDir = target.parentFile
    val isReady = databaseDir != null && (databaseDir.isDirectory || databaseDir.mkdirs())
    if (!isReady) {
        MTLogK.w(GTFSStaticDb, "Cannot create GTFS database directory; use legacy raw resources.")
    }
    return isReady
}

private fun deployValidatedDb(
    context: Context,
    resourceId: Int,
    target: File,
    manifest: GTFSStaticBundleManifest,
    runtimeDbVersion: Int,
    canPublish: () -> Boolean,
): GTFSStaticBundleManifest? {
    if (!canPublish()) return null
    val temp = File(requireNotNull(target.parentFile), "${target.name}.static.tmp")
    SQLiteDatabase.deleteDatabase(temp)
    return try {
        copyAndValidate(context, resourceId, temp, manifest)
        val published = if (canPublish()) {
            prepareDeployedDb(temp, manifest, runtimeDbVersion)
            GTFSStaticDb.publishTargetDbIfValid(canPublish) {
                replaceTargetDb(temp, target)
            }
        } else {
            false
        }
        if (published) {
            manifest
        } else {
            SQLiteDatabase.deleteDatabase(temp)
            null
        }
    } catch (e: IOException) {
        deploymentFailed("Cannot deploy packaged GTFS static DB; use legacy raw resources.", e, temp)
        null
    } catch (e: SQLiteException) {
        deploymentFailed(
            "Packaged GTFS static DB failed SQLite validation or recovery; use legacy raw resources.",
            e,
            temp,
        )
        null
    } catch (e: ErrnoException) {
        deploymentFailed("Cannot atomically deploy packaged GTFS static DB; use legacy raw resources.", e, temp)
        null
    } catch (e: IllegalStateException) {
        deploymentFailed("Packaged GTFS static DB failed verification; use legacy raw resources.", e, temp)
        null
    }
}

internal fun replaceTargetDb(
    temp: File,
    target: File,
    recoverTarget: (File) -> Unit = ::recoverTargetDb,
    renameFile: (File, File) -> Unit = { source, destination ->
        Os.rename(source.absolutePath, destination.absolutePath)
    },
) {
    if (target.exists()) {
        recoverTarget(target)
    }
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
        val sidecar = File("${target.path}$suffix")
        if (sidecar.exists() && !sidecar.delete() && sidecar.exists()) {
            throw IOException("Cannot delete obsolete SQLite sidecar '${sidecar.name}'.")
        }
    }
    renameFile(temp, target)
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
        val sidecar = File("${temp.path}$suffix")
        if (sidecar.exists()) {
            sidecar.delete()
        }
    }
}

private fun recoverTargetDb(target: File) {
    SQLiteDatabase.openDatabase(
        target.absolutePath,
        null,
        SQLiteDatabase.OPEN_READWRITE,
    ) {
        throw SQLiteDatabaseCorruptException("Cannot recover target GTFS static DB '${target.name}'.")
    }.use { db ->
        db.version
    }
}

private fun deploymentFailed(message: String, error: Exception, temp: File) {
    MTLogK.w(GTFSStaticDb, message, error)
    SQLiteDatabase.deleteDatabase(temp)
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
        "SELECT `$DEPLOYED_VALUE` FROM $DEPLOYED_TABLE WHERE `$DEPLOYED_KEY`=?",
        arrayOf(key),
    ).use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

private fun prepareDeployedDb(
    file: File,
    manifest: GTFSStaticBundleManifest,
    runtimeDbVersion: Int,
) {
    SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READWRITE,
    ).use { db ->
        configureDeployedDb(db, manifest, runtimeDbVersion)
    }
}

internal fun configureDeployedDb(
    db: SQLiteDatabase,
    manifest: GTFSStaticBundleManifest,
    runtimeDbVersion: Int,
) {
    db.transaction {
        execSQL(GTFSProviderDbHelper.T_ROUTE_DIRECTION_STOP_STATUS_SQL_CREATE)
        execSQL(DEPLOYED_TABLE_SQL_CREATE)
        execSQL(
            DEPLOYED_UPSERT_SQL,
            arrayOf<Any>(
                DEPLOYED_HASH,
                manifest.sha256,
                DEPLOYED_DATA_VERSION,
                manifest.dbVersion.toString(),
                DEPLOYED_RUNTIME_VERSION,
                runtimeDbVersion.toString(),
            ),
        )
        version = runtimeDbVersion
    }
}

private data class PackagedStaticDb(
    val fileBase: String,
    val dbResourceId: Int,
    val manifestResourceId: Int,
)
