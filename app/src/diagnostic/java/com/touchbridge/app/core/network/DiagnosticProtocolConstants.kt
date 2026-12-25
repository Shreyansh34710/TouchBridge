package com.touchbridge.app.core.network

object DiagnosticProtocolConstants {
    const val DIAGNOSTIC_PORT = 47832
    const val PING_REQUEST = "TOUCHBRIDGE_DIAG_PING_V1"
    const val PONG_PREFIX = "TOUCHBRIDGE_DIAG_PONG_V1"
    const val MAX_MESSAGE_BYTES = 128

    fun sanitizeDeviceLabel(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim()
        return cleaned.ifEmpty { "AndroidDevice" }.take(40)
    }

    fun formatPongResponse(deviceLabel: String, sdkInt: Int): String {
        return "$PONG_PREFIX|${sanitizeDeviceLabel(deviceLabel)}|$sdkInt"
    }

    fun parsePongResponse(line: String): ParsedPong? {
        if (!line.startsWith("$PONG_PREFIX|")) return null
        val parts = line.split('|', limit = 3)
        if (parts.size != 3) return null
        val sdk = parts[2].toIntOrNull() ?: return null
        return ParsedPong(deviceLabel = parts[1], sdkInt = sdk)
    }
}

data class ParsedPong(
    val deviceLabel: String,
    val sdkInt: Int,
)
