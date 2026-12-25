package com.touchbridge.app.core.session

sealed interface GatewayAvailability {
    data object Available : GatewayAvailability
    data class Unavailable(val reason: String) : GatewayAvailability
}

/**
 * Integration boundaries for Milestone 2+ networking, pairing, and streaming implementations.
 * Keeping these interfaces in core/session allows M2 to plug in without redesigning M1 UI.
 */
interface DiscoveryGateway {
    val availability: GatewayAvailability
}

interface PairingGateway {
    val availability: GatewayAvailability
}

interface ControlSessionGateway {
    val availability: GatewayAvailability
}

interface RemoteControlGateway {
    val availability: GatewayAvailability
}

interface MediaStreamGateway {
    val availability: GatewayAvailability
}

object Milestone1UnavailableGateways {
    val discovery = object : DiscoveryGateway {
        override val availability = GatewayAvailability.Unavailable(
            "Local NSD discovery will be enabled in Milestone 2."
        )
    }

    val pairing = object : PairingGateway {
        override val availability = GatewayAvailability.Unavailable(
            "QR pairing and Keystore authentication will be enabled in Milestone 2."
        )
    }

    val controlSession = object : ControlSessionGateway {
        override val availability = GatewayAvailability.Unavailable(
            "TLS control sessions and remote commands will be enabled in Milestones 2–3."
        )
    }

    val mediaStream = object : MediaStreamGateway {
        override val availability = GatewayAvailability.Unavailable(
            "Live WebRTC screen streaming will be enabled in Milestone 4."
        )
    }
}

object Milestone2ConnectivityGateways {
    val discovery = object : DiscoveryGateway {
        override val availability = GatewayAvailability.Available
    }

    val pairing = object : PairingGateway {
        override val availability = GatewayAvailability.Available
    }

    val controlSession = object : ControlSessionGateway {
        override val availability = GatewayAvailability.Available
    }

    val remoteControl = object : RemoteControlGateway {
        override val availability = GatewayAvailability.Unavailable(
            "Remote control activates in Milestone 3."
        )
    }

    val mediaStream = Milestone1UnavailableGateways.mediaStream
}

object Milestone3RemoteControlGateways {
    val discovery = Milestone2ConnectivityGateways.discovery
    val pairing = Milestone2ConnectivityGateways.pairing
    val controlSession = Milestone2ConnectivityGateways.controlSession
    val remoteControl = object : RemoteControlGateway {
        override val availability = GatewayAvailability.Available
    }
    val mediaStream = Milestone1UnavailableGateways.mediaStream
}

object Milestone4ScreenStreamingGateways {
    val discovery = Milestone3RemoteControlGateways.discovery
    val pairing = Milestone3RemoteControlGateways.pairing
    val controlSession = Milestone3RemoteControlGateways.controlSession
    val remoteControl = Milestone3RemoteControlGateways.remoteControl
    val mediaStream = object : MediaStreamGateway {
        override val availability = GatewayAvailability.Available
    }
}
