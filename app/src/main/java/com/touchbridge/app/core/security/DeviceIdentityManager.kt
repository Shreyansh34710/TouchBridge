package com.touchbridge.app.core.security

import android.annotation.SuppressLint
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import javax.security.auth.x500.X500Principal

data class DeviceIdentity(
    val alias: String,
    val fingerprintSha256: String,
    val shortFingerprint: String,
    val prefix8: String,
    val certificate: X509Certificate,
)

interface DeviceIdentityProvider {
    fun getOrCreateIdentity(): DeviceIdentity
    fun createServerSslContext(): SSLContext
    fun createPinnedClientSslConfig(expectedServerFingerprintHex: String): PinnedClientSslConfig
}

data class PinnedClientSslConfig(
    val sslSocketFactory: SSLSocketFactory,
    val trustManager: X509ExtendedTrustManager,
    val hostnameVerifier: HostnameVerifier,
)

/**
 * Provisions and uses a non-exportable EC P-256 identity keypair stored inside AndroidKeyStore.
 */
class AndroidKeyStoreIdentityProvider(
    private val keyAlias: String,
) : DeviceIdentityProvider {

    private val lock = Any()

    override fun getOrCreateIdentity(): DeviceIdentity = synchronized(lock) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existingCert = if (ks.containsAlias(keyAlias)) {
            ks.getCertificate(keyAlias) as? X509Certificate
        } else {
            null
        }
        val cert = existingCert ?: generateEcIdentityCertificate(ks)
        val fpHex = CryptoPrimitives.sha256Hex(cert.encoded)
        DeviceIdentity(
            alias = keyAlias,
            fingerprintSha256 = fpHex,
            shortFingerprint = CryptoPrimitives.formatShortFingerprint(fpHex),
            prefix8 = CryptoPrimitives.prefix8(fpHex),
            certificate = cert,
        )
    }

    private fun generateEcIdentityCertificate(ks: KeyStore): X509Certificate {
        val nowMs = System.currentTimeMillis()
        // Allow 24h backdate to avoid CertificateNotYetValidException across local device clock skew.
        val notBefore = Date(nowMs - 86_400_000L)
        val notAfter = Date(nowMs + 10L * 365L * 86_400_000L)
        val serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE)

        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(
                KeyProperties.DIGEST_NONE,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA384,
                KeyProperties.DIGEST_SHA512,
            )
            .setCertificateSubject(X500Principal("CN=TouchBridge-$keyAlias"))
            .setCertificateSerialNumber(serial)
            .setCertificateNotBefore(notBefore)
            .setCertificateNotAfter(notAfter)
            .build()
        generator.initialize(spec)
        generator.generateKeyPair()

        return ks.getCertificate(keyAlias) as? X509Certificate
            ?: error("AndroidKeyStore failed to create X509 certificate for alias $keyAlias.")
    }

    override fun createServerSslContext(): SSLContext {
        val identity = getOrCreateIdentity()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val keyManagers = buildSingleIdentityKeyManagers(ks, identity.alias, identity.certificate)
        val clientGateTrustManager = SelfSignedClientPresenceTrustManager()
        return SSLContext.getInstance("TLS").apply {
            init(keyManagers, arrayOf<TrustManager>(clientGateTrustManager), null)
        }
    }

    override fun createPinnedClientSslConfig(expectedServerFingerprintHex: String): PinnedClientSslConfig {
        val expectedBytes = CryptoPrimitives.hexToBytes(expectedServerFingerprintHex)
            ?: throw IllegalArgumentException("Expected receiver SHA-256 fingerprint must be valid hex.")
        require(expectedBytes.size == 32) { "Expected receiver SHA-256 fingerprint must be 32 bytes." }

        val identity = getOrCreateIdentity()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val keyManagers = buildSingleIdentityKeyManagers(ks, identity.alias, identity.certificate)
        val pinnedTrustManager = PinnedCertificateTrustManager(expectedBytes)
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(keyManagers, arrayOf<TrustManager>(pinnedTrustManager), null)
        }
        val hostnameVerifier = HostnameVerifier { _, session ->
            try {
                val peerCert = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@HostnameVerifier false
                val actualBytes = CryptoPrimitives.sha256Bytes(peerCert.encoded)
                CryptoPrimitives.constantTimeEquals(actualBytes, expectedBytes)
            } catch (_: Throwable) {
                false
            }
        }
        return PinnedClientSslConfig(
            sslSocketFactory = sslContext.socketFactory,
            trustManager = pinnedTrustManager,
            hostnameVerifier = hostnameVerifier,
        )
    }

    private fun buildSingleIdentityKeyManagers(
        ks: KeyStore,
        alias: String,
        cert: X509Certificate,
    ): Array<KeyManager> {
        val privateKey = ks.getKey(alias, null) as? PrivateKey
            ?: error("AndroidKeyStore missing private key for $alias")
        val chain = (ks.getCertificateChain(alias)?.filterIsInstance<X509Certificate>()?.toTypedArray())
            ?.takeIf { it.isNotEmpty() }
            ?: arrayOf(cert)

        return arrayOf(object : X509ExtendedKeyManager() {
            private fun supportsEc(keyType: String?): Boolean =
                keyType != null && (keyType.equals("EC", ignoreCase = true) || keyType.startsWith("EC_", ignoreCase = true))

            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (supportsEc(keyType)) arrayOf(alias) else null

            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
                if (keyType?.any { supportsEc(it) } == true) alias else null

            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
                if (keyType?.any { supportsEc(it) } == true) alias else null

            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
                if (supportsEc(keyType)) arrayOf(alias) else null

            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? =
                if (supportsEc(keyType)) alias else null

            override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
                if (supportsEc(keyType)) alias else null

            override fun getCertificateChain(requestedAlias: String?): Array<X509Certificate>? =
                if (requestedAlias == alias) chain else null

            override fun getPrivateKey(requestedAlias: String?): PrivateKey? =
                if (requestedAlias == alias) privateKey else null
        })
    }
}

/**
 * Verifies that every connecting peer presents a valid, non-expired, self-signed X.509 certificate
 * during TLS mutual-auth CertificateVerify. Peer authorization is subsequently enforced via exact
 * SHA-256 certificate pinning in TrustedPeerStore or active pairing challenge binding.
 */
@SuppressLint("CustomX509TrustManager")
internal class SelfSignedClientPresenceTrustManager : X509ExtendedTrustManager() {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        verifyLeafCertificate(chain)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        verifyLeafCertificate(chain)
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        verifyLeafCertificate(chain)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Server trust requires explicit SHA-256 certificate pinning.")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        throw CertificateException("Server trust requires explicit SHA-256 certificate pinning.")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        throw CertificateException("Server trust requires explicit SHA-256 certificate pinning.")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun verifyLeafCertificate(chain: Array<out X509Certificate>?) {
        val cert = chain?.firstOrNull()
            ?: throw CertificateException("Peer did not present a client certificate.")
        try {
            cert.checkValidity()
            cert.verify(cert.publicKey)
        } catch (ex: Exception) {
            Log.w("TouchBridgeTLS", "Client cert check failed: ${ex.javaClass.simpleName}: ${ex.message}")
            throw CertificateException("Peer client certificate failed integrity/validity checks.", ex)
        }
    }
}

/**
 * Strictly pins the server's leaf X.509 certificate SHA-256 fingerprint.
 * Never falls back to CA or Trust-On-First-Use acceptance.
 */
@SuppressLint("CustomX509TrustManager")
internal class PinnedCertificateTrustManager(
    private val expectedCertSha256Bytes: ByteArray,
) : X509ExtendedTrustManager() {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client trust manager does not accept inbound client certs.")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        throw CertificateException("Client trust manager does not accept inbound client certs.")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        throw CertificateException("Client trust manager does not accept inbound client certs.")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        verifyPinnedLeaf(chain)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
        verifyPinnedLeaf(chain)
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
        verifyPinnedLeaf(chain)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun verifyPinnedLeaf(chain: Array<out X509Certificate>?) {
        val cert = chain?.firstOrNull()
            ?: throw CertificateException("Server presented an empty certificate chain.")
        try {
            cert.checkValidity()
            cert.verify(cert.publicKey)
        } catch (ex: Exception) {
            Log.w("TouchBridgeTLS", "Server cert check failed: ${ex.javaClass.simpleName}: ${ex.message}")
            throw CertificateException("Server certificate validity/signature check failed.", ex)
        }
        val actualSha256 = CryptoPrimitives.sha256Bytes(cert.encoded)
        if (!CryptoPrimitives.constantTimeEquals(actualSha256, expectedCertSha256Bytes)) {
            Log.w("TouchBridgeTLS", "Server cert pin mismatch")
            throw CertificateException("Server certificate fingerprint does not match pinned receiver identity.")
        }
    }
}
