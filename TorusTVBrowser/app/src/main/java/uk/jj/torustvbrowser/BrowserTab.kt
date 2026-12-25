// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.graphics.Color
import android.net.http.SslError
import android.os.Message
import android.view.View
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.Uri
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

internal class BrowserTab(val activity: MainActivity) {
    var url: String? = null
    /** The title as shown: a page's own title is left alone. */
    val shownTitle: String get() = when {
        url == null && title == "New tab" -> Str.t(R.string.new_tab)
        title == "Web page" -> Str.t(R.string.web_page)
        else -> title
    }
    var title: String = "New tab"
    var failure: String? = null
    var progress = 100
    var touchedAt = 0L
    var desktop = activity.isTv
    var view: WebView? = null
        private set
    @Volatile private var profileName: String? = null
    @Volatile private var topOrigin: String? = null
    var navigationRevision = 0L
        private set
    var supportPage: SupportPage? = null
    private val back = ArrayDeque<String>()
    private val forward = ArrayDeque<String>()
    private var pendingTarget: String? = null
    private data class NativeMove(val index: Int, val target: String)
    private var nativeMove: NativeMove? = null
    private var historyMove = 0
    private var fromHistory = false
    private var lastCommitted: String? = null
    private var committedIndex: Int? = null
    private var committedEntries = emptyList<String?>()
    private var navigationTimer: Runnable? = null
    private var cancelledTarget: String? = null
    private var cancelAuthentication: (() -> Unit)? = null
    private data class ScrollPosition(val url: String, val x: Int, val y: Int)
    private var scrollPosition: ScrollPosition? = null

    fun prepare(address: String, navigatingHistory: Boolean = false): WebView {
        val chosenProfile = activity.siteData.nameFor(address)
        if (view != null && profileName != chosenProfile) release()
        dismissAuthentication()
        cancelledTarget = null
        failure = null
        fromHistory = navigatingHistory
        if (!navigatingHistory) historyMove = 0
        pendingTarget = address
        nativeMove = null
        navigationRevision++
        topOrigin = Address.origin(address)
        url = address
        title = Address.host(address).ifBlank { "Web page" }
        progress = 0
        val origin = topOrigin.takeIf { chosenProfile.startsWith("saved_") }
        return (view ?: makeView(chosenProfile, origin)).also(::watchNavigation)
    }

    fun release(rendererGone: Boolean = false) {
        val old = view ?: return
        navigationTimer?.let(old::removeCallbacks)
        navigationTimer = null
        dismissAuthentication()
        view = null
        committedIndex = null
        committedEntries = emptyList()
        nativeMove = null
        profileName = null
        navigationRevision++
        activity.files.cancelUpload(old)
        if (!rendererGone) {
            lastCommitted?.takeIf { Address.validated(old.url) == it }?.let {
                scrollPosition = ScrollPosition(it, old.scrollX, old.scrollY)
            }
            old.stopLoading()
        }
        (old.parent as? android.view.ViewGroup)?.removeView(old)
        old.destroy()
    }

    fun canForward() = forward.isNotEmpty()
    fun back(): Boolean {
        if (pendingTarget != null && failure == null && nativeMove == null) return stopNavigation()
        return move(-1)
    }
    fun forward() = move(1)

    private fun move(delta: Int): Boolean {
        val target = (if (delta < 0) back else forward).lastOrNull() ?: return false
        if (pendingTarget != null && failure == null) return true
        historyMove = delta
        supportPage = null
        val live = view
        val list = live?.copyBackForwardList()
        val nativeIndex = (list?.currentIndex ?: -1) + delta
        val nativeTarget = if (list != null && nativeIndex in 0 until list.size) {
            Address.validated(list.getItemAtIndex(nativeIndex)?.url)
        } else null
        if (live != null && nativeTarget == target && activity.siteData.canNavigate(profileName, target) &&
            (!target.startsWith("http://") || Address.origin(target)?.let { it in activity.shield.httpOrigins } == true)) {
            beginNativeNavigation(target)
            val requested = NativeMove(nativeIndex, target)
            nativeMove = requested
            live.goBackOrForward(delta)
            live.postDelayed({
                if (view === live && nativeMove === requested) {
                    if (nativeEntryMatches(live, requested)) committed(live, requested.target)
                    else {
                        navigationFailed()
                        url = Address.validated(live.url) ?: lastCommitted
                    }
                    activity.pageChanged(this)
                }
            }, 6_000L)
        } else activity.openTabAddress(this, target, history = true)
        return true
    }

    fun reload() {
        val address = url ?: return
        val live = view
        if (live != null && failure == null && Address.validated(live.url) == address) {
            historyMove = 0
            beginNativeNavigation(address)
            watchNavigation(live)
            live.reload()
        } else activity.openTabAddress(this, address, history = true)
    }

    private fun beginNativeNavigation(target: String) {
        dismissAuthentication()
        cancelledTarget = null
        fromHistory = true
        failure = null
        pendingTarget = target
        nativeMove = null
        view?.let(activity.files::cancelUpload)
        progress = 0
        navigationRevision++
        activity.clearPageError(this)
    }

    private fun watchNavigation(web: WebView) {
        navigationTimer?.let(web::removeCallbacks)
        val generation = navigationRevision
        val timer = Runnable {
            if (view === web && generation == navigationRevision && pendingTarget != null && nativeMove == null) {
                if (stopNavigation()) activity.message(Str.t(R.string.the_page_took_too_long_to))
            }
        }
        navigationTimer = timer
        web.postDelayed(timer, 30_000L)
    }

    private fun stopNavigation(): Boolean {
        val web = view ?: return false
        dismissAuthentication()
        activity.files.cancelUpload(web)
        val previous = lastCommitted
        cancelledTarget = pendingTarget
        navigationFailed()
        navigationRevision++
        progress = 100
        web.stopLoading()
        if (previous == null) {
            release()
            url = null
            if (activity.isTabVisible(this)) activity.showHome()
        } else if (Address.validated(web.url) == previous) {
            url = previous
            topOrigin = Address.origin(previous)
            activity.pageChanged(this)
        } else {
            activity.openTabAddress(this, previous, history = true)
        }
        return true
    }

    fun authenticationOrigin(): String? = Address.origin(pendingTarget ?: url)

    fun watchAuthentication(cancel: () -> Unit) {
        dismissAuthentication()
        cancelAuthentication = cancel
    }

    fun forgetAuthentication(cancel: () -> Unit) {
        if (cancelAuthentication === cancel) cancelAuthentication = null
    }

    fun dismissAuthentication() {
        val cancel = cancelAuthentication
        cancelAuthentication = null
        cancel?.invoke()
    }

    fun navigationFailed() {
        navigationTimer?.let { view?.removeCallbacks(it) }
        navigationTimer = null
        pendingTarget = null
        nativeMove = null
        fromHistory = false
        historyMove = 0
    }

    fun changeDesktop() {
        desktop = !desktop
        val current = view ?: return
        current.settings.userAgentString = userAgent(current)
        current.settings.loadWithOverviewMode = desktop
        current.reload()
    }

    private fun userAgent(web: WebView): String {
        val platform = WebSettings.getDefaultUserAgent(web.context)
        if (!desktop) return platform
        val chrome = Regex("Chrome/[0-9.]+").find(platform)?.value ?: return platform
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }

    private fun makeView(chosenProfile: String, boundOrigin: String?): WebView {
        val web = WebView(activity)
        try {
            activity.siteData.apply(web, chosenProfile, boundOrigin)
        } catch (failure: Exception) {
            web.destroy()
            throw failure
        }
        profileName = chosenProfile
        view = web
        web.setBackgroundColor(Color.WHITE)
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.isFocusable = true
        web.isFocusableInTouchMode = true
        web.isSaveEnabled = false
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            web.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
        @Suppress("SetJavaScriptEnabled")
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            useWideViewPort = true
            loadWithOverviewMode = desktop
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            userAgentString = userAgent(web)
            safeBrowsingEnabled = activity.store.safeBrowsing
        }
        web.webViewClient = client(chosenProfile)
        web.webChromeClient = chrome()
        // This browser asks for desktop pages on a TV. Tell torusapps.com, and no other site, that it is on a TV,
        // so it shows its own TV layout.
        if (activity.isTv) runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, "window.__torusTV=1;", setOf(TORUS_ORIGIN))
            }
        }
        web.setDownloadListener { address, userAgent, disposition, mime, length ->
            val destination = Address.validated(address)
            if (view === web && nativeMove == null && destination != null &&
                (destination == pendingTarget || destination == url) && pendingTarget != null) {
                navigationFailed()
                lastCommitted?.let {
                    url = it
                    topOrigin = Address.origin(it)
                    progress = 100
                    activity.pageChanged(this)
                }
            }
            activity.download(this, address, userAgent, disposition, mime, length)
        }
        web.setOnLongClickListener {
            val hit = web.hitTestResult
            val link = hit.extra
            if (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.ANCHOR_TYPE) {
                Address.validated(link)?.let { activity.linkMenu(it); true } ?: false
            } else false
        }
        return web
    }

    private fun committed(web: WebView, address: String) {
        val previous = lastCommitted
        val history = web.copyBackForwardList()
        val entries = List(history.size) { Address.validated(history.getItemAtIndex(it)?.url) }
        val currentIndex = history.currentIndex.takeIf { entries.getOrNull(it) == address }
        val oldIndex = committedIndex
        val indexStayed = currentIndex != null && currentIndex == oldIndex
        val indexChanged = currentIndex != null && oldIndex != null && !indexStayed
        val nativeTraversal = !fromHistory && oldIndex != null && currentIndex != null &&
            (currentIndex < oldIndex || currentIndex > oldIndex && entries == committedEntries)
        when {
            historyMove < 0 && back.isNotEmpty() -> {
                back.removeLast()
                if (previous != null) forward.addLast(previous)
            }
            historyMove > 0 && forward.isNotEmpty() -> {
                forward.removeLast()
                if (previous != null) back.addLast(previous)
            }
            nativeTraversal -> reconcileNativeTraversal(oldIndex, currentIndex, entries)
            !fromHistory && !indexStayed && previous != null && (previous != address || indexChanged) -> {
                back.addLast(previous)
                forward.clear()
            }
        }
        while (back.size > 120) back.removeFirst()
        navigationTimer?.let(web::removeCallbacks)
        navigationTimer = null
        historyMove = 0
        if (currentIndex != null || previous != address) {
            committedIndex = currentIndex
            committedEntries = if (currentIndex == null) emptyList() else entries
        }
        lastCommitted = address
        url = address
        pendingTarget = null
        nativeMove = null
        fromHistory = false
        activity.store.recordVisit(title, address)
    }

    private fun reconcileNativeTraversal(from: Int, to: Int, entries: List<String?>) {
        if (from > to) {
            for (index in from downTo to + 1) {
                if (entries.getOrNull(index - 1) != null && back.isNotEmpty()) back.removeLast()
                entries.getOrNull(index)?.let(forward::addLast)
            }
        } else {
            for (index in from until to) {
                if (entries.getOrNull(index + 1) != null && forward.isNotEmpty()) forward.removeLast()
                entries.getOrNull(index)?.let(back::addLast)
            }
        }
    }

    private fun client(chosenProfile: String) = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(web: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) {
                val scheme = request.url.scheme.orEmpty().lowercase()
                return scheme !in setOf("https", "http", "about", "data", "blob")
            }
            val raw = request.url.toString()
            val safe = Address.validated(raw)
            if (safe == null) {
                if (request.hasGesture() && Address.external(raw)) activity.confirmExternal(raw)
                return true
            }
            val origin = Address.origin(safe)
            if (safe.startsWith("http://") && (origin == null || origin !in activity.shield.httpOrigins)) {
                activity.blockedHttp(this@BrowserTab, safe, request.hasGesture() && !request.isRedirect)
                return true
            }
            if (activity.siteData.nameFor(safe) != profileName) {
                if (request.method != "GET") {
                    activity.message(Str.t(R.string.this_form_crosses_a_saved_site))
                    return true
                }
                web.post { if (view === web) activity.openTabAddress(this@BrowserTab, safe) }
                return true
            }
            cancelledTarget = null
            topOrigin = origin
            val previous = lastCommitted
            val fragmentOnly = previous != null && safe != previous &&
                safe.substringBefore('#') == previous.substringBefore('#')
            // A slow response can leave the previous document visible before onPageStarted.
            if (view === web && pendingTarget == null && !fragmentOnly) {
                pendingTarget = safe
                navigationRevision++
                dismissAuthentication()
                activity.files.cancelUpload(web)
                watchNavigation(web)
            } else if (view === web && nativeMove == null && request.isRedirect && pendingTarget != null) {
                pendingTarget = safe
            }
            return false
        }

        override fun shouldInterceptRequest(web: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame && request.url.scheme in setOf("http", "https")) {
                val destination = Address.validated(request.url.toString())
                if (destination == null || !activity.siteData.canNavigate(chosenProfile, destination)) {
                    return activity.shield.block()
                }
            }
            return activity.shield.response(request, topOrigin)
        }

        override fun onPageStarted(web: WebView, raw: String, favicon: android.graphics.Bitmap?) {
            if (view !== web) return
            val safe = Address.validated(raw) ?: return
            if (safe == cancelledTarget) return
            val origin = Address.origin(safe)
            if (activity.siteData.nameFor(safe) != profileName ||
                safe.startsWith("http://") && (origin == null || origin !in activity.shield.httpOrigins)) {
                web.stopLoading()
                if (activity.siteData.nameFor(safe) != profileName) {
                    activity.showBrowserError(this@BrowserTab, "This page crossed a saved-site boundary. Use the address bar to open it directly.")
                } else activity.blockedHttp(this@BrowserTab, safe, false)
                return
            }
            topOrigin = origin
            if (nativeMove == null) pendingTarget = safe
            if (supportPage?.address != safe && !safe.startsWith(HOME_SITE)) supportPage = null
            navigationRevision++
            dismissAuthentication()
            activity.files.cancelUpload(web)
            url = safe
            if (nativeMove == null) watchNavigation(web)
            activity.pageChanged(this@BrowserTab)
        }

        override fun onPageCommitVisible(web: WebView, raw: String) {
            if (view !== web || failure != null) return
            val safe = Address.validated(raw) ?: return
            if (safe == cancelledTarget || activity.siteData.nameFor(safe) != profileName) return
            if (web.title?.isNotBlank() == true) title = web.title.orEmpty()
            committed(web, safe)
            val restore = scrollPosition
            if (restore?.url == safe) {
                scrollPosition = null
                web.post { if (view === web && url == safe) web.scrollTo(restore.x, restore.y) }
            }
            activity.pageChanged(this@BrowserTab)
            activity.pageShown(this@BrowserTab)
        }

        override fun doUpdateVisitedHistory(web: WebView, raw: String, reload: Boolean) {
            if (view !== web || failure != null) return
            val safe = Address.validated(raw) ?: return
            if (safe == cancelledTarget || activity.siteData.nameFor(safe) != profileName) return
            if (safe != lastCommitted) {
                navigationRevision++
                dismissAuthentication()
                activity.files.cancelUpload(web)
            }
            if (pendingTarget != null) {
                val move = nativeMove ?: return
                if (move.target != safe || !nativeEntryMatches(web, move)) return
            }
            committed(web, safe)
            activity.pageChanged(this@BrowserTab)
        }

        override fun onPageFinished(web: WebView, raw: String) {
            if (view !== web || failure != null) return
            val safe = Address.validated(raw) ?: return
            if (safe == cancelledTarget || activity.siteData.nameFor(safe) != profileName) return
            if (pendingTarget != null && Address.validated(web.url) == safe) committed(web, safe)
            if (!activity.isTabVisible(this@BrowserTab)) activity.pauseVideo(web)
            activity.pageChanged(this@BrowserTab)
            activity.pageReady(this@BrowserTab)
        }

        override fun onReceivedError(web: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame || view !== web || Address.validated(request.url.toString()) == cancelledTarget) return
            val label = when (error.errorCode) {
                ERROR_HOST_LOOKUP -> "The site's address could not be found."
                ERROR_TIMEOUT -> "The site took too long to respond."
                ERROR_FAILED_SSL_HANDSHAKE -> "A secure connection could not be established."
                ERROR_CONNECT -> "The site could not be reached. Check the connection and try again."
                else -> "This page could not be loaded."
            }
            activity.showBrowserError(this@BrowserTab, label)
        }

        override fun onReceivedHttpError(web: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame || view !== web) return
            val requested = Address.validated(request.url.toString())
            if (requested != null && requested == cancelledTarget) return
            if (response.statusCode == 403 && requested != null && !activity.siteData.canNavigate(chosenProfile, requested)) {
                activity.showBrowserError(this@BrowserTab, "This navigation crosses a remembered site boundary. Open the destination directly.")
                return
            }
            val support = supportPage
            if (support != null && requested == support.address && requested == url && response.statusCode in setOf(404, 410)) {
                activity.recoverSupportPage(this@BrowserTab, web, support)
                return
            }
            if (support != null && requested?.startsWith(HOME_SITE) == true && response.statusCode >= 400) {
                activity.showBrowserError(this@BrowserTab, "The Torus page is currently unavailable.")
                return
            }
            if (response.statusCode == 403 && request.url.scheme == "http" &&
                Address.origin(request.url.toString())?.let { it in activity.shield.httpOrigins } != true) {
                activity.blockedHttp(this@BrowserTab, request.url.toString(), false)
            }
        }

        override fun onReceivedSslError(web: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (view === web && Address.validated(error.url) == Address.validated(url)) {
                activity.showBrowserError(this@BrowserTab, "The site presented an invalid security certificate.")
            }
        }

        override fun onReceivedHttpAuthRequest(web: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            if (view === web && activity.isTabVisible(this@BrowserTab)) activity.confirmHttpAuth(this@BrowserTab, handler, host, realm)
            else handler.cancel()
        }

        override fun onSafeBrowsingHit(web: WebView, request: WebResourceRequest, type: Int, callback: SafeBrowsingResponse) {
            callback.backToSafety(false)
            if (request.isForMainFrame) activity.showBrowserError(this@BrowserTab, "Android blocked this page.")
        }

        override fun onRenderProcessGone(web: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === web) {
                release(rendererGone = true)
                activity.showBrowserError(this@BrowserTab, "The web renderer closed. Reload to open the page again.")
            }
            return true
        }
    }

    private fun nativeEntryMatches(web: WebView, move: NativeMove): Boolean {
        val history = web.copyBackForwardList()
        return history.currentIndex == move.index &&
            Address.validated(history.currentItem?.url) == move.target &&
            Address.validated(web.url) == move.target
    }

    data class UploadDocument(val revision: Long, val address: String, val historyIndex: Int)

    fun uploadDocument(web: WebView): UploadDocument? {
        if (view !== web || failure != null) return null
        val address = Address.validated(web.url) ?: return null
        return UploadDocument(navigationRevision, address, web.copyBackForwardList().currentIndex)
    }

    private fun chrome() = object : WebChromeClient() {
        override fun onProgressChanged(web: WebView, value: Int) {
            if (view !== web) return
            progress = value
            activity.pageChanged(this@BrowserTab)
        }

        override fun onReceivedTitle(web: WebView, name: String?) {
            if (view !== web || name.isNullOrBlank()) return
            title = name.take(200)
            activity.pageChanged(this@BrowserTab)
        }

        override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }

        override fun onCreateWindow(web: WebView, isDialog: Boolean, gesture: Boolean, result: Message) = false

        override fun onShowCustomView(custom: View, callback: CustomViewCallback) {
            if (activity.isTabVisible(this@BrowserTab)) activity.showVideo(custom, callback)
            else callback.onCustomViewHidden()
        }

        override fun onHideCustomView() { activity.hideVideo() }

        override fun onShowFileChooser(web: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean =
            activity.chooseUpload(this@BrowserTab, web, callback, params)
    }
}
