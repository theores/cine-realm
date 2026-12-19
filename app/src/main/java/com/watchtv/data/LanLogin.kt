package com.watchtv.data

import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Only login is accepted by this receiver. Future remote-control commands need separate tickets.
internal class LanTicket(val host: String, val port: Int, val id: String, val key: ByteArray) {
    val endpoint get() = "http://$host:$port/yingjie-login/$id"
    val qr get() = endpoint + "#" + key.toByteString().base64Url().trimEnd('=')
    companion object {
        fun parse(text: String): LanTicket {
            require(text.length <= 512)
            val url = requireNotNull(text.toHttpUrlOrNull())
            require(url.scheme == "http" && privateIpv4(url.host) && url.port in 1024..65535)
            require(url.username.isEmpty() && url.password.isEmpty() && url.query == null)
            require(url.pathSegments.size == 2 && url.pathSegments.first() == "yingjie-login")
            val id = url.pathSegments.last()
            require(id.matches(Regex("[a-zA-Z0-9_-]{22}")))
            val key = requireNotNull(url.fragment?.decodeBase64())
            require(key.size == 32)
            return LanTicket(url.host, url.port, id, key.toByteArray())
        }
    }
}

internal object LanEnvelope {
    private fun crypt(mode: Int, key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD("yingjie-lan/login/v1".toByteArray())
            doFinal(data)
        }
    }
    fun seal(key: ByteArray, bytes: ByteArray): ByteArray {
        val nonce = SyncCrypto.random(12)
        return nonce + crypt(Cipher.ENCRYPT_MODE, key, nonce, bytes)
    }
    fun open(key: ByteArray, body: ByteArray): ByteArray {
        require(body.size in 28..8192)
        return crypt(Cipher.DECRYPT_MODE, key, body.copyOf(12), body.copyOfRange(12, body.size))
    }
}

internal class LanLogin(val site: ServerConfig, val user: String, val password: String) {
    init {
        require(site.key.isBlank() && site.endpoint("login").isHttps && site.origin.length <= 512)
        require(user.isNotBlank() && user.length <= 254 && password.isNotEmpty() && password.length <= 512)
    }
    fun encode(): ByteArray = JSONObject().put("type","login").put("server",site.origin)
        .put("user",user).put("password",password).toString().toByteArray()
    companion object {
        fun decode(bytes: ByteArray): LanLogin {
            val data = JSONObject(String(bytes, Charsets.UTF_8))
            require(data.getString("type") == "login")
            return LanLogin(ServerConfig.parse(data.getString("server")), data.getString("user").trim(), data.getString("password"))
        }
    }
}

internal class LanLoginReceiver(private val address: String, private val page: ByteArray, private val script: ByteArray,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }) : NanoHTTPD(address, 0), Closeable {
    companion object { const val TIMEOUT = 180_000L }
    private val expires = now() + TIMEOUT
    private val id = SyncCrypto.random(16).toByteString().base64Url().trimEnd('=')
    private val key = SyncCrypto.random(32)
    private val used = AtomicBoolean()
    private val closed = AtomicBoolean()
    private val pending = CompletableDeferred<LanLogin>()
    val ticket get() = LanTicket(address, listeningPort, id, key.copyOf())
    init { limitLanClients() }
    suspend fun receive() = pending.await()

    override fun serve(session: IHTTPSession): Response {
        fun reply(code: Response.Status, bytes: ByteArray = ByteArray(0), type: String = "application/octet-stream") =
            newFixedLengthResponse(code, type, bytes.inputStream(), bytes.size.toLong()).apply {
                addHeader("Cache-Control","no-store")
                addHeader("Referrer-Policy","no-referrer")
                addHeader("X-Content-Type-Options","nosniff")
                addHeader("Content-Security-Policy","default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'")
                closeConnection(true)
            }
        val host = "$address:$listeningPort"
        val remote = session.remoteIpAddress
        if (session.headers["host"] != host || !(privateIpv4(remote) || remote == "127.0.0.1") ||
            session.headers["origin"]?.let { it != "http://$host" } == true) return reply(Response.Status.FORBIDDEN)
        if (closed.get() || now() >= expires || used.get()) return reply(Response.Status.GONE)
        if (session.method == Method.GET && session.uri == "/yingjie-login/login.js")
            return reply(Response.Status.OK, script, "application/javascript; charset=utf-8")
        if (session.uri != "/yingjie-login/$id") return reply(Response.Status.NOT_FOUND)
        if (session.method == Method.GET) return reply(Response.Status.OK, page, "text/html; charset=utf-8")
        if (session.method != Method.POST || session.headers["x-yingjie-ticket"] != id ||
            session.headers["content-type"] != "application/octet-stream") return reply(Response.Status.FORBIDDEN)
        val size = session.headers["content-length"]?.toIntOrNull() ?: 0
        if (size !in 29..8192 || session.headers.containsKey("transfer-encoding")) return reply(Response.Status.PAYLOAD_TOO_LARGE)
        return try {
            val wire = ByteArray(size)
            DataInputStream(session.inputStream).readFully(wire)
            val plain = LanEnvelope.open(key, wire)
            val login = try { LanLogin.decode(plain) } finally { plain.fill(0) }
            val receipt = LanEnvelope.seal(key, wire.copyOf(12))
            if (now() >= expires || closed.get() || !used.compareAndSet(false,true) || !pending.complete(login))
                reply(Response.Status.GONE)
            else reply(Response.Status.ACCEPTED, receipt)
        } catch (_: Exception) { reply(Response.Status.BAD_REQUEST) }
    }
    override fun close() {
        if (closed.compareAndSet(false,true)) {
            pending.cancel()
            stop()
            key.fill(0)
        }
    }
}

internal object LanLoginSender {
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)
        .followSslRedirects(false).retryOnConnectionFailure(false).callTimeout(8,TimeUnit.SECONDS).build()
    suspend fun send(ticket: LanTicket, login: LanLogin) = withContext(Dispatchers.IO) {
        val payload = login.encode()
        val wire = try { LanEnvelope.seal(ticket.key,payload) } finally { payload.fill(0) }
        val request = Request.Builder().url(ticket.endpoint).header("X-Yingjie-Ticket",ticket.id)
            .post(wire.toRequestBody("application/octet-stream".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            val body = requireNotNull(response.body)
            require(response.code == 202 && body.contentLength() == 40L)
            require(LanEnvelope.open(ticket.key,body.bytes()).contentEquals(wire.copyOf(12)))
        }
    }
}
