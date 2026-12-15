package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.system.ErrnoException
import android.system.Os
import kotlinx.serialization.SerializationException
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.provider.common.sharedJson
import org.mtransit.commons.FeatureFlags
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import java.io.File
import java.io.IOException

private const val RAW_RESOURCE_TYPE = "raw"

internal fun deployStaticDbIfNeeded(
    context: Context,
    dbName: String,
    dbVersion: Int,
): GTFSStaticBundleManifest? {
    if (!FeatureFlags.F_GTFS_STATIC_DB) return null
    val packagedDb = findPackagedDb(context) ?: return null
    val manifest = readManifest(context, packagedDb.manifestResourceId) ?: return null
    val target = context.getDatabasePath(dbName)
    return when {
        !isManifestValid(manifest, packagedDb.fileBase) -> null
        isDeployed(target, manifest, dbVersion) -> manifest
        !ensureDatabaseDirectory(target) -> null
        else -> deployValidatedDb(context, packagedDb.dbResourceId, target, manifest, dbVersion)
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
): GTFSStaticBundleManifest? {
    val temp = File(requireNotNull(target.parentFile), "${target.name}.static.tmp")
    temp.delete()
    return try {
        copyAndValidate(context, resourceId, temp, manifest)
        setRuntimeDbVersion(temp, runtimeDbVersion)
        Os.rename(temp.absolutePath, target.absolutePath)
        manifest
    } catch (e: IOException) {
        deploymentFailed("Cannot deploy packaged GTFS static DB; use legacy raw resources.", e, temp)
        null
    } catch (e: SQLiteException) {
        deploymentFailed(
            "Packaged GTFS static DB failed SQLite validation; use legacy raw resources.",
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

private fun deploymentFailed(message: String, error: Exception, temp: File) {
    MTLogK.w(GTFSStaticDb, message, error)
    temp.delete()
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

private fun setRuntimeDbVersion(file: File, runtimeDbVersion: Int) {
    SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.OPEN_READWRITE,
    ).use { db ->
        db.version = runtimeDbVersion
    }
}

private data class PackagedStaticDb(
    val fileBase: String,
    val dbResourceId: Int,
    val manifestResourceId: Int,
)
