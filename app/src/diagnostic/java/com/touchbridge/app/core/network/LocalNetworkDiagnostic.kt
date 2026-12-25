package com.touchbridge.app.core.network

import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException

sealed interface ProbeResult {
    data class Success(val rttMs: Long, val peerInfo: String) : ProbeResult
    data class Failure(val error: String) : ProbeResult
}

/**
 * Local network reachability diagnostic for M0.
 * Strictly handles read-only ping/pong health verification and NEVER exposes
 * gesture execution, screen capture, or control commands.
 */
class LocalNetworkDiagnostic {

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var listenerJob: Job? = null

    fun enumerateLocalIpv4Addresses(): List<String> {
        return try {
            val addresses = mutableListOf<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val inetAddresses = iface.inetAddresses
                while (inetAddresses.hasMoreElements()) {
                    val addr = inetAddresses.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val hostAddress = addr.hostAddress
                        if (!hostAddress.isNullOrBlank()) {
                            addresses.add("${iface.displayName}: $hostAddress")
                        }
                    }
                }
            }
            addresses.sorted()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun startEchoListener(
        scope: CoroutineScope,
        port: Int = DiagnosticProtocolConstants.DIAGNOSTIC_PORT,
        onStarted: (Int) -> Unit,
        onPingReceived: () -> Unit,
        onStopped: (String?) -> Unit,
    ) {
        stopEchoListener()
        listenerJob = scope.launch(Dispatchers.IO) {
            var boundSocket: ServerSocket? = null
            try {
                boundSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                serverSocket = boundSocket
                onStarted(boundSocket.localPort)

                while (isActive && !boundSocket.isClosed) {
                    val client = try {
                        boundSocket.accept()
                    } catch (_: SocketException) {
                        break
                    }
                    handleClient(client, onPingReceived)
                }
                onStopped(null)
            } catch (t: Throwable) {
                onStopped("${t.javaClass.simpleName}: ${t.message ?: "Listener failed."}")
            } finally {
                try {
                    boundSocket?.close()
                } catch (_: Throwable) {
                }
                if (serverSocket === boundSocket) {
                    serverSocket = null
                }
            }
        }
    }

    fun stopEchoListener() {
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
        listenerJob?.cancel()
        listenerJob = null
    }

    private fun handleClient(client: Socket, onPingReceived: () -> Unit) {
        client.use { socket ->
            try {
                socket.soTimeout = CLIENT_IO_TIMEOUT_MS
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val line = readBoundedLine(reader, DiagnosticProtocolConstants.MAX_MESSAGE_BYTES)
                if (line == DiagnosticProtocolConstants.PING_REQUEST) {
                    val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                    val label = "${Build.MANUFACTURER} ${Build.MODEL}"
                    val response = DiagnosticProtocolConstants.formatPongResponse(label, Build.VERSION.SDK_INT)
                    writer.write(response)
                    writer.write("\n")
                    writer.flush()
                    onPingReceived()
                }
            } catch (_: Throwable) {
                // Ignore malformed or timed-out client probes cleanly.
            }
        }
    }

    suspend fun probePeer(host: String, portText: String): ProbeResult = withContext(Dispatchers.IO) {
        val trimmedHost = host.trim()
        if (trimmedHost.isEmpty()) {
            return@withContext ProbeResult.Failure("Target IP or host cannot be empty.")
        }
        val port = portText.trim().toIntOrNull()
        if (port == null || port !in 1..65535) {
            return@withContext ProbeResult.Failure("Port must be a number between 1 and 65535.")
        }

        val socket = Socket()
        return@withContext try {
            val startNs = System.nanoTime()
            socket.connect(InetSocketAddress(trimmedHost, port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = CLIENT_IO_TIMEOUT_MS

            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            writer.write(DiagnosticProtocolConstants.PING_REQUEST)
            writer.write("\n")
            writer.flush()

            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val responseLine = readBoundedLine(reader, DiagnosticProtocolConstants.MAX_MESSAGE_BYTES)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

            if (responseLine == null) {
                ProbeResult.Failure("Peer closed connection without a diagnostic response.")
            } else {
                val parsed = DiagnosticProtocolConstants.parsePongResponse(responseLine)
                if (parsed == null) {
                    ProbeResult.Failure("Unexpected response from peer: ${responseLine.take(64)}")
                } else {
                    ProbeResult.Success(
                        rttMs = elapsedMs,
                        peerInfo = "${parsed.deviceLabel} (API ${parsed.sdkInt})",
                    )
                }
            }
        } catch (t: Throwable) {
            ProbeResult.Failure("${t.javaClass.simpleName}: ${t.message ?: "Reachability probe failed."}")
        } finally {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun readBoundedLine(reader: BufferedReader, maxChars: Int): String? {
        val sb = StringBuilder()
        while (sb.length < maxChars) {
            val ch = reader.read()
            if (ch == -1) {
                return if (sb.isEmpty()) null else sb.toString()
            }
            if (ch == '\n'.code) {
                return sb.toString().trimEnd('\r')
            }
            sb.append(ch.toChar())
        }
        return null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 3000
        private const val CLIENT_IO_TIMEOUT_MS = 2500
    }
}
