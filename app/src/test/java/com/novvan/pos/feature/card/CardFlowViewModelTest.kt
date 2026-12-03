package com.novvan.pos.feature.card

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.novvan.pos.core.hardware.DetectedCard
import com.novvan.pos.core.hardware.HardwareException
import com.novvan.pos.core.hardware.TerminalHardware
import com.novvan.pos.core.hardware.TerminalInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CardFlowViewModelTest {
    private lateinit var dispatcher: TestDispatcher
    private lateinit var store: ViewModelStore

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        store = ViewModelStore()
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun initialStateDoesNotStartAReaderOrAnyOtherHardwareOperation() = runTest(dispatcher) {
        val hardware = FakeHardware()
        val model = viewModel(hardware)
        runCurrent()

        assertEquals(CardFlowUiState(), model.state.value)
        assertEquals(0, hardware.inspectCalls)
        assertEquals(0, hardware.detectCalls)
        assertEquals(0, hardware.printCalls)
    }

    @Test
    fun standardHardwareReportsUnavailableAndNeverAttemptsDetection() = runTest(dispatcher) {
        val hardware = FakeHardware().apply { onInspect = { terminal.copy(hardwareAvailable = false) } }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(CardFlowPhase.UNAVAILABLE, model.state.value.phase)
        assertEquals(CardFlowOperation.RECHARGE, model.state.value.operation)
        assertEquals("Realiza esta operación desde un terminal PAX.", model.state.value.message)
        assertFalse(model.state.value.isReading)
        assertNull(model.state.value.maskedUid)
        assertEquals(1, hardware.inspectCalls)
        assertEquals(0, hardware.detectCalls)
        assertEquals(0, hardware.printCalls)
    }

    @Test
    fun paxDetectionExposesOnlyMaskedIdentifierAndActualCardType() = runTest(dispatcher) {
        val model = viewModel(FakeHardware())

        model.start(CardFlowOperation.SALE)
        runCurrent()

        val state = model.state.value
        assertEquals(CardFlowPhase.DETECTED, state.phase)
        assertEquals(CardFlowOperation.SALE, state.operation)
        assertEquals("••••E5F6", state.maskedUid)
        assertEquals("MIFARE (M1)", state.cardType)
        assertEquals("Tarjeta detectada. La operación aún no está habilitada.", state.message)
        assertFalse(state.toString().contains("04A1B2C3D4E5F6"))
    }

    @Test
    fun duplicateStartWhileReadingDoesNotQueueAnotherReader() = runTest(dispatcher) {
        val hardware = FakeHardware().apply { onDetect = { awaitCancellation() } }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.RECHARGE)
        repeat(5) { model.start(CardFlowOperation.RECHARGE) }
        runCurrent()

        assertTrue(model.state.value.isReading)
        assertEquals(1, hardware.inspectCalls)
        assertEquals(1, hardware.detectCalls)
        assertEquals(0, hardware.printCalls)
        model.cancel()
        runCurrent()
    }

    @Test
    fun unexpectedInspectionAndReaderErrorsNeverExposeDriverDetails() = runTest(dispatcher) {
        val secret = "synthetic-driver-token full-uid=DEADBEEF00112233"
        val hardware = FakeHardware().apply { onInspect = { throw IllegalStateException(secret) } }
        val model = viewModel(hardware)
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(0, hardware.detectCalls)
        assertSafeError(model.state.value, secret)

        hardware.onInspect = { terminal }
        hardware.onDetect = { throw IllegalStateException(secret) }
        model.start(CardFlowOperation.SALE)
        runCurrent()

        assertEquals(1, hardware.detectCalls)
        assertSafeError(model.state.value, secret)
    }

    @Test
    fun safeHardwareErrorAndTimeoutRemainErrorsWithoutCardData() = runTest(dispatcher) {
        val hardware = FakeHardware().apply {
            onDetect = { throw HardwareException("No se detectó una tarjeta dentro del tiempo de espera.") }
        }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(CardFlowPhase.ERROR, model.state.value.phase)
        assertEquals("No se detectó una tarjeta dentro del tiempo de espera.", model.state.value.message)
        assertNull(model.state.value.maskedUid)
        assertNull(model.state.value.cardType)

        hardware.onDetect = { DetectedCard("00112233", "MIFARE") }
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals("••••2233", model.state.value.maskedUid)
    }

    @Test
    fun immediateCancellationClearsStateAndAllowsAnExplicitRestart() = runTest(dispatcher) {
        var cleanupCalls = 0
        val hardware = FakeHardware().apply {
            onDetect = {
                try {
                    awaitCancellation()
                } finally {
                    cleanupCalls++
                }
            }
        }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.SALE)
        model.cancel()
        assertEquals(CardFlowUiState(), model.state.value)
        runCurrent()

        assertEquals(1, cleanupCalls)
        hardware.onDetect = { DetectedCard("00112233", "MIFARE") }
        model.start(CardFlowOperation.SALE)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals(2, hardware.detectCalls)
    }

    @Test
    fun cancellationDuringInspectionNeverMovesOnToDetection() = runTest(dispatcher) {
        val hardware = FakeHardware().apply { onInspect = { awaitCancellation() } }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.RECHARGE)
        model.cancel()
        runCurrent()

        assertEquals(CardFlowUiState(), model.state.value)
        assertEquals(0, hardware.detectCalls)
    }

    @Test
    fun rapidOperationSwapsWaitForOldNativeCleanupAndCannotPublishItsResult() = runTest(dispatcher) {
        val oldDriverRelease = CompletableDeferred<Unit>()
        var activeReaders = 0
        var maxActiveReaders = 0
        val hardware = FakeHardware().apply {
            onDetect = {
                activeReaders++
                maxActiveReaders = maxOf(maxActiveReaders, activeReaders)
                try {
                    if (detectCalls == 1) {
                        // Simulate synchronous vendor work returning a result after cancellation.
                        withContext(NonCancellable) { oldDriverRelease.await() }
                        DetectedCard("DEADBEEF0000AAAA", "OLD CARD")
                    } else {
                        DetectedCard("11223344BBBB", "CURRENT CARD")
                    }
                } finally {
                    activeReaders--
                }
            }
        }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.RECHARGE)
        model.start(CardFlowOperation.SALE)
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()

        assertEquals(1, hardware.inspectCalls)
        assertEquals(1, hardware.detectCalls)
        assertEquals(CardFlowOperation.RECHARGE, model.state.value.operation)
        assertTrue(model.state.value.isReading)

        oldDriverRelease.complete(Unit)
        runCurrent()

        assertEquals(1, maxActiveReaders)
        assertEquals(2, hardware.inspectCalls)
        assertEquals(2, hardware.detectCalls)
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals("••••BBBB", model.state.value.maskedUid)
        assertEquals("CURRENT CARD", model.state.value.cardType)
        assertFalse(model.state.value.toString().contains("AAAA"))
    }

    @Test
    fun cancellingThenRestartingWhileOldCleanupIsPendingKeepsTheNewReadingBusy() = runTest(dispatcher) {
        val oldCleanup = CompletableDeferred<Unit>()
        val currentCard = CompletableDeferred<DetectedCard>()
        val hardware = FakeHardware().apply {
            onDetect = {
                if (detectCalls == 1) {
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { oldCleanup.await() }
                    }
                } else {
                    currentCard.await()
                }
            }
        }
        val model = viewModel(hardware)

        model.start(CardFlowOperation.SALE)
        model.cancel()
        model.start(CardFlowOperation.SALE)
        runCurrent()
        assertTrue(model.state.value.isReading)
        assertEquals(1, hardware.detectCalls)

        oldCleanup.complete(Unit)
        runCurrent()
        assertTrue(model.state.value.isReading)
        assertEquals(2, hardware.detectCalls)

        currentCard.complete(DetectedCard("00112233", "MIFARE"))
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)
        assertEquals("••••2233", model.state.value.maskedUid)
    }

    @Test
    fun cancellationAfterDetectionRemovesTheMaskedCardAndOperation() = runTest(dispatcher) {
        val model = viewModel(FakeHardware())
        model.start(CardFlowOperation.RECHARGE)
        runCurrent()
        assertEquals(CardFlowPhase.DETECTED, model.state.value.phase)

        model.cancel()
        assertEquals(CardFlowUiState(), model.state.value)
    }

    @Test
    fun clearingTheViewModelCancelsReaderAndRemovesItsState() = runTest(dispatcher) {
        var closed = false
        val hardware = FakeHardware().apply {
            onDetect = {
                try {
                    awaitCancellation()
                } finally {
                    closed = true
                }
            }
        }
        val model = viewModel(hardware)
        model.start(CardFlowOperation.SALE)

        store.clear()
        runCurrent()

        assertTrue(closed)
        assertEquals(CardFlowUiState(), model.state.value)
    }

    private fun viewModel(hardware: TerminalHardware): CardFlowViewModel =
        ViewModelProvider(store, CardFlowViewModel.factory(hardware))[CardFlowViewModel::class.java]

    private fun assertSafeError(state: CardFlowUiState, secret: String) {
        assertEquals(CardFlowPhase.ERROR, state.phase)
        assertEquals("No se pudo leer la tarjeta. Verifica el terminal y vuelve a intentarlo.", state.message)
        assertFalse(state.toString().contains(secret))
        assertFalse(state.toString().contains("DEADBEEF00112233"))
        assertNull(state.maskedUid)
        assertNull(state.cardType)
    }

    private class FakeHardware : TerminalHardware {
        var inspectCalls = 0
        var detectCalls = 0
        var printCalls = 0
        var onInspect: suspend () -> TerminalInfo = { terminal }
        var onDetect: suspend () -> DetectedCard = { DetectedCard("04A1B2C3D4E5F6", "MIFARE (M1)") }

        override suspend fun inspect(): TerminalInfo {
            inspectCalls++
            return onInspect()
        }

        override suspend fun detectCard(timeoutMillis: Long): DetectedCard {
            detectCalls++
            return onDetect()
        }

        override suspend fun printTicket(text: String) {
            printCalls++
            error("The identifier reading flow must never print a ticket.")
        }
    }

    private companion object {
        val terminal = TerminalInfo("PAX", "A920 Pro", "SYNTHETIC-SERIAL", "Test SDK", true)
    }
}
