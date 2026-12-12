package com.sumipods.app.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectedAirPodsPolicyTest {

    private fun samplePacket(isLidOpen: Boolean = true, counter: Int = 1, rssi: Int = -52, ts: Long) =
        AirPodsState(
            model = AirPodsModel.AIRPODS_PRO_3,
            left = ComponentBattery(90),
            right = ComponentBattery(80),
            caseBattery = ComponentBattery(60),
            isLidOpen = isLidOpen,
            lidOpenCounter = counter,
            rssi = rssi,
            lastUpdatedMillis = ts
        )

    @Test
    fun rejectsAllNearbyStrangerPacketsWhenPairedAirPodsDisconnected() {
        val policy = ConnectedAirPodsPolicy()

        val decision = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, rssi = -40, ts = 1_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )

        assertFalse(decision.acceptPacket)
        assertFalse(decision.triggerPopup)
    }

    @Test
    fun connectOnlyTriggersStrictlyOncePerSessionAndIgnoresSubsequentLidOpens() {
        val policy = ConnectedAirPodsPolicy(
            connectPopupCooldownMillis = 10_000L,
            connectPopupWindowMillis = 20_000L
        )
        policy.onConnected(isAppInForeground = false, nowMillis = 1_000L)

        // First packet right after connecting triggers popup once
        val first = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = false, counter = 1, ts = 2_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertTrue(first.acceptPacket)
        assertTrue(first.triggerPopup)

        // Subsequent lid opens & silence gaps (even minutes later) NEVER re-trigger in ON_CONNECT_ONLY
        val laterLidOpen = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 2, ts = 60_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertTrue(laterLidOpen.acceptPacket)
        assertFalse(laterLidOpen.triggerPopup)

        val muchLaterLidOpen = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 3, ts = 180_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertTrue(muchLaterLidOpen.acceptPacket)
        assertFalse(muchLaterLidOpen.triggerPopup)
    }

    @Test
    fun offModeNeverTriggersPopupOnConnectOrLidOpen() {
        val policy = ConnectedAirPodsPolicy()
        policy.onConnected(isAppInForeground = false, nowMillis = 1_000L)

        val onConnect = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 1, ts = 2_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.OFF,
            isAppInForeground = false
        )
        assertTrue(onConnect.acceptPacket)
        assertFalse(onConnect.triggerPopup)

        val laterOpen = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 2, ts = 30_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.OFF,
            isAppInForeground = false
        )
        assertTrue(laterOpen.acceptPacket)
        assertFalse(laterOpen.triggerPopup)
    }

    @Test
    fun connectAndOpenModeTriggersOnConnectAndSubsequentLidOpenAfterCooldown() {
        val policy = ConnectedAirPodsPolicy(connectPopupCooldownMillis = 10_000L)
        policy.onConnected(isAppInForeground = false, nowMillis = 1_000L)

        val first = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = false, counter = 1, ts = 2_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.CONNECT_AND_OPEN,
            isAppInForeground = false
        )
        assertTrue(first.acceptPacket)
        assertTrue(first.triggerPopup)

        // Immediate follow-up within cooldown is suppressed
        val withinCooldown = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 2, ts = 3_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.CONNECT_AND_OPEN,
            isAppInForeground = false
        )
        assertTrue(withinCooldown.acceptPacket)
        assertFalse(withinCooldown.triggerPopup)

        // Lid closes, then re-opens after cooldown -> triggers in CONNECT_AND_OPEN mode
        policy.evaluatePacket(
            packet = samplePacket(isLidOpen = false, counter = 2, ts = 15_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.CONNECT_AND_OPEN,
            isAppInForeground = false
        )
        val reOpen = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 3, ts = 16_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.CONNECT_AND_OPEN,
            isAppInForeground = false
        )
        assertTrue(reOpen.acceptPacket)
        assertTrue(reOpen.triggerPopup)
    }

    @Test
    fun staleConnectPopupWindowExpiresSoPocketConnectDoesNotPopUpMinutesLater() {
        val policy = ConnectedAirPodsPolicy(connectPopupWindowMillis = 20_000L)
        policy.onConnected(isAppInForeground = false, nowMillis = 1_000L)

        // First BLE packet arrives 2 minutes later (e.g., phone woke up out of pocket)
        val delayed = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = false, counter = 1, ts = 121_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertTrue(delayed.acceptPacket)
        assertFalse(delayed.triggerPopup)
    }

    @Test
    fun suppressesPopupWhenAppIsAlreadyOpenInForeground() {
        val policy = ConnectedAirPodsPolicy()
        policy.onConnected(isAppInForeground = true, nowMillis = 4_000L)

        val decision = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 1, ts = 5_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = true
        )
        assertTrue(decision.acceptPacket)
        assertFalse(decision.triggerPopup)
    }

    @Test
    fun disconnectImmediatelyBlocksSubsequentPacketsAndReArmsForNextSession() {
        val policy = ConnectedAirPodsPolicy(connectPopupCooldownMillis = 10_000L)
        policy.onConnected(isAppInForeground = false, nowMillis = 1_000L)
        assertTrue(
            policy.evaluatePacket(
                packet = samplePacket(isLidOpen = false, counter = 1, ts = 2_000L),
                rssiThreshold = -74,
                autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
                isAppInForeground = false
            ).triggerPopup
        )

        policy.onDisconnected()
        val afterDisconnect = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = true, counter = 3, ts = 20_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertFalse(afterDisconnect.acceptPacket)
        assertFalse(afterDisconnect.triggerPopup)

        // Reconnecting later in a new session fires once again
        policy.onConnected(isAppInForeground = false, nowMillis = 30_000L)
        val newSession = policy.evaluatePacket(
            packet = samplePacket(isLidOpen = false, counter = 3, ts = 31_000L),
            rssiThreshold = -74,
            autoPopupMode = AutoPopupMode.ON_CONNECT_ONLY,
            isAppInForeground = false
        )
        assertTrue(newSession.acceptPacket)
        assertTrue(newSession.triggerPopup)
    }
}
