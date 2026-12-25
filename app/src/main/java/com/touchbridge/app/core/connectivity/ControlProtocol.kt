package com.touchbridge.app.core.connectivity

import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.streaming.StreamControlAction
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object ControlProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val MAX_MESSAGE_BYTES = 16_384
    const val MAX_NAME_LENGTH = 40
    const val MAX_TEXT_LENGTH = 256
    const val MAX_TOKEN_LENGTH = 128
    const val DEFAULT_HEARTBEAT_INTERVAL_MS = 5_000L
    const val DEFAULT_HEARTBEAT_TIMEOUT_MS = 12_000L
    const val MAX_INPUT_DELTA_NORM = 1.0f
    const val MIN_SWIPE_DURATION_MS = 60L
    const val MAX_SWIPE_DURATION_MS = 1_500L
    const val DEFAULT_SWIPE_DURATION_MS = 220L
    const val MIN_LONG_PRESS_DURATION_MS = 450L
    const val MAX_LONG_PRESS_DURATION_MS = 2_500L
    const val DEFAULT_LONG_PRESS_DURATION_MS = 950L
    const val MAX_REMOTE_COMMANDS_PER_SEC = 120
    const val MAX_DISCRETE_INPUT_QUEUE = 16
    const val MAX_FILE_SIZE_BYTES = 256L * 1024L * 1024L
    const val MAX_FILE_NAME_LENGTH = 120
}

enum class RemoteInputAction {
    MOVE,
    MOVE_ABSOLUTE,
    TAP,
    TAP_AT,
    DOUBLE_TAP,
    LONG_PRESS,
    LONG_PRESS_AT,
    DRAG_START,
    DRAG_START_AT,
    DRAG_MOVE,
    DRAG_END,
    SWIPE,
    SCROLL,
    TEXT_INPUT,
    VOLUME_UP,
    VOLUME_DOWN,
    VOLUME_MUTE,
    MEDIA_PLAY_PAUSE,
    MEDIA_NEXT,
    MEDIA_PREVIOUS,
    NAV_BACK,
    NAV_HOME,
    NAV_RECENTS,
    CANCEL,
}

enum class FileTransferDirection {
    PUSH,
    PULL,
}

enum class FileTransferControlState {
    PENDING,
    TRANSFERRING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

enum class RemoteSwipeDirection {
    UP,
    DOWN,
    LEFT,
    RIGHT,
}

enum class ControlMessageType {
    PAIR_REQUEST,
    PAIR_RESULT,
    SESSION_INIT,
    SESSION_ACK,
    CAPABILITY_NEGOTIATION,
    PING,
    PONG,
    SESSION_STATUS,
    REMOTE_CONTROL_STATE,
    REMOTE_INPUT_REQUEST,
    REMOTE_INPUT_ACK,
    STREAM_CONTROL,
    STREAM_STATE,
    FILE_OFFER,
    FILE_RESPONSE,
    FILE_STATUS,
    DISCONNECT,
    ERROR,
}

enum class ProtocolErrorCode {
    OVERSIZED_MESSAGE,
    MALFORMED_MESSAGE,
    UNSUPPORTED_VERSION,
    UNSUPPORTED_MESSAGE_TYPE,
    PAIR_EXPIRED,
    PAIR_REPLAY,
    PAIR_INVALID_SECRET,
    PAIR_RATE_LIMITED,
    PAIR_BUSY,
    PEER_REVOKED,
    UNTRUSTED_PEER,
    SESSION_BUSY,
    HEARTBEAT_TIMEOUT,
    REMOTE_CONTROL_NOT_AUTHORIZED,
    REMOTE_INPUT_RATE_LIMITED,
    ACCESSIBILITY_UNAVAILABLE,
    STALE_OR_DUPLICATE_INPUT,
    STREAM_NOT_AUTHORIZED,
    MEDIA_PROJECTION_UNAVAILABLE,
    FILE_TRANSFER_REJECTED,
    FILE_INTEGRITY_FAILED,
}

sealed interface ControlMessage {
    val type: ControlMessageType

    data class PairRequest(
        val pairingId: String,
        val deviceName: String,
        val role: String,
        val clientNonce: String,
        val hmacProof: String,
    ) : ControlMessage {
        override val type = ControlMessageType.PAIR_REQUEST
    }

    data class PairResult(
        val pairingId: String,
        val approved: Boolean,
        val sessionId: String? = null,
        val deviceName: String? = null,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.PAIR_RESULT
    }

    data class SessionInit(
        val deviceName: String,
        val role: String,
        val sessionNonce: String,
    ) : ControlMessage {
        override val type = ControlMessageType.SESSION_INIT
    }

    data class SessionAck(
        val accepted: Boolean,
        val sessionId: String? = null,
        val deviceName: String? = null,
        val role: String? = null,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.SESSION_ACK
    }

    data class CapabilityNegotiation(
        val deviceName: String,
        val role: String,
        val heartbeatIntervalMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_INTERVAL_MS,
        val heartbeatTimeoutMs: Long = ControlProtocolConstants.DEFAULT_HEARTBEAT_TIMEOUT_MS,
        val supportsRemoteControl: Boolean = false,
        val supportsScreenStream: Boolean = false,
        val supportsFileTransfer: Boolean = false,
    ) : ControlMessage {
        override val type = ControlMessageType.CAPABILITY_NEGOTIATION
    }

    data class Ping(
        val seq: Long,
        val sentAtEpochMs: Long,
    ) : ControlMessage {
        override val type = ControlMessageType.PING
    }

    data class Pong(
        val seq: Long,
        val echoSentAtEpochMs: Long,
        val respondedAtEpochMs: Long,
    ) : ControlMessage {
        override val type = ControlMessageType.PONG
    }

    data class SessionStatus(
        val phase: String,
        val detail: String,
    ) : ControlMessage {
        override val type = ControlMessageType.SESSION_STATUS
    }

    data class RemoteControlState(
        val authorized: Boolean,
        val accessibilityReady: Boolean,
        val screenInteractive: Boolean = true,
        val cursorVisible: Boolean = false,
        val displayWidthPx: Int = 0,
        val displayHeightPx: Int = 0,
        val cursorXNorm: Float = 0.5f,
        val cursorYNorm: Float = 0.5f,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.REMOTE_CONTROL_STATE
    }

    data class RemoteInputRequest(
        val seq: Long,
        val action: RemoteInputAction,
        val dxNorm: Float? = null,
        val dyNorm: Float? = null,
        val xNorm: Float? = null,
        val yNorm: Float? = null,
        val scrollDxNorm: Float? = null,
        val scrollDyNorm: Float? = null,
        val swipeDir: RemoteSwipeDirection? = null,
        val durationMs: Long? = null,
        val textPayload: String? = null,
        val clientTimestampMs: Long,
    ) : ControlMessage {
        override val type = ControlMessageType.REMOTE_INPUT_REQUEST
    }

    data class RemoteInputAck(
        val seq: Long,
        val action: String,
        val executed: Boolean,
        val echoClientTimestampMs: Long,
        val serverProcessedAtMs: Long,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.REMOTE_INPUT_ACK
    }

    data class StreamControl(
        val action: StreamControlAction,
        val qualityPreset: StreamQualityPreset? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.STREAM_CONTROL
    }

    data class StreamState(
        val active: Boolean,
        val consentPending: Boolean = false,
        val mediaPort: Int = 0,
        val streamToken: String? = null,
        val widthPx: Int = 0,
        val heightPx: Int = 0,
        val rotationDeg: Int = 0,
        val fpsLimit: Int = 60,
        val bitrateBps: Int = 4_500_000,
        val qualityPreset: StreamQualityPreset = StreamQualityPreset.BALANCED_720P,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.STREAM_STATE
    }

    data class FileOffer(
        val transferId: String,
        val fileName: String,
        val sizeBytes: Long,
        val sha256Hex: String,
        val direction: FileTransferDirection,
        val filePort: Int = 0,
        val fileToken: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.FILE_OFFER
    }

    data class FileResponse(
        val transferId: String,
        val accepted: Boolean,
        val filePort: Int = 0,
        val fileToken: String? = null,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.FILE_RESPONSE
    }

    data class FileStatus(
        val transferId: String,
        val state: FileTransferControlState,
        val bytesTransferred: Long = 0L,
        val sha256Verified: Boolean = false,
        val reason: String? = null,
    ) : ControlMessage {
        override val type = ControlMessageType.FILE_STATUS
    }

    data class Disconnect(
        val reason: String,
        val revoked: Boolean = false,
    ) : ControlMessage {
        override val type = ControlMessageType.DISCONNECT
    }

    data class Error(
        val code: ProtocolErrorCode,
        val message: String,
    ) : ControlMessage {
        override val type = ControlMessageType.ERROR
    }
}

sealed interface ControlDecodeResult {
    data class Valid(val message: ControlMessage) : ControlDecodeResult
    data class Invalid(val errorCode: ProtocolErrorCode, val reason: String) : ControlDecodeResult
}

@Serializable
internal data class WireControlPacket(
    val protocolVersion: Int,
    val type: String,
    val pairingId: String? = null,
    val deviceName: String? = null,
    val role: String? = null,
    val clientNonce: String? = null,
    val hmacProof: String? = null,
    val approved: Boolean? = null,
    val accepted: Boolean? = null,
    val sessionId: String? = null,
    val sessionNonce: String? = null,
    val reason: String? = null,
    val revoked: Boolean? = null,
    val code: String? = null,
    val message: String? = null,
    val seq: Long? = null,
    val sentAtEpochMs: Long? = null,
    val echoSentAtEpochMs: Long? = null,
    val respondedAtEpochMs: Long? = null,
    val phase: String? = null,
    val detail: String? = null,
    val heartbeatIntervalMs: Long? = null,
    val heartbeatTimeoutMs: Long? = null,
    val supportsRemoteControl: Boolean? = null,
    val supportsScreenStream: Boolean? = null,
    val supportsFileTransfer: Boolean? = null,
    val authorized: Boolean? = null,
    val accessibilityReady: Boolean? = null,
    val screenInteractive: Boolean? = null,
    val cursorVisible: Boolean? = null,
    val displayWidthPx: Int? = null,
    val displayHeightPx: Int? = null,
    val cursorXNorm: Float? = null,
    val cursorYNorm: Float? = null,
    val action: String? = null,
    val dxNorm: Float? = null,
    val dyNorm: Float? = null,
    val xNorm: Float? = null,
    val yNorm: Float? = null,
    val scrollDxNorm: Float? = null,
    val scrollDyNorm: Float? = null,
    val swipeDir: String? = null,
    val durationMs: Long? = null,
    val textPayload: String? = null,
    val clientTimestampMs: Long? = null,
    val executed: Boolean? = null,
    val echoClientTimestampMs: Long? = null,
    val serverProcessedAtMs: Long? = null,
    val active: Boolean? = null,
    val consentPending: Boolean? = null,
    val mediaPort: Int? = null,
    val streamToken: String? = null,
    val rotationDeg: Int? = null,
    val fpsLimit: Int? = null,
    val bitrateBps: Int? = null,
    val qualityPreset: String? = null,
    val transferId: String? = null,
    val fileName: String? = null,
    val sizeBytes: Long? = null,
    val sha256Hex: String? = null,
    val direction: String? = null,
    val filePort: Int? = null,
    val fileToken: String? = null,
    val fileState: String? = null,
    val bytesTransferred: Long? = null,
    val sha256Verified: Boolean? = null,
)

object ControlProtocol {
    private val json = Json {
        ignoreUnknownKeys = false
        encodeDefaults = false
        isLenient = false
    }

    fun encode(message: ControlMessage): String {
        val packet = when (message) {
            is ControlMessage.PairRequest -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                pairingId = message.pairingId,
                deviceName = sanitizeText(message.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH),
                role = message.role,
                clientNonce = message.clientNonce,
                hmacProof = message.hmacProof,
            )
            is ControlMessage.PairResult -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                pairingId = message.pairingId,
                approved = message.approved,
                sessionId = message.sessionId,
                deviceName = message.deviceName?.let {
                    sanitizeText(it, ControlProtocolConstants.MAX_NAME_LENGTH)
                },
                reason = message.reason?.let {
                    sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH)
                },
            )
            is ControlMessage.SessionInit -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                deviceName = sanitizeText(message.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH),
                role = message.role,
                sessionNonce = message.sessionNonce,
            )
            is ControlMessage.SessionAck -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                accepted = message.accepted,
                sessionId = message.sessionId,
                deviceName = message.deviceName?.let {
                    sanitizeText(it, ControlProtocolConstants.MAX_NAME_LENGTH)
                },
                role = message.role,
                reason = message.reason?.let {
                    sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH)
                },
            )
            is ControlMessage.CapabilityNegotiation -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                deviceName = sanitizeText(message.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH),
                role = message.role,
                heartbeatIntervalMs = message.heartbeatIntervalMs,
                heartbeatTimeoutMs = message.heartbeatTimeoutMs,
                supportsRemoteControl = message.supportsRemoteControl,
                supportsScreenStream = message.supportsScreenStream,
                supportsFileTransfer = message.supportsFileTransfer,
            )
            is ControlMessage.Ping -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                seq = message.seq,
                sentAtEpochMs = message.sentAtEpochMs,
            )
            is ControlMessage.Pong -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                seq = message.seq,
                echoSentAtEpochMs = message.echoSentAtEpochMs,
                respondedAtEpochMs = message.respondedAtEpochMs,
            )
            is ControlMessage.SessionStatus -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                phase = message.phase,
                detail = sanitizeText(message.detail, ControlProtocolConstants.MAX_TEXT_LENGTH),
            )
            is ControlMessage.RemoteControlState -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                authorized = message.authorized,
                accessibilityReady = message.accessibilityReady,
                screenInteractive = message.screenInteractive,
                cursorVisible = message.cursorVisible,
                displayWidthPx = message.displayWidthPx,
                displayHeightPx = message.displayHeightPx,
                cursorXNorm = message.cursorXNorm,
                cursorYNorm = message.cursorYNorm,
                reason = message.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
            )
            is ControlMessage.RemoteInputRequest -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                seq = message.seq,
                action = message.action.name,
                dxNorm = message.dxNorm,
                dyNorm = message.dyNorm,
                xNorm = message.xNorm,
                yNorm = message.yNorm,
                scrollDxNorm = message.scrollDxNorm,
                scrollDyNorm = message.scrollDyNorm,
                swipeDir = message.swipeDir?.name,
                durationMs = message.durationMs,
                textPayload = message.textPayload?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                clientTimestampMs = message.clientTimestampMs,
            )
            is ControlMessage.RemoteInputAck -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                seq = message.seq,
                action = sanitizeText(message.action, 32),
                executed = message.executed,
                echoClientTimestampMs = message.echoClientTimestampMs,
                serverProcessedAtMs = message.serverProcessedAtMs,
                reason = message.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
            )
            is ControlMessage.StreamControl -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                action = message.action.name,
                qualityPreset = message.qualityPreset?.name,
            )
            is ControlMessage.StreamState -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                active = message.active,
                consentPending = message.consentPending,
                mediaPort = message.mediaPort,
                streamToken = message.streamToken,
                displayWidthPx = message.widthPx,
                displayHeightPx = message.heightPx,
                rotationDeg = message.rotationDeg,
                fpsLimit = message.fpsLimit,
                bitrateBps = message.bitrateBps,
                qualityPreset = message.qualityPreset.name,
                reason = message.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
            )
            is ControlMessage.FileOffer -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                transferId = message.transferId,
                fileName = sanitizeFileName(message.fileName),
                sizeBytes = message.sizeBytes,
                sha256Hex = message.sha256Hex.lowercase(),
                direction = message.direction.name,
                filePort = message.filePort,
                fileToken = message.fileToken,
            )
            is ControlMessage.FileResponse -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                transferId = message.transferId,
                accepted = message.accepted,
                filePort = message.filePort,
                fileToken = message.fileToken,
                reason = message.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
            )
            is ControlMessage.FileStatus -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                transferId = message.transferId,
                fileState = message.state.name,
                bytesTransferred = message.bytesTransferred,
                sha256Verified = message.sha256Verified,
                reason = message.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
            )
            is ControlMessage.Disconnect -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                reason = sanitizeText(message.reason, ControlProtocolConstants.MAX_TEXT_LENGTH),
                revoked = message.revoked,
            )
            is ControlMessage.Error -> WireControlPacket(
                protocolVersion = ControlProtocolConstants.PROTOCOL_VERSION,
                type = message.type.name,
                code = message.code.name,
                message = sanitizeText(message.message, ControlProtocolConstants.MAX_TEXT_LENGTH),
            )
        }
        val encoded = json.encodeToString(packet)
        require(encoded.toByteArray(Charsets.UTF_8).size <= ControlProtocolConstants.MAX_MESSAGE_BYTES) {
            "Encoded control message exceeds ${ControlProtocolConstants.MAX_MESSAGE_BYTES} bytes."
        }
        return encoded
    }

    fun decode(raw: String): ControlDecodeResult {
        val rawBytes = raw.toByteArray(Charsets.UTF_8)
        if (rawBytes.isEmpty()) {
            return ControlDecodeResult.Invalid(ProtocolErrorCode.MALFORMED_MESSAGE, "Empty control frame.")
        }
        if (rawBytes.size > ControlProtocolConstants.MAX_MESSAGE_BYTES) {
            return ControlDecodeResult.Invalid(
                ProtocolErrorCode.OVERSIZED_MESSAGE,
                "Message exceeds ${ControlProtocolConstants.MAX_MESSAGE_BYTES} byte limit.",
            )
        }

        val packet = try {
            json.decodeFromString<WireControlPacket>(raw)
        } catch (_: SerializationException) {
            return ControlDecodeResult.Invalid(ProtocolErrorCode.MALFORMED_MESSAGE, "Invalid JSON control payload.")
        } catch (_: IllegalArgumentException) {
            return ControlDecodeResult.Invalid(ProtocolErrorCode.MALFORMED_MESSAGE, "Invalid control frame structure.")
        }

        if (packet.protocolVersion != ControlProtocolConstants.PROTOCOL_VERSION) {
            return ControlDecodeResult.Invalid(
                ProtocolErrorCode.UNSUPPORTED_VERSION,
                "Unsupported protocol version ${packet.protocolVersion}.",
            )
        }

        val msgType = ControlMessageType.entries.firstOrNull { it.name == packet.type }
            ?: return ControlDecodeResult.Invalid(
                ProtocolErrorCode.UNSUPPORTED_MESSAGE_TYPE,
                "Unsupported message type '${packet.type.take(32)}'.",
            )

        return validatePacket(msgType, packet)
    }

    private fun validatePacket(
        msgType: ControlMessageType,
        p: WireControlPacket,
    ): ControlDecodeResult {
        fun invalid(msg: String) = ControlDecodeResult.Invalid(ProtocolErrorCode.MALFORMED_MESSAGE, msg)

        val message: ControlMessage = when (msgType) {
            ControlMessageType.PAIR_REQUEST -> {
                val pairingId = requireBounded(p.pairingId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("PAIR_REQUEST requires valid pairingId.")
                val deviceName = requireBounded(p.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH)
                    ?: return invalid("PAIR_REQUEST requires valid deviceName.")
                val role = requireRole(p.role) ?: return invalid("PAIR_REQUEST requires CONTROLLER or RECEIVER role.")
                val nonce = requireBounded(p.clientNonce, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("PAIR_REQUEST requires clientNonce.")
                val proof = requireBounded(p.hmacProof, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("PAIR_REQUEST requires hmacProof.")
                ControlMessage.PairRequest(pairingId, deviceName, role, nonce, proof)
            }
            ControlMessageType.PAIR_RESULT -> {
                val pairingId = requireBounded(p.pairingId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("PAIR_RESULT requires pairingId.")
                val approved = p.approved ?: return invalid("PAIR_RESULT requires approved boolean.")
                val sessionId = if (approved) {
                    requireBounded(p.sessionId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                        ?: return invalid("Approved PAIR_RESULT requires sessionId.")
                } else {
                    p.sessionId?.let { sanitizeText(it, ControlProtocolConstants.MAX_TOKEN_LENGTH) }
                }
                ControlMessage.PairResult(
                    pairingId = pairingId,
                    approved = approved,
                    sessionId = sessionId,
                    deviceName = p.deviceName?.let { sanitizeText(it, ControlProtocolConstants.MAX_NAME_LENGTH) },
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.SESSION_INIT -> {
                val deviceName = requireBounded(p.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH)
                    ?: return invalid("SESSION_INIT requires deviceName.")
                val role = requireRole(p.role) ?: return invalid("SESSION_INIT requires valid role.")
                val sessionNonce = requireBounded(p.sessionNonce, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("SESSION_INIT requires sessionNonce.")
                ControlMessage.SessionInit(deviceName, role, sessionNonce)
            }
            ControlMessageType.SESSION_ACK -> {
                val accepted = p.accepted ?: return invalid("SESSION_ACK requires accepted boolean.")
                val sessionId = if (accepted) {
                    requireBounded(p.sessionId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                        ?: return invalid("Accepted SESSION_ACK requires sessionId.")
                } else {
                    p.sessionId?.let { sanitizeText(it, ControlProtocolConstants.MAX_TOKEN_LENGTH) }
                }
                ControlMessage.SessionAck(
                    accepted = accepted,
                    sessionId = sessionId,
                    deviceName = p.deviceName?.let { sanitizeText(it, ControlProtocolConstants.MAX_NAME_LENGTH) },
                    role = p.role,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.CAPABILITY_NEGOTIATION -> {
                val deviceName = requireBounded(p.deviceName, ControlProtocolConstants.MAX_NAME_LENGTH)
                    ?: return invalid("CAPABILITY_NEGOTIATION requires deviceName.")
                val role = requireRole(p.role) ?: return invalid("CAPABILITY_NEGOTIATION requires valid role.")
                val interval = p.heartbeatIntervalMs ?: ControlProtocolConstants.DEFAULT_HEARTBEAT_INTERVAL_MS
                val timeout = p.heartbeatTimeoutMs ?: ControlProtocolConstants.DEFAULT_HEARTBEAT_TIMEOUT_MS
                if (interval !in 1_000L..60_000L || timeout !in (interval + 1_000L)..120_000L) {
                    return invalid("Invalid heartbeat bounds in CAPABILITY_NEGOTIATION.")
                }
                val ctrl = p.supportsRemoteControl ?: false
                val stream = p.supportsScreenStream ?: false
                val files = p.supportsFileTransfer ?: false
                ControlMessage.CapabilityNegotiation(
                    deviceName = deviceName,
                    role = role,
                    heartbeatIntervalMs = interval,
                    heartbeatTimeoutMs = timeout,
                    supportsRemoteControl = ctrl,
                    supportsScreenStream = stream,
                    supportsFileTransfer = files,
                )
            }
            ControlMessageType.PING -> {
                val seq = p.seq ?: return invalid("PING requires seq.")
                val sent = p.sentAtEpochMs ?: return invalid("PING requires sentAtEpochMs.")
                if (seq < 0L || sent < 0L) return invalid("PING seq/timestamp must be non-negative.")
                ControlMessage.Ping(seq, sent)
            }
            ControlMessageType.PONG -> {
                val seq = p.seq ?: return invalid("PONG requires seq.")
                val echo = p.echoSentAtEpochMs ?: return invalid("PONG requires echoSentAtEpochMs.")
                val resp = p.respondedAtEpochMs ?: return invalid("PONG requires respondedAtEpochMs.")
                if (seq < 0L || echo < 0L || resp < 0L) return invalid("PONG seq/timestamp must be non-negative.")
                ControlMessage.Pong(seq, echo, resp)
            }
            ControlMessageType.SESSION_STATUS -> {
                val phase = requireBounded(p.phase, 32) ?: return invalid("SESSION_STATUS requires phase.")
                val detail = p.detail?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) } ?: ""
                ControlMessage.SessionStatus(phase, detail)
            }
            ControlMessageType.REMOTE_CONTROL_STATE -> {
                val authorized = p.authorized ?: return invalid("REMOTE_CONTROL_STATE requires authorized boolean.")
                val a11y = p.accessibilityReady ?: return invalid("REMOTE_CONTROL_STATE requires accessibilityReady boolean.")
                val interactive = p.screenInteractive ?: true
                val visible = p.cursorVisible ?: false
                val w = p.displayWidthPx ?: 0
                val h = p.displayHeightPx ?: 0
                val cx = p.cursorXNorm ?: 0.5f
                val cy = p.cursorYNorm ?: 0.5f
                if (w !in 0..16_384 || h !in 0..16_384) {
                    return invalid("REMOTE_CONTROL_STATE display dimensions out of range.")
                }
                if (!cx.isFinite() || !cy.isFinite() || cx !in 0f..1f || cy !in 0f..1f) {
                    return invalid("REMOTE_CONTROL_STATE normalized cursor coordinates out of range.")
                }
                ControlMessage.RemoteControlState(
                    authorized = authorized,
                    accessibilityReady = a11y,
                    screenInteractive = interactive,
                    cursorVisible = visible,
                    displayWidthPx = w,
                    displayHeightPx = h,
                    cursorXNorm = cx,
                    cursorYNorm = cy,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.REMOTE_INPUT_REQUEST -> validateRemoteInputRequest(p)
                ?: return invalid("Malformed or out-of-bounds REMOTE_INPUT_REQUEST.")
            ControlMessageType.REMOTE_INPUT_ACK -> {
                val seq = p.seq ?: return invalid("REMOTE_INPUT_ACK requires seq.")
                val actionName = requireBounded(p.action, 32) ?: return invalid("REMOTE_INPUT_ACK requires action.")
                val executed = p.executed ?: return invalid("REMOTE_INPUT_ACK requires executed boolean.")
                val echoTs = p.echoClientTimestampMs ?: return invalid("REMOTE_INPUT_ACK requires echoClientTimestampMs.")
                val procTs = p.serverProcessedAtMs ?: return invalid("REMOTE_INPUT_ACK requires serverProcessedAtMs.")
                if (seq < 1L || echoTs < 0L || procTs < 0L) {
                    return invalid("REMOTE_INPUT_ACK sequence/timestamps invalid.")
                }
                ControlMessage.RemoteInputAck(
                    seq = seq,
                    action = actionName,
                    executed = executed,
                    echoClientTimestampMs = echoTs,
                    serverProcessedAtMs = procTs,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.STREAM_CONTROL -> {
                val actionName = requireBounded(p.action, 24) ?: return invalid("STREAM_CONTROL requires action.")
                val action = StreamControlAction.entries.firstOrNull { it.name == actionName }
                    ?: return invalid("Unsupported STREAM_CONTROL action '$actionName'.")
                val preset = p.qualityPreset?.let { rawPreset ->
                    StreamQualityPreset.entries.firstOrNull { it.name == rawPreset }
                        ?: return invalid("Unknown StreamQualityPreset '$rawPreset'.")
                }
                ControlMessage.StreamControl(action = action, qualityPreset = preset)
            }
            ControlMessageType.STREAM_STATE -> {
                val active = p.active ?: return invalid("STREAM_STATE requires active boolean.")
                val consentPending = p.consentPending ?: false
                val port = p.mediaPort ?: 0
                if (port !in 0..65535) return invalid("STREAM_STATE mediaPort out of range.")
                val token = p.streamToken?.let { requireBounded(it, ControlProtocolConstants.MAX_TOKEN_LENGTH) ?: return invalid("STREAM_STATE streamToken invalid.") }
                if (active && (port !in 1..65535 || token.isNullOrBlank())) {
                    return invalid("Active STREAM_STATE requires valid mediaPort and streamToken.")
                }
                val w = p.displayWidthPx ?: 0
                val h = p.displayHeightPx ?: 0
                if (w !in 0..16_384 || h !in 0..16_384) return invalid("STREAM_STATE display size invalid.")
                val rot = p.rotationDeg ?: 0
                if (rot !in setOf(0, 90, 180, 270)) return invalid("STREAM_STATE rotation invalid.")
                val fps = p.fpsLimit ?: 60
                if (fps !in 1..120) return invalid("STREAM_STATE fpsLimit invalid.")
                val bitrate = p.bitrateBps ?: 4_500_000
                if (bitrate !in 250_000..25_000_000) return invalid("STREAM_STATE bitrateBps invalid.")
                val preset = p.qualityPreset?.let { rawPreset ->
                    StreamQualityPreset.entries.firstOrNull { it.name == rawPreset }
                        ?: return invalid("Unknown STREAM_STATE preset '$rawPreset'.")
                } ?: StreamQualityPreset.BALANCED_720P
                ControlMessage.StreamState(
                    active = active,
                    consentPending = consentPending,
                    mediaPort = port,
                    streamToken = token,
                    widthPx = w,
                    heightPx = h,
                    rotationDeg = rot,
                    fpsLimit = fps,
                    bitrateBps = bitrate,
                    qualityPreset = preset,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.FILE_OFFER -> {
                val transferId = requireBounded(p.transferId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("FILE_OFFER requires transferId.")
                val fileName = sanitizeFileName(p.fileName ?: "")
                if (fileName.isBlank()) return invalid("FILE_OFFER requires non-empty fileName.")
                val size = p.sizeBytes ?: return invalid("FILE_OFFER requires sizeBytes.")
                if (size !in 0L..ControlProtocolConstants.MAX_FILE_SIZE_BYTES) {
                    return invalid("FILE_OFFER sizeBytes out of bounds (max 256 MiB).")
                }
                val sha = requireHexSha256(p.sha256Hex)
                    ?: return invalid("FILE_OFFER requires valid 64-char sha256Hex.")
                val dirName = requireBounded(p.direction, 16)
                    ?: return invalid("FILE_OFFER requires direction.")
                val dir = FileTransferDirection.entries.firstOrNull { it.name == dirName }
                    ?: return invalid("Unsupported FILE_OFFER direction '$dirName'.")
                val port = p.filePort ?: 0
                if (port !in 0..65535) return invalid("FILE_OFFER filePort out of range.")
                val token = p.fileToken?.let {
                    requireBounded(it, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                        ?: return invalid("FILE_OFFER fileToken invalid.")
                }
                if (dir == FileTransferDirection.PULL && (port !in 1..65535 || token.isNullOrBlank())) {
                    return invalid("FILE_OFFER PULL requires valid filePort and fileToken.")
                }
                ControlMessage.FileOffer(
                    transferId = transferId,
                    fileName = fileName,
                    sizeBytes = size,
                    sha256Hex = sha,
                    direction = dir,
                    filePort = port,
                    fileToken = token,
                )
            }
            ControlMessageType.FILE_RESPONSE -> {
                val transferId = requireBounded(p.transferId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("FILE_RESPONSE requires transferId.")
                val accepted = p.accepted ?: return invalid("FILE_RESPONSE requires accepted boolean.")
                val port = p.filePort ?: 0
                if (port !in 0..65535) return invalid("FILE_RESPONSE filePort out of range.")
                val token = p.fileToken?.let {
                    requireBounded(it, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                        ?: return invalid("FILE_RESPONSE fileToken invalid.")
                }
                ControlMessage.FileResponse(
                    transferId = transferId,
                    accepted = accepted,
                    filePort = port,
                    fileToken = token,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.FILE_STATUS -> {
                val transferId = requireBounded(p.transferId, ControlProtocolConstants.MAX_TOKEN_LENGTH)
                    ?: return invalid("FILE_STATUS requires transferId.")
                val stName = requireBounded(p.fileState, 24)
                    ?: return invalid("FILE_STATUS requires fileState.")
                val st = FileTransferControlState.entries.firstOrNull { it.name == stName }
                    ?: return invalid("Unsupported FILE_STATUS state '$stName'.")
                val bytes = p.bytesTransferred ?: 0L
                if (bytes < 0L || bytes > ControlProtocolConstants.MAX_FILE_SIZE_BYTES) {
                    return invalid("FILE_STATUS bytesTransferred out of bounds.")
                }
                ControlMessage.FileStatus(
                    transferId = transferId,
                    state = st,
                    bytesTransferred = bytes,
                    sha256Verified = p.sha256Verified ?: false,
                    reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) },
                )
            }
            ControlMessageType.DISCONNECT -> {
                val reason = p.reason?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) } ?: "Disconnected"
                ControlMessage.Disconnect(reason, p.revoked ?: false)
            }
            ControlMessageType.ERROR -> {
                val codeName = requireBounded(p.code, 48) ?: return invalid("ERROR requires code.")
                val errCode = ProtocolErrorCode.entries.firstOrNull { it.name == codeName }
                    ?: return invalid("Unknown ERROR code '$codeName'.")
                val msg = p.message?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) } ?: errCode.name
                ControlMessage.Error(errCode, msg)
            }
        }
        return ControlDecodeResult.Valid(message)
    }

    private fun validateRemoteInputRequest(p: WireControlPacket): ControlMessage.RemoteInputRequest? {
        val seq = p.seq ?: return null
        val clientTs = p.clientTimestampMs ?: return null
        if (seq < 1L || clientTs <= 0L) return null

        val actionName = requireBounded(p.action, 24) ?: return null
        val action = RemoteInputAction.entries.firstOrNull { it.name == actionName } ?: return null

        return when (action) {
            RemoteInputAction.MOVE, RemoteInputAction.DRAG_MOVE -> {
                val dx = p.dxNorm ?: return null
                val dy = p.dyNorm ?: return null
                if (!dx.isFinite() || !dy.isFinite()) return null
                if (dx !in -ControlProtocolConstants.MAX_INPUT_DELTA_NORM..ControlProtocolConstants.MAX_INPUT_DELTA_NORM ||
                    dy !in -ControlProtocolConstants.MAX_INPUT_DELTA_NORM..ControlProtocolConstants.MAX_INPUT_DELTA_NORM
                ) return null
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    dxNorm = dx,
                    dyNorm = dy,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.SCROLL -> {
                val sdx = p.scrollDxNorm ?: 0f
                val sdy = p.scrollDyNorm ?: 0f
                if (!sdx.isFinite() || !sdy.isFinite()) return null
                if (sdx !in -ControlProtocolConstants.MAX_INPUT_DELTA_NORM..ControlProtocolConstants.MAX_INPUT_DELTA_NORM ||
                    sdy !in -ControlProtocolConstants.MAX_INPUT_DELTA_NORM..ControlProtocolConstants.MAX_INPUT_DELTA_NORM
                ) return null
                if (kotlin.math.abs(sdx) < 0.0001f && kotlin.math.abs(sdy) < 0.0001f) return null
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    scrollDxNorm = sdx,
                    scrollDyNorm = sdy,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.SWIPE -> {
                val dirName = requireBounded(p.swipeDir, 12) ?: return null
                val dir = RemoteSwipeDirection.entries.firstOrNull { it.name == dirName } ?: return null
                val dur = p.durationMs ?: ControlProtocolConstants.DEFAULT_SWIPE_DURATION_MS
                if (dur !in ControlProtocolConstants.MIN_SWIPE_DURATION_MS..ControlProtocolConstants.MAX_SWIPE_DURATION_MS) {
                    return null
                }
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    swipeDir = dir,
                    durationMs = dur,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.LONG_PRESS -> {
                val dur = (p.durationMs ?: ControlProtocolConstants.DEFAULT_LONG_PRESS_DURATION_MS)
                if (dur !in ControlProtocolConstants.MIN_LONG_PRESS_DURATION_MS..ControlProtocolConstants.MAX_LONG_PRESS_DURATION_MS) {
                    return null
                }
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    durationMs = dur,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.MOVE_ABSOLUTE,
            RemoteInputAction.TAP_AT,
            RemoteInputAction.DRAG_START_AT,
            -> {
                val x = p.xNorm ?: return null
                val y = p.yNorm ?: return null
                if (!x.isFinite() || !y.isFinite() || x !in 0f..1f || y !in 0f..1f) return null
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    xNorm = x,
                    yNorm = y,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.LONG_PRESS_AT -> {
                val x = p.xNorm ?: return null
                val y = p.yNorm ?: return null
                if (!x.isFinite() || !y.isFinite() || x !in 0f..1f || y !in 0f..1f) return null
                val dur = p.durationMs ?: ControlProtocolConstants.DEFAULT_LONG_PRESS_DURATION_MS
                if (dur !in ControlProtocolConstants.MIN_LONG_PRESS_DURATION_MS..ControlProtocolConstants.MAX_LONG_PRESS_DURATION_MS) {
                    return null
                }
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    xNorm = x,
                    yNorm = y,
                    durationMs = dur,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.TEXT_INPUT -> {
                val text = p.textPayload?.let { sanitizeText(it, ControlProtocolConstants.MAX_TEXT_LENGTH) }
                if (text.isNullOrEmpty()) return null
                ControlMessage.RemoteInputRequest(
                    seq = seq,
                    action = action,
                    textPayload = text,
                    clientTimestampMs = clientTs,
                )
            }
            RemoteInputAction.TAP,
            RemoteInputAction.DOUBLE_TAP,
            RemoteInputAction.DRAG_START,
            RemoteInputAction.DRAG_END,
            RemoteInputAction.VOLUME_UP,
            RemoteInputAction.VOLUME_DOWN,
            RemoteInputAction.VOLUME_MUTE,
            RemoteInputAction.MEDIA_PLAY_PAUSE,
            RemoteInputAction.MEDIA_NEXT,
            RemoteInputAction.MEDIA_PREVIOUS,
            RemoteInputAction.NAV_BACK,
            RemoteInputAction.NAV_HOME,
            RemoteInputAction.NAV_RECENTS,
            RemoteInputAction.CANCEL,
            -> ControlMessage.RemoteInputRequest(
                seq = seq,
                action = action,
                clientTimestampMs = clientTs,
            )
        }
    }

    private fun requireHexSha256(raw: String?): String? {
        val norm = raw?.trim()?.lowercase() ?: return null
        if (norm.length != 64 || !norm.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return norm
    }

    fun sanitizeFileName(raw: String): String {
        val leaf = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("\r", "")
            .replace("\n", "")
            .replace("\u0000", "")
            .trim()
        if (leaf.isEmpty() || leaf == "." || leaf == "..") return ""
        val sanitized = leaf
            .replace("..", "_")
            .trim()
            .take(ControlProtocolConstants.MAX_FILE_NAME_LENGTH)
        return if (sanitized == "." || sanitized == "..") "" else sanitized
    }

    private fun requireRole(role: String?): String? {
        return when (role?.trim()?.uppercase()) {
            "CONTROLLER", "RECEIVER" -> role.trim().uppercase()
            else -> null
        }
    }

    private fun requireBounded(value: String?, maxLen: Int): String? {
        val trimmed = value?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > maxLen) return null
        return trimmed
    }

    fun sanitizeText(value: String, maxLen: Int): String {
        return value
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(maxLen)
    }
}
