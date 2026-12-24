package com.watchtv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class PosterRouteTest {
    @Test fun onlyPublicArtworkCanUseTheSite() {
        val path = "i2.wp.com/hongniuzyimage.com/cover/abc123.jpg"
        val site = "https://video.example:8443"
        val image = "https://$path"
        val request = requireNotNull(siteArtwork(site, image)).toHttpUrl()
        assertEquals(8443, request.port)
        assertEquals("/api/cine-realm/poster", request.encodedPath)
        assertEquals(path, request.queryParameter("path"))
        assertNull(siteArtwork("http://video.example", image))
        assertNull(siteArtwork(site, "$image?token=secret"))
        assertNull(siteArtwork(site, image.replace("hongniuzyimage.com", "unknown.example")))
        assertNull(siteArtwork(site, image.replace("wp.com", "wp.com.example")))
    }
}
