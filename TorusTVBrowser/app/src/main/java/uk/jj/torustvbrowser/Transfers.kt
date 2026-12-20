// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.CookieManager
import java.net.CookiePolicy
import java.net.HttpURLConnection
import java.net.URI

internal data class DownloadRequest(
    val url: String, val name: String, val mime: String,
    val userAgent: String, val cookies: DownloadCookies?, val length: Long,
    val approvedHttpOrigin: String?
)

internal data class DownloadCookies(val read: (String) -> String?, val receive: (String, String) -> Unit)

internal object Transfers {
    fun qr(url: String, size: Int): Bitmap {
        val grid = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4))
        val pixels = IntArray(grid.width * grid.height) { index ->
            if (grid[index % grid.width, index / grid.width]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, grid.width, grid.height, Bitmap.Config.ARGB_8888)
    }

    fun download(request: DownloadRequest, resolver: ContentResolver, target: Uri) =
        download(request) { resolver.openOutputStream(target, "wt") ?: error("The selected location could not be opened.") }

    private fun redirectCookieFields(manager: CookieManager, uri: URI): List<String> {
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        return manager.cookieStore.get(uri)
            .filter { cookie ->
                val scope = cookie.path ?: "/"
                val sameDirectory = path == scope ||
                    path.startsWith(if (scope.endsWith('/')) scope else "$scope/")
                sameDirectory && (!cookie.secure || uri.scheme == "https")
            }
            .sortedByDescending { it.path?.length ?: 0 }
            .map { "${it.name}=${it.value}" }
    }

    fun download(request: DownloadRequest, openOutput: () -> OutputStream) {
        val origin = Address.origin(request.url) ?: error("This download needs a valid web address.")
        val responseCookies = CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER)
        var url = request.url
        repeat(8) {
            val currentOrigin = Address.origin(url)
            if (url.startsWith("http://") && (currentOrigin != request.approvedHttpOrigin || currentOrigin != origin)) {
                error("Download redirected to an unsecured address.")
            }
            val hop = URI(url)
            val connection = hop.toURL().openConnection() as HttpURLConnection
            try {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Download cancelled.")
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 25_000
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", request.userAgent)
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (currentOrigin == origin) {
                    // One store selects cookies for the exact URL and handles replacements by scope.
                    val header = if (request.cookies != null) request.cookies.read(url)
                        else redirectCookieFields(responseCookies, hop).joinToString("; ")
                    if (!header.isNullOrEmpty()) connection.setRequestProperty("Cookie", header)
                }
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val raw = connection.getHeaderField("Location") ?: error("The download redirect had no destination.")
                    val next = Address.redirect(url, raw) ?: error("The download redirect was invalid.")
                    if (currentOrigin == origin && Address.origin(next) == origin) {
                        val bound = request.cookies
                        if (bound == null) responseCookies.put(hop, connection.headerFields)
                        else {
                            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Download cancelled.")
                            var field = 1
                            while (true) {
                                val key = connection.getHeaderFieldKey(field) ?: break
                                if (key.equals("Set-Cookie", true)) {
                                    connection.getHeaderField(field)?.let { bound.receive(url, it) }
                                }
                                field++
                            }
                        }
                    }
                    url = next
                    return@repeat
                }
                if (status == HttpURLConnection.HTTP_PARTIAL || connection.getHeaderField("Content-Range") != null) {
                    error("The server sent only part of the file. Try downloading it again from the page.")
                }
                if (status !in 200..299 || status == HttpURLConnection.HTTP_NO_CONTENT || status == 205) {
                    error("The server did not return a complete file (HTTP $status).")
                }
                val encoding = connection.contentEncoding
                if (encoding != null && !encoding.equals("identity", true)) {
                    error("The server returned an unsupported download encoding.")
                }
                connection.inputStream.use { input ->
                    openOutput().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var count = 0L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedIOException("Download cancelled.")
                            val length = input.read(buffer)
                            if (length < 0) break
                            output.write(buffer, 0, length)
                            count += length
                        }
                        val wireLength = connection.contentLengthLong
                        // A redirect may resolve to a different representation. The initial
                        // length is only a fallback for the same validated request URL.
                        val expected = if (wireLength >= 0) wireLength
                            else if (url == request.url) request.length else -1
                        if (expected >= 0 && count != expected) {
                            error("The download ended before the full file arrived.")
                        }
                    }
                }
                return
            } finally {
                connection.disconnect()
            }
        }
        error("The site issued too many download redirects.")
    }
}
