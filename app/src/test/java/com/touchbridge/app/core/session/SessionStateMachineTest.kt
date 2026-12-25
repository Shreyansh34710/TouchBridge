package com.touchbridge.app.core.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMachineTest {

    @Test
    fun initialState_isIdleAndDisconnected() {
        val machine = SessionStateMachine()
        assertEquals(SessionPhase.IDLE, machine.state.value.phase)
        assertFalse(machine.state.value.isConnected)
    }

    @Test(expected = IllegalArgumentException::class)
    fun constructor_rejectsStartingDirectlyInConnectedState() {
        SessionStateMachine(
            initialState = SessionState.Connected(
                peerDeviceName = "Tablet",
                sessionId = "s-1",
                authenticatedAtEpochMs = 1L,
            )
        )
    }

    @Test
    fun validLifecycle_transitionsFromIdleToConnectedAndDisconnectsCleanly() {
        val machine = SessionStateMachine()

        assertTrue(machine.transitionTo(SessionState.Discovering) is SessionTransitionResult.Accepted)
        assertTrue(machine.transitionTo(SessionState.Pairing) is SessionTransitionResult.Accepted)
        assertTrue(machine.transitionTo(SessionState.Connecting("Galaxy Tab A8")) is SessionTransitionResult.Accepted)

        val connectResult = machine.authenticateAndConnect(
            proof = SessionAuthProof(
                sessionId = "sess-123",
                peerDeviceName = "Galaxy Tab A8",
                authenticated = true,
            ),
            timestampEpochMs = 1000L,
        )
        assertTrue(connectResult is SessionTransitionResult.Accepted)
        assertTrue(machine.state.value.isConnected)
        assertEquals(SessionPhase.CONNECTED, machine.state.value.phase)

        assertTrue(
            machine.transitionTo(SessionState.Reconnecting("Galaxy Tab A8", attempt = 1))
                is SessionTransitionResult.Accepted
        )
        assertFalse(machine.state.value.isConnected)

        val reconnectResult = machine.authenticateAndConnect(
            proof = SessionAuthProof(
                sessionId = "sess-123",
                peerDeviceName = "Galaxy Tab A8",
                authenticated = true,
            ),
            timestampEpochMs = 2000L,
        )
        assertTrue(reconnectResult is SessionTransitionResult.Accepted)
        assertTrue(machine.state.value.isConnected)

        val disconnectResult = machine.disconnect("User ended session")
        assertTrue(disconnectResult is SessionTransitionResult.Accepted)
        assertEquals(SessionPhase.DISCONNECTED, machine.state.value.phase)
        assertFalse(machine.state.value.isConnected)

        assertTrue(machine.resetToIdle() is SessionTransitionResult.Accepted)
        assertEquals(SessionPhase.IDLE, machine.state.value.phase)
    }

    @Test
    fun transitionTo_rejectsDirectConnectedOrInvalidJumps() {
        val machine = SessionStateMachine()

        val directConnected = machine.transitionTo(
            SessionState.Connected("Tablet", "sess-1", 100L)
        )
        assertTrue(directConnected is SessionTransitionResult.Rejected)
        assertEquals(SessionPhase.IDLE, machine.state.value.phase)

        val invalidReconnect = machine.transitionTo(
            SessionState.Reconnecting("Tablet", attempt = 1)
        )
        assertTrue(invalidReconnect is SessionTransitionResult.Rejected)
        assertEquals(SessionPhase.IDLE, machine.state.value.phase)

        val blankError = machine.fail("   ")
        assertTrue(blankError is SessionTransitionResult.Rejected)
    }

    @Test
    fun authenticateAndConnect_rejectsUnauthenticatedOrIncompleteProof() {
        val machine = SessionStateMachine()

        // Not in Connecting/Reconnecting
        val fromIdle = machine.authenticateAndConnect(
            SessionAuthProof("sess-1", "Tablet", authenticated = true)
        )
        assertTrue(fromIdle is SessionTransitionResult.Rejected)

        machine.transitionTo(SessionState.Connecting("Tablet"))

        val unauthenticated = machine.authenticateAndConnect(
            SessionAuthProof("sess-1", "Tablet", authenticated = false)
        )
        assertTrue(unauthenticated is SessionTransitionResult.Rejected)
        assertFalse(machine.state.value.isConnected)

        val blankSession = machine.authenticateAndConnect(
            SessionAuthProof("  ", "Tablet", authenticated = true)
        )
        assertTrue(blankSession is SessionTransitionResult.Rejected)
        assertFalse(machine.state.value.isConnected)
    }

    @Test
    fun errorState_recoversToDisconnectedOrIdle() {
        val machine = SessionStateMachine()
        assertTrue(machine.fail("Handshake timeout") is SessionTransitionResult.Accepted)
        assertEquals(SessionPhase.ERROR, machine.state.value.phase)

        assertTrue(machine.resetToIdle() is SessionTransitionResult.Accepted)
        assertEquals(SessionPhase.IDLE, machine.state.value.phase)
    }

    @Test
    fun receiverReadiness_remainsSeparateFromConnectionState() {
        val readiness = ReceiverReadinessState(
            accessibilityEnabledInSettings = true,
            accessibilityServiceConnected = true,
            canPerformGestures = true,
            notificationPermissionGranted = true,
            mediaProjectionActive = false,
            localNetworkAvailable = true,
            localIpv4Addresses = listOf("wlan0: 192.168.1.50"),
        )
        val machine = SessionStateMachine()

        assertTrue(readiness.isAccessibilityReady)
        assertTrue(readiness.isReadyForSessionSetup)
        assertFalse(machine.state.value.isConnected)
    }

    @Test
    fun awaitingApprovalAndRejected_enforceGuardsAndTransitions() {
        val machine = SessionStateMachine()
        assertTrue(machine.transitionTo(SessionState.Pairing) is SessionTransitionResult.Accepted)
        assertTrue(
            machine.transitionTo(SessionState.AwaitingApproval("Galaxy Tab A8", "AB12-CD34"))
                is SessionTransitionResult.Accepted
        )
        assertEquals(SessionPhase.AWAITING_APPROVAL, machine.state.value.phase)

        // Direct authentication from AwaitingApproval without Connecting is rejected
        assertTrue(
            machine.authenticateAndConnect(SessionAuthProof("s1", "Galaxy Tab A8", true))
                is SessionTransitionResult.Rejected
        )

        // Rejection path
        assertTrue(machine.transitionTo(SessionState.Rejected("Owner declined")) is SessionTransitionResult.Accepted)
        assertEquals(SessionPhase.REJECTED, machine.state.value.phase)
        assertFalse(machine.state.value.isConnected)

        // Blank awaiting approval or rejected reason is refused
        assertTrue(machine.resetToIdle() is SessionTransitionResult.Accepted)
        assertTrue(machine.transitionTo(SessionState.AwaitingApproval(" ")) is SessionTransitionResult.Rejected)
        assertTrue(machine.transitionTo(SessionState.Rejected("")) is SessionTransitionResult.Rejected)
    }
}
