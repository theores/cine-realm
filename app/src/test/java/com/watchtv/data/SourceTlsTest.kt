package com.watchtv.data

import java.io.IOException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class SourceTlsTest {
    @Test fun streamingUsesVerifiedTrustWithoutAnAbsoluteRequestDeadline() {
        assertSame(SourceTls.client.sslSocketFactory, SourceTls.mediaClient.sslSocketFactory)
        assertSame(SourceTls.client.hostnameVerifier, SourceTls.mediaClient.hostnameVerifier)
        assertEquals(0, SourceTls.mediaClient.callTimeoutMillis)
        assertEquals(8_000, SourceTls.mediaClient.connectTimeoutMillis)
        assertEquals(8_000, SourceTls.mediaClient.readTimeoutMillis)
    }
    private fun root(name: String) = HeldCertificate.Builder().commonName(name).certificateAuthority(1).build()
    private fun leaf(root: HeldCertificate, host: String = "localhost", expired: Boolean = false): HeldCertificate {
        val builder = HeldCertificate.Builder().commonName(host).addSubjectAlternativeName(host).signedBy(root)
        if (expired) builder.validityInterval(1000, 2000)
        return builder.build()
    }
    private fun request(client: OkHttpClient, leaf: HeldCertificate, root: HeldCertificate): Int {
        val serverTls = HandshakeCertificates.Builder().apply {
            if (leaf === root) heldCertificate(leaf) else heldCertificate(leaf, root.certificate)
        }.build()
        return MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.enqueue(MockResponse().setBody("verified"))
            server.start()
            client.newCall(Request.Builder().url(server.url("/").newBuilder().host("localhost").build()).build()).execute().use { it.code }
        }
    }
    private fun rejected(action: () -> Unit) {
        try { action(); fail("必须拒绝不可信的 HTTPS 连接") } catch (_: IOException) { }
    }
    @Test fun bundledRootIsPublicSelfSignedCaAndDefaultTrustKeepsPlatformRoots() {
        val root = SourceTls.supplementalRoot
        assertTrue(root.basicConstraints >= 0)
        assertEquals(root.subjectX500Principal, root.issuerX500Principal)
        root.verify(root.publicKey)
        assertTrue(SourceTls.defaultTrustManager().acceptedIssuers.any { it.encoded.contentEquals(root.encoded) })
    }
    @Test fun addingSpecificRootEnablesItsChainWithoutLosingExistingTrust() {
        val platform = root("existing-platform-root")
        val extra = root("approved-supplemental-root")
        val original = SourceTls.newClient(SourceTls.trustManager(listOf(platform.certificate)))
        rejected { request(original, leaf(extra), extra) }
        val combined = SourceTls.newClient(SourceTls.trustManager(listOf(platform.certificate, extra.certificate)))
        assertEquals(200, request(combined, leaf(extra), extra))
        assertEquals(200, request(combined, leaf(platform), platform))
    }
    @Test fun unrelatedAndSelfSignedCertificatesAreStillRejected() {
        val approved = root("approved-root")
        val unrelated = root("unrelated-root")
        val client = SourceTls.newClient(SourceTls.trustManager(listOf(approved.certificate)))
        rejected { request(client, leaf(unrelated), unrelated) }
        val selfSigned = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        rejected { request(client, selfSigned, selfSigned) }
    }
    @Test fun expiredAndWrongHostCertificatesAreStillRejected() {
        val approved = root("approved-root")
        val client = SourceTls.newClient(SourceTls.trustManager(listOf(approved.certificate)))
        rejected { request(client, leaf(approved, expired = true), approved) }
        rejected { request(client, leaf(approved, host = "other.example"), approved) }
    }
    @Test fun missingIntermediateCannotBeAcceptedJustBecauseRootIsTrusted() {
        val approved = root("approved-root")
        val intermediate = HeldCertificate.Builder().commonName("intermediate").certificateAuthority(0).signedBy(approved).build()
        val server = leaf(intermediate)
        val manager = SourceTls.trustManager(listOf(approved.certificate))
        try { manager.checkServerTrusted(arrayOf(server.certificate), "RSA"); fail("缺少中间证书时必须拒绝") }
        catch (_: CertificateException) { }
        manager.checkServerTrusted(arrayOf<X509Certificate>(server.certificate, intermediate.certificate), "RSA")
    }
}