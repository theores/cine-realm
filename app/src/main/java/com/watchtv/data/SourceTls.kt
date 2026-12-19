package com.watchtv.data

import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

internal object SourceTls {
    internal val supplementalRoot: X509Certificate by lazy {
        val certificate = requireNotNull(SourceTls::class.java.getResourceAsStream("/certificates/isrg-root-x1.pem")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        require(fingerprint == "96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6")
        certificate.verify(certificate.publicKey)
        certificate
    }
    internal fun trustManager(roots: List<X509Certificate>): X509TrustManager {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            roots.forEachIndexed { index, certificate -> setCertificateEntry("root-$index", certificate) }
        }
        return TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
            .trustManagers.filterIsInstance<X509TrustManager>().single()
    }
    internal fun defaultTrustManager(): X509TrustManager {
        val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
            .trustManagers.filterIsInstance<X509TrustManager>().single()
        return if (system.acceptedIssuers.any { it.encoded.contentEquals(supplementalRoot.encoded) }) system
            else trustManager(system.acceptedIssuers.toList() + supplementalRoot)
    }
    internal fun newClient(trustManager: X509TrustManager): OkHttpClient {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        return OkHttpClient.Builder().sslSocketFactory(context.socketFactory, trustManager)
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    }
    val client: OkHttpClient by lazy { newClient(defaultTrustManager()) }
    val mediaClient: OkHttpClient by lazy {
        client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS).followRedirects(true).followSslRedirects(false).build()
    }
}