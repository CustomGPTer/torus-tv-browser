// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class Favourite(val title: String, val url: String, val folder: String = "")
internal data class Visit(val title: String, val url: String, val at: Long)
internal enum class FavouriteEdit { SAVED, DUPLICATE, FULL, MISSING }

internal class BrowserStore(context: Context) {
    private val prefs = context.getSharedPreferences("torus_local", Context.MODE_PRIVATE)

    var engine: SearchEngine?
        get() = SearchEngine.entries.firstOrNull { it.name == prefs.getString("search", "") }
        set(value) { prefs.edit().putString("search", value?.name).apply() }

    var historyEnabled: Boolean
        get() = prefs.getBoolean("history_enabled", false)
        set(value) {
            val changes = prefs.edit().putBoolean("history_enabled", value)
            if (!value) changes.remove("history")
            changes.apply()
        }

    var adsBlocked: Boolean
        get() = prefs.getBoolean("ads_blocked", false)
        set(value) { prefs.edit().putBoolean("ads_blocked", value).apply() }

    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto_update", true)
        set(value) { prefs.edit().putBoolean("auto_update", value).apply() }

    var lastUpdateCheck: Long
        get() = prefs.getLong("update_checked", 0L)
        set(value) { prefs.edit().putLong("update_checked", value).apply() }

    var updatedFrom: String?
        get() = prefs.getString("updated_from", null)
        set(value) { prefs.edit().putString("updated_from", value).commit() }

    var askedInstallPermission: Boolean
        get() = prefs.getBoolean("asked_install", false)
        set(value) { prefs.edit().putBoolean("asked_install", value).apply() }

    var safeBrowsing: Boolean
        get() = prefs.getBoolean("safe_browsing", false)
        set(value) { prefs.edit().putBoolean("safe_browsing", value).apply() }

    fun siteKey(origin: String): String = Address.origin(origin) ?: origin

    fun rememberedKey(origin: String): String? {
        val key = siteKey(origin)
        if (pendingKey(key) != null) return null
        return preferredAlias(key, remembered)
    }

    fun pendingKey(origin: String): String? = preferredAlias(siteKey(origin), pendingRemovals)

    private fun preferredAlias(key: String, entries: Set<String>): String? =
        if (key in entries) key else entries.asSequence().filter { siteKey(it) == key }.minOrNull()

    val remembered: Set<String>
        get() = prefs.getStringSet("remembered_origins", emptySet())?.toSet().orEmpty()

    val pendingRemovals: Set<String>
        get() = prefs.getStringSet("pending_site_removals", emptySet())?.toSet().orEmpty()

    fun pendingAliases(origin: String): List<String> {
        val key = siteKey(origin)
        return pendingRemovals.filter { siteKey(it) == key }.sorted()
    }

    fun remember(origin: String): Boolean {
        val key = siteKey(origin)
        if (pendingKey(key) != null) return false
        if (rememberedKey(key) != null) return true
        return prefs.edit().putStringSet("remembered_origins", remembered + key).commit()
    }

    fun beginRemoval(origin: String): Boolean {
        val key = siteKey(origin)
        val saved = remembered
        val pending = pendingRemovals
        val aliases = saved.filter { siteKey(it) == key }
        val pendingAliases = pending.filter { siteKey(it) == key }
        val retiring = (aliases + pendingAliases).ifEmpty { listOf(origin) }
        return prefs.edit()
            .putStringSet("remembered_origins", saved - aliases.toSet())
            .putStringSet("pending_site_removals", pending + retiring)
            .commit()
    }

    fun finishRemoval(alias: String): Boolean = prefs.edit()
        .putStringSet("pending_site_removals", pendingRemovals - alias)
        .commit()

    private fun json(key: String) = runCatching {
        JSONArray(prefs.getString(key, "[]"))
    }.getOrElse { JSONArray() }

    fun favourites(): List<Favourite> {
        val values = json("favourites")
        return List(values.length(), values::optJSONObject).mapNotNull { record ->
            record?.let { Address.validated(it.optString("url"))?.let { url ->
                Favourite(it.optString("title").ifBlank { Address.host(url) }, url, it.optString("folder"))
            } }
        }
    }

    fun suggestions(text: String): List<Favourite> {
        val filter = text.trim()
        if (filter.isEmpty()) return emptyList()
        return favourites().filter { it.title.contains(filter, true) || it.url.contains(filter, true) }.take(4)
    }

    fun saveFavourites(items: List<Favourite>) {
        val values = JSONArray()
        items.distinctBy { it.url to it.folder }.take(2000).forEach {
            values.put(JSONObject().put("title", it.title.take(160)).put("url", it.url).put("folder", it.folder.take(220)))
        }
        prefs.edit().putString("favourites", values.toString()).apply()
    }

    fun editFavourite(original: Favourite?, replacement: Favourite): FavouriteEdit {
        val items = favourites().toMutableList()
        val index = items.indexOfFirst { it == original }
        if (original != null && index == -1) return FavouriteEdit.MISSING
        if (items.withIndex().any { (position, item) ->
                position != index && item.url == replacement.url && item.folder == replacement.folder
            }) return FavouriteEdit.DUPLICATE
        if (index >= 0) items[index] = replacement
        else {
            if (items.size >= BookmarkFile.MAX_ENTRIES) return FavouriteEdit.FULL
            items.add(replacement)
        }
        saveFavourites(items)
        return FavouriteEdit.SAVED
    }

    fun recordVisit(title: String, url: String) {
        if (!historyEnabled) return
        val values = history().filterNot { it.url == url }.take(999)
        saveHistory(listOf(Visit(title.take(220), url, System.currentTimeMillis())) + values)
    }

    fun history(): List<Visit> {
        if (!historyEnabled) return emptyList()
        val values = json("history")
        val expireBefore = System.currentTimeMillis() - HISTORY_AGE
        val fresh = List(values.length(), values::optJSONObject).mapNotNull { item ->
            item?.let {
                val at = it.optLong("time")
                val url = Address.validated(it.optString("url"))
                if (at >= expireBefore && url != null) Visit(it.optString("title"), url, at) else null
            }
        }
        if (fresh.size != values.length()) saveHistory(fresh)
        return fresh
    }

    fun clearHistory() { prefs.edit().remove("history").apply() }

    fun forgetVisit(url: String) = saveHistory(history().filterNot { it.url == url })

    private fun saveHistory(items: List<Visit>) {
        val values = JSONArray()
        items.forEach { values.put(JSONObject().put("title", it.title).put("url", it.url).put("time", it.at)) }
        prefs.edit().putString("history", values.toString()).apply()
    }

    companion object {
        fun profileName(origin: String): String {
            val hash = MessageDigest.getInstance("SHA-256").digest(origin.toByteArray())
            return "saved_" + hash.take(20).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
