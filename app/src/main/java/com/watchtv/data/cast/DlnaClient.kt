package com.watchtv.data.cast

import android.content.Context
import android.net.wifi.WifiManager
import com.watchtv.data.LimitedInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.IOException
import java.io.StringReader
import java.net.*
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CastDevice(val id: String, val name: String, val location: String, val address: String,
    val transportUrl: String, val transportType: String, val renderingUrl: String = "", val renderingType: String = "", val manufacturer: String = "")
internal class CastSoapFault(val code: Int?, message: String) : IOException(message)

data class CastPosition(val positionMs: Long?, val durationMs: Long?, val trackUri: String = "")

internal data class CastXml(val name: String, var text: String = "", val children: MutableList<CastXml> = mutableListOf()) {
    fun all(tag: String): List<CastXml> = children.flatMap { (if (it.name == tag) listOf(it) else emptyList()) + it.all(tag) }
    fun value(tag: String) = all(tag).firstOrNull()?.text?.trim().orEmpty()
}

internal fun castXml(value: String): CastXml {
    require(value.length <= 1024 * 1024) { "设备响应过大" }
    val parser = XmlPullParserFactory.newInstance().newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    parser.setFeature("http://xmlpull.org/v1/doc/features.html#process-docdecl", false)
    parser.setInput(StringReader(value))
    val root = CastXml("root")
    val stack = mutableListOf(root)
    var count = 0
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        require(event != XmlPullParser.DOCDECL) { "不接受设备 DTD 声明" }
        when (event) {
            XmlPullParser.START_TAG -> {
                require(++count <= 10_000 && stack.size < 32) { "设备响应结构过大" }
                val node = CastXml(parser.name)
                stack.last().children += node; stack += node
            }
            XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                val node = stack.last(); node.text += parser.text.orEmpty()
                require(node.text.length <= 128 * 1024) { "设备响应字段过大" }
            }
            XmlPullParser.END_TAG -> if (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
        event = parser.nextToken()
    }
    return root
}

internal fun xmlEscape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")
internal fun castTime(ms: Long, padded: Boolean = true): String {
    val seconds = ms.coerceIn(0, 100L * 24 * 3_600_000) / 1000
    return String.format(Locale.US, if (padded) "%02d:%02d:%02d" else "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}
internal fun parseCastTime(value: String): Long? {
    val parts = value.trim().split(':').map { it.toDoubleOrNull() ?: return null }
    if (parts.size !in 2..3 || parts.any { !it.isFinite() || it < 0 } || parts.last() >= 60 || parts[parts.lastIndex - 1] >= 60) return null
    val seconds = if (parts.size == 3) parts[0] * 3600 + parts[1] * 60 + parts[2] else parts[0] * 60 + parts[1]
    return (seconds * 1000).toLong().takeIf { it <= 100L * 24 * 3_600_000 }
}

class DlnaClient(private val context: Context? = null, private val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(4, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).proxy(Proxy.NO_PROXY).build()) {
    private val scanningSocket = AtomicReference<MulticastSocket?>()
    private val boundClients = ConcurrentHashMap<String, OkHttpClient>()
    fun cancelDiscovery() { scanningSocket.getAndSet(null)?.close() }

    suspend fun discover(onUpdate: (List<CastDevice>) -> Unit = {}): List<CastDevice> = withContext(Dispatchers.IO) {
        coroutineScope {
            val devices = ConcurrentHashMap<String, CastDevice>()
            val seen = mutableSetOf<String>()
            val jobs = mutableListOf<Job>()
            val limit = Semaphore(3)
            val lock = (context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.createMulticastLock("watchtv-dlna").apply { this?.setReferenceCounted(false) }
            val socket = MulticastSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(0)); soTimeout = 250; timeToLive = 2 }
            scanningSocket.getAndSet(socket)?.close()
            try {
                runCatching { lock?.acquire() }
                val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces()).filter {
                    it.isUp && !it.isLoopback && !it.isPointToPoint && Collections.list(it.inetAddresses).any { address -> address is Inet4Address }
                }.take(4)
                fun search() {
                    for (network in interfaces.ifEmpty { listOf(null) }) {
                        if (network != null) runCatching { socket.networkInterface = network }
                        for (target in listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1")) {
                            val bytes = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n".toByteArray()
                            runCatching { socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName("239.255.255.250"), 1900)) }
                        }
                    }
                }
                search()
                val start = System.nanoTime()
                var repeated = false
                while ((System.nanoTime() - start) / 1_000_000 < 4500) {
                    ensureActive()
                    if (!repeated && (System.nanoTime() - start) / 1_000_000 > 1200) { search(); repeated = true }
                    val packet = DatagramPacket(ByteArray(8192), 8192)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    catch (closed: SocketException) { ensureActive(); break }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val headers = text.lineSequence().drop(1).mapNotNull { line ->
                        val at = line.indexOf(':'); if (at <= 0) null else line.take(at).trim().uppercase(Locale.ROOT) to line.substring(at + 1).trim()
                    }.toMap()
                    val location = headers["LOCATION"]?.takeIf { it.length <= 2048 } ?: continue
                    if (seen.size >= 32 || !seen.add(location)) continue
                    val address = packet.address.hostAddress ?: continue
                    jobs += launch {
                        limit.withPermit {
                            try {
                                val response = request(location, address)
                                val device = parseDevice(response, location, address, headers["USN"].orEmpty())
                                devices[device.id] = device
                                onUpdate(devices.values.sortedBy { it.name })
                            } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { }
                        }
                    }
                }
                withTimeoutOrNull(1500) { jobs.joinAll() }
                jobs.forEach { it.cancel() }
                jobs.joinAll()
                devices.values.sortedBy { it.name }
            } finally {
                socket.close(); scanningSocket.compareAndSet(socket, null)
                runCatching { if (lock?.isHeld == true) lock.release() }
            }
        }
    }

    suspend fun setMedia(device: CastDevice, mediaUrl: String, title: String, durationMs: Long = 0) {
        val media = mediaUrl.toHttpUrlOrNull() ?: throw IOException("只支持投屏 HTTP/HTTPS 媒体地址")
        require(media.username.isBlank() && media.password.isBlank()) { "不发送带账号密码的媒体地址" }
        require(media.toString().length <= 16 * 1024) { "媒体地址过长" }
        val duration = if (durationMs > 0) " duration=\"${castTime(durationMs)}\"" else ""
        val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${xmlEscape(title.take(256))}</dc:title><upnp:class>object.item.videoItem</upnp:class><res protocolInfo=\"http-get:*:*:*\"$duration>${xmlEscape(media.toString())}</res></item></DIDL-Lite>"
        soap(device, "SetAVTransportURI", "<CurrentURI>${xmlEscape(media.toString())}</CurrentURI><CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>")
    }
    suspend fun play(device: CastDevice) { soap(device, "Play", "<Speed>1</Speed>") }
    suspend fun pause(device: CastDevice) { soap(device, "Pause") }
    suspend fun stop(device: CastDevice) { soap(device, "Stop") }
    suspend fun transport(device: CastDevice) = soap(device, "GetTransportInfo").value("CurrentTransportState").uppercase(Locale.ROOT)
    suspend fun position(device: CastDevice): CastPosition {
        val response = soap(device, "GetPositionInfo")
        return CastPosition(parseCastTime(response.value("RelTime")), parseCastTime(response.value("TrackDuration")),
            response.value("TrackURI"))
    }
    internal suspend fun currentUri(device: CastDevice) = soap(device, "GetMediaInfo").value("CurrentURI")
    suspend fun seek(device: CastDevice, positionMs: Long) {
        var last: Exception? = null
        for ((unit, padded) in listOf("REL_TIME" to true, "REL_TIME" to false, "ABS_TIME" to true)) {
            try { soap(device, "Seek", "<Unit>$unit</Unit><Target>${castTime(positionMs, padded)}</Target>"); return }
            catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) { last = error }
        }
        throw IOException("设备不支持进度调整", last)
    }
    suspend fun volume(device: CastDevice): Int? = if (device.renderingUrl.isBlank()) null else
        soap(device, "GetVolume", "<Channel>Master</Channel>", true).value("CurrentVolume").toIntOrNull()?.coerceIn(0, 100)
    suspend fun setVolume(device: CastDevice, volume: Int) { soap(device, "SetVolume", "<Channel>Master</Channel><DesiredVolume>${volume.coerceIn(0, 100)}</DesiredVolume>", true) }

    private suspend fun soap(device: CastDevice, action: String, fields: String = "", rendering: Boolean = false): CastXml {
        val type = if (rendering) device.renderingType else device.transportType
        val endpoint = if (rendering) device.renderingUrl else device.transportUrl
        require(type.matches(Regex("urn:schemas-upnp-org:service:(AVTransport|RenderingControl):[0-9]+"))) { "不支持的投屏服务" }
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$type\"><InstanceID>0</InstanceID>$fields</u:$action></s:Body></s:Envelope>"
        val response = request(endpoint, device.address, body, "\"$type#$action\"")
        if (response.isBlank() || response.trim() == "OK") return CastXml("root")
        return withContext(Dispatchers.Default) {
            try { castXml(response) }
            catch (e: Exception) { throw IOException("无法解析电视回执", e) }
        }
    }

    private suspend fun request(endpoint: String, address: String, body: String? = null, action: String? = null): String {
        val url = endpoint.toHttpUrlOrNull() ?: throw IOException("投屏设备地址无效")
        val peer = withContext(Dispatchers.IO) { InetAddress.getByName(address) }
        val valid = withContext(Dispatchers.IO) { InetAddress.getAllByName(url.host).any { it.hostAddress == peer.hostAddress } }
        require(valid && url.username.isBlank() && url.password.isBlank()) { "投屏服务不属于所选设备" }
        if (boundClients.size > 64) boundClients.clear()
        val bound = boundClients.getOrPut("${url.host}|${peer.hostAddress}") {
            http.newBuilder().followRedirects(false).followSslRedirects(false).proxy(Proxy.NO_PROXY)
                .dns(object : Dns { override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname == url.host) listOf(peer) else throw UnknownHostException("不允许跨设备请求") }).build()
        }
        val request = Request.Builder().url(url).header("User-Agent", "CineRealm-DLNA/${com.watchtv.BuildConfig.VERSION_NAME}")
            .apply { if (body != null) { post(body.toRequestBody("text/xml; charset=utf-8".toMediaType())); header("SOAPACTION", action.orEmpty()) } }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = bound.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(IOException("无法连接投屏设备", e)) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val source = it.body ?: throw IOException("设备响应为空")
                            val text = LimitedInputStream(source.byteStream(), 1024 * 1024).use { stream -> String(stream.readBytes(), Charsets.UTF_8) }
                            val parsed = if (body != null && text.trimStart().startsWith("<")) runCatching { castXml(text) }.getOrNull() else null
                            if (parsed != null && parsed.all("Fault").isNotEmpty()) {
                                throw CastSoapFault(parsed.value("errorCode").toIntOrNull(), parsed.value("errorDescription").take(120))
                            }
                            if (!it.isSuccessful) throw IOException("设备拒绝投屏指令（HTTP " + it.code + "）")
                            text
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (error: Exception) { if (continuation.isActive) continuation.resumeWithException(error) }
                }
            })
        }
    }

    companion object {
        fun parseDevice(xml: String, location: String, address: String, usn: String = ""): CastDevice {
            val root = castXml(xml)
            val origin = location.toHttpUrlOrNull() ?: throw IOException("无效设备描述地址")
            val base = root.value("URLBase").takeIf(String::isNotBlank)?.toHttpUrlOrNull() ?: origin
            fun endpoint(raw: String): String {
                require(raw.isNotBlank()) { "设备缺少控制地址" }
                val result = base.resolve(raw) ?: throw IOException("设备控制地址无效")
                require(result.host == origin.host && result.username.isBlank() && result.password.isBlank()) { "设备描述包含外部控制地址" }
                return result.toString()
            }
            val renderer = root.all("device").firstOrNull { device -> device.children.firstOrNull { it.name == "deviceType" }?.text?.contains(":MediaRenderer:") == true }
                ?: throw IOException("不是 DLNA 播放设备")
            val services = renderer.children.firstOrNull { it.name == "serviceList" }?.children.orEmpty()
            val transport = services.firstOrNull { it.value("serviceType").matches(Regex("urn:schemas-upnp-org:service:AVTransport:[0-9]+")) }
                ?: throw IOException("设备没有播放控制服务")
            val rendering = services.firstOrNull { it.value("serviceType").matches(Regex("urn:schemas-upnp-org:service:RenderingControl:[0-9]+")) }
            return CastDevice(renderer.value("UDN").ifBlank { usn.substringBefore("::").ifBlank { location } }, renderer.value("friendlyName").ifBlank { "电视/盒子" }.take(128),
                location, address, endpoint(transport.value("controlURL")), transport.value("serviceType"),
                rendering?.value("controlURL")?.takeIf(String::isNotBlank)?.let(::endpoint).orEmpty(), rendering?.value("serviceType").orEmpty(), renderer.value("manufacturer").take(128))
        }
    }
}
