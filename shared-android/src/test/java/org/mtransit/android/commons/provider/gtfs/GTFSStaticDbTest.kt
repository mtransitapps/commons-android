package org.mtransit.android.commons.provider.gtfs

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mtransit.commons.GTFSCommons
import java.io.ByteArrayOutputStream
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
}
