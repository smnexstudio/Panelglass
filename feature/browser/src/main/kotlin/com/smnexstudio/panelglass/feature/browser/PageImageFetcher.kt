package com.smnexstudio.panelglass.feature.browser

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The address is on the ad block lists. */
class BlockedImage : IOException("Blocked address")

/**
 * Downloads one page image of the site being read, into memory. The address comes from the page, so it is not
 * trusted: https only, never an address inside the phone or the local network (checked on every redirect and on the
 * resolved addresses), the ad block lists apply, and the size is capped.
 */
class PageImageFetcher(
    base: OkHttpClient,
    private val cookies: (String) -> String?,
    private val blocked: (String) -> Boolean,
    private val dns: Dns = Dns.SYSTEM,
) {
    private val client = base.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(90, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = dns.lookup(hostname)
                if (all.any { !isPublic(it) }) throw UnknownHostException("Not a public address")
                return all
            }
        })
        .build()

    suspend fun fetch(url: String, pageUrl: String, userAgent: String): ByteArray {
        var target = checked(url.toHttpUrlOrNull())
        val page = pageUrl.toHttpUrlOrNull()
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder().url(target)
                .header("User-Agent", userAgent)
                .header("Accept", "image/avif,image/webp,image/png,image/jpeg,image/*;q=0.8")
            if (page != null) request.header("Referer", referer(page, target))
            cookies(target.toString())?.let { c -> request.header("Cookie", c) }
            val result = client.newCall(request.build()).read()
            when (result) {
                is Result.Body -> return result.bytes
                is Result.Redirect -> target = checked(target.resolve(result.location))
            }
        }
        throw IOException("Too many redirects")
    }

    private fun checked(url: HttpUrl?): HttpUrl {
        if (url == null || !url.isHttps) throw IOException("Not an https address")
        val host = url.host
        val literal = host.contains(':') || host.all { it.isDigit() || it == '.' }
        if (literal && !isPublic(InetAddress.getByName(host))) throw IOException("Not a public address")
        if (!literal && (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") || !host.contains('.'))) {
            throw IOException("Not a public address")
        }
        if (blocked(host)) throw BlockedImage()
        return url
    }

    private sealed interface Result {
        class Body(val bytes: ByteArray) : Result
        class Redirect(val location: String) : Result
    }

    private suspend fun Call.read(): Result = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use { parse(it) }
                    if (cont.isActive) cont.resume(result)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        })
    }

    private fun parse(response: Response): Result {
        if (response.code in 300..399) return Result.Redirect(response.header("Location") ?: throw IOException("HTTP ${response.code}"))
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        val body = response.body ?: throw IOException("Empty reply")
        val type = body.contentType()?.toString().orEmpty().lowercase()
        if (type.startsWith("text/") || type.contains("json") || type.contains("xml")) throw IOException("Not an image")
        if (body.contentLength() > MAX_BYTES) throw IOException("Image too large")
        val out = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_BYTES) throw IOException("Image too large")
            }
        }
        return Result.Body(out.toByteArray())
    }

    companion object {
        const val MAX_BYTES = 30L * 1024 * 1024
        private const val MAX_REDIRECTS = 5

        /** As a browser sends it: the whole page address on the same origin, else the origin alone. */
        fun referer(page: HttpUrl, target: HttpUrl): String =
            if (page.host == target.host && page.port == target.port) page.newBuilder().fragment(null).build().toString()
            else page.newBuilder().encodedPath("/").query(null).fragment(null).username("").password("").build().toString()

        fun isPublic(a: InetAddress): Boolean {
            if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            val b = a.address
            if (a is Inet6Address) return (b[0].toInt() and 0xFE) != 0xFC // unique local fc00::/7
            val first = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            // 0.0.0.0/8 and the carrier-grade NAT range 100.64.0.0/10.
            return first != 0 && !(first == 100 && second in 64..127)
        }
    }
}
