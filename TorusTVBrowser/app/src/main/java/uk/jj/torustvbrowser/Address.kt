// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.icu.text.IDNA
import java.net.URI
import java.net.URLEncoder
import java.time.Duration

internal const val TORUS_ORIGIN = "https://torusapps.com"
internal const val HOME_SITE = "$TORUS_ORIGIN/"
internal const val PRODUCT_SITE = "${HOME_SITE}torus-tv-browser/"
internal const val CONTACT = "mailto:hello@torusapps.com"
internal const val BRAND_NAME = "Torus TV Browser"
internal const val SITE_PRIVACY = "${PRODUCT_SITE}privacy/"
internal const val SITE_UPDATES = "${HOME_SITE}updates/"
internal const val SITE_APPS = "${HOME_SITE}apps/"
internal const val SITE_PRIVACY_GENERAL = "${HOME_SITE}privacy/"
internal const val MAX_ADDRESS_INPUT = 4096
internal const val MAX_WEB_URL = 16384
internal val HISTORY_AGE = Duration.ofDays(30).toMillis()

internal enum class SearchEngine(val label: String, val address: String) {
    DUCK("DuckDuckGo", "https://duckduckgo.com/?q="),
    BRAVE("Brave Search", "https://search.brave.com/search?q="),
    GOOGLE("Google", "https://www.google.com/search?q="),
    BING("Bing", "https://www.bing.com/search?q=");

    fun url(query: String) = address + URLEncoder.encode(query, Charsets.UTF_8.name())

    fun addressFor(query: String): String? = Address.validated(url(query))
}

internal sealed interface Destination {
    data class Web(val url: String) : Destination
    data class Search(val query: String) : Destination
    data class Unsupported(val reason: String) : Destination
}

internal object Address {
    private val explicitScheme = Regex("^[a-z][a-z0-9+.-]*:", RegexOption.IGNORE_CASE)
    private val localAddress = Regex("^(?:localhost|\\[[0-9a-fA-F:.%]+]|[a-zA-Z0-9][a-zA-Z0-9.-]*)(?::[0-9]+)?(?:[/?#].*)?$")
    private val illegalCharacters = Regex("[\\p{Cc}\\p{Cf}\\\\]")
    private val disallowedSchemes = setOf("http", "https", "javascript", "data", "blob", "file", "content",
        "intent", "about", "view-source", "chrome", "mailto", "tel", "geo", "ftp", "sftp")
    private val hostIdna by lazy {
        IDNA.getUTS46Instance(IDNA.NONTRANSITIONAL_TO_ASCII or IDNA.CHECK_BIDI or
            IDNA.CHECK_CONTEXTJ or IDNA.USE_STD3_RULES)
    }
    private const val domainSeparators = ".。．｡"
    private val domainLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    fun webEntry(input: String): String? =
        validated(input.trim()) ?: (interpret(input) as? Destination.Web)?.url

    fun interpret(input: String): Destination {
        val value = input.trim()
        if (value.isEmpty()) return Destination.Unsupported("Enter a search or web address.")
        if (value.length > MAX_ADDRESS_INPUT || illegalCharacters.containsMatchIn(value)) {
            return Destination.Unsupported("This address contains unsupported characters or is too long.")
        }
        val authority = value.substringBefore('/').substringBefore('?').substringBefore('#')
        val mayBeAddress = !value.any(Char::isWhitespace) &&
            (authority.any { it in domainSeparators } || authority.startsWith('[') || authority.substringBefore(':').equals("localhost", true)) &&
            if (authority.startsWith('[')) localAddress.matches(value)
            else {
                val host = authority.substringBefore(':')
                asciiHost(host)?.let { localAddress.matches(it + value.substring(host.length)) } == true
            }
        if (value.startsWith("http://", true) || value.startsWith("https://", true) || mayBeAddress) {
            val url = validated(if (mayBeAddress) "https://$value" else value)
            return if (url == null) Destination.Unsupported("Enter a valid HTTP or HTTPS address.") else Destination.Web(url)
        }
        val hostPart = authority.substringBefore(':').substringBefore('@')
        val hostLike = hostPart.any { it in domainSeparators } && hostPart.any(Char::isLetterOrDigit) &&
            hostPart.all { it.isLetterOrDigit() || it in domainSeparators || it in "-_%" }
        val looksLikeAddress = !authority.any(Char::isWhitespace) && (
            authority.startsWith('[') || hostPart.equals("localhost", true) || hostLike ||
                '.' in hostPart && (':' in authority || '@' in authority || value.any { it in "/?#" })
            )
        if (looksLikeAddress || value.startsWith("//")) {
            return Destination.Unsupported("Check the web address, including its host and port.")
        }
        val scheme = explicitScheme.find(value)?.value?.dropLast(1)?.lowercase()
        if (scheme != null && (scheme in disallowedSchemes || value.contains("://"))) {
            return Destination.Unsupported("Enter an HTTP or HTTPS address.")
        }
        return Destination.Search(value)
    }

    fun web(raw: String?): String? {
        if (raw == null || raw.isEmpty() || raw.length > MAX_WEB_URL || illegalCharacters.containsMatchIn(raw)) return null
        val input = URI(raw).takeIf { !it.isOpaque } ?: return null
        val scheme = input.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val authority = input.rawAuthority ?: return null
        if (authority.contains('@') || authority.contains('%')) return null
        val host: String
        val port: String
        if (authority.startsWith('[')) {
            val closing = authority.indexOf(']')
            if (closing < 2) return null
            if (input.host == null) return null
            host = "[${canonicalIpv6(authority.substring(1, closing)) ?: return null}]"
            port = authority.substring(closing + 1)
        } else {
            val hostname = authority.substringBefore(':')
            host = asciiHost(hostname) ?: return null
            port = authority.substring(hostname.length)
        }
        val portNumber = if (port.isEmpty()) null else {
            if (!port.startsWith(':') || !port.drop(1).all(Char::isDigit)) return null
            port.drop(1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }
        val normalPort = when {
            portNumber == null -> ""
            scheme == "https" && portNumber == 443 -> ""
            scheme == "http" && portNumber == 80 -> ""
            else -> ":$portNumber"
        }
        val path = input.rawPath.orEmpty().ifEmpty { "/" }
        val query = input.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = input.rawFragment?.let { "#$it" }.orEmpty()
        return URI("$scheme://$host$normalPort$path$query$fragment").toASCIIString()
            .takeIf { it.length <= MAX_WEB_URL }
    }

    private fun asciiHost(raw: String): String? {
        val hostname = raw.trimEnd { it in domainSeparators }
        val ascii = if (hostname.all { it.code < 128 }) hostname else {
            val info = IDNA.Info()
            val result = hostIdna.nameToASCII(hostname, StringBuilder(), info)
            if (info.hasErrors()) return null
            result.toString()
        }.lowercase()
        if (ascii.length > 253 || !ascii.split('.').all(domainLabel::matches)) return null
        return canonicalNumericHost(ascii)
    }

    private fun canonicalNumericHost(host: String): String? {
        val parts = host.split('.')
        val last = parts.last()
        if (!last.all { it in '0'..'9' } &&
            !(last.startsWith("0x") && last.drop(2).all { it in '0'..'9' || it in 'a'..'f' })) return host
        if (parts.size > 4) return null
        val numbers = parts.map { part ->
            val (digits, radix) = when {
                part.startsWith("0x") -> part.drop(2) to 16
                part.length > 1 && part.startsWith('0') -> part.drop(1) to 8
                else -> part to 10
            }
            if (!digits.all { it.digitToIntOrNull(radix) != null }) return null
            if (digits.isEmpty()) 0L else digits.toLongOrNull(radix) ?: return null
        }
        val prefix = numbers.dropLast(1)
        val lastBits = (5 - numbers.size) * 8
        val tail = numbers.last()
        if (prefix.any { it > 255 } || tail >= (1L shl lastBits)) return null
        val value = prefix.foldIndexed(tail) { index, address, octet ->
            address + (octet shl (24 - 8 * index))
        }
        return (24 downTo 0 step 8).joinToString(".") { ((value shr it) and 255).toString() }
    }

    private fun canonicalIpv6(raw: String): String? {
        val input = if ('.' in raw) {
            val tail = raw.substringAfterLast(':')
            val parts = tail.split('.')
            if (parts.size != 4 || parts.any { it.length > 1 && it.startsWith('0') }) return null
            val bytes = parts.map { it.toIntOrNull()?.takeIf { value -> value in 0..255 } ?: return null }
            raw.substringBeforeLast(':') + ":" + (bytes[0] * 256 + bytes[1]).toString(16) + ":" +
                (bytes[2] * 256 + bytes[3]).toString(16)
        } else raw
        fun words(value: String): List<Int>? {
            return if (value.isEmpty()) emptyList() else value.split(':').map { it.toIntOrNull(16) ?: return null }
        }
        val compressed = "::" in input
        val left = words(input.substringBefore("::")) ?: return null
        val right = if (compressed) words(input.substringAfter("::")) ?: return null else emptyList()
        val missing = 8 - left.size - right.size
        if (compressed && missing < 1 || !compressed && missing != 0) return null
        val values = left + List(missing) { 0 } + right
        var bestStart = 0
        var bestLength = 1
        var i = 0
        while (i < values.size) {
            if (values[i] != 0) { i++; continue }
            val start = i
            while (i < values.size && values[i] == 0) i++
            if (i - start > bestLength) { bestStart = start; bestLength = i - start }
        }
        return if (bestLength == 1) values.joinToString(":") { it.toString(16) }
        else values.take(bestStart).joinToString(":") { it.toString(16) } + "::" +
            values.drop(bestStart + bestLength).joinToString(":") { it.toString(16) }
    }

    fun validated(raw: String?): String? = runCatching { web(raw) }.getOrNull()
    fun origin(raw: String?): String? = validated(raw)?.let {
        val uri = URI(it)
        "${uri.scheme}://${uri.rawAuthority}"
    }

    fun host(raw: String?): String = validated(raw)?.let { URI(it).host }.orEmpty()
    fun redirect(from: String, reference: String): String? = runCatching {
        val existing = URI(from)
        val target = URI(reference.trim())
        val resolved = if (target.scheme == null && target.rawAuthority == null && target.rawPath.orEmpty().isEmpty()) {
            val query = (target.rawQuery ?: existing.rawQuery)?.let { "?$it" }.orEmpty()
            val fragment = target.rawFragment?.let { "#$it" }.orEmpty()
            "${existing.scheme}://${existing.rawAuthority}${existing.rawPath}$query$fragment"
        } else existing.resolve(target).toString()
        validated(resolved)
    }.getOrNull()

    fun external(raw: String): Boolean = raw.length <= 2048 && !illegalCharacters.containsMatchIn(raw) &&
        listOf("mailto:", "tel:", "geo:").any { raw.startsWith(it, true) }
}
