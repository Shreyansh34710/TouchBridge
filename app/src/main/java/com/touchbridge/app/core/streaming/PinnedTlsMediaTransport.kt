package com.touchbridge.app.core.streaming

import android.util.Log
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.security.DeviceIdentityProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.cert.X509Certificate
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * Ephemeral mutual-TLS TCP media server on Receiver.
 * Pins exact connected Controller SHA-256 X.509 cert AND single-use streamToken before writing H.264 frames.
 */
class PinnedTlsMediaServer(
    private val identityProvider: DeviceIdentityProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var serverSocket: SSLServerSocket? = null
    private var activeClientSocket: SSLSocket? = null
    private var acceptJob: Job? = null
    private var writerJob: Job? = null
    private var queue = ArrayBlockingQueue<MediaFramePacket>(3)

    @Volatile private var expectedPeerFpHex: String = ""
    @Volatile private var expectedToken: String = ""
    @Volatile private var cachedCodecConfig: MediaFramePacket? = null
    @Volatile private var onKeyframeRequested: (() -> Unit)? = null
    @Volatile private var onClientStatusChanged: ((Boolean) -> Unit)? = null

    fun start(
        expectedControllerFingerprintHex: String,
        streamToken: String,
        requestKeyframe: () -> Unit = {},
        clientStatusChanged: (Boolean) -> Unit = {},
    ): Int {
        stop()
        val sslContext = identityProvider.createServerSslContext()
        val srv = (sslContext.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply {
            needClientAuth = true
            enabledProtocols = availableProtocols(sslContext)
        }
        synchronized(lock) {
            serverSocket = srv
            queue = ArrayBlockingQueue(3)
        }
        expectedPeerFpHex = expectedControllerFingerprintHex.trim().lowercase()
        expectedToken = streamToken
        cachedCodecConfig = null
        onKeyframeRequested = requestKeyframe
        onClientStatusChanged = clientStatusChanged

        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive && !srv.isClosed) {
                val client = try {
                    srv.accept() as SSLSocket
                } catch (_: Throwable) {
                    break
                }
                handleIncomingSocket(client, srv)
            }
        }
        return srv.localPort
    }

    private fun handleIncomingSocket(client: SSLSocket, srv: SSLServerSocket) {
        try {
            client.soTimeout = 6_000
            client.tcpNoDelay = true
            client.startHandshake()
            val peerCert = client.session.peerCertificates.firstOrNull() as? X509Certificate
                ?: run {
                    client.close()
                    return
                }
            val actualFp = CryptoPrimitives.sha256Hex(peerCert.encoded)
            if (actualFp != expectedPeerFpHex) {
                Log.w("TouchBridgeMedia", "Server rejected peer cert pin mismatch")
                client.close()
                return
            }

            val input = DataInputStream(BufferedInputStream(client.inputStream))
            val tokenLine = MediaFrameWire.readLineBounded(input)
            if (tokenLine != expectedToken || expectedToken.isBlank()) {
                Log.w("TouchBridgeMedia", "Server rejected invalid/blank stream token")
                client.close()
                return
            }

            client.soTimeout = 0
            val out = DataOutputStream(BufferedOutputStream(client.outputStream, 64 * 1024))
            synchronized(lock) {
                runCatching { activeClientSocket?.close() }
                activeClientSocket = client
                writerJob?.cancel()
                queue.clear()
                cachedCodecConfig?.let { queue.offer(it) }
                writerJob = scope.launch(Dispatchers.IO) {
                    runWriterLoop(client, out, srv)
                }
            }
            onClientStatusChanged?.invoke(true)
            onKeyframeRequested?.invoke()
        } catch (t: Throwable) {
            Log.w("TouchBridgeMedia", "Server socket error: ${t.javaClass.simpleName}: ${t.message}")
            runCatching { client.close() }
        }
    }

    private fun runWriterLoop(client: SSLSocket, out: DataOutputStream, srv: SSLServerSocket) {
        try {
            while (!srv.isClosed && !client.isClosed) {
                val pkt = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                MediaFrameWire.writePacket(out, pkt)
            }
        } catch (_: Throwable) {
            // Client closed or timed out.
        } finally {
            synchronized(lock) {
                if (activeClientSocket === client) {
                    activeClientSocket = null
                }
            }
            runCatching { client.close() }
            onClientStatusChanged?.invoke(false)
        }
    }

    fun offerFrame(packet: MediaFramePacket) {
        if (packet.isCodecConfig) {
            cachedCodecConfig = packet
        }
        val q = queue
        if (!q.offer(packet)) {
            if (!packet.isCodecConfig) {
                // Evict oldest non-config frame under backpressure and request fresh IDR sync.
                val head = q.peek()
                if (head != null && !head.isCodecConfig) {
                    q.poll()
                    q.offer(packet)
                }
                onKeyframeRequested?.invoke()
            } else {
                q.clear()
                q.offer(packet)
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        writerJob?.cancel()
        writerJob = null
        expectedToken = ""
        cachedCodecConfig = null
        synchronized(lock) {
            runCatching { activeClientSocket?.close() }
            activeClientSocket = null
            runCatching { serverSocket?.close() }
            serverSocket = null
            queue.clear()
        }
        onClientStatusChanged?.invoke(false)
        onClientStatusChanged = null
        onKeyframeRequested = null
    }

    private fun availableProtocols(sslContext: javax.net.ssl.SSLContext): Array<String> {
        val supported = sslContext.supportedSSLParameters.protocols?.toSet().orEmpty()
        return listOf("TLSv1.3", "TLSv1.2").filter { it in supported }.toTypedArray()
            .ifEmpty { arrayOf("TLSv1.2") }
    }
}

data class MediaStreamStats(
    val connected: Boolean = false,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val rotationDeg: Int = 0,
    val liveFps: Int = 0,
    val liveKbps: Int = 0,
    val framesReceived: Long = 0L,
)

/**
 * Controller-side pinned mTLS binary H.264 stream reader.
 */
class PinnedTlsMediaClient(
    private val identityProvider: DeviceIdentityProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var socket: SSLSocket? = null
    private var readerJob: Job? = null

    @Volatile private var latestCodecConfig: MediaFramePacket? = null

    fun getLatestCodecConfig(): MediaFramePacket? = latestCodecConfig

    fun connect(
        host: String,
        port: Int,
        expectedReceiverFingerprintHex: String,
        streamToken: String,
        onFrame: (MediaFramePacket) -> Unit,
        onStats: (MediaStreamStats) -> Unit,
        onClosed: (String?) -> Unit,
    ) {
        disconnect()
        val job = scope.launch(Dispatchers.IO) {
            var activeSock: SSLSocket? = null
            var errorReason: String? = null
            try {
                val sslCfg = identityProvider.createPinnedClientSslConfig(expectedReceiverFingerprintHex)
                val sock = (sslCfg.sslSocketFactory.createSocket(host, port) as SSLSocket).apply {
                    tcpNoDelay = true
                    soTimeout = 10_000
                    startHandshake()
                }
                val peerCert = sock.session.peerCertificates.firstOrNull() as? X509Certificate
                    ?: throw SecurityException("Receiver media certificate missing")
                val serverFp = CryptoPrimitives.sha256Hex(peerCert.encoded)
                if (serverFp != expectedReceiverFingerprintHex.trim().lowercase()) {
                    sock.close()
                    throw SecurityException("Receiver media certificate pin mismatch")
                }

                val out = sock.outputStream
                out.write("$streamToken\n".toByteArray(Charsets.UTF_8))
                out.flush()
                sock.soTimeout = 0

                synchronized(lock) { socket = sock }
                activeSock = sock
                onStats(MediaStreamStats(connected = true))

                val input = DataInputStream(BufferedInputStream(sock.inputStream, 64 * 1024))
                var windowStartMs = System.currentTimeMillis()
                var windowFrames = 0
                var windowBytes = 0L
                var totalFrames = 0L
                var lastStats = MediaStreamStats(connected = true)

                while (isActive && !sock.isClosed) {
                    val pkt = MediaFrameWire.readPacket(input)
                    if (pkt.isCodecConfig) {
                        latestCodecConfig = pkt
                    } else {
                        windowFrames += 1
                        totalFrames += 1L
                    }
                    windowBytes += pkt.payload.size.toLong()
                    onFrame(pkt)

                    val now = System.currentTimeMillis()
                    val elapsedMs = now - windowStartMs
                    if (elapsedMs >= 1_000L || totalFrames == 1L) {
                        val fps = if (elapsedMs > 0) ((windowFrames * 1000L) / elapsedMs).toInt() else 0
                        val kbps = if (elapsedMs > 0) ((windowBytes * 8L) / elapsedMs).toInt() else 0
                        lastStats = MediaStreamStats(
                            connected = true,
                            widthPx = pkt.widthPx,
                            heightPx = pkt.heightPx,
                            rotationDeg = pkt.rotationDeg,
                            liveFps = fps,
                            liveKbps = kbps,
                            framesReceived = totalFrames,
                        )
                        onStats(lastStats)
                        windowStartMs = now
                        windowFrames = 0
                        windowBytes = 0L
                    }
                }
            } catch (t: Throwable) {
                Log.w("TouchBridgeMedia", "Client stream error: ${t.javaClass.simpleName}: ${t.message}")
                errorReason = t.message
            } finally {
                runCatching { activeSock?.close() }
                synchronized(lock) {
                    if (socket === activeSock) socket = null
                }
                onStats(MediaStreamStats(connected = false))
                onClosed(errorReason)
            }
        }
        synchronized(lock) {
            readerJob = job
        }
    }

    fun disconnect() {
        val prevSock: SSLSocket?
        val prevJob: Job?
        synchronized(lock) {
            prevSock = socket
            socket = null
            prevJob = readerJob
            readerJob = null
        }
        prevJob?.cancel()
        runCatching { prevSock?.close() }
    }
}
