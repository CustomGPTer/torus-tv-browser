// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.text.Html

internal object BookmarkFile {
    const val MAX_BYTES = 16_000_000
    const val MAX_FOLDER = 220
    const val MAX_ENTRIES = 2000

    private val tokens = Regex(
        """<!--[\s\S]*?-->|<H3\b[^>]*>(.*?)</H3\s*>|<A(?=\s|>)((?:[^>"']++|"[^"]*"|'[^']*')*)>(.*?)</A\s*>|</?DL\b[^>]*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val attribute = Regex(
        """([^\s=/"'<>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>"']+)))?"""
    )

    private fun href(attributes: String): String? =
        attribute.findAll(attributes).firstOrNull { it.groupValues[1].equals("href", true) }
            ?.groupValues?.drop(2)?.firstOrNull(String::isNotEmpty)

    private fun plain(value: String) = Html.fromHtml(value, Html.FROM_HTML_MODE_LEGACY).toString().trim()

    data class Import(val entries: List<Favourite>, val unretained: Int) {
        fun plan(existing: List<Favourite>): ImportPlan {
            val saved = existing.mapTo(hashSetOf()) { it.url to it.folder }
            val additions = entries.filterNot { (it.url to it.folder) in saved }
            val selected = additions.take((MAX_ENTRIES - existing.size).coerceAtLeast(0))
            return ImportPlan(selected, unretained + additions.size - selected.size)
        }
    }

    data class ImportPlan(val additions: List<Favourite>, val skipped: Int)

    fun read(input: String, existing: List<Favourite> = emptyList()): Import {
        require(input.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Bookmark files can be up to 16 MB." }
        val folders = ArrayDeque<String?>()
        val result = mutableListOf<Favourite>()
        val seen = existing.mapTo(hashSetOf()) { it.url to it.folder }
        var unretained = 0
        var pending: String? = null
        for (match in tokens.findAll(input)) {
            val tag = match.value.take(4).uppercase()
            when {
                tag == "<!--" -> Unit
                tag.startsWith("<H3") -> pending = plain(match.groupValues[1]).replace('/', '∕').also {
                    require(it.length <= MAX_FOLDER) { "A bookmark folder name exceeds $MAX_FOLDER characters." }
                }
                tag == "</DL" -> { if (folders.isNotEmpty()) folders.removeLast(); pending = null }
                tag.startsWith("<DL") -> { folders.addLast(pending); pending = null }
                else -> {
                    val source = href(match.groupValues[2])
                    val url = source?.let { Address.validated(plain(it)) } ?: continue
                    val folder = folders.filterNotNull().joinToString("/")
                    require(folder.length <= MAX_FOLDER) { "A bookmark folder path exceeds $MAX_FOLDER characters." }
                    if (!seen.add(url to folder)) continue
                    if (result.size >= MAX_ENTRIES) {
                        unretained++
                        continue
                    }
                    val title = plain(match.groupValues[3]).ifBlank { Address.host(url) }
                    result.add(Favourite(title.take(160), url, folder))
                }
            }
        }
        return Import(result, unretained)
    }

    fun export(items: List<Favourite>): ByteArray = write(items).toByteArray(Charsets.UTF_8).also {
        require(it.size <= MAX_BYTES) { "This export exceeds 16 MB. Remove some large bookmarks and try again." }
    }

    fun write(items: List<Favourite>): String = buildString {
        appendLine("<!DOCTYPE NETSCAPE-Bookmark-file-1>")
        appendLine("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">")
        appendLine("<TITLE>Torus TV Browser favourites</TITLE>")
        appendLine("<H1>Torus TV Browser favourites</H1>")
        appendLine("<DL><p>")
        val sorted = items.groupBy { it.folder }.toSortedMap()
        var openFolders = emptyList<String>()
        for ((folder, entries) in sorted) {
            val path = folder.split('/').filter(String::isNotBlank)
            val common = openFolders.zip(path).takeWhile { it.first == it.second }.size
            repeat(openFolders.size - common) { appendLine("</DL><p>") }
            for (section in path.drop(common)) {
                appendLine("<DT><H3>${escape(section)}</H3>")
                appendLine("<DL><p>")
            }
            for (entry in entries) {
                appendLine("<DT><A HREF=\"${escape(entry.url)}\">${escape(entry.title)}</A>")
            }
            openFolders = path
        }
        repeat(openFolders.size) { appendLine("</DL><p>") }
        appendLine("</DL><p>")
    }

    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
