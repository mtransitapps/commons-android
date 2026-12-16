package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import java.io.ByteArrayOutputStream
import java.lang.reflect.Modifier
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class GTFSStaticDbTest {

    @Test
    fun `decodePayload supports raw and deflate payloads`() {
        val expected = "SERVICE,100,1000\n".repeat(100).toByteArray()
        assertArrayEquals(
            expected,
            GTFSStaticDb.decodePayload(expected, GTFSCommons.PAYLOAD_ENCODING_RAW)?.readAllBytes(),
        )
        val compressed = ByteArrayOutputStream().use { output ->
            DeflaterOutputStream(output, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(expected) }
            output.toByteArray()
        }
        assertArrayEquals(
            expected,
            GTFSStaticDb.decodePayload(compressed, GTFSCommons.PAYLOAD_ENCODING_DEFLATE)?.readAllBytes(),
        )
        assertNull(GTFSStaticDb.decodePayload(expected, Int.MAX_VALUE))
    }

    @Test
    fun `isLfsPointer detects unresolved database resource`() {
        val pointer = """
            version https://git-lfs.github.com/spec/v1
            oid sha256:abc
            size 12
        """.trimIndent().byteInputStream()
        assertTrue(GTFSStaticDb.isLfsPointer(pointer))
    }

    @Test
    fun `decodePayload returns bounded per-resource stream`() {
        val payload = "one stop only".toByteArray()
        assertNotNull(GTFSStaticDb.decodePayload(payload, GTFSCommons.PAYLOAD_ENCODING_RAW))
    }

    @Test
    fun `deployIfNeeded is synchronized on GTFSStaticDb`() {
        val method = GTFSStaticDb::class.java.getDeclaredMethod(
            "deployIfNeeded",
            Context::class.java,
            String::class.java,
            Int::class.javaPrimitiveType,
        )
        assertTrue(Modifier.isSynchronized(method.modifiers))
    }

    @Test
    fun `configureDeployedDb initializes status table, deployed metadata, and runtime version in one transaction`() {
        val db = mock<SQLiteDatabase>()
        val manifest = GTFSStaticBundleManifest(
            formatVersion = GTFSCommons.STATIC_DB_FORMAT_VERSION,
            schemaVersion = GTFSCommons.STATIC_DB_SCHEMA_VERSION,
            generation = "default",
            dbVersion = 20260101,
            firstDepartureInSec = 1000,
            lastDepartureInSec = 2000,
            byteLength = 4096L,
            sha256 = "a".repeat(64),
            tableCounts = emptyMap(),
            rawPayloadBytes = 1024L,
            storedPayloadBytes = 512L,
            sqliteVersion = "3.45.0",
        )
        val runtimeDbVersion = 20260102

        configureDeployedDb(db, manifest, runtimeDbVersion)

        val sqlCaptor = argumentCaptor<String>()
        val bindArgsCaptor = argumentCaptor<Array<Any>>()
        inOrder(db) {
            verify(db).beginTransaction()
            verify(db).execSQL(eq(GTFSProviderDbHelper.T_ROUTE_DIRECTION_STOP_STATUS_SQL_CREATE))
            verify(db).execSQL(sqlCaptor.capture())
            verify(db).execSQL(sqlCaptor.capture(), bindArgsCaptor.capture())
            verify(db).version = runtimeDbVersion
            verify(db).setTransactionSuccessful()
            verify(db).endTransaction()
        }
        assertTrue(sqlCaptor.firstValue.contains("CREATE TABLE IF NOT EXISTS $DEPLOYED_TABLE"))
        assertTrue(sqlCaptor.secondValue.startsWith("INSERT OR REPLACE INTO $DEPLOYED_TABLE"))
        assertEquals(
            listOf(
                DEPLOYED_HASH,
                manifest.sha256,
                DEPLOYED_DATA_VERSION,
                manifest.dbVersion.toString(),
                DEPLOYED_RUNTIME_VERSION,
                runtimeDbVersion.toString(),
            ),
            bindArgsCaptor.firstValue.toList(),
        )
    }
}
