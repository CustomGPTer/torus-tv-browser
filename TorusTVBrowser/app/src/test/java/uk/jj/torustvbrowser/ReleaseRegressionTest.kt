// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import java.io.ByteArrayOutputStream
import java.net.CookieManager
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseRegressionTest {
    @Test
    fun savedExpandedSearchKeepsItsEntireAddress() {
        val query = "é".repeat(1450)
        val address = requireNotNull(SearchEngine.DUCK.addressFor(query))
        assertTrue(address.length > MAX_ADDRESS_INPUT)
        assertEquals(address, Address.webEntry(address))
        assertNull(Address.webEntry("a".repeat(MAX_WEB_URL + 1)))
    }

    @Test
    fun invalidHostnameStaysLocalAndSearchOperatorsStillWork() {
        assertTrue(Address.interpret("bad_host.example") is Destination.Unsupported)
        assertTrue(Address.interpret("example..com") is Destination.Unsupported)
        assertEquals(Destination.Web("https://xn--bcher-kva.de/"), Address.interpret("bücher.de"))
        assertEquals(Destination.Search("site:example.com handbook"), Address.interpret("site:example.com handbook"))
    }

    @Test
    fun sameResponseUsesKnownLengthWhenServerOmitsIt() = withServer { origin ->
        assertEquals("part", load(origin, "/chunked", 4))
        assertThrows(IllegalStateException::class.java) { load(origin, "/chunked", 8) }
        assertEquals("part", load(origin, "/chunked", -1))
    }

    @Test
    fun redirectsUseFinalRepresentationAndPartialHttpResponsesFail() = withServer { origin ->
        assertEquals("part", load(origin, "/redirect", 8))
        assertThrows(IllegalStateException::class.java) { load(origin, "/partial", 8) }
    }

    @Test
    fun redirectDownloadUsesFreshSameOriginCookiesWithTheirPathScope() = withServer { origin ->
        assertEquals("new=yes", load(origin, "/cookie-start", -1))
        assertEquals("", load(origin, "/cookie-off-path", -1))
    }

    @Test
    fun redirectCannotReuseHttpConsentAcrossPorts() = withServer { destination ->
        withServer(destination = destination) { origin ->
            val result = assertThrows(IllegalStateException::class.java) { load(origin, "/other-port", -1) }
            assertEquals("Download redirected to an unsecured address.", result.message)
        }
    }

    @Test
    fun cookiesAreSelectedForEachHopAndSameNameValuesKeepTheirOrder() {
        val sent = ConcurrentHashMap<String, String>()
        val lookedUp = mutableListOf<String>()
        withServer(observed = sent) { origin ->
            val result = load(origin, "/account/download", -1, DownloadCookies({ url ->
                lookedUp += url
                if (url == "$origin/account/download") "sample=scoped; sample=general; pathOnly=marker"
                else "sample=general"
            }, { _, _ -> error("This redirect did not issue a cookie") }))
            assertEquals("sample=general", result)
            assertEquals("sample=scoped; sample=general; pathOnly=marker", sent["/account/download"])
            assertEquals("sample=general", sent["/outside"])
            assertEquals(listOf("$origin/account/download", "$origin/outside"), lookedUp)
        }
    }

    @Test
    fun redirectCookiePathRequiresADirectoryBoundary() = withServer { origin ->
        assertEquals("", load(origin, "/cookie-path-sibling", -1))
    }

    @Test
    fun rotatingCookieReplacesOnlyItsOwnScopeBeforeTheNextHop() {
        val sent = ConcurrentHashMap<String, String>()
        withServer(observed = sent) { origin ->
            val jar = CookieManager()
            val binding = DownloadCookies({ url ->
                val uri = URI(url)
                jar.cookieStore.get(uri).filter {
                    val path = it.path ?: "/"
                    uri.path == path || uri.path.startsWith(path.trimEnd('/') + "/")
                }.sortedByDescending { it.path.length }.joinToString("; ") { "${it.name}=${it.value}" }
            }, { url, field -> jar.put(URI(url), mapOf("Set-Cookie" to listOf(field))) })
            binding.receive("$origin/member/start", "session=general; Path=/")
            binding.receive("$origin/member/start", "session=stale; Path=/member")
            load(origin, "/member/start", -1, binding)
            assertEquals("session=stale; session=general", sent["/member/start"])
            assertEquals("session=fresh; session=general", sent["/member/file"])
            assertEquals("session=general", binding.read("$origin/outside"))
        }
    }

    @Test
    fun bookmarkPlanReportsOverflowWithoutChangingSavedFavourites() {
        val existing = (1 until BookmarkFile.MAX_ENTRIES).map { Favourite("Link $it", "https://example.com/$it", "") }
        val first = Favourite("First", "https://example.net/", "")
        val second = Favourite("Second", "https://example.org/", "")
        val plan = BookmarkFile.Import(listOf(existing.first(), first, second), unretained = 3).plan(existing)
        assertEquals(listOf(first), plan.additions)
        assertEquals(4, plan.skipped)
    }

    private fun load(origin: String, path: String, length: Long, cookies: DownloadCookies? = null): String {
        val output = ByteArrayOutputStream()
        Transfers.download(DownloadRequest(origin + path, "fixture.txt", "text/plain", "Torus",
            cookies, length, origin)) { output }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun withServer(
        destination: String = "",
        observed: MutableMap<String, String>? = null,
        test: (String) -> Unit
    ) {
        val server = ServerSocket()
        server.bind(InetSocketAddress("127.0.0.1", 0))
        val worker = thread(isDaemon = true) {
            try {
                while (!server.isClosed) server.accept().use { socket ->
                    socket.soTimeout = 2_000
                    val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val path = input.readLine().orEmpty().split(' ').getOrElse(1) { "" }
                    val headers = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    observed?.put(path, headers["cookie"].orEmpty())
                    val response = when (path) {
                        "/chunked" -> "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n4\r\npart\r\n0\r\n\r\n"
                        "/redirect" -> "HTTP/1.1 302 Found\r\nLocation: /chunked\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/cookie-start", "/cookie-off-path", "/cookie-path-sibling" -> {
                            val next = when (path) {
                                "/cookie-start" -> "/accepted/read"
                                "/cookie-path-sibling" -> "/accepted-other/read"
                                else -> "/outside"
                            }
                            "HTTP/1.1 302 Found\r\nLocation: $next\r\nSet-Cookie: new=yes; Path=/accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        }
                        "/other-port" -> "HTTP/1.1 302 Found\r\nLocation: $destination/outside\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/account/download" -> "HTTP/1.1 302 Found\r\nLocation: /outside\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/member/start" -> "HTTP/1.1 302 Found\r\nLocation: /member/file\r\nSet-Cookie: session=fresh; Path=/member\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        "/accepted/read", "/accepted-other/read", "/outside", "/member/file" -> {
                            val actual = headers["cookie"].orEmpty()
                            val body = actual.split("; ").sortedDescending().joinToString("; ")
                            "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                        }
                        "/partial" -> "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-3/8\r\nContent-Length: 4\r\nConnection: close\r\n\r\npart"
                        else -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    }
                    socket.getOutputStream().use { it.write(response.toByteArray(Charsets.US_ASCII)) }
                }
            } catch (error: SocketException) {
                if (!server.isClosed) throw error
            }
        }
        try {
            test("http://127.0.0.1:${server.localPort}")
        } finally {
            server.close()
            worker.join(2_000)
        }
    }
}
