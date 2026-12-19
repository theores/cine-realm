package com.watchtv.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun privateIpv4(host: String): Boolean {
    val parts = host.split('.').map { part -> part.toIntOrNull()?.takeIf { it.toString() == part } ?: return false }
    return parts.size == 4 && parts.all { it in 0..255 } &&
        (parts[0] == 10 || parts[0] == 192 && parts[1] == 168 || parts[0] == 172 && parts[1] in 16..31)
}

internal fun syncAddresses(context: Context): List<String> {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val preferred = manager.allNetworks.mapNotNull { network ->
        val capabilities = manager.getNetworkCapabilities(network)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true || capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true)
            manager.getLinkProperties(network)?.interfaceName else null
    }.toSet()
    return Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }
        .sortedByDescending { it.name in preferred }.flatMap { Collections.list(it.inetAddresses) }
        .filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.filter(::privateIpv4).distinct()
}

internal class SyncPairing(val host: String, val port: Int, val token: String, val secret: ByteArray) {
    val endpoint: String get() = HttpUrl.Builder().scheme("http").host(host).port(port)
        .addPathSegment("yingjie-sync").addPathSegment(token).build().toString()
    val link: String get() = endpoint.toHttpUrlOrNull()!!.newBuilder().fragment(secret.toByteString().base64Url()).build().toString()
    companion object {
        fun parse(raw: String): SyncPairing {
            require(raw.length <= 2048) { "不是有效的映界配对二维码" }
            val url = raw.toHttpUrlOrNull() ?: error("不是有效的映界配对二维码")
            require(url.scheme == "http" && privateIpv4(url.host) && url.port in 1024..65535 &&
                url.username.isEmpty() && url.password.isEmpty() && url.query == null &&
                url.pathSegments.size == 2 && url.pathSegments[0] == "yingjie-sync") { "仅支持局域网映界配对二维码" }
            val token = url.pathSegments[1]
            val secret = url.fragment?.decodeBase64()?.toByteArray()
            require(token.decodeBase64()?.size == 16 && secret?.size == 32) { "配对密钥无效，请重新扫码" }
            return SyncPairing(url.host, url.port, token, secret!!)
        }
    }
}

internal object SyncCrypto {
    private val random = SecureRandom()
    fun random(size: Int) = ByteArray(size).also(random::nextBytes)
    fun seal(bytes: ByteArray, secret: ByteArray): ByteArray {
        val nonce = random(12)
        return nonce + cipher(Cipher.ENCRYPT_MODE, secret, nonce).doFinal(bytes)
    }
    fun open(bytes: ByteArray, secret: ByteArray): ByteArray {
        require(bytes.size in 28..SettingsTransfer.MAX_BYTES + 28) { "同步数据大小无效" }
        return cipher(Cipher.DECRYPT_MODE, secret, bytes.copyOfRange(0, 12)).doFinal(bytes, 12, bytes.size - 12)
    }
    private fun cipher(mode: Int, secret: ByteArray, nonce: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(secret, "AES"), GCMParameterSpec(128, nonce))
        updateAAD("yingjie-sync-v1".toByteArray(Charsets.UTF_8))
    }
}

internal class SyncReceiver(private val address: String, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) : NanoHTTPD(address, 0), Closeable {
    companion object { const val LIFETIME_MS = 5 * 60_000L }
    private val startedAt = now()
    private val token = SyncCrypto.random(16).toByteString().base64Url()
    private val secret = SyncCrypto.random(32)
    private val received = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val mutable = MutableStateFlow<ByteArray?>(null)
    val pending = mutable.asStateFlow()
    val pairing get() = SyncPairing(address, listeningPort, token, secret.copyOf())
    init {
        limitLanClients()
    }
    override fun serve(session: IHTTPSession): Response {
        fun reply(status: Response.Status, message: String) = newFixedLengthResponse(status, "text/plain; charset=utf-8", message).apply {
            addHeader("Cache-Control", "no-store"); closeConnection(true)
        }
        if (disposed.get() || now() - startedAt >= LIFETIME_MS) return reply(Response.Status.GONE, "配对已过期")
        if (session.uri != "/yingjie-sync/$token") return reply(Response.Status.NOT_FOUND, "不存在")
        if (session.method == Method.GET) return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8",
            """<!doctype html><html lang="zh-CN"><meta name="viewport" content="width=device-width,initial-scale=1"><title>映界设备同步</title><body style="font-family:sans-serif;padding:32px;background:#10151b;color:#fff"><h1>映界设备同步</h1><p>同一局域网内，使用已配置的映界发送设置。</p><a id="open" style="color:#7cf5c4">打开映界并确认发送</a><script>document.getElementById('open').href='yingjie://sync?pair='+encodeURIComponent(location.href);</script></body></html>""").apply {
                addHeader("Cache-Control", "no-store"); addHeader("Referrer-Policy", "no-referrer")
                addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'")
                closeConnection(true)
            }
        if (session.method != Method.POST) return reply(Response.Status.METHOD_NOT_ALLOWED, "仅支持发送同步数据")
        if (session.headers.containsKey("origin") || !MessageDigest.isEqual(token.toByteArray(), session.headers["x-sync-token"].orEmpty().toByteArray()))
            return reply(Response.Status.FORBIDDEN, "配对无效")
        if (received.get()) return reply(Response.Status.CONFLICT, "本次配对已接收数据")
        val length = session.headers["content-length"]?.toIntOrNull()
        if (length == null || length !in 28..SettingsTransfer.MAX_BYTES + 28 || session.headers.containsKey("transfer-encoding"))
            return reply(Response.Status.PAYLOAD_TOO_LARGE, "同步数据大小无效")
        return try {
            val encrypted = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val count = session.inputStream.read(encrypted, offset, length - offset)
                require(count > 0)
                offset += count
            }
            val data = SyncCrypto.open(encrypted, secret)
            SettingsTransfer.validate(data)
            if (!received.compareAndSet(false, true) || disposed.get()) reply(Response.Status.CONFLICT, "本次配对已结束") else {
                mutable.value = data
                val acknowledgement = SyncCrypto.seal(MessageDigest.getInstance("SHA-256").digest(data), secret)
                newFixedLengthResponse(Response.Status.ACCEPTED, "application/octet-stream", acknowledgement.inputStream(), acknowledgement.size.toLong()).apply {
                    addHeader("Cache-Control", "no-store"); closeConnection(true)
                }
            }
        } catch (_: Exception) { reply(Response.Status.BAD_REQUEST, "同步数据无效，请重新配对") }
    }
    override fun close() { disposed.set(true); stop(); mutable.value = null; secret.fill(0) }
}

internal object SyncSender {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    suspend fun send(pairing: SyncPairing, data: ByteArray) {
        SettingsTransfer.validate(data)
        val encrypted = SyncCrypto.seal(data, pairing.secret)
        val request = Request.Builder().url(pairing.endpoint).header("X-Sync-Token", pairing.token)
            .post(encrypted.toRequestBody("application/octet-stream".toMediaType())).build()
        suspendCancellableCoroutine<Unit> { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) { if (continuation.isActive) continuation.resumeWithException(connectionFailure(error)) }
                override fun onResponse(call: Call, response: okhttp3.Response) {
                    try {
                        response.use {
                            require(it.code == 202) { if (it.code == 410) "配对已过期，请重新扫描" else "接收设备拒绝同步，请重新配对" }
                            require(it.body?.contentLength() == 60L)
                            val bytes = it.body?.byteStream()?.use { stream ->
                                val buffer = ByteArray(60)
                                var offset = 0
                                while (offset < buffer.size) {
                                    val count = stream.read(buffer, offset, buffer.size - offset)
                                    require(count > 0)
                                    offset += count
                                }
                                require(stream.read() == -1)
                                buffer
                            } ?: error("接收确认无效")
                            require(MessageDigest.isEqual(SyncCrypto.open(bytes, pairing.secret), MessageDigest.getInstance("SHA-256").digest(data))) { "接收确认校验失败" }
                        }
                        if (continuation.isActive) continuation.resume(Unit)
                    } catch (_: Exception) { if (continuation.isActive) continuation.resumeWithException(IOException("接收确认失败，请检查接收设备或重新配对")) }
                }
            })
        }
    }
}
internal fun NanoHTTPD.limitLanClients() {
    setAsyncRunner(object : NanoHTTPD.AsyncRunner {
        private val clients = Collections.newSetFromMap(ConcurrentHashMap<NanoHTTPD.ClientHandler, Boolean>())
        private val executor = ThreadPoolExecutor(2, 2, 0L, TimeUnit.SECONDS, ArrayBlockingQueue(2),
            { action -> Thread(action, "yingjie-sync").apply { isDaemon = true } })
        override fun exec(client: NanoHTTPD.ClientHandler) {
            clients.add(client)
            try { executor.execute(client) } catch (_: java.util.concurrent.RejectedExecutionException) { clients.remove(client); client.close() }
        }
        override fun closed(client: NanoHTTPD.ClientHandler) { clients.remove(client) }
        override fun closeAll() { clients.toList().forEach { it.close() }; executor.shutdownNow() }
    })
}
