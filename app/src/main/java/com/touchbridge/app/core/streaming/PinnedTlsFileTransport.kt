package com.touchbridge.app.core.streaming

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.touchbridge.app.core.connectivity.ControlProtocol
import com.touchbridge.app.core.connectivity.ControlProtocolConstants
import com.touchbridge.app.core.connectivity.FileTransferControlState
import com.touchbridge.app.core.connectivity.FileTransferDirection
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
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

data class SelectedLocalFile(
    val uri: Uri?,
    val fileName: String,
    val sizeBytes: Long,
    val sha256Hex: String,
)

data class AndroidFileTransferRecord(
    val transferId: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256Hex: String,
    val direction: FileTransferDirection,
    val isOutgoing: Boolean,
    val state: FileTransferControlState,
    val bytesTransferred: Long = 0L,
    val sha256Verified: Boolean = false,
    val awaitingConsent: Boolean = false,
    val savedLocationLabel: String? = null,
    val statusReason: String? = null,
) {
    val progressPercent: Int
        get() = if (sizeBytes <= 0L) {
            if (state == FileTransferControlState.COMPLETED) 100 else 0
        } else {
            ((bytesTransferred * 100L) / sizeBytes).toInt().coerceIn(0, 100)
        }
}

object AndroidFileStorage {

    fun inspectAndHashContentUri(context: Context, uri: Uri): SelectedLocalFile {
        val cr = context.contentResolver
        var resolvedName = "touchbridge_file"
        var declaredSize = -1L
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) {
                    val raw = c.getString(nameIdx)
                    if (!raw.isNullOrBlank()) resolvedName = ControlProtocol.sanitizeFileName(raw).ifBlank { "touchbridge_file" }
                }
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                    declaredSize = c.getLong(sizeIdx)
                }
            }
        }
        if (declaredSize > ControlProtocolConstants.MAX_FILE_SIZE_BYTES) {
            throw IllegalArgumentException("File exceeds maximum 256 MiB Android-to-Android limit.")
        }

        val md = MessageDigest.getInstance("SHA-256")
        var actualSize = 0L
        val buf = ByteArray(64 * 1024)
        cr.openInputStream(uri)?.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                actualSize += n
                if (actualSize > ControlProtocolConstants.MAX_FILE_SIZE_BYTES) {
                    throw IllegalArgumentException("File exceeds maximum 256 MiB Android-to-Android limit.")
                }
                md.update(buf, 0, n)
            }
        } ?: throw IllegalStateException("Unable to read selected document.")

        val digestHex = md.digest().joinToString("") { "%02x".format(it) }
        return SelectedLocalFile(
            uri = uri,
            fileName = resolvedName,
            sizeBytes = actualSize,
            sha256Hex = digestHex,
        )
    }

    fun commitReceivedTempFileToDownloads(
        context: Context,
        tempFile: File,
        fileNameRaw: String,
    ): String {
        val safeName = ControlProtocol.sanitizeFileName(fileNameRaw).ifBlank { "touchbridge_received.bin" }
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TouchBridge")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val itemUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        if (itemUri != null) {
            try {
                cr.openOutputStream(itemUri)?.use { out ->
                    tempFile.inputStream().use { inp -> inp.copyTo(out, 64 * 1024) }
                } ?: throw IllegalStateException("Unable to open MediaStore Downloads output stream.")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                cr.update(itemUri, done, null, null)
                return "Downloads/TouchBridge/$safeName"
            } catch (t: Throwable) {
                runCatching { cr.delete(itemUri, null, null) }
                throw t
            }
        }
        val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "TouchBridge").apply { mkdirs() }
        val dst = File(fallbackDir, safeName)
        tempFile.copyTo(dst, overwrite = true)
        return dst.absolutePath
    }
}

/**
 * Ephemeral mutual-TLS SHA-256-verified file transfer server (`TBFT` framing).
 * Can either RECEIVE bytes (PUSH from Controller) or SEND bytes (PULL from Receiver).
 */
class PinnedTlsFileServer(
    private val identityProvider: DeviceIdentityProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var serverSocket: SSLServerSocket? = null
    private var activeSocket: SSLSocket? = null
    private var job: Job? = null

    fun startReceivePush(
        expectedPeerFingerprintHex: String,
        fileToken: String,
        expectedSizeBytes: Long,
        expectedSha256Hex: String,
        tempOutputFile: File,
        onProgress: (Long) -> Unit,
        onSuccess: (Long) -> Unit,
        onFailure: (String) -> Unit,
    ): Int {
        return startInternal(expectedPeerFingerprintHex, fileToken) { sock ->
            receiveStreamInternal(sock, expectedSizeBytes, expectedSha256Hex, tempOutputFile, onProgress, onSuccess, onFailure)
        }
    }

    fun startServePull(
        expectedPeerFingerprintHex: String,
        fileToken: String,
        sizeBytes: Long,
        openInput: () -> InputStream?,
        onProgress: (Long) -> Unit,
        onSuccess: (Long) -> Unit,
        onFailure: (String) -> Unit,
    ): Int {
        return startInternal(expectedPeerFingerprintHex, fileToken) { sock ->
            sendStreamInternal(sock, sizeBytes, openInput, onProgress, onSuccess, onFailure)
        }
    }

    private fun startInternal(
        expectedPeerFingerprintHex: String,
        fileToken: String,
        handler: (SSLSocket) -> Unit,
    ): Int {
        stop()
        val expectedFp = expectedPeerFingerprintHex.trim().lowercase()
        val sslContext = identityProvider.createServerSslContext()
        val srv = (sslContext.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply {
            needClientAuth = true
            enabledProtocols = availableProtocols(sslContext)
            soTimeout = 45_000
        }
        synchronized(lock) { serverSocket = srv }

        job = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !srv.isClosed) {
                    val client = srv.accept() as SSLSocket
                    try {
                        client.soTimeout = 15_000
                        client.tcpNoDelay = true
                        client.startHandshake()
                        val peerCert = client.session.peerCertificates.firstOrNull() as? X509Certificate
                        if (peerCert == null || CryptoPrimitives.sha256Hex(peerCert.encoded) != expectedFp) {
                            client.close()
                            continue
                        }
                        val tokenInput = DataInputStream(BufferedInputStream(client.inputStream))
                        val line = MediaFrameWire.readLineBounded(tokenInput)
                        if (line != fileToken || fileToken.isBlank()) {
                            client.close()
                            continue
                        }
                        synchronized(lock) { activeSocket = client }
                        handler(client)
                        break
                    } catch (_: Throwable) {
                        runCatching { client.close() }
                    }
                }
            } catch (_: Throwable) {
                // Socket stopped or accept timed out.
            } finally {
                stop()
            }
        }
        return srv.localPort
    }

    fun stop() {
        job?.cancel()
        job = null
        synchronized(lock) {
            runCatching { activeSocket?.close() }
            activeSocket = null
            runCatching { serverSocket?.close() }
            serverSocket = null
        }
    }

    private fun availableProtocols(sslContext: javax.net.ssl.SSLContext): Array<String> {
        val supported = sslContext.supportedSSLParameters.protocols?.toSet().orEmpty()
        return listOf("TLSv1.3", "TLSv1.2").filter { it in supported }.toTypedArray()
            .ifEmpty { arrayOf("TLSv1.2") }
    }
}

class PinnedTlsFileClient(
    private val identityProvider: DeviceIdentityProvider,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val lock = Any()
    private var socket: SSLSocket? = null
    private var job: Job? = null

    fun sendPush(
        host: String,
        port: Int,
        expectedPeerFingerprintHex: String,
        fileToken: String,
        sizeBytes: Long,
        openInput: () -> InputStream?,
        onProgress: (Long) -> Unit,
        onSuccess: (Long) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        connectInternal(host, port, expectedPeerFingerprintHex, fileToken, onFailure) { sock ->
            sendStreamInternal(sock, sizeBytes, openInput, onProgress, onSuccess, onFailure)
        }
    }

    fun receivePull(
        host: String,
        port: Int,
        expectedPeerFingerprintHex: String,
        fileToken: String,
        expectedSizeBytes: Long,
        expectedSha256Hex: String,
        tempOutputFile: File,
        onProgress: (Long) -> Unit,
        onSuccess: (Long) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        connectInternal(host, port, expectedPeerFingerprintHex, fileToken, onFailure) { sock ->
            receiveStreamInternal(sock, expectedSizeBytes, expectedSha256Hex, tempOutputFile, onProgress, onSuccess, onFailure)
        }
    }

    private fun connectInternal(
        host: String,
        port: Int,
        expectedPeerFingerprintHex: String,
        fileToken: String,
        onFailure: (String) -> Unit,
        handler: (SSLSocket) -> Unit,
    ) {
        cancel()
        val expectedFp = expectedPeerFingerprintHex.trim().lowercase()
        val transferJob = scope.launch(Dispatchers.IO) {
            var sock: SSLSocket? = null
            try {
                val cfg = identityProvider.createPinnedClientSslConfig(expectedFp)
                val s = (cfg.sslSocketFactory.createSocket(host, port) as SSLSocket).apply {
                    tcpNoDelay = true
                    soTimeout = 15_000
                    startHandshake()
                }
                val peerCert = s.session.peerCertificates.firstOrNull() as? X509Certificate
                    ?: throw SecurityException("Peer file certificate missing")
                if (CryptoPrimitives.sha256Hex(peerCert.encoded) != expectedFp) {
                    s.close()
                    throw SecurityException("Peer file certificate pin mismatch")
                }
                val out = s.outputStream
                out.write("$fileToken\n".toByteArray(Charsets.UTF_8))
                out.flush()
                synchronized(lock) { socket = s }
                sock = s
                handler(s)
            } catch (t: Throwable) {
                onFailure(t.message ?: "File socket failed.")
            } finally {
                runCatching { sock?.close() }
                synchronized(lock) {
                    if (socket === sock) socket = null
                }
            }
        }
        synchronized(lock) { job = transferJob }
    }

    fun cancel() {
        val s: SSLSocket?
        val j: Job?
        synchronized(lock) {
            s = socket
            socket = null
            j = job
            job = null
        }
        j?.cancel()
        runCatching { s?.close() }
    }
}

private const val FILE_WIRE_MAGIC = 0x54424654 // 'TBFT'

private fun sendStreamInternal(
    sock: SSLSocket,
    sizeBytes: Long,
    openInput: () -> InputStream?,
    onProgress: (Long) -> Unit,
    onSuccess: (Long) -> Unit,
    onFailure: (String) -> Unit,
) {
    try {
        val inp = openInput() ?: throw IllegalStateException("Unable to open local source stream.")
        val out = DataOutputStream(BufferedOutputStream(sock.outputStream, 64 * 1024))
        out.writeInt(FILE_WIRE_MAGIC)
        out.writeLong(sizeBytes)
        val buf = ByteArray(32 * 1024)
        var sent = 0L
        var lastEmit = 0L
        inp.use { stream ->
            while (sent < sizeBytes) {
                val toRead = minOf(buf.size.toLong(), sizeBytes - sent).toInt()
                val n = stream.read(buf, 0, toRead)
                if (n <= 0) throw IllegalStateException("Unexpected EOF reading source file at $sent/$sizeBytes bytes.")
                out.write(buf, 0, n)
                sent += n
                val now = System.currentTimeMillis()
                if (sent == sizeBytes || now - lastEmit >= 120L) {
                    lastEmit = now
                    onProgress(sent)
                }
            }
        }
        out.flush()
        onSuccess(sent)
    } catch (t: Throwable) {
        onFailure(t.message ?: "Send failed.")
    }
}

private fun receiveStreamInternal(
    sock: SSLSocket,
    expectedSizeBytes: Long,
    expectedSha256Hex: String,
    tempOutputFile: File,
    onProgress: (Long) -> Unit,
    onSuccess: (Long) -> Unit,
    onFailure: (String) -> Unit,
) {
    try {
        val inp = DataInputStream(BufferedInputStream(sock.inputStream, 64 * 1024))
        val magic = inp.readInt()
        if (magic != FILE_WIRE_MAGIC) throw IllegalStateException("Unexpected file transfer wire header.")
        val wireSize = inp.readLong()
        if (wireSize != expectedSizeBytes || wireSize < 0L || wireSize > ControlProtocolConstants.MAX_FILE_SIZE_BYTES) {
            throw IllegalStateException("Incoming file size mismatch ($wireSize != $expectedSizeBytes).")
        }
        tempOutputFile.parentFile?.mkdirs()
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        var received = 0L
        var lastEmit = 0L
        FileOutputStream(tempOutputFile).use { fos ->
            while (received < wireSize) {
                val toRead = minOf(buf.size.toLong(), wireSize - received).toInt()
                val n = inp.read(buf, 0, toRead)
                if (n <= 0) throw IllegalStateException("File transfer interrupted at $received/$wireSize bytes.")
                fos.write(buf, 0, n)
                md.update(buf, 0, n)
                received += n
                val now = System.currentTimeMillis()
                if (received == wireSize || now - lastEmit >= 120L) {
                    lastEmit = now
                    onProgress(received)
                }
            }
            fos.flush()
        }
        val actualSha = md.digest().joinToString("") { "%02x".format(it) }
        if (actualSha != expectedSha256Hex.lowercase()) {
            tempOutputFile.delete()
            throw SecurityException("File SHA-256 checksum verification failed.")
        }
        onSuccess(received)
    } catch (t: Throwable) {
        tempOutputFile.delete()
        onFailure(t.message ?: "Receive failed.")
    }
}
