// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.animation.ValueAnimator
import android.app.Activity
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

internal enum class SupportPage(val address: String, val fallback: String, val fallbackLabel: Int) {
    WEBSITE(PRODUCT_SITE, SITE_APPS, R.string.open_torus_app_catalogue),
    UPDATES(PRODUCT_SITE, SITE_UPDATES, R.string.open_torus_updates),
    PRIVACY(SITE_PRIVACY, SITE_PRIVACY_GENERAL, R.string.open_torus_privacy_page)
}

internal class MainActivity : Activity() {
    private val app get() = application as BrowserApplication
    val store get() = app.store
    val shield = Shield()
    private val siteDataDelegate = lazy { SiteData(app, shield) }
    val siteData by siteDataDelegate
    val isTv by lazy {
        getSystemService(UiModeManager::class.java).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature("android.software.leanback")
    }
    var tabs = mutableListOf<BrowserTab>()
        private set
    var index = 0
        private set
    val active: BrowserTab get() = tabs[index]
    private lateinit var root: FrameLayout
    private lateinit var shell: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var dockHolder: FrameLayout
    private var launchAnimation: ValueAnimator? = null
    private var pageVisible = false
    var screenGeneration = 0L
        private set
    private var immersivePage = false
    private var sessionEnding = false
    private var sessionRetired = false
    private var sessionDeadline: Runnable? = null
    private var sessionPanel: Panel? = null
    private var addressControl: Control? = null
    private var browserTitle: TextView? = null
    private var tabsButton: Control? = null
    private var securityLabel: TextView? = null
    private var pageProgress: ProgressBar? = null
    private var previousButton: View? = null
    private var nextButton: View? = null
    private var videoLayer: FrameLayout? = null
    private var videoCallback: WebChromeClient.CustomViewCallback? = null
    private var hidDockForVideo = false
    private var rootBottom = 0
    private var insetLeft = 0
    private var insetRight = 0
    private var insetTop = 0
    private var pageError: View? = null
    private var remoteMode = RemoteMode.TOOLBAR
    /** How the remote moved around the last page (links or pointer), kept for the next one. */
    private var pageMode = RemoteMode.LINKS
    /** The site last named on screen, so it is shown once for each new site while the buttons are hidden. */
    private var namedSite: String? = null
    private val remote by lazy { RemotePage(this) }
    val files by lazy { BrowserFiles(this) }
    val io = Executors.newSingleThreadExecutor()
    var updatePanel: Panel? = null
    var updateText: TextView? = null
    var updateWanted = false
    var checkWanted = false
    var waitingForInstallPermission = false
    private var shownUpdate: String? = null
    /** The version the update box has been shown for since the browser was last opened (Later lasts until the next open). */
    private var popupShownFor: String? = null
    val wide get() = isTv || resources.configuration.screenWidthDp >= 720
    val spacing get() = dp(if (wide) 40 else 18)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Str.apply(this)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        else window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        shield.blockAds = store.adsBlocked
        store.history()
        tabs.add(BrowserTab(this))
        window.navigationBarColor = Colours.dock
        window.statusBarColor = Colours.ink
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.isNavigationBarContrastEnforced = false
        }
        root = FrameLayout(this).apply { setBackgroundColor(Colours.ink) }
        shell = column().apply { visibility = View.INVISIBLE }
        root.addView(shell, FrameLayout.LayoutParams(-1, -1))
        body = FrameLayout(this)
        shell.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        dockHolder = FrameLayout(this).apply { setBackgroundColor(Colours.dock) }
        dock = column()
        dockHolder.addView(dock, FrameLayout.LayoutParams(-1, -2))
        shell.addView(dockHolder, LinearLayout.LayoutParams(-1, -2))
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                insetLeft = bars.left
                insetRight = bars.right
                insetTop = bars.top
                rootBottom = maxOf(bars.bottom, ime.bottom)
            } else {
                @Suppress("DEPRECATION")
                with(insets) {
                    insetLeft = systemWindowInsetLeft
                    insetRight = systemWindowInsetRight
                    insetTop = systemWindowInsetTop
                    rootBottom = systemWindowInsetBottom
                }
            }
            applyInsets()
            insets
        }
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { previous, current ->
            if (previous !== current) remote.cancelLinkAction()
        }
        applyFullscreen(false)
        shownUpdate = SelfUpdate.waiting()
        render()
        if (state == null) opening() else {
            shell.visibility = View.VISIBLE
            addressControl?.requestFocus()
        }
    }

    private fun applyInsets() {
        val fullscreen = immersivePage || videoLayer != null
        shell.setPadding(insetLeft, if (fullscreen) 0 else insetTop, insetRight, 0)
        dockHolder.setPadding(0, 0, 0, if (fullscreen) 0 else rootBottom)
        if (fullscreen) body.setPadding(0, 0, 0, rootBottom) else body.setPadding(0, 0, 0, 0)
    }

    private fun opening() {
        val layer = FrameLayout(this).apply {
            isClickable = true
            isFocusableInTouchMode = true
            setBackgroundDrawable(GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xff08101F.toInt(), 0xff14264A.toInt(), 0xff08101F.toInt())))
        }
        val centre = column().apply { gravity = Gravity.CENTER }
        val mark = ImageView(this).apply {
            setImageResource(R.drawable.torus_mark)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val iconSize = dp(if (wide) 204 else 176)
        centre.addView(mark, LinearLayout.LayoutParams(iconSize, iconSize))
        val heading = label(BRAND_NAME, if (wide) 54 else 31, weight = true).apply {
            gravity = Gravity.CENTER
            isAccessibilityHeading = true
        }
        centre.addView(heading, LinearLayout.LayoutParams(-1, -2))
        centre.space(13)
        val privacy = label(Str.t(R.string.privacy_by_design), if (wide) 21 else 17, Colours.sky).apply {
            gravity = Gravity.CENTER
            letterSpacing = .08f
        }
        centre.addView(privacy, LinearLayout.LayoutParams(-1, -2))
        layer.addView(centre, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        layer.requestFocus()
        val animated = animationsEnabled()
        if (animated) {
            mark.alpha = .2f
            heading.alpha = 0f
            privacy.alpha = 0f
            val motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1700
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    mark.alpha = (.2f + .8f * f).coerceIn(0f, 1f)
                    mark.scaleX = .79f + .21f * f
                    mark.scaleY = mark.scaleX
                    mark.rotation = -17f + 17f * f
                    heading.alpha = (f * 1.8f - .40f).coerceIn(0f, 1f)
                    privacy.alpha = (f * 2.3f - .86f).coerceIn(0f, 1f)
                }
            }
            launchAnimation = motion
            motion.start()
        }
        root.postDelayed({
            if (isFinishing || layer.parent == null) return@postDelayed
            shell.visibility = View.VISIBLE
            addressControl?.requestFocus()
            if (animated) layer.animate().alpha(0f).setDuration(160).withEndAction { root.removeView(layer) }
            else root.removeView(layer)
            maybeShowUpdatePopup()
        }, if (animated) 1_840L else 2_000L)
    }

    private fun render() {
        screenGeneration++
        remote.cancelLinkAction()
        if (!::root.isInitialized) return
        addressControl = null
        browserTitle = null
        tabsButton = null
        pageProgress = null
        securityLabel = null
        previousButton = null
        nextButton = null
        pageError = null
        body.removeAllViews()
        dock.removeAllViews()
        dockHolder.visibility = if (immersivePage || videoLayer != null) View.GONE else View.VISIBLE
        applyInsets()
        if (!pageVisible || active.url == null) renderHome() else renderBrowser()
    }

    private fun renderHome() {
        val background = ImageView(this).apply {
            setImageResource(R.drawable.torus_home)
            scaleType = if (wide) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_END
            if (!wide) alpha = .48f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        body.addView(background, FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            setPadding(spacing, dp(if (wide) 24 else 18), spacing, dp(20))
        }
        body.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        val content = column()
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))
        val brand = row()
        brand.addView(ImageView(this).apply {
            setImageResource(R.drawable.torus_mark)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(if (wide) 55 else 41), dp(if (wide) 55 else 41)))
        brand.addView(label(BRAND_NAME, if (wide) 21 else 18, weight = true), LinearLayout.LayoutParams(-2, -2))
        SelfUpdate.waiting()?.let { version ->
            brand.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            brand.addView(control(Str.f(R.string.update_to, version), Symbol.DOWNLOAD, small = true) { startUpdate() }, LinearLayout.LayoutParams(-2, dp(46)))
        }
        content.addView(brand, LinearLayout.LayoutParams(-1, -2))
        content.space(if (wide) 41 else 41)

        val hero = column()
        content.addView(hero, LinearLayout.LayoutParams(if (wide) dp(506) else -1, -2))
        hero.addView(label(Str.t(R.string.browse_the_web), if (wide) 51 else 37, weight = true).apply {
            isAccessibilityHeading = true
            letterSpacing = -.034f
        })
        hero.space(10)
        hero.addView(label(Str.t(R.string.enter_a_web_address_or_search), if (wide) 19 else 16, Colours.muted))
        hero.space(24)
        val address = control(Str.t(R.string.search_or_enter_address), Symbol.SEARCH, primary = true) { location() }
        address.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        address.minimumHeight = dp(if (wide) 60 else 57)
        address.setPadding(address.paddingLeft, dp(10), address.paddingRight, dp(10))
        (address.getChildAt(1) as? TextView)?.apply {
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        hero.addView(address, LinearLayout.LayoutParams(-1, -2))
        addressControl = address
        hero.space(16)
        val privacy = row()
        privacy.addView(Glyph(this, Symbol.LOCK), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        privacy.addView(label(if (store.historyEnabled) Str.t(R.string.local_history_is_on) else Str.t(R.string.history_is_off), 13, Colours.muted))
        hero.addView(privacy, LinearLayout.LayoutParams(-1, -2))
        hero.space(if (wide) 29 else 24)
        hero.addView(label(Str.t(R.string.favourites), if (wide) 21 else 19, weight = true).apply { isAccessibilityHeading = true })
        hero.space(11)
        val favourites = store.favourites().take(if (wide) 6 else 5)
        if (favourites.isEmpty()) {
            hero.addView(control(Str.t(R.string.add_a_favourite), Symbol.PLUS) { editFavourite(null) },
                LinearLayout.LayoutParams(if (wide) -2 else -1, -2))
        } else {
            val favScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val favRow = row()
            for (favourite in favourites) {
                val short = favourite.title.take(25)
                val item = control(short, Symbol.STAR, own = true) { openSavedAddress(favourite.url) }.apply {
                    contentDescription = favourite.title
                }
                favRow.addView(item, LinearLayout.LayoutParams(-2, dp(49)).apply { marginEnd = dp(8) })
            }
            favScroll.addView(favRow, FrameLayout.LayoutParams(-2, -2))
            hero.addView(favScroll, LinearLayout.LayoutParams(-1, -2))
        }

        val navigation = row().apply { setPadding(dp(if (wide) 32 else 6), dp(5), dp(if (wide) 32 else 6), dp(5)) }
        nav(navigation, Str.t(R.string.home), Symbol.HOME, selected = true) { addressControl?.requestFocus() }
        nav(navigation, Str.t(R.string.tabs), Symbol.TABS) { tabsPanel() }
        nav(navigation, Str.t(R.string.favourites), Symbol.STAR, compact = Str.t(R.string.saved)) { favouritesPanel() }
        nav(navigation, Str.t(R.string.settings), Symbol.SETTINGS) { settingsPanel() }
        dock.addView(navigation, LinearLayout.LayoutParams(-1, -2))
    }

    private fun nav(row: LinearLayout, title: String, symbol: Symbol, selected: Boolean = false, compact: String = title, action: () -> Unit) {
        val item = control(title, symbol, small = true, text = wide, radius = 2, selected = selected, action = action)
        if (!wide) {
            item.orientation = LinearLayout.VERTICAL
            item.setPadding(dp(2), dp(4), dp(2), dp(4))
            item.addView(label(compact, 10, weight = true, whole = true).apply {
                maxLines = 2
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(-1, -2))
        }
        row.addView(item, LinearLayout.LayoutParams(0, if (wide) dp(48) else -2, 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        })
    }

    private fun renderBrowser() {
        body.setBackgroundColor(Colours.ink)
        active.view?.let { web ->
            (web.parent as? ViewGroup)?.removeView(web)
            body.addView(web, FrameLayout.LayoutParams(-1, -1))
            web.onResume()
        }
        if (isTv) body.addView(remote.cursor, FrameLayout.LayoutParams(-1, -1))
        active.failure?.let { drawBrowserError(it) }
        val header = row().apply { setPadding(dp(if (wide) 32 else 10), dp(4), dp(if (wide) 32 else 10), dp(4)) }
        val address = control(Str.t(R.string.address_bar), Symbol.SEARCH, small = true, text = false, radius = 2) { location(active.url) }
        addressControl = address
        header.addView(address, LinearLayout.LayoutParams(dp(48), dp(48)))
        val pageLabel = column().apply {
            setPadding(dp(11), 0, dp(6), 0)
            isFocusable = false
            setOnClickListener { location(active.url) }
        }
        browserTitle = label(active.shownTitle, if (wide) 17 else 14, weight = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        securityLabel = label("", if (wide) 12 else 11, Colours.muted).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        pageLabel.addView(browserTitle)
        pageLabel.space(3)
        pageLabel.addView(securityLabel)
        header.addView(pageLabel, LinearLayout.LayoutParams(0, -2, 1f))
        tabsButton = control(Str.f(R.string.tabs_2, tabs.size), Symbol.TABS, small = true, text = wide, radius = 2) { tabsPanel() }
        header.addView(tabsButton)
        dock.addView(header, LinearLayout.LayoutParams(-1, -2))
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(Colours.sky)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        pageProgress = progress
        // On a TV the buttons are hidden while a page is in use, so the loading line sits on the page itself.
        if (isTv) body.addView(progress, FrameLayout.LayoutParams(-1, dp(3), Gravity.BOTTOM))
        else dock.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        val buttons = row().apply { setPadding(dp(if (wide) 24 else 3), dp(2), dp(if (wide) 24 else 3), dp(5)) }
        previousButton = browserButton(buttons, Str.t(R.string.back), Symbol.BACK) { if (!active.back()) showHome() }
        nextButton = browserButton(buttons, Str.t(R.string.forward), Symbol.NEXT) { active.forward() }
        browserButton(buttons, Str.t(R.string.reload), Symbol.REFRESH) { active.reload() }
        if (isTv) {
            browserButton(buttons, Str.t(R.string.page_links), Symbol.LINK) { focusPage(RemoteMode.LINKS) }
            browserButton(buttons, Str.t(R.string.pointer), Symbol.POINT) { focusPage(RemoteMode.POINTER) }
        } else browserButton(buttons, Str.t(R.string.home), Symbol.HOME) { showHome() }
        if (wide) browserButton(buttons, Str.t(R.string.favourite), Symbol.STAR) { saveCurrent() }
        // A page already fills the screen on a TV.
        if (!isTv) browserButton(buttons, Str.t(R.string.fullscreen), Symbol.FULL) { toggleFullscreen() }
        browserButton(buttons, Str.t(R.string.menu), Symbol.MORE) { browserPanel() }
        dock.addView(buttons, LinearLayout.LayoutParams(-1, -2))
        pageChanged(active)
    }

    private fun browserButton(row: LinearLayout, title: String, icon: Symbol, action: () -> Unit): Control {
        val button = control(title, icon, small = true, text = wide, radius = 2, action = action)
        val margin = dp(if (wide) 3 else 1)
        row.addView(button, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
            marginStart = margin
            marginEnd = margin
        })
        return button
    }

    fun control(title: String, symbol: Symbol? = null, small: Boolean = false, text: Boolean = true,
                radius: Int = 12, primary: Boolean = false, selected: Boolean = false, own: Boolean = false,
                action: () -> Unit): Control =
        Control(this, title, symbol, small, text, radius, primary, selected, own, action)

    fun isTabVisible(tab: BrowserTab) = pageVisible && tabs.getOrNull(index) === tab

    fun canDispatchRemote(tab: BrowserTab, web: WebView, mode: RemoteMode) =
        isTabVisible(tab) && tab.view === web && tab.failure == null && videoLayer == null &&
            remoteMode == mode && currentFocus === web && hasWindowFocus()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) remote.cancelLinkAction()
    }

    fun pageChanged(tab: BrowserTab) {
        if (!isTabVisible(tab)) return
        browserTitle?.text = tab.shownTitle
        securityLabel?.text = if (tab.url?.startsWith("https://") == true) {
            "HTTPS  ·  ${Address.host(tab.url)}"
        } else Str.f(R.string.unsecured_http, Address.host(tab.url))
        securityLabel?.setTextColor(if (tab.url?.startsWith("http://") == true) Colours.amber else Colours.muted)
        pageProgress?.visibility = if (tab.progress in 1..99 && tab.failure == null) View.VISIBLE else View.INVISIBLE
        pageProgress?.progress = tab.progress
        previousButton?.isEnabled = true
        nextButton?.isEnabled = tab.canForward()
    }

    /** A page has come up. With the buttons hidden, name each new site once and say how to get them back. */
    fun pageShown(tab: BrowserTab) {
        if (!isTv || !isTabVisible(tab) || remoteMode == RemoteMode.TOOLBAR || videoLayer != null) return
        val site = Address.host(tab.url)
        if (site.isBlank() || site == namedSite) return
        namedSite = site
        message(if (tab.url?.startsWith("http://") == true) Str.f(R.string.unsecured_http_press_back_for_the, site)
            else Str.f(R.string.press_back_for_the_browser_buttons, site))
    }

    /** A page has finished loading: start the remote on something, unless the page already has. */
    fun pageReady(tab: BrowserTab) {
        val web = tab.view ?: return
        if (!isTv || !isTabVisible(tab)) return
        holdPageFocus()
        if (canDispatchRemote(tab, web, RemoteMode.LINKS)) remote.initialLinkFocus(web)
    }

    fun clearPageError(tab: BrowserTab) {
        if (isTabVisible(tab)) {
            pageError?.let(body::removeView)
            pageError = null
            pageChanged(tab)
        }
    }

    fun showBrowserError(tab: BrowserTab, error: String) {
        tab.navigationFailed()
        tab.failure = error
        if (!isTabVisible(tab)) return
        drawBrowserError(error)
        pageChanged(tab)
        if (remoteMode != RemoteMode.TOOLBAR) focusToolbar()
    }

    private fun drawBrowserError(error: String) {
        pageError?.let(body::removeView)
        val panel = column().apply {
            gravity = Gravity.CENTER
            setPadding(dp(23), dp(20), dp(23), dp(20))
            setBackgroundColor(Colours.ink)
            isClickable = true
        }
        panel.addView(Glyph(this, Symbol.ALERT, Colours.amber), LinearLayout.LayoutParams(dp(36), dp(36)))
        panel.space(14)
        panel.addView(label(Str.t(R.string.page_unavailable), if (wide) 26 else 22, weight = true))
        panel.space(11)
        panel.addView(label(Words.show(error), 15, Colours.muted).apply { gravity = Gravity.CENTER })
        panel.space(20)
        val actions = row()
        actions.addView(control(Str.t(R.string.retry), Symbol.REFRESH, primary = true) { active.reload() })
        actions.addView(control(Str.t(R.string.address_bar), Symbol.SEARCH) { location(active.url) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        panel.addView(actions)
        active.supportPage?.let { support ->
            panel.space(9)
            panel.addView(control(Str.t(support.fallbackLabel), Symbol.LINK, primary = true) { openSavedAddress(support.fallback) })
            panel.space(7)
            if (support == SupportPage.PRIVACY) {
                panel.addView(control(Str.t(R.string.read_torus_tv_browser_privacy), Symbol.LOCK) { localPrivacyPanel() })
            } else {
                panel.addView(control(Str.t(R.string.about_this_installed_version), Symbol.INFO) { aboutPanel() })
            }
        }
        body.addView(panel, FrameLayout.LayoutParams(-1, -1))
        pageError = panel
    }

    fun openSupportPage(page: SupportPage) {
        openAddress(page.address, false, page)
    }

    fun recoverSupportPage(tab: BrowserTab, web: WebView, support: SupportPage) {
        showBrowserError(tab, "The Torus page is currently unavailable.")
        val revision = tab.navigationRevision
        web.post {
            if (!isTabVisible(tab) || tab.view !== web || tab.navigationRevision != revision ||
                tab.supportPage != support || tab.url != support.address) return@post
            if (support == SupportPage.PRIVACY) localPrivacyPanel()
            else {
                tab.supportPage = null
                message(if (support == SupportPage.UPDATES) Str.t(R.string.opening_torus_updates) else Str.t(R.string.opening_the_torus_app_catalogue))
                openTabAddress(tab, support.fallback)
            }
        }
    }

    fun openSavedAddress(raw: String, new: Boolean = false) {
        val address = Address.validated(raw) ?: return message(Str.t(R.string.this_web_address_is_invalid))
        openAddress(address, new)
    }

    fun openUserAddress(raw: String, new: Boolean = false) {
        Address.validated(raw.trim())?.let { openAddress(it, new); return }
        when (val result = Address.interpret(raw)) {
            is Destination.Search -> {
                val submit: (SearchEngine) -> Unit = { provider ->
                    val address = provider.addressFor(result.query)
                    if (address != null) openAddress(address, new)
                    else showMessagePanel(Str.t(R.string.search_is_too_long), Str.t(R.string.shorten_the_query_and_submit_it))
                }
                val search = store.engine
                if (search == null) enginePanel(submit) else submit(search)
            }
            is Destination.Unsupported -> message(Words.show(result.reason))
            is Destination.Web -> openAddress(result.url, new)
        }
    }

    private fun openAddress(address: String, new: Boolean, support: SupportPage? = null) {
        val origin = Address.origin(address) ?: return
        val next = {
            val target = if (new) addTab() else active
            if (target != null) {
                target.supportPage = support
                openTabAddress(target, address)
            }
        }
        if (address.startsWith("http://") && origin !in shield.httpOrigins) {
            confirmHttp(address) { shield.httpOrigins.add(origin); next() }
        } else next()
    }

    fun openTabAddress(tab: BrowserTab, address: String, history: Boolean = false) {
        if (sessionEnding || isFinishing || tab !in tabs) return
        val url = Address.validated(address) ?: return
        if (siteData.requiresRestart) {
            if (siteData.needsIsolatedDirectory) app.preferLegacyDirectory()
            showMessagePanel(Str.t(R.string.browser_needs_to_reopen),
                Str.t(R.string.close_and_reopen_torus_to_start), Str.t(R.string.close_torus)) { closeProcess() }
            return
        }
        if (url.startsWith("http://") && Address.origin(url)?.let { it in shield.httpOrigins } != true) {
            confirmHttp(url) {
                Address.origin(url)?.let(shield.httpOrigins::add)
                openTabAddress(tab, url, history)
            }
            return
        }
        hideVideo()
        pageError?.let(body::removeView)
        val engine = runCatching { tab.prepare(url, history) }.getOrElse {
            tab.url = url
            tab.failure = Str.t(R.string.android_system_webview_could_not_start)
            if (tab === active) { pageVisible = true; render(); if (isTv) focusToolbar() }
            return
        }
        tab.touchedAt = System.currentTimeMillis()
        if (tab === active) {
            pageVisible = true
            render()
            namedSite = null
            if (isTv) enterPage()
        }
        engine.loadUrl(url)
        trimTabs()
    }

    fun blockedHttp(tab: BrowserTab, url: String, userGesture: Boolean) {
        if (!isTabVisible(tab)) return
        if (userGesture) {
            confirmHttp(url) {
                Address.origin(url)?.let(shield.httpOrigins::add)
                openTabAddress(tab, url)
            }
        } else {
            showBrowserError(tab, "An unsecured redirect was blocked. Enter the HTTP address directly to approve it.")
        }
    }

    private fun updateTabCount() {
        val button = tabsButton ?: return
        val title = Str.f(R.string.tabs_2, tabs.size)
        button.contentDescription = title
        (button.getChildAt(1) as? TextView)?.text = title
    }

    private fun trimTabs() {
        tabs.filter { it !== active && it.view != null }.sortedByDescending { it.touchedAt }
            .drop(1).forEach { it.release() }
    }

    fun selectTab(position: Int) {
        if (position !in tabs.indices) return
        pauseActive()
        hideVideo()
        index = position
        active.touchedAt = System.currentTimeMillis()
        pageVisible = active.url != null
        immersivePage = false
        remoteMode = RemoteMode.TOOLBAR
        remote.cursor.visibility = View.GONE
        applyFullscreen(false)
        if (pageVisible && active.view == null && active.failure == null) {
            val target = active.url ?: return
            openTabAddress(active, target, true)
        } else {
            render()
            if (isTv && pageVisible) enterPage() else addressControl?.requestFocus()
        }
        trimTabs()
    }

    fun addTab(): BrowserTab? {
        if (tabs.size >= 8) {
            message(Str.t(R.string.eight_tabs_are_open_close_one))
            return null
        }
        val tab = BrowserTab(this)
        tabs.add(tab)
        selectTab(tabs.lastIndex)
        return tab
    }

    fun closeTab(position: Int) {
        if (position !in tabs.indices) return
        val closingActive = position == index
        if (closingActive) hideVideo()
        tabs.removeAt(position).release()
        if (tabs.isEmpty()) tabs.add(BrowserTab(this))
        if (position < index) index--
        index = index.coerceIn(0, tabs.lastIndex)
        if (closingActive) selectTab(index)
        else updateTabCount()
    }

    fun showHome() {
        pauseActive()
        hideVideo()
        pageVisible = false
        immersivePage = false
        applyFullscreen(false)
        remoteMode = RemoteMode.TOOLBAR
        remote.cursor.visibility = View.GONE
        render()
        addressControl?.requestFocus()
        maybeShowUpdatePopup()
    }

    /**
     * The update box: when torusapps.com has a newer browser, it comes up by itself on the home screen with
     * "Update now" and "Later". It shows once each time the browser is opened, so Later (or Back) keeps it away
     * until the next time. It never covers a web page, a video or another panel.
     */
    /** Left open on its home screen: look for a new version again every hour. */
    private val hourlyUpdateCheck: Runnable = object : Runnable {
        override fun run() {
            if (visible && !isFinishing && !pageVisible && videoLayer == null && store.autoUpdate) applicationContext.let { app -> Thread { SelfUpdate.check(app, fetch = true) }.apply { name = "torus-update"; start() } }
            root.postDelayed(this, 3_600_000L)
        }
    }

    private fun maybeShowUpdatePopup(delayMs: Long = 1_500L) {
        val v = SelfUpdate.waiting() ?: return
        if (popupShownFor == v) return
        fun quiet() = visible && !isFinishing && !pageVisible && videoLayer == null && shell.visibility == View.VISIBLE &&
            Panel.openCount == 0 && SelfUpdate.state.phase != SelfUpdate.Phase.DOWNLOADING && SelfUpdate.state.phase != SelfUpdate.Phase.INSTALLING
        if (!quiet()) return
        root.postDelayed({
            if (popupShownFor == v || SelfUpdate.waiting() != v || !quiet()) return@postDelayed
            popupShownFor = v
            panel(Str.f(R.string.torus_tv_browser_is_ready, v), Str.t(R.string.a_new_version_is_out_on)) {
                action(Str.t(R.string.update_now), Symbol.DOWNLOAD, primary = true) { startUpdate() }
                action(Str.t(R.string.later), Symbol.CLOSE) {}
            }
        }, delayMs)
    }

    fun rebuildHome() {
        if (!pageVisible) { render(); addressControl?.requestFocus() }
    }

    fun endSession(exit: Boolean = false) {
        if (sessionEnding) return
        sessionEnding = true
        hideVideo()
        tabs.forEach { it.release() }
        tabs.clear()
        tabs.add(BrowserTab(this))
        index = 0
        shield.exceptions.clear()
        shield.httpOrigins.clear()
        showHome()

        val deadline = Runnable {
            if (!isFinishing && !isDestroyed) {
                sessionPanel = panel(Str.t(R.string.still_clearing_this_session),
                    Str.t(R.string.you_can_wait_here_or_close)) {
                    action(Str.t(R.string.keep_waiting), Symbol.BACK, primary = true) {}
                    action(Str.t(R.string.close_torus), Symbol.END) { closeProcess() }
                }
            }
        }
        sessionDeadline = deadline
        root.postDelayed(deadline, 7000L)

        var filesSettled = false
        var restartRequested = false
        fun restartWhenFilesSettle() {
            if (filesSettled && restartRequested && !isFinishing && !isDestroyed) closeProcess()
        }
        files.cancelSession {
            filesSettled = true
            restartWhenFilesSettle()
        }
        val restart = {
            restartRequested = true
            restartWhenFilesSettle()
        }
        if (!siteDataDelegate.isInitialized()) finishSession(exit)
        else if (!app.directoryReady || siteData.requiresRestart) restart()
        else siteData.end({ finishSession(exit) }, restart)
    }

    private fun finishSession(exit: Boolean) {
        if (isFinishing || isDestroyed) return
        sessionDeadline?.let(root::removeCallbacks)
        sessionDeadline = null
        sessionPanel?.dismiss()
        sessionPanel = null
        sessionEnding = false
        if (exit) {
            sessionRetired = true
            finishAndRemoveTask()
        } else message(Str.t(R.string.session_ended_tabs_and_temporary_site))
    }

    private fun closeProcess() {
        finishAndRemoveTask()
        Process.killProcess(Process.myPid())
    }

    fun message(text: String) {
        if (!isFinishing && !isDestroyed) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun pauseActive() {
        tabs.getOrNull(index)?.dismissAuthentication()
        tabs.getOrNull(index)?.view?.let {
            pauseVideo(it)
            it.onPause()
        }
    }

    fun pauseVideo(web: WebView) {
        web.evaluateJavascript(RemotePage.PAUSE, null)
    }

    override fun onStart() {
        super.onStart()
        current = this
        visible = true
        SelfUpdate.listener = { onUpdateState() }
        onUpdateState()
        SelfUpdate.justUpdatedFrom(this)?.let { message(Str.f(R.string.updated_to_version, BuildConfig.VERSION_NAME)) }
        val app = applicationContext
        if (waitingForInstallPermission) {
            waitingForInstallPermission = false
            if (SelfUpdate.allowed(this)) startUpdate()
        } else if (store.autoUpdate) {
            // Every time the browser is opened (calls a few seconds apart count as one).
            if (System.currentTimeMillis() - store.lastUpdateCheck > 10_000L)
                Thread { SelfUpdate.check(app, fetch = true) }.apply { name = "torus-update"; start() }
            if (!store.askedInstallPermission && !SelfUpdate.allowed(this))
                root.postDelayed({ if (visible && !isFinishing && !store.askedInstallPermission) askInstallPermission(then = false) }, 2_600L)
        }
        tabs.firstNotNullOfOrNull { it.view }?.resumeTimers()
        if (pageVisible) tabs.getOrNull(index)?.view?.onResume()
        root.removeCallbacks(hourlyUpdateCheck)
        root.postDelayed(hourlyUpdateCheck, 3_600_000L)
    }

    override fun onStop() {
        visible = false
        root.removeCallbacks(hourlyUpdateCheck)
        if (!isChangingConfigurations) popupShownFor = null
        if (current === this) SelfUpdate.listener = null
        pauseActive()
        tabs.firstNotNullOfOrNull { it.view }?.pauseTimers()
        super.onStop()
    }

    /** Draws the browser again after its language has changed. Tabs and pages stay as they are. */
    fun languageChanged() {
        render()
        if (isTv && pageVisible && remoteMode != RemoteMode.TOOLBAR) focusPage(remoteMode)
        else if (isTv) addressControl?.requestFocus()
    }

    override fun onConfigurationChanged(config: Configuration) {
        super.onConfigurationChanged(config)
        render()
        if (isTv && pageVisible && remoteMode != RemoteMode.TOOLBAR) focusPage(remoteMode)
        else if (isTv) addressControl?.requestFocus()
    }

    override fun onDestroy() {
        launchAnimation?.cancel()
        hideVideo()
        sessionDeadline?.let(root::removeCallbacks)
        sessionPanel?.dismiss()
        files.cancelSession()
        tabs.forEach { it.release() }
        if (!sessionEnding && !sessionRetired && siteDataDelegate.isInitialized()) siteData.detach()
        io.shutdown()
        if (current === this) current = null
        super.onDestroy()
    }

    /** Keeps the update line, the home-screen button and any pressed Update in step with the updater. */
    fun onUpdateState() {
        val s = SelfUpdate.state
        updateText?.text = updateLine(s)
        val waiting = SelfUpdate.waiting()
        if (waiting != shownUpdate) {
            shownUpdate = waiting
            rebuildHome()
            if (updatePanel != null) updatesPanel()
        }
        maybeShowUpdatePopup()
        when (s.phase) {
            SelfUpdate.Phase.READY -> if (updateWanted && visible) installNow()
            SelfUpdate.Phase.FAILED -> if (updateWanted || checkWanted) {
                updateWanted = false; checkWanted = false
                if (updatePanel == null) message(updateLine(s))
            }
            SelfUpdate.Phase.UP_TO_DATE -> if (updateWanted || checkWanted) {
                updateWanted = false; checkWanted = false
                if (updatePanel == null) message(Str.t(R.string.you_have_the_newest_version))
            }
            SelfUpdate.Phase.IDLE -> if (checkWanted) {
                checkWanted = false
                if (updatePanel == null && s.version != null) message(Str.f(R.string.version_is_available, s.version))
            }
            else -> {}
        }
    }

    companion object {
        /** The open browser window, so the installer's "Update?" box can be shown over it. */
        @Volatile var current: MainActivity? = null
        @Volatile var visible = false
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!files.result(requestCode, resultCode, data)) super.onActivityResult(requestCode, resultCode, data)
    }

    fun copy(label: String, value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        if (Build.VERSION.SDK_INT < 33) message(Str.t(R.string.copied))
    }

    fun paste(): String? =
        getSystemService(ClipboardManager::class.java).primaryClip?.let {
            if (it.itemCount > 0) it.getItemAt(0).text?.toString()?.take(MAX_WEB_URL) else null
        }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        holdPageFocus()
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (code == KeyEvent.KEYCODE_MENU && pageVisible) {
                if (event.repeatCount == 0) browserPanel()
                return true
            }
            if (code == KeyEvent.KEYCODE_ESCAPE && pageVisible) { onBackPressed(); return true }
            // Up from the top row of buttons goes back to the page.
            if (isTv && code == KeyEvent.KEYCODE_DPAD_UP && pageVisible && videoLayer == null && remoteMode == RemoteMode.TOOLBAR &&
                active.failure == null && currentFocus.let { it != null && (it === addressControl || it === tabsButton) }) {
                enterPage()
                return true
            }
            if (pageVisible && remote.isMediaKey(code)) {
                if (videoLayer != null && super.dispatchKeyEvent(event)) return true
                val fallback = KeyEvent(event)
                if (remote.media(code) {
                    if (!dispatchNativeMedia(fallback) && fallback.repeatCount == 0) {
                        message(Str.t(R.string.use_the_player_controls_for_this))
                    }
                }) return true
            }
            if (event.isCtrlPressed && code == KeyEvent.KEYCODE_L) { location(active.url); return true }
            if (event.isCtrlPressed && code == KeyEvent.KEYCODE_T) { if (addTab() != null) location(); return true }
            if (event.isCtrlPressed && code == KeyEvent.KEYCODE_F && pageVisible) { findPanel(); return true }
        }
        if (isTv && pageVisible && videoLayer == null && remoteMode != RemoteMode.TOOLBAR &&
            currentFocus === active.view && remote.dispatch(event, remoteMode)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun dispatchNativeMedia(event: KeyEvent): Boolean = super.dispatchKeyEvent(event)

    @Deprecated("Delegates the Android Back button to browser navigation.")
    override fun onBackPressed() {
        when {
            videoLayer != null -> hideVideo()
            immersivePage -> { toggleFullscreen() }
            remoteMode != RemoteMode.TOOLBAR -> focusToolbar()
            pageVisible && active.back() -> if (isTv && pageVisible) enterPage()
            pageVisible -> showHome()
            else -> endSession(exit = true)
        }
    }

    fun focusPage(mode: RemoteMode) {
        val web = active.view ?: return
        if (active.failure != null) return
        remote.cancelLinkAction()
        remoteMode = mode
        pageMode = mode
        syncDock()
        remote.cursor.visibility = if (mode == RemoteMode.POINTER) View.VISIBLE else View.GONE
        web.requestFocus()
        if (mode == RemoteMode.LINKS) remote.initialLinkFocus(web)
    }

    /** On a TV: give the page the whole screen. Back brings the browser buttons up again. */
    private fun enterPage() {
        if (active.view != null && active.failure == null) focusPage(pageMode) else focusToolbar()
    }

    /** With the buttons hidden there is nothing else on screen to select, so the remote must always be on the page. */
    private fun holdPageFocus() {
        val web = active.view ?: return
        if (isTv && pageVisible && remoteMode != RemoteMode.TOOLBAR && videoLayer == null && active.failure == null && currentFocus == null) web.requestFocus()
    }

    /** The browser buttons are hidden in fullscreen and, on a TV, while the remote is on the page. */
    private fun syncDock() {
        if (videoLayer != null) return
        val hidden = immersivePage || isTv && pageVisible && remoteMode != RemoteMode.TOOLBAR
        dockHolder.visibility = if (hidden) View.GONE else View.VISIBLE
    }

    private fun focusToolbar() {
        remote.leavePage(active.view)
        remoteMode = RemoteMode.TOOLBAR
        syncDock()
        remote.cursor.visibility = View.GONE
        addressControl?.requestFocus()
    }

    fun toggleFullscreen() {
        if (!pageVisible || active.view == null) return
        immersivePage = !immersivePage
        dockHolder.visibility = if (immersivePage) View.GONE else View.VISIBLE
        applyFullscreen(immersivePage)
        applyInsets()
        if (immersivePage) {
            message(Str.t(R.string.use_back_to_show_browser_controls))
        } else focusToolbar()
    }

    fun showVideo(custom: View, callback: WebChromeClient.CustomViewCallback) {
        if (videoLayer != null) { callback.onCustomViewHidden(); return }
        val container = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isFocusableInTouchMode = true }
        container.addView(custom, FrameLayout.LayoutParams(-1, -1))
        root.addView(container, FrameLayout.LayoutParams(-1, -1))
        videoLayer = container
        videoCallback = callback
        hidDockForVideo = dockHolder.visibility != View.VISIBLE
        dockHolder.visibility = View.GONE
        applyFullscreen(true)
        custom.requestFocus()
    }

    fun hideVideo() {
        val container = videoLayer ?: return
        videoLayer = null
        val callback = videoCallback
        videoCallback = null
        root.removeView(container)
        container.removeAllViews()
        callback?.onCustomViewHidden()
        dockHolder.visibility = if (hidDockForVideo) View.GONE else View.VISIBLE
        applyFullscreen(immersivePage)
        syncDock()
        if (isTv) { if (pageVisible) enterPage() else focusToolbar() }
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (fullscreen || isTv) hide(WindowInsets.Type.systemBars()) else show(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (fullscreen || isTv) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else 0
        }
        root.requestApplyInsets()
    }

    fun animationsEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled() &&
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
}
