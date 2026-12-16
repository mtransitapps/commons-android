package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.mtransit.android.commons.MTLogK
import org.mtransit.commons.FeatureFlags
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream

internal const val DEPLOYED_TABLE = "static_deployed"
internal const val DEPLOYED_KEY = "key"
internal const val DEPLOYED_VALUE = "value"
internal const val DEPLOYED_HASH = "sha256"
internal const val DEPLOYED_DATA_VERSION = "data_version"
internal const val DEPLOYED_RUNTIME_VERSION = "runtime_version"

private const val LFS_HEADER_BUFFER_SIZE = 128

object GTFSStaticDb : MTLogK.Loggable {

    private val LOG_TAG = GTFSStaticDb::class.java.simpleName

    override fun getLogTag(): String = LOG_TAG

    @JvmStatic
    fun deployIfNeeded(context: Context, dbName: String, dbVersion: Int): GTFSStaticBundleManifest? =
        deployStaticDbIfNeeded(context, dbName, dbVersion)

    @JvmStatic
    fun onOpenStaticDb(
        db: SQLiteDatabase,
        manifest: GTFSStaticBundleManifest?,
        runtimeDbVersion: Int,
    ) {
        manifest ?: return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $DEPLOYED_TABLE(" +
                "$DEPLOYED_KEY TEXT PRIMARY KEY," +
                "$DEPLOYED_VALUE TEXT NOT NULL" +
                ")"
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
        if (!FeatureFlags.F_GTFS_STATIC_DB) return null
        val (idColumn, encodingColumn, payloadColumn) = when (table) {
            GTFSCommons.T_SCHEDULE_STOP -> Triple(
                GTFSCommons.T_SCHEDULE_STOP_K_ID,
                GTFSCommons.T_SCHEDULE_STOP_K_ENCODING,
                GTFSCommons.T_SCHEDULE_STOP_K_PAYLOAD
            )

            GTFSCommons.T_FREQUENCY_ROUTE -> Triple(
                GTFSCommons.T_FREQUENCY_ROUTE_K_ID,
                GTFSCommons.T_FREQUENCY_ROUTE_K_ENCODING,
                GTFSCommons.T_FREQUENCY_ROUTE_K_PAYLOAD
            )

            else -> return null
        }
        return try {
            db.query(
                table,
                arrayOf(encodingColumn, payloadColumn),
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
    fun isLfsPointer(input: InputStream): Boolean =
        BufferedInputStream(input, LFS_HEADER_BUFFER_SIZE).use { stream ->
            val header = ByteArray(LFS_HEADER_BUFFER_SIZE)
            val count = stream.read(header)
            count > 0 &&
                header.copyOf(count).decodeToString().startsWith("version https://git-lfs.github.com/spec/")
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
}
