package com.watchtv.data.cast

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DlnaClientTest {
    private fun device(server: MockWebServer) = CastDevice("uuid:tv", "客厅电视", server.url("/description.xml").toString(),
        InetAddress.getByName(server.hostName).hostAddress!!, server.url("/control").toString(), "urn:schemas-upnp-org:service:AVTransport:2")
    @Test fun descriptionsRespectUrlBaseServiceVersionsAndRejectExternalControlUrls() {
        val xml = """<root xmlns="urn:schemas-upnp-org:device-1-0"><URLBase>http://192.168.1.8:9000/dlna/</URLBase><device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><friendlyName>客厅 &amp; 电视</friendlyName><UDN>uuid:living</UDN>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType><controlURL>avt</controlURL></service></serviceList></device></root>"""
        val parsed = DlnaClient.parseDevice(xml, "http://192.168.1.8:8000/root.xml", "192.168.1.8")
        assertEquals("客厅 & 电视", parsed.name)
        assertEquals("http://192.168.1.8:9000/dlna/avt", parsed.transportUrl)
        assertEquals("urn:schemas-upnp-org:service:AVTransport:2", parsed.transportType)
        assertTrue(runCatching { DlnaClient.parseDevice(xml.replace("<controlURL>avt", "<controlURL>http://outside.example/control"), parsed.location, parsed.address) }.isFailure)
        assertTrue(runCatching { castXml("<!DOCTYPE root [<!ENTITY x SYSTEM 'file:///private'>]><root>&x;</root>") }.isFailure)
    }
    @Test fun soapEscapesMediaMetadataAndDoesNotSendSubscriptionCredentials() = runBlocking {
        MockWebServer().use { server ->
            server.start(); server.enqueue(MockResponse()); server.enqueue(MockResponse())
            val target = device(server)
            val client = DlnaClient()
            val uri = "https://media.example/video.m3u8?x=1&y=2"
            val title = "片名 & <特别篇>"
            client.setMedia(target, uri, title, 120_000)
            client.play(target)
            val set = server.takeRequest()
            assertEquals("\"${target.transportType}#SetAVTransportURI\"", set.getHeader("SOAPACTION"))
            assertNull(set.getHeader("X-Provide-Key")); assertNull(set.getHeader("Authorization"))
            val outer = castXml(set.body.readUtf8())
            assertEquals(uri, outer.value("CurrentURI"))
            assertEquals(title, castXml(outer.value("CurrentURIMetaData")).value("title"))
            assertEquals("\"${target.transportType}#Play\"", server.takeRequest().getHeader("SOAPACTION"))
        }
    }
    @Test fun soapFaultsAreErrorsAndSeekFallsBackThroughReceiverCompatibleUnits() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val target = device(server)
            val client = DlnaClient()
            server.enqueue(MockResponse().setBody("<Envelope><Body><Fault><errorDescription>unsupported</errorDescription></Fault></Body></Envelope>"))
            assertTrue(runCatching { client.play(target) }.isFailure)
            server.takeRequest()
            server.enqueue(MockResponse().setResponseCode(500)); server.enqueue(MockResponse().setResponseCode(500)); server.enqueue(MockResponse())
            client.seek(target, 123_000)
            val requests = (1..3).map { castXml(server.takeRequest().body.readUtf8()) }
            assertEquals(listOf("REL_TIME", "REL_TIME", "ABS_TIME"), requests.map { it.value("Unit") })
            assertEquals("00:02:03", requests.last().value("Target"))
        }
    }
    @Test fun namespacedPositionResponseKeepsUnknownTimeUnknown() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("<s:Envelope xmlns:s='http://schemas.xmlsoap.org/soap/envelope/'><s:Body><u:GetPositionInfoResponse xmlns:u='urn:schemas-upnp-org:service:AVTransport:2'><RelTime>00:02:03.500</RelTime><TrackDuration>01:04:05</TrackDuration></u:GetPositionInfoResponse></s:Body></s:Envelope>"))
            val result = DlnaClient().position(device(server))
            assertEquals(123_500L, result.positionMs)
            assertEquals(3_845_000L, result.durationMs)
            assertNull(parseCastTime("NOT_IMPLEMENTED"))
            assertNull(parseCastTime("NaN:10:20"))
        }
    }
}
