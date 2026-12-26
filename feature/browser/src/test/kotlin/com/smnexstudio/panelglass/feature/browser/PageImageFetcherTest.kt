package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress

class PageImageFetcherTest {
    private val fetcher = PageImageFetcher(OkHttpClient(), { null }, { it == "ads.example.com" })

    @Test fun refusesAddressesThatAreNotPublicHttps() {
        for (url in listOf(
            "http://example.com/a.jpg", "https://127.0.0.1/a.jpg", "https://192.168.0.10/a.jpg", "https://10.0.0.1/a.jpg",
            "https://100.64.0.1/a.jpg", "https://[::1]/a.jpg", "https://[fd00::1]/a.jpg", "https://localhost/a.jpg",
            "https://router/a.jpg", "https://nas.local/a.jpg", "file:///etc/passwd",
        )) assertThrows(IOException::class.java, { runBlocking { fetcher.fetch(url, "https://example.com/", "ua") } }, url)
    }

    @Test fun refusesBlockedHosts() {
        assertThrows(BlockedImage::class.java) { runBlocking { fetcher.fetch("https://ads.example.com/a.jpg", "https://example.com/", "ua") } }
    }

    @Test fun publicAddresses() {
        assertTrue(PageImageFetcher.isPublic(InetAddress.getByName("93.184.216.34")))
        assertFalse(PageImageFetcher.isPublic(InetAddress.getByName("169.254.1.1")))
        assertFalse(PageImageFetcher.isPublic(InetAddress.getByName("0.1.2.3")))
    }

    @Test fun refererIsTheOriginAcrossHosts() {
        val page = "https://site.example/series/ch-1?x=1#p".toHttpUrl()
        assertEquals("https://site.example/", PageImageFetcher.referer(page, "https://cdn.example/1.jpg".toHttpUrl()))
        assertEquals("https://site.example/series/ch-1?x=1", PageImageFetcher.referer(page, "https://site.example/1.jpg".toHttpUrl()))
    }
}
