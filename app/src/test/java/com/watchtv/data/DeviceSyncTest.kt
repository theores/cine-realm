package com.watchtv.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21, 28, 35])
class DeviceSyncTest {
    private fun data() = JSONObject().put("app", "com.watchtv").put("version", 1).put("settings", JSONObject())
        .put("liveSources", JSONArray()).toString().toByteArray()
    @Test fun pairingRejectsExternalAddressesAndCryptoRejectsTampering() {
        val pair = SyncPairing("192.168.1.2", 34567, SyncCrypto.random(16).let { okio.ByteString.of(*it).base64Url() }, SyncCrypto.random(32))
        assertEquals(pair.endpoint, SyncPairing.parse(pair.link).endpoint)
        for (host in listOf("example.com", "127.0.0.1", "8.8.8.8", "169.254.1.1"))
            assertTrue(runCatching { SyncPairing.parse(pair.link.replace("192.168.1.2", host)) }.isFailure)
        val encrypted = SyncCrypto.seal(data(), pair.secret)
        assertArrayEquals(data(), SyncCrypto.open(encrypted, pair.secret))
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertTrue(runCatching { SyncCrypto.open(encrypted, pair.secret) }.isFailure)
    }
    @Test fun receiverRequiresTokenAcceptsOnceAndClosesItsPort() = runBlocking {
        val receiver = SyncReceiver("127.0.0.1")
        receiver.start(3000, true)
        val pair = receiver.pairing
        val client = OkHttpClient()
        fun upload(token: String): Int = client.newCall(Request.Builder().url(pair.endpoint).header("X-Sync-Token", token)
            .post(SyncCrypto.seal(data(), pair.secret).toRequestBody()).build()).execute().use { it.code }
        try {
            assertEquals(403, upload("wrong"))
            assertNull(receiver.pending.value)
            SyncSender.send(pair, data())
            assertArrayEquals(data(), receiver.pending.value)
            assertEquals(409, upload(pair.token))
        } finally { receiver.close() }
        assertNull(receiver.pending.value)
        assertTrue(runCatching { client.newCall(Request.Builder().url(pair.endpoint).build()).execute() }.isFailure)
    }
    @Test fun expirationAndOversizedBodiesCannotSetPendingData() {
        var now = 0L
        val receiver = SyncReceiver("127.0.0.1") { now }
        receiver.start(3000, true)
        val pair = receiver.pairing
        try {
            now = SyncReceiver.LIFETIME_MS
            OkHttpClient().newCall(Request.Builder().url(pair.endpoint).header("X-Sync-Token", pair.token)
                .post(ByteArray(28).toRequestBody()).build()).execute().use { assertEquals(410, it.code) }
            assertNull(receiver.pending.value)
        } finally { receiver.close() }
    }
    @Test fun fragmentedAcknowledgementStillCompletesAndOversizedBodyIsRejected() = runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.start()
        try {
            val pair = SyncPairing("127.0.0.1", server.port, SyncCrypto.random(16).let { okio.ByteString.of(*it).base64Url() }, SyncCrypto.random(32))
            val acknowledgement = SyncCrypto.seal(java.security.MessageDigest.getInstance("SHA-256").digest(data()), pair.secret)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(202).setBody(okio.Buffer().write(acknowledgement))
                .throttleBody(7, 1, java.util.concurrent.TimeUnit.MILLISECONDS))
            SyncSender.send(pair, data())
            assertNotNull(server.takeRequest().getHeader("X-Sync-Token"))
        } finally { server.shutdown() }
        val receiver = SyncReceiver("127.0.0.1")
        receiver.start(3000, true)
        try {
            val pair = receiver.pairing
            java.net.Socket("127.0.0.1", pair.port).use { socket ->
                socket.soTimeout = 3000
                socket.getOutputStream().apply {
                    write(("POST /yingjie-sync/${pair.token} HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Sync-Token: ${pair.token}\r\n" +
                        "Content-Length: ${SettingsTransfer.MAX_BYTES + 29}\r\n\r\n").toByteArray())
                    flush()
                }
                assertTrue(socket.getInputStream().bufferedReader().readLine().contains("413"))
            }
            assertNull(receiver.pending.value)
        } finally { receiver.close() }
    }
}