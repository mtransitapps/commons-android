package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.mtransit.android.commons.MTLogK
import org.mtransit.android.commons.SqlUtils
import org.mtransit.commons.FeatureFlags
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import org.mtransit.commons.sql.SQLUtils
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream

private const val LFS_HEADER_BUFFER_SIZE = 128

object GTFSStaticDb : MTLogK.Loggable {

    private val LOG_TAG = GTFSStaticDb::class.java.simpleName

    override fun getLogTag(): String = LOG_TAG

    private val targetDbLock = Any()

    @Volatile
    private var resetGeneration: Long = 0L

    @JvmStatic
    fun getResetGeneration(): Long = resetGeneration

    @JvmStatic
    fun invalidateForReset(helperToRetire: GTFSProviderDbHelper?, advanceGeneration: Boolean) {
        synchronized(targetDbLock) {
            if (advanceGeneration) {
                resetGeneration++
            }
            helperToRetire?.markRetired()
        }
    }

    @JvmStatic
    fun deleteDbForReset(context: Context, dbName: String) {
        synchronized(targetDbLock) {
            SqlUtils.deleteDb(context, dbName)
        }
    }

    internal fun publishTargetDbIfValid(
        canPublish: () -> Boolean,
        publish: () -> Unit,
    ): Boolean = synchronized(targetDbLock) {
        if (!canPublish()) {
            false
        } else {
            publish()
            true
        }
    }

    @JvmStatic
    @Synchronized
    fun deployIfNeeded(
        context: Context,
        dbName: String,
        dbVersion: Int,
        canPublish: () -> Boolean = { true },
    ): GTFSStaticBundleManifest? {
        val expectedGeneration = resetGeneration
        return deployStaticDbIfNeeded(context, dbName, dbVersion) {
            canPublish() && resetGeneration == expectedGeneration
        }
    }

    @JvmStatic
    fun dropStaticTables(db: SQLiteDatabase) {
        db.execSQL(SQLUtils.getSQLDropIfExistsQuery(GTFSCommons.T_SCHEDULE_STOP))
        db.execSQL(SQLUtils.getSQLDropIfExistsQuery(GTFSCommons.T_FREQUENCY_ROUTE))
        db.execSQL(SQLUtils.getSQLDropIfExistsQuery(GTFSCommons.T_STATIC_META))
        db.execSQL(SQLUtils.getSQLDropIfExistsQuery(DEPLOYED_TABLE))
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
