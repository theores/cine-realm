package com.watchtv.data

import java.io.File
import java.net.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test

class LanLoginTest {
    private var now = 0L
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
    private val login = LanLogin(ServerConfig.parse("https://media.example:666"), "alice", "test-密码")
    private fun receiver() = LanLoginReceiver("127.0.0.1",
        File("src/main/assets/remote/login.html").readBytes(),
        File("src/main/assets/remote/login.js").readBytes()) { now }.apply { start(5000, true) }

    @Test fun nativeRoundTripAndReplay() {
        receiver().use { server ->
            val ticket = server.ticket
            runBlocking {
                LanLoginSender.send(ticket, login)
                val result = withTimeout(2000) { server.receive() }
                assertEquals(login.site.origin, result.site.origin)
                assertEquals(login.user, result.user)
                assertEquals(login.password, result.password)
                assertTrue(runCatching { LanLoginSender.send(ticket, login) }.isFailure)
            }
        }
    }

    @Test fun invalidRequestsDoNotConsumeTicket() {
        receiver().use { server ->
            val t = server.ticket
            val bytes = LanEnvelope.seal(t.key, login.encode())
            fun post(body: ByteArray, origin: String) = client.newCall(Request.Builder().url(t.endpoint)
                .header("Origin", origin).header("X-Yingjie-Ticket", t.id)
                .post(body.toRequestBody("application/octet-stream".toMediaType())).build()).execute().use { it.code }
            val origin = t.endpoint.substringBefore("/yingjie-login")
            assertEquals(403, post(bytes, "https://other.example"))
            assertEquals(400, post(bytes.copyOf().apply { this[0]++ }, origin))
            assertEquals(202, post(bytes, origin))
            assertEquals(410, post(bytes, origin))
        }
    }

    @Test fun expiryAndPage() {
        receiver().use { server ->
            val request = Request.Builder().url(server.ticket.endpoint).build()
            client.newCall(request).execute().use {
                assertEquals(200, it.code)
                assertEquals("no-store", it.header("Cache-Control"))
                assertTrue(it.body!!.string().contains("login.js"))
            }
            now += LanLoginReceiver.TIMEOUT
            client.newCall(request).execute().use { assertEquals(410, it.code) }
        }
    }

    @Test fun onlyLocalTicketsAndHttpsSites() {
        val t = LanTicket("192.168.1.12", 4080, "a".repeat(22), ByteArray(32))
        assertArrayEquals(t.key, LanTicket.parse(t.qr).key)
        for (host in listOf("127.0.0.1", "example.org", "8.8.8.8", "169.254.1.1"))
            assertTrue(runCatching { LanTicket.parse(t.qr.replace(t.host, host)) }.isFailure)
        assertTrue(runCatching { LanTicket.parse(t.endpoint) }.isFailure)
        assertTrue(runCatching { LanLogin(ServerConfig.parse("http://media.example"), "a", "b") }.isFailure)
    }
}
