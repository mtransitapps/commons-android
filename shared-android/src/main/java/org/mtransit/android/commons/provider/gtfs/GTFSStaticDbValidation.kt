package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.mtransit.android.commons.MTLogK
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale

private const val BUFFER_SIZE = 32 * 1024
private const val SHA256_HEX_LENGTH = 64

internal fun isManifestValid(
    manifest: GTFSStaticBundleManifest,
    fileBase: String,
): Boolean {
    val generation = fileBase.removeSuffix("_").ifBlank { "default" }
    val checks = listOf(
        manifest.hasSupportedFormat(generation),
        manifest.hasValidDates(),
        manifest.hasValidArtifact(),
        manifest.hasRequiredData(),
    )
    if (checks.all { it }) return true
    MTLogK.w(GTFSStaticDb, "Packaged GTFS static DB manifest is invalid for '$generation'.")
    return false
}

private fun GTFSStaticBundleManifest.hasSupportedFormat(generation: String): Boolean =
    formatVersion == GTFSCommons.STATIC_DB_FORMAT_VERSION &&
        schemaVersion == GTFSCommons.STATIC_DB_SCHEMA_VERSION &&
        this.generation == generation &&
        dbVersion > 0

private fun GTFSStaticBundleManifest.hasValidDates(): Boolean =
    firstDepartureInSec in 1..lastDepartureInSec

private fun GTFSStaticBundleManifest.hasValidArtifact(): Boolean =
    byteLength > 0L && sha256.length == SHA256_HEX_LENGTH

private fun GTFSStaticBundleManifest.hasRequiredData(): Boolean {
    val hasRouteData = (tableCounts[GTFSCommons.T_ROUTE] ?: 0L) > 0L
    val hasStopData = (tableCounts[GTFSCommons.T_STOP] ?: 0L) > 0L
    val payloadCount = (tableCounts[GTFSCommons.T_SCHEDULE_STOP] ?: 0L) +
        (tableCounts[GTFSCommons.T_FREQUENCY_ROUTE] ?: 0L)
    return hasRouteData && hasStopData && payloadCount > 0L
}

internal fun copyAndValidate(
    context: Context,
    resourceId: Int,
    target: File,
    manifest: GTFSStaticBundleManifest,
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val byteCount = BufferedOutputStream(FileOutputStream(target), BUFFER_SIZE).use { output ->
        copyResource(context, resourceId, output, digest)
    }
    check(byteCount == manifest.byteLength) { "GTFS static DB byte length mismatch" }
    val hash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    check(hash == manifest.sha256) { "GTFS static DB SHA-256 mismatch" }
    validateSqlite(target, manifest)
}

private fun copyResource(
    context: Context,
    resourceId: Int,
    output: OutputStream,
    digest: MessageDigest,
): Long {
    context.resources.openRawResource(resourceId).use { resource ->
        if (GTFSStaticDb.isLfsPointer(resource)) {
            throw IOException("GTFS static DB resource is an unresolved Git LFS pointer")
        }
    }
    return DigestInputStream(
        BufferedInputStream(context.resources.openRawResource(resourceId), BUFFER_SIZE),
        digest,
    ).use { input ->
        input.copyTo(output, BUFFER_SIZE)
    }
}

private fun validateSqlite(file: File, manifest: GTFSStaticBundleManifest) {
    SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        @Suppress("ConstantConditionIf")
        if (false) { // hash == manifest.sha256 already checked
            db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                check(cursor.moveToFirst() && cursor.getString(0) == "ok") {
                    "GTFS static DB integrity check failed"
                }
            }
        }
        db.rawQuery("PRAGMA user_version", null).use { cursor ->
            check(cursor.moveToFirst() && cursor.getInt(0) == manifest.dbVersion) {
                "GTFS static DB user version mismatch"
            }
        }
        db.validateStaticTable(
            GTFSCommons.T_SCHEDULE_STOP,
            GTFSCommons.T_SCHEDULE_STOP_K_ID,
        )
        db.validateStaticTable(
            GTFSCommons.T_FREQUENCY_ROUTE,
            GTFSCommons.T_FREQUENCY_ROUTE_K_ID,
        )
    }
}

private fun SQLiteDatabase.validateStaticTable(table: String, idColumn: String) {
    query(table, arrayOf(idColumn), null, null, null, null, null, "1").use { }
}
