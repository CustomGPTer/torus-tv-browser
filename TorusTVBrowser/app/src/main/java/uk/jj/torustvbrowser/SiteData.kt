// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class BrowserApplication : Application() {
    lateinit var store: BrowserStore
        private set
    var directoryReady: Boolean = false
        private set
    private var usedIsolatedDirectory = false
    var legacyRestartRequired = false
        private set
    fun markLegacyRestart() { legacyRestartRequired = true }
    var legacyCleanupPending = false
    val rememberedCleanup = mutableSetOf<String>()
    private val startup by lazy { getSharedPreferences("browser_engine", MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        Str.init(this)
        store = BrowserStore(this)
        if (store.autoUpdate) UpdateJob.schedule(this)
        usedIsolatedDirectory = startup.getBoolean("isolated_legacy", false)
        val suffix = if (usedIsolatedDirectory) "torus_legacy" else "torus"
        val shouldReset = usedIsolatedDirectory || store.remembered.isEmpty()
        val siteDirectory = File(applicationInfo.dataDir, "app_webview_$suffix")
        directoryReady = !shouldReset || !siteDirectory.exists() || siteDirectory.deleteRecursively()
        if (shouldReset) {
            val browserCache = File(cacheDir, "WebView")
            directoryReady = directoryReady && (!browserCache.exists() || browserCache.deleteRecursively())
            if (directoryReady && !usedIsolatedDirectory) store.pendingRemovals.forEach(store::finishRemoval)
        }
        if (directoryReady) directoryReady = runCatching { WebView.setDataDirectorySuffix(suffix) }.isSuccess
    }

    fun preferLegacyDirectory() { startup.edit().putBoolean("isolated_legacy", true).commit() }
    fun preferNormalDirectory() { startup.edit().remove("isolated_legacy").commit() }
    fun isolatedDirectory() = usedIsolatedDirectory
}

internal class SiteData(private val app: BrowserApplication, private val shield: Shield) {
    private val profileFeatures = app.directoryReady && feature(WebViewFeature.MULTI_PROFILE) &&
        feature(WebViewFeature.DELETE_BROWSING_DATA)
    val isolatedProfiles: Boolean = profileFeatures
    private fun feature(name: String) = runCatching { WebViewFeature.isFeatureSupported(name) }.getOrDefault(false)
    val canRemember: Boolean get() = isolatedProfiles && !app.isolatedDirectory()
    val requiresRestart: Boolean
        get() = !app.directoryReady || app.legacyRestartRequired || app.legacyCleanupPending ||
            (!isolatedProfiles && !app.isolatedDirectory() && (app.store.remembered.isNotEmpty() || app.store.pendingRemovals.isNotEmpty()))
    val needsIsolatedDirectory: Boolean
        get() = !isolatedProfiles && !app.isolatedDirectory() &&
            (app.store.remembered.isNotEmpty() || app.store.pendingRemovals.isNotEmpty())
    private val handler = Handler(Looper.getMainLooper())
    private var usedWebView = false
    @Volatile private var session = freshName()
    private val configured = mutableSetOf<String>()
    private val profiles = mutableMapOf<String, Profile>()

    init {
        if (isolatedProfiles && !app.isolatedDirectory()) {
            val saved = (app.store.remembered + app.store.pendingRemovals).map(BrowserStore::profileName).toSet()
            runCatching { ProfileStore.getInstance().allProfileNames }.getOrDefault(emptyList()).forEach { name ->
                if (name.startsWith("visit_") || name.startsWith("saved_") && name !in saved) {
                    discardProfile(name)
                }
            }
            app.store.pendingRemovals.map(app.store::siteKey).distinct().forEach { forget(it) {} }
        }
        if (isolatedProfiles && app.isolatedDirectory()) app.preferNormalDirectory()
    }

    private fun freshName() = "visit_" + UUID.randomUUID().toString().replace("-", "")

    fun nameFor(url: String): String {
        val origin = Address.origin(url)
        val key = if (canRemember && origin != null) app.store.rememberedKey(origin) else null
        return if (key != null) BrowserStore.profileName(key) else session
    }

    fun apply(view: WebView, name: String, origin: String?) {
        val controller: ServiceWorkerController
        val manager: CookieManager
        if (isolatedProfiles) {
            WebViewCompat.setProfile(view, name)
            val profile = WebViewCompat.getProfile(view)
            profiles[name] = profile
            controller = profile.serviceWorkerController
            manager = profile.cookieManager
        } else {
            controller = ServiceWorkerController.getInstance()
            manager = CookieManager.getInstance()
        }
        usedWebView = true
        manager.setAcceptCookie(true)
        manager.setAcceptThirdPartyCookies(view, false)
        if (configured.add(if (isolatedProfiles) name else "legacy")) {
            val settings = controller.serviceWorkerWebSettings
            settings.allowContentAccess = false
            settings.allowFileAccess = false
            controller.setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    val referrer = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                    val destination = Address.origin(request.url.toString())
                    if (origin != null && request.isForMainFrame && destination != origin) return shield.block()
                    return shield.response(request, Address.origin(referrer), worker = true)
                }
            })
        }
    }

    fun canNavigate(profile: String?, url: String): Boolean = nameFor(url) == profile

    fun downloadCookies(view: WebView?): DownloadCookies? {
        val manager = if (isolatedProfiles) view?.let { WebViewCompat.getProfile(it).cookieManager }
            else CookieManager.getInstance()
        return manager?.let { DownloadCookies(it::getCookie, it::setCookie) }
    }

    private fun discardProfile(name: String) {
        runCatching { ProfileStore.getInstance().deleteProfile(name) }.onFailure {
            // A profile may still be loaded after an Activity recreation. Clear its data in place.
            runCatching {
                val profile = ProfileStore.getInstance().getProfile(name)
                if (profile != null) WebStorageCompat.deleteBrowsingData(profile.webStorage) {}
            }
        }
    }

    fun forget(origin: String, done: (Boolean) -> Unit) {
        val key = app.store.siteKey(origin)
        if (!canRemember || !app.rememberedCleanup.add(key)) {
            done(false)
            return
        }
        if (!app.store.beginRemoval(origin)) {
            app.rememberedCleanup.remove(key)
            done(false)
            return
        }
        clearRemembered(key, app.store.pendingAliases(key), done)
    }

    private fun clearRemembered(key: String, aliases: List<String>, done: (Boolean) -> Unit) {
        var remaining = aliases.size
        var cleared = true
        var notified = false
        val deadline = Runnable {
            notified = true
            done(false)
        }
        handler.postDelayed(deadline, 7000)
        fun complete(success: Boolean) {
            if (!success) cleared = false
            remaining--
            if (remaining != 0) return
            handler.removeCallbacks(deadline)
            app.rememberedCleanup.remove(key)
            if (!notified) done(cleared)
        }
        for (alias in aliases) {
            runCatching {
                val name = BrowserStore.profileName(alias)
                val profile = profiles.remove(name) ?: ProfileStore.getInstance().getOrCreateProfile(name)
                configured.remove(name)
                WebStorageCompat.deleteBrowsingData(profile.webStorage) {
                    complete(app.store.finishRemoval(alias))
                }
            }.onFailure { complete(false) }
        }
    }

    fun end(keepOpen: () -> Unit, restart: () -> Unit) {
        val old = session
        session = freshName()
        configured.remove(old)
        if (!usedWebView) {
            keepOpen()
            return
        }
        if (isolatedProfiles) {
            val profile = profiles.remove(old)
            if (profile == null) keepOpen() else {
                runCatching { WebStorageCompat.deleteBrowsingData(profile.webStorage, keepOpen) }
                    .onFailure { restart() }
            }
            return
        }
        if (feature(WebViewFeature.DELETE_BROWSING_DATA)) {
            app.legacyCleanupPending = true
            runCatching {
                WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) {
                    app.legacyCleanupPending = false
                    keepOpen()
                }
            }.onFailure {
                app.markLegacyRestart()
                app.legacyCleanupPending = false
                restart()
            }
        } else {
            app.markLegacyRestart()
            runCatching {
                WebStorage.getInstance().deleteAllData()
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                    restart()
                }
            }.onFailure { restart() }
        }
    }

    fun detach() {
        if (usedWebView && !isolatedProfiles) app.markLegacyRestart()
        end(keepOpen = {}, restart = {})
    }

}

internal class Shield {
    @Volatile var blockAds = false
    val exceptions = ConcurrentHashMap.newKeySet<String>()
    val httpOrigins = ConcurrentHashMap.newKeySet<String>()

    private val trackers = setOf(
        "google-analytics.com", "googletagmanager.com", "analytics.google.com",
        "hotjar.com", "hotjar.io", "segment.io", "segment.com",
        "scorecardresearch.com", "quantserve.com", "newrelic.com",
        "nr-data.net", "amplitude.com", "mixpanel.com", "clarity.ms",
        "mouseflow.com", "fullstory.com", "contentsquare.net", "sentry.io",
        "demdex.net", "omtrdc.net", "mathtag.com", "branch.io",
        "telemetry.microsoft.com", "analytics.tiktok.com"
    )
    private val ads = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com",
        "openx.net", "criteo.com", "criteo.net", "adform.net",
        "taboola.com", "outbrain.com", "casalemedia.com", "amazon-adsystem.com"
    )

    fun response(request: WebResourceRequest, top: String?, worker: Boolean = false): WebResourceResponse? {
        val target = request.url
        val targetOrigin = Address.origin(target.toString())
        if (target.scheme == "http" && (targetOrigin == null || targetOrigin !in httpOrigins)) return block()
        if (request.isForMainFrame && !worker || top != null && top in exceptions) return null
        val host = target.host?.lowercase()?.trimEnd('.') ?: return null
        if (sameSite(host, Address.host(top))) return null
        val names = domainSuffixes(host)
        if (names.any { it in trackers || blockAds && it in ads }) return block()
        if (host == "www.facebook.com" && target.path?.startsWith("/tr") == true) return block()
        return null
    }

    private fun sameSite(left: String, right: String): Boolean {
        if (right.isBlank()) return false
        return left == right || left.endsWith(".$right") || right.endsWith(".$left")
    }

    private fun domainSuffixes(host: String) = generateSequence(host) {
        it.substringAfter('.', "").takeIf { next -> next.contains('.') }
    }

    fun block() = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
        mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))
}
