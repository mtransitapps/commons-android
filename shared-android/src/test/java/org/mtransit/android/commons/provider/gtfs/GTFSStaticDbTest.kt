package org.mtransit.android.commons.provider.gtfs

import android.content.Context
import android.content.res.Resources
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mtransit.commons.GTFSCommons
import org.mtransit.commons.GTFSStaticBundleManifest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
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
    fun `manifest dates must match generated resource dates`() {
        val manifest = GTFSStaticBundleManifest(
            formatVersion = GTFSCommons.STATIC_DB_FORMAT_VERSION,
            schemaVersion = GTFSCommons.STATIC_DB_SCHEMA_VERSION,
            generation = "current",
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

        assertTrue(manifestDatesMatch(manifest, 1000, 2000))
        assertFalse(manifestDatesMatch(manifest, 999, 2000))
        assertFalse(manifestDatesMatch(manifest, 1000, 2001))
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

    @Test
    fun `replaceTargetDb recovers target, clears obsolete sidecars before rename, and cleans temp sidecars`() {
        val dir = Files.createTempDirectory("gtfs-static-db-test").toFile()
        try {
            val target = File(dir, "gtfs_rts.db").apply { writeText("old-db") }
            val targetJournal = File("${target.path}-journal").apply { writeText("hot-journal") }
            val targetWal = File("${target.path}-wal").apply { writeText("old-wal") }
            val targetShm = File("${target.path}-shm").apply { writeText("old-shm") }
            val temp = File(dir, "gtfs_rts.db.static.tmp").apply { writeText("new-db") }
            val tempJournal = File("${temp.path}-journal").apply { writeText("temp-journal") }

            val events = mutableListOf<String>()
            replaceTargetDb(
                temp = temp,
                target = target,
                recoverTarget = { file ->
                    assertEquals(target, file)
                    assertTrue(targetJournal.exists())
                    events.add("recover")
                },
                renameFile = { source, destination ->
                    assertFalse(targetJournal.exists())
                    assertFalse(targetWal.exists())
                    assertFalse(targetShm.exists())
                    events.add("rename")
                    Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                },
            )

            assertEquals(listOf("recover", "rename"), events)
            assertEquals("new-db", target.readText())
            assertFalse(targetJournal.exists())
            assertFalse(targetWal.exists())
            assertFalse(targetShm.exists())
            assertFalse(temp.exists())
            assertFalse(tempJournal.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `replaceTargetDb aborts without renaming when target recovery fails`() {
        val dir = Files.createTempDirectory("gtfs-static-db-test").toFile()
        try {
            val target = File(dir, "gtfs_rts.db").apply { writeText("old-db") }
            val targetJournal = File("${target.path}-journal").apply { writeText("hot-journal") }
            val temp = File(dir, "gtfs_rts.db.static.tmp").apply { writeText("new-db") }
            var renamed = false

            assertThrows(SQLiteException::class.java) {
                replaceTargetDb(
                    temp = temp,
                    target = target,
                    recoverTarget = { throw SQLiteException("hot journal recovery failed") },
                    renameFile = { _, _ -> renamed = true },
                )
            }

            assertFalse(renamed)
            assertEquals("old-db", target.readText())
            assertTrue(targetJournal.exists())
            assertTrue(temp.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `replaceTargetDb skips recovery when target is absent but removes orphan sidecars before rename`() {
        val dir = Files.createTempDirectory("gtfs-static-db-test").toFile()
        try {
            val target = File(dir, "gtfs_rts.db")
            val orphanJournal = File("${target.path}-journal").apply { writeText("orphan-journal") }
            val orphanWal = File("${target.path}-wal").apply { writeText("orphan-wal") }
            val temp = File(dir, "gtfs_rts.db.static.tmp").apply { writeText("new-db") }
            var recoverCalled = false

            replaceTargetDb(
                temp = temp,
                target = target,
                recoverTarget = { recoverCalled = true },
                renameFile = { source, destination ->
                    assertFalse(orphanJournal.exists())
                    assertFalse(orphanWal.exists())
                    Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                },
            )

            assertFalse(recoverCalled)
            assertEquals("new-db", target.readText())
            assertFalse(orphanJournal.exists())
            assertFalse(orphanWal.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `replaceTargetDb aborts without renaming when obsolete sidecar cannot be deleted`() {
        val dir = Files.createTempDirectory("gtfs-static-db-test").toFile()
        try {
            val target = File(dir, "gtfs_rts.db").apply { writeText("old-db") }
            val nonEmptyJournalDir = File("${target.path}-journal").apply { mkdirs() }
            File(nonEmptyJournalDir, "locked").writeText("keep")
            val temp = File(dir, "gtfs_rts.db.static.tmp").apply { writeText("new-db") }
            var renamed = false

            assertThrows(IOException::class.java) {
                replaceTargetDb(
                    temp = temp,
                    target = target,
                    recoverTarget = {},
                    renameFile = { _, _ -> renamed = true },
                )
            }

            assertFalse(renamed)
            assertEquals("old-db", target.readText())
            assertTrue(nonEmptyJournalDir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `dropStaticTables drops all static payload and metadata tables`() {
        val db = mock<SQLiteDatabase>()

        GTFSStaticDb.dropStaticTables(db)

        verify(db).execSQL("DROP TABLE IF EXISTS ${GTFSCommons.T_SCHEDULE_STOP}")
        verify(db).execSQL("DROP TABLE IF EXISTS ${GTFSCommons.T_FREQUENCY_ROUTE}")
        verify(db).execSQL("DROP TABLE IF EXISTS ${GTFSCommons.T_STATIC_META}")
        verify(db).execSQL("DROP TABLE IF EXISTS $DEPLOYED_TABLE")
    }

    @Test
    fun `publishTargetDbIfValid skips replace after reset invalidates helper`() {
        val dir = Files.createTempDirectory("gtfs-static-db-test").toFile()
        try {
            val resources = mock<Resources>()
            whenever(resources.getInteger(any())).thenReturn(1)
            val context = mock<Context>()
            whenever(context.resources).thenReturn(resources)
            val target = File(dir, "gtfs_rts.db")
            val temp = File(dir, "gtfs_rts.db.static.tmp").apply { writeText("new-db") }

            val retiredHelper = GTFSProviderDbHelper(context)
            GTFSStaticDb.invalidateForReset(retiredHelper, true)

            val stalePublished = GTFSStaticDb.publishTargetDbIfValid({ !retiredHelper.isRetired }) {
                replaceTargetDb(
                    temp = temp,
                    target = target,
                    recoverTarget = {},
                    renameFile = { s, d -> Files.move(s.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING) },
                )
            }
            assertFalse(stalePublished)
            assertFalse(target.exists())
            assertTrue(temp.exists())

            val freshHelper = GTFSProviderDbHelper(context)
            val freshPublished = GTFSStaticDb.publishTargetDbIfValid({ !freshHelper.isRetired }) {
                replaceTargetDb(
                    temp = temp,
                    target = target,
                    recoverTarget = {},
                    renameFile = { s, d -> Files.move(s.toPath(), d.toPath(), StandardCopyOption.REPLACE_EXISTING) },
                )
            }
            assertTrue(freshPublished)
            assertEquals("new-db", target.readText())
            assertFalse(temp.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
