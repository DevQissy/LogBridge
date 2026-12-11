package com.logbridge.wifi

import android.content.Context
import android.util.Log
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.cert.X509Certificate
import java.util.Date

/**
 * The X.509 certificate that ADB over Wi-Fi presents during the TLS handshake.
 *
 * Wireless debugging authenticates the *host* with a client certificate, not with the RSA
 * challenge used on USB. The certificate has to be self signed by the very key that ADB already
 * knows, so the daemon sees the same public key in both worlds: pair once over Wi-Fi, and the
 * USB key that was authorized by the "Allow USB debugging" dialog is the same identity.
 *
 * It is generated once and cached as DER next to the key, because signing a 2048 bit certificate
 * on every connection attempt is wasted work.
 */
object AdbCertificate {

    private const val TAG = "AdbCertificate"
    private const val FILE_NAME = "adb_cert.der"

    @Volatile
    private var cached: X509Certificate? = null

    @Synchronized
    fun get(context: Context, keyPair: KeyPair): X509Certificate {
        cached?.takeIf { it.matches(keyPair) }?.let { return it }

        val file = File(File(context.filesDir, "adb_keys"), FILE_NAME)
        // The certificate must belong to the *current* key. If the Keystore was wiped and a new
        // ADB key was generated, the old file would make every TLS handshake fail forever.
        read(file)?.takeIf { it.matches(keyPair) }?.let {
            cached = it
            return it
        }

        val certificate = generate(keyPair)
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(certificate.encoded)
        }.onFailure { Log.w(TAG, "cannot cache the certificate", it) }
        cached = certificate
        return certificate
    }

    private fun X509Certificate.matches(keyPair: KeyPair): Boolean =
        runCatching { publicKey.encoded.contentEquals(keyPair.public.encoded) }.getOrDefault(false)

    private fun read(file: File): X509Certificate? {
        if (!file.exists()) return null
        return runCatching {
            java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(file.inputStream()) as X509Certificate
        }.getOrNull()
    }

    private fun generate(keyPair: KeyPair): X509Certificate {
        val provider = BouncyCastleProvider()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=LogBridge")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - DAY_MS),
            Date(now + VALIDITY_DAYS * DAY_MS),
            subject,
            keyPair.public,
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(provider)
            .build(keyPair.private)
        return JcaX509CertificateConverter()
            .setProvider(provider)
            .getCertificate(builder.build(signer))
    }

    private const val DAY_MS = 86_400_000L
    private const val VALIDITY_DAYS = 3650L
}
