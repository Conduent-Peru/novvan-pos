package com.novvan.pos.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionMonitorTest {
    @Test fun successfulRadioCheckNeverReportsReconnecting() = runTest {
        val network = MutableStateFlow(NetworkLink(1L, transport = "MOVIL"))
        val statuses = mutableListOf<ConnectionStatus>()
        var attempts = 0
        val monitor = ConnectionMonitor(MutableStateFlow(false)) {
            attempts++
            delay(100)
            true
        }
        backgroundScope.launch { monitor.observe(network) { statuses += it } }
        runCurrent()

        monitor.onMobileDataChanged()
        advanceTimeBy(101)
        network.value = NetworkLink(2L, transport = "MOVIL")
        advanceTimeBy(101)

        assertEquals(2, attempts)
        assertEquals(setOf(ConnectionStatus.ONLINE), statuses.toSet())
    }

    @Test fun idleHealthCheckDetectsServerFailureAndRetriesWithTheSameNetwork() = runTest {
        val network = MutableStateFlow(NetworkLink(1L, transport = "MOVIL"))
        val attempts = mutableListOf<Long>()
        val statuses = mutableListOf<ConnectionStatus>()
        var reachable = true
        val monitor = ConnectionMonitor(MutableStateFlow(false)) {
            attempts += testScheduler.currentTime
            delay(100)
            reachable
        }
        backgroundScope.launch { monitor.observe(network) { statuses += it } }
        runCurrent()
        monitor.checkHealth()
        advanceTimeBy(101)
        assertEquals(setOf(ConnectionStatus.ONLINE), statuses.toSet())

        reachable = false
        monitor.checkHealth()
        advanceTimeBy(101)
        assertEquals(ConnectionStatus.RECONNECTING, statuses.last())
        advanceTimeBy(30_000)
        assertEquals(6, attempts.size)
        assertEquals(ConnectionStatus.RECONNECTING, statuses.last())

        reachable = true
        advanceTimeBy(16_000)
        assertEquals(ConnectionStatus.ONLINE, statuses.last())
        val count = attempts.size
        advanceTimeBy(30_000)
        assertEquals(count, attempts.size)
    }

    @Test fun waitsOfflineAndKeepsTryingUntilTheServiceResponds() = runTest {
        val network = MutableStateFlow<NetworkLink?>(null)
        val failed = MutableStateFlow(false)
        val attempts = mutableListOf<Long>()
        var status = ConnectionStatus.ONLINE
        backgroundScope.launch {
            ConnectionMonitor(failed) {
                attempts.add(testScheduler.currentTime)
                attempts.size == 6
            }.observe(network) { status = it }
        }
        advanceTimeBy(60_000)
        assertEquals(ConnectionStatus.OFFLINE, status)
        assertEquals(0, attempts.size)
        network.value = NetworkLink(1L)
        runCurrent()
        assertEquals(ConnectionStatus.RECONNECTING, status)
        assertEquals(1, attempts.size)
        advanceTimeBy(120_000)
        assertEquals(listOf(60_000L, 62_000L, 66_000L, 74_000L, 89_000L, 104_000L), attempts)
        assertEquals(ConnectionStatus.ONLINE, status)
    }

    @Test fun foregroundWakesPendingRetryAndRechecksPreviouslyHealthyWifi() = runTest {
        val network = MutableStateFlow(NetworkLink(1L, validated = false))
        var attempts = 0
        var status = ConnectionStatus.ONLINE
        val monitor = ConnectionMonitor(MutableStateFlow(false)) { ++attempts >= 3 }
        backgroundScope.launch { monitor.observe(network) { status = it } }
        advanceTimeBy(2_100)
        assertEquals(2, attempts)
        assertEquals(ConnectionStatus.RECONNECTING, status)
        monitor.onForeground()
        runCurrent()
        assertEquals(ConnectionStatus.ONLINE, status)
        monitor.onForeground()
        runCurrent()
        assertEquals(4, attempts)
        assertEquals(ConnectionStatus.ONLINE, status)
        advanceTimeBy(20_000)
        assertEquals(4, attempts)
    }

    @Test fun mobileTechnologyChangeShortensBackoffWithoutChangingTheNetworkHandle() = runTest {
        val network = MutableStateFlow<NetworkLink?>(null)
        val attempts = mutableListOf<Long>()
        var reachedService = false
        var status = ConnectionStatus.ONLINE
        val monitor = ConnectionMonitor(MutableStateFlow(false)) {
            attempts += testScheduler.currentTime
            reachedService
        }
        backgroundScope.launch { monitor.observe(network) { status = it } }
        runCurrent()
        network.value = NetworkLink(1L, transport = "MOVIL")
        advanceTimeBy(15_000)
        assertEquals(listOf(0L, 2_000L, 6_000L, 14_000L), attempts)
        assertEquals(ConnectionStatus.RECONNECTING, status)

        reachedService = true
        monitor.onMobileDataChanged()
        runCurrent()

        assertEquals(15_000L, attempts.last())
        assertEquals(ConnectionStatus.ONLINE, status)
        advanceTimeBy(20_000)
        assertEquals(5, attempts.size)
    }

    @Test fun radioChangeDuringAProbeIsUsedOnlyIfThatProbeFails() = runTest {
        val network = MutableStateFlow<NetworkLink?>(null)
        val firstProbe = CompletableDeferred<Boolean>()
        var attempts = 0
        var status = ConnectionStatus.ONLINE
        val monitor = ConnectionMonitor(MutableStateFlow(false)) {
            if (++attempts == 1) firstProbe.await() else true
        }
        backgroundScope.launch { monitor.observe(network) { status = it } }
        runCurrent()
        network.value = NetworkLink(1L, transport = "MOVIL")
        runCurrent()

        monitor.onMobileDataChanged()
        runCurrent()
        assertEquals(1, attempts)
        firstProbe.complete(false)
        runCurrent()

        assertEquals(2, attempts)
        assertEquals(ConnectionStatus.ONLINE, status)
    }

    @Test fun mobileRadioChangesDoNotWakeAProbeOnWifi() = runTest {
        val network = MutableStateFlow<NetworkLink?>(null)
        var attempts = 0
        val monitor = ConnectionMonitor(MutableStateFlow(false)) { ++attempts == 2 }
        backgroundScope.launch { monitor.observe(network) {} }
        runCurrent()
        network.value = NetworkLink(1L, transport = "WIFI")
        runCurrent()
        monitor.onMobileDataChanged()
        runCurrent()
        assertEquals(1, attempts)
        advanceTimeBy(2_001)
        assertEquals(2, attempts)
    }

    @Test fun checksForAnOutageEvenWhenAndroidKeepsTheNetworkValidated() = runTest {
        val network = MutableStateFlow<NetworkLink?>(NetworkLink(1L, transport = "MOVIL"))
        var reachable = false
        var attempts = 0
        var status = ConnectionStatus.ONLINE
        val monitor = ConnectionMonitor(MutableStateFlow(false)) {
            attempts++
            reachable
        }
        backgroundScope.launch { monitor.observe(network) { status = it } }
        runCurrent()
        assertEquals(0, attempts)

        monitor.checkNow()
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(ConnectionStatus.RECONNECTING, status)

        reachable = true
        monitor.onMobileDataChanged()
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(ConnectionStatus.ONLINE, status)

        monitor.onMobileDataChanged()
        runCurrent()
        assertEquals(3, attempts)
    }

    @Test fun switchingNetworksCancelsTheStaleProbeAndRestartsImmediately() = runTest {
        val network = MutableStateFlow<NetworkLink?>(NetworkLink(1L))
        val failed = MutableStateFlow(false)
        var status = ConnectionStatus.ONLINE
        var attempts = 0
        var inFlight = 0
        backgroundScope.launch {
            ConnectionMonitor(failed) {
                assertEquals(0, inFlight)
                inFlight++
                try {
                    if (++attempts == 1) awaitCancellation()
                    true
                } finally { inFlight-- }
            }.observe(network) { status = it }
        }
        runCurrent()
        failed.value = true
        runCurrent()
        assertEquals(1, inFlight)
        network.value = NetworkLink(2L)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(0, inFlight)
        assertFalse(failed.value)
        assertEquals(ConnectionStatus.ONLINE, status)
        failed.value = true
        advanceTimeBy(500)
        network.value = null
        advanceTimeBy(60_000)
        assertEquals(3, attempts)
        network.value = NetworkLink(3L)
        runCurrent()
        assertEquals(4, attempts)
        assertEquals(ConnectionStatus.ONLINE, status)
    }
}
