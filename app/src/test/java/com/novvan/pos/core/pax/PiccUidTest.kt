package com.novvan.pos.core.pax

import com.novvan.pos.core.hardware.HardwareException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PiccUidTest {
    @Test
    fun preservesAllBytesAndOrderForShortAndLongIdentifiers() {
        assertEquals("00FF0180", PiccUid.toHex(byteArrayOf(0, -1, 1, -128)))
        assertEquals(
            "04112233445566",
            PiccUid.toHex(byteArrayOf(4, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66)),
        )
        assertEquals(
            "00112233445566778899",
            PiccUid.toHex(byteArrayOf(0, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, -120, -103)),
        )
    }

    @Test
    fun lengthPrefixedFramesProduceTheSameIdentifierAsRawFrames() {
        val identifiers = listOf(
            byteArrayOf(0, -1, 1, -128),
            byteArrayOf(4, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66),
            byteArrayOf(0, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, -120, -103),
        )
        for (identifier in identifiers) {
            val frame = byteArrayOf(identifier.size.toByte()) + identifier
            assertEquals(PiccUid.toHex(identifier), PiccUid.toHex(frame))
        }
    }

    @Test
    fun rejectsMissingTruncatedAndMismatchedFrames() {
        val invalidFrames = listOf(
            null,
            byteArrayOf(),
            byteArrayOf(4, 1, 2),
            byteArrayOf(7, 1, 2, 3, 4),
            byteArrayOf(10, 1, 2, 3, 4, 5, 6, 7),
            ByteArray(12),
        )
        for (frame in invalidFrames) {
            assertThrows(HardwareException::class.java) { PiccUid.toHex(frame) }
        }
    }
}
