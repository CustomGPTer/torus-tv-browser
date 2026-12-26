// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.webkit.MimeTypeMap
import android.webkit.URLUtil

/**
 * The name and type a download is saved under. Sites often send the wrong file type, so the ending in the
 * site's own file name is kept when the type sent is only a general one, or belongs to the same family.
 */
internal object FileName {
    class Named(val name: String, val mime: String)

    private const val UNKNOWN = "application/octet-stream"
    /** Types that servers send when they don't know what a file is. */
    private val general = setOf(UNKNOWN, "binary/octet-stream", "application/x-download", "application/download", "application/force-download", "application/unknown", "application/binary", "text/plain")
    private val packed = setOf("application/zip", "application/x-zip", "application/x-zip-compressed", "application/java-archive", "application/gzip", "application/x-gzip")
    /** Files that are packed inside, so they are sometimes sent as a plain zip or gzip. */
    private val packedEndings = setOf("apk", "apks", "apkm", "xapk", "aab", "jar", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "cbz", "kmz", "xpi", "zip", "gz", "tgz", "svgz")
    /** Web pages that hand out a file: their own ending says nothing about it. */
    private val pages = setOf("php", "php3", "php5", "phtml", "asp", "aspx", "ashx", "jsp", "jspx", "do", "cgi", "pl", "cfm", "html", "htm", "xhtml")

    fun of(url: String, disposition: String?, sent: String?, letters: Int): Named {
        val type = sent?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') } ?: UNKNOWN
        val own = URLUtil.guessFileName(url, disposition, null)
        // With no ending in the site's name, Android adds .bin here and .txt for a text type.
        val named = own.removeSuffix(".bin") + ".txt" != URLUtil.guessFileName(url, disposition, "text/x-none")
        val ending = own.substringAfterLast('.', "").lowercase()
        val byEnding = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending)
        val media = { t: String? -> t != null && (t.startsWith("audio/") || t.startsWith("video/") || t == "application/ogg") }
        val keep = named && ending.isNotEmpty() && ending !in pages &&
            (type in general || type in packed && ending in packedEndings || media(type) && media(byEnding))
        if (keep) return Named(fit(clean(own), letters), byEnding ?: UNKNOWN)
        val name = fit(clean(URLUtil.guessFileName(url, disposition, type)), letters)
        if (type != UNKNOWN) return Named(name, type)
        return Named(name, MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: UNKNOWN)
    }

    private fun clean(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\p{Cc}\\p{Cf}]"), "_").ifBlank { "download" }

    /** Shortens a long name and keeps its ending. Android allows 255 bytes, and a letter can take up to four. */
    fun fit(name: String, letters: Int, bytes: Int = 200): String {
        fun size(s: String) = s.toByteArray(Charsets.UTF_8).size
        if (name.length <= letters && size(name) <= bytes) return name
        val end = Regex("(\\.tar)?\\.[A-Za-z0-9]{1,10}$").find(name)?.value.orEmpty()
        var base = name.dropLast(end.length)
        while (base.isNotEmpty() && (base.length + end.length > letters || size(base) + size(end) > bytes)) base = base.dropLast(if (base.last().isLowSurrogate()) 2 else 1)
        return base.trimEnd().ifEmpty { "download" } + end
    }
}
