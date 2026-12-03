package com.novvan.pos.core.hardware

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VerifiedMifareSessionTest {
    @Test
    fun `four UID bytes produce an unsigned little endian card identifier`() {
        for ((uid, expected) in listOf(
            "78563412" to "305419896",
            "00000080" to "2147483648",
            "ffffffff" to "4294967295",
            "00000000" to "0",
        )) {
            val driver = FakeDriver()
            val session = VerifiedMifareSession(uid, driver)

            assertEquals(uid, session.uidHex)
            assertEquals(expected, session.cardId)
            assertTrue(driver.events.isEmpty())
        }
    }

    @Test
    fun `unsupported full UIDs and malformed identifiers fail without reader access`() {
        for (uid in listOf("", "010203", "0102030405", "01020304050607", "0102030405060708090A", "0102030Z", "0x01020304")) {
            val driver = FakeDriver()

            val error = runCatching { VerifiedMifareSession(uid, driver) }.exceptionOrNull()

            assertTrue(error is HardwareException)
            assertTrue(driver.events.isEmpty())
        }
    }

    @Test
    fun `manufacturer writes trailers reserved block and out of range blocks fail before IO`() = runTest {
        val driver = FakeDriver()
        val session = VerifiedMifareSession(UID, driver)
        for (block in listOf(-1, 3, 7, 59, 60, 63, 64)) {
            expectHardwareFailure { session.readBlock(block, KEY) }
        }
        for (block in listOf(-1, 0, 3, 7, 59, 60, 63, 64)) {
            expectHardwareFailure { session.writeBlock(block, DATA, KEY) }
            expectHardwareFailure { session.updateValueBlock(block, 4, 1, true, KEY) }
            expectHardwareFailure { session.updateValueBlock(4, block, 1, true, KEY) }
        }
        assertTrue(driver.events.isEmpty())

        assertArrayEquals(driver.memory.getValue(0), session.readBlock(0, KEY))
        assertEquals(listOf(0), driver.reads)
    }

    @Test
    fun `keys require six bytes and writes require sixteen bytes before IO`() = runTest {
        val driver = FakeDriver()
        val session = VerifiedMifareSession(UID, driver)
        for (size in listOf(0, 5, 7)) {
            val invalidKey = ByteArray(size)
            expectHardwareFailure { session.readBlock(4, invalidKey) }
            expectHardwareFailure { session.writeBlock(4, DATA, invalidKey) }
            expectHardwareFailure { session.updateValueBlock(4, 5, 1, true, invalidKey) }
        }
        for (size in listOf(0, 15, 17)) {
            expectHardwareFailure { session.writeBlock(4, ByteArray(size), KEY) }
        }
        assertTrue(driver.events.isEmpty())
    }

    @Test
    fun `read compatibility reselects after B rejection and tries A with the same key`() = runTest {
        val driver = FakeDriver()
        driver.onAuthenticate = { if (!it.useKeyA) throw MifareAuthenticationRejected() }
        val session = VerifiedMifareSession(UID, driver)
        val callerKey = KEY.copyOf()

        val read = session.readBlock(4, callerKey)

        assertArrayEquals(driver.memory.getValue(4), read)
        assertEquals(listOf("select", "auth:B:4", "select", "auth:A:4", "read:4"), driver.events)
        assertEquals(listOf(false, true), driver.authentications.map { it.useKeyA })
        driver.authentications.forEach { assertArrayEquals(KEY, it.key) }
        assertArrayEquals(KEY, callerKey)
    }

    @Test
    fun `transport and cancellation during authentication never trigger key A fallback`() = runTest {
        for (failure in listOf(IOException("synthetic transport failure"), CancellationException("synthetic cancellation"))) {
            val driver = FakeDriver()
            driver.onAuthenticate = { throw failure }
            val session = VerifiedMifareSession(UID, driver)

            val thrown = runCatching { session.readBlock(4, KEY) }.exceptionOrNull()

            assertSame(failure, thrown)
            assertEquals(listOf("select", "auth:B:4"), driver.events)
            assertTrue(driver.reads.isEmpty())
        }
    }

    @Test
    fun `reads return independent sixteen byte blocks and reject truncated driver data`() = runTest {
        val driver = FakeDriver()
        driver.onRead = { driver.memory.getValue(it) }
        val session = VerifiedMifareSession(UID, driver)

        val read = session.readBlock(4, KEY)
        read[0] = (read[0].toInt() xor 1).toByte()
        assertFalse(read.contentEquals(driver.memory.getValue(4)))

        driver.onRead = { ByteArray(15) }
        expectHardwareFailure { session.readBlock(4, KEY) }
        assertEquals(2, driver.reads.size)
    }

    @Test
    fun `write authentication rejection never falls back to key A or writes data`() = runTest {
        val driver = FakeDriver()
        driver.onAuthenticate = { throw MifareAuthenticationRejected() }
        val session = VerifiedMifareSession(UID, driver)

        expectHardwareFailure { session.writeBlock(4, DATA, KEY) }

        assertEquals(listOf("select", "auth:B:4"), driver.events)
        assertTrue(driver.writes.isEmpty())
        assertTrue(driver.reads.isEmpty())

        expectHardwareFailure { session.updateValueBlock(4, 5, 1, true, KEY) }
        assertTrue(driver.valueUpdates.isEmpty())
        assertTrue(driver.reads.isEmpty())
        assertTrue(driver.authentications.none { it.useKeyA })

        // Rejection happened before mutation, so an explicit attempt with valid authentication can work.
        driver.onAuthenticate = {}
        session.writeBlock(4, DATA, KEY)
        assertEquals(1, driver.writes.size)
        assertTrue(driver.authentications.none { it.useKeyA })
    }

    @Test
    fun `a write succeeds only after reading back the requested bytes without changing caller buffers`() = runTest {
        val driver = FakeDriver()
        val session = VerifiedMifareSession(UID, driver)
        val callerData = DATA.copyOf()
        val callerKey = KEY.copyOf()

        session.writeBlock(4, callerData, callerKey)

        assertEquals(1, driver.writes.size)
        assertEquals(4, driver.writes.single().block)
        assertArrayEquals(DATA, driver.writes.single().data)
        assertArrayEquals(DATA, driver.memory.getValue(4))
        assertEquals(listOf(4), driver.reads)
        assertTrue(driver.authentications.none { it.useKeyA })
        driver.authentications.forEach { assertArrayEquals(KEY, it.key) }
        assertArrayEquals(DATA, callerData)
        assertArrayEquals(KEY, callerKey)
    }

    @Test
    fun `a lost write acknowledgement is verified without replay and does not poison a confirmed session`() = runTest {
        val driver = FakeDriver()
        driver.onWrite = { call ->
            driver.memory[call.block] = call.data.copyOf()
            throw IOException("synthetic lost acknowledgement")
        }
        val session = VerifiedMifareSession(UID, driver)

        session.writeBlock(4, DATA, KEY)

        assertEquals(1, driver.writes.size)
        assertArrayEquals(DATA, driver.memory.getValue(4))
        assertEquals(listOf(4), driver.reads)

        session.writeBlock(5, DATA, KEY)
        assertEquals(listOf(4, 5), driver.writes.map { it.block })
    }

    @Test
    fun `a mismatched or unreadable write result prevents later mutations without additional IO`() = runTest {
        for (unreadable in listOf(false, true)) {
            val driver = FakeDriver()
            if (unreadable) {
                driver.onRead = { throw IOException("synthetic verification failure") }
            } else {
                driver.onWrite = { call -> driver.memory[call.block] = ByteArray(16) }
            }
            val session = VerifiedMifareSession(UID, driver)

            expectHardwareFailure { session.writeBlock(4, DATA, KEY) }
            val eventsAfterFailure = driver.events.toList()
            expectHardwareFailure { session.writeBlock(5, DATA, KEY) }
            expectHardwareFailure { session.updateValueBlock(4, 5, 1, true, KEY) }

            assertEquals(1, driver.writes.size)
            assertTrue(driver.valueUpdates.isEmpty())
            assertEquals(eventsAfterFailure, driver.events)
        }
    }

    @Test
    fun `cancellation after a write is propagated without replay and blocks later mutations`() = runTest {
        val driver = FakeDriver()
        val cancellation = CancellationException("synthetic cancellation after mutation")
        driver.onWrite = { call ->
            driver.memory[call.block] = call.data.copyOf()
            throw cancellation
        }
        val session = VerifiedMifareSession(UID, driver)

        assertSame(cancellation, runCatching { session.writeBlock(4, DATA, KEY) }.exceptionOrNull())
        val eventsAfterCancellation = driver.events.toList()
        expectHardwareFailure { session.writeBlock(5, DATA, KEY) }

        assertEquals(1, driver.writes.size)
        assertTrue(driver.reads.isEmpty())
        assertEquals(eventsAfterCancellation, driver.events)
    }

    @Test
    fun `value operations reject cross sector blocks and negative amounts before IO`() = runTest {
        val driver = FakeDriver()
        val session = VerifiedMifareSession(UID, driver)

        expectHardwareFailure { session.updateValueBlock(4, 8, 1, true, KEY) }
        expectHardwareFailure { session.updateValueBlock(8, 4, 1, false, KEY) }
        expectHardwareFailure { session.updateValueBlock(4, 5, -1, true, KEY) }

        assertTrue(driver.events.isEmpty())
    }

    @Test
    fun `both source and destination must contain complete redundant value blocks before mutation`() = runTest {
        for (invalidBlock in listOf(4, 5)) {
            for (corruptByte in listOf(4, 8, 13, 14, 15)) {
                val driver = FakeDriver()
                driver.memory.getValue(invalidBlock)[corruptByte] =
                    (driver.memory.getValue(invalidBlock)[corruptByte].toInt() xor 1).toByte()
                val session = VerifiedMifareSession(UID, driver)

                expectHardwareFailure { session.updateValueBlock(4, 5, 1, true, KEY) }

                assertTrue(driver.valueUpdates.isEmpty())
                assertTrue(driver.writes.isEmpty())
                assertTrue(driver.authentications.none { it.useKeyA })
            }
        }
    }

    @Test
    fun `increment encodes four little endian bytes and updates destination from an unchanged source`() = runTest {
        val driver = FakeDriver()
        driver.memory[4] = valueBlock(100_000_000, 4)
        driver.memory[5] = valueBlock(200, 5)
        val sourceBefore = driver.memory.getValue(4).copyOf()
        val session = VerifiedMifareSession(UID, driver)

        session.updateValueBlock(4, 5, 0x01020304, true, KEY)

        val call = driver.valueUpdates.single()
        assertEquals(4, call.source)
        assertEquals(5, call.destination)
        assertTrue(call.increment)
        assertArrayEquals(byteArrayOf(4, 3, 2, 1), call.valueLittleEndian)
        assertEquals(116_909_060, valueOf(driver.memory.getValue(5)))
        assertArrayEquals(sourceBefore, driver.memory.getValue(4))
        assertTrue(driver.writes.isEmpty())
        assertTrue(driver.authentications.none { it.useKeyA })
        driver.authentications.forEach { assertArrayEquals(KEY, it.key) }
    }

    @Test
    fun `decrement uses the source value and same block operations remain supported`() = runTest {
        val driver = FakeDriver()
        driver.memory[4] = valueBlock(1_000, 4)
        driver.memory[5] = valueBlock(900, 5)
        val sourceBefore = driver.memory.getValue(4).copyOf()
        val session = VerifiedMifareSession(UID, driver)

        session.updateValueBlock(4, 5, 275, false, KEY)
        assertEquals(725, valueOf(driver.memory.getValue(5)))
        assertArrayEquals(sourceBefore, driver.memory.getValue(4))
        assertFalse(driver.valueUpdates.single().increment)

        session.updateValueBlock(4, 4, 25, true, KEY)
        assertEquals(1_025, valueOf(driver.memory.getValue(4)))
        session.updateValueBlock(4, 4, 15, false, KEY)
        assertEquals(1_010, valueOf(driver.memory.getValue(4)))
        assertEquals(3, driver.valueUpdates.size)
        assertTrue(driver.writes.isEmpty())
    }

    @Test
    fun `a value update applied before an IO error is verified once and never replayed`() = runTest {
        val driver = FakeDriver()
        val sourceBefore = driver.memory.getValue(4).copyOf()
        driver.onUpdate = { call ->
            driver.applyUpdate(call)
            throw IOException("synthetic lost value acknowledgement")
        }
        val session = VerifiedMifareSession(UID, driver)

        session.updateValueBlock(4, 5, 25, true, KEY)

        assertEquals(1, driver.valueUpdates.size)
        assertEquals(125, valueOf(driver.memory.getValue(5)))
        assertArrayEquals(sourceBefore, driver.memory.getValue(4))
        assertArrayEquals(byteArrayOf(25, 0, 0, 0), driver.valueUpdates.single().valueLittleEndian)
    }

    @Test
    fun `an incorrect destination or changed source taints a value session without replay`() = runTest {
        for (changeSource in listOf(false, true)) {
            val driver = FakeDriver()
            driver.onUpdate = { call ->
                if (changeSource) {
                    driver.applyUpdate(call)
                    driver.memory[call.source] = valueBlock(101, call.source)
                }
                throw IOException("synthetic uncertain value operation")
            }
            val session = VerifiedMifareSession(UID, driver)

            expectHardwareFailure { session.updateValueBlock(4, 5, 25, true, KEY) }
            val eventsAfterFailure = driver.events.toList()
            expectHardwareFailure { session.updateValueBlock(4, 5, 25, true, KEY) }
            expectHardwareFailure { session.writeBlock(5, DATA, KEY) }

            assertEquals(1, driver.valueUpdates.size)
            assertTrue(driver.writes.isEmpty())
            assertEquals(eventsAfterFailure, driver.events)
        }
    }

    @Test
    fun `negative balances overflow and underflow never reach a native value mutation`() = runTest {
        for ((source, destination, amount, increment) in listOf(
            ValueScenario(-1, 200, 1, true),
            ValueScenario(100, -1, 1, true),
            ValueScenario(Int.MAX_VALUE, 200, 1, true),
            ValueScenario(0, 200, 1, false),
        )) {
            val driver = FakeDriver()
            driver.memory[4] = valueBlock(source, 4)
            driver.memory[5] = valueBlock(destination, 5)
            val session = VerifiedMifareSession(UID, driver)

            expectHardwareFailure { session.updateValueBlock(4, 5, amount, increment, KEY) }

            assertTrue(driver.valueUpdates.isEmpty())
            assertTrue(driver.writes.isEmpty())
        }
    }

    @Test
    fun `a deactivated escaped session cannot read or mutate the reader`() = runTest {
        val driver = FakeDriver()
        val escaped = VerifiedMifareSession(UID, driver)
        escaped.readBlock(4, KEY)
        escaped.deactivate()
        val eventsAfterCallback = driver.events.toList()

        expectHardwareFailure { escaped.readBlock(4, KEY) }
        expectHardwareFailure { escaped.writeBlock(4, DATA, KEY) }
        expectHardwareFailure { escaped.updateValueBlock(4, 5, 1, true, KEY) }

        assertEquals(eventsAfterCallback, driver.events)
    }

    private suspend fun expectHardwareFailure(action: suspend () -> Unit): HardwareException {
        try {
            action()
        } catch (error: HardwareException) {
            return error
        }
        throw AssertionError("Expected HardwareException")
    }

    private class Authentication(val block: Int, val key: ByteArray, val useKeyA: Boolean)
    private class Write(val block: Int, val data: ByteArray)
    private class ValueUpdate(val source: Int, val destination: Int, val valueLittleEndian: ByteArray, val increment: Boolean)
    private data class ValueScenario(val source: Int, val destination: Int, val amount: Int, val increment: Boolean)

    private class FakeDriver : MifareDriver {
        val memory = mutableMapOf(
            0 to ByteArray(16) { it.toByte() },
            4 to valueBlock(100, 4),
            5 to valueBlock(200, 5),
            8 to valueBlock(300, 8),
        )
        val events = mutableListOf<String>()
        val authentications = mutableListOf<Authentication>()
        val reads = mutableListOf<Int>()
        val writes = mutableListOf<Write>()
        val valueUpdates = mutableListOf<ValueUpdate>()
        var onAuthenticate: suspend (Authentication) -> Unit = {}
        var onRead: suspend (Int) -> ByteArray = { memory.getValue(it).copyOf() }
        var onWrite: suspend (Write) -> Unit = { memory[it.block] = it.data.copyOf() }
        var onUpdate: suspend (ValueUpdate) -> Unit = { applyUpdate(it) }

        override suspend fun reselectSameCard() {
            events += "select"
        }

        override suspend fun authenticate(block: Int, key: ByteArray, useKeyA: Boolean) {
            val call = Authentication(block, key.copyOf(), useKeyA)
            authentications += call
            events += "auth:${if (useKeyA) "A" else "B"}:$block"
            onAuthenticate(call)
        }

        override suspend fun read(block: Int): ByteArray {
            reads += block
            events += "read:$block"
            return onRead(block)
        }

        override suspend fun write(block: Int, data: ByteArray) {
            val call = Write(block, data.copyOf())
            writes += call
            events += "write:$block"
            onWrite(call)
        }

        override suspend fun updateValue(source: Int, destination: Int, valueLittleEndian: ByteArray, increment: Boolean) {
            val call = ValueUpdate(source, destination, valueLittleEndian.copyOf(), increment)
            valueUpdates += call
            events += "value:$source:$destination"
            onUpdate(call)
        }

        fun applyUpdate(call: ValueUpdate) {
            val sourceValue = valueOf(memory.getValue(call.source))
            val delta = valueOf(call.valueLittleEndian)
            val result = if (call.increment) Math.addExact(sourceValue, delta) else Math.subtractExact(sourceValue, delta)
            memory[call.destination] = valueBlock(result, call.destination)
        }
    }

    private companion object {
        const val UID = "01020304"
        val KEY = byteArrayOf(1, 2, 3, 4, 5, 6)
        val DATA = ByteArray(16) { (it + 1).toByte() }

        fun valueOf(bytes: ByteArray): Int = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).int

        fun valueBlock(value: Int, address: Int): ByteArray {
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
            return bytes + ByteArray(4) { bytes[it].toInt().inv().toByte() } + bytes +
                byteArrayOf(address.toByte(), address.inv().toByte(), address.toByte(), address.inv().toByte())
        }
    }
}
