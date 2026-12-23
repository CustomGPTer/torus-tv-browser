// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import android.view.Gravity
import android.view.View
import android.view.KeyEvent
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.HttpAuthHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.DateFormat
import java.util.Date

internal class Panel(val host: MainActivity, title: String, detail: String, private val keyboard: Boolean) {
    val dialog = Dialog(host)
    val stack = host.column()
    private val scroll = ScrollView(host)
    private var first: View? = null
    var initialFocus: View? = null
    var afterDismiss: () -> Unit = {}

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val frame = host.column().apply {
            setPadding(host.dp(20), host.dp(17), host.dp(20), host.dp(18))
            background = host.round(Colours.dock, 22, Colours.border)
        }
        val header = host.row()
        header.addView(host.label(title, if (host.wide) 28 else 23, weight = true).apply {
            isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(host.control("Close", Symbol.CLOSE, small = true, text = false) { dialog.dismiss() },
            LinearLayout.LayoutParams(host.dp(48), host.dp(48)).apply { marginStart = host.dp(7) })
        frame.addView(header, LinearLayout.LayoutParams(-1, -2))
        if (detail.isNotBlank()) {
            frame.space(9)
            frame.addView(host.label(detail, if (host.wide) 16 else 15, Colours.muted).apply {
                setLineSpacing(host.dp(2).toFloat(), 1.06f)
            })
        }
        frame.space(14)
        scroll.addView(stack, FrameLayout.LayoutParams(-1, -2))
        scroll.isFillViewport = false
        scroll.clipToPadding = false
        scroll.isVerticalScrollBarEnabled = false
        val maxHeight = host.resources.configuration.screenHeightDp - when {
            host.wide -> 122
            keyboard -> 330
            else -> 158
        }
        frame.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        scroll.addOnLayoutChangeListener { view, _, top, _, bottom, _, _, _, _ ->
            val limit = host.dp(maxHeight.coerceAtLeast(if (keyboard) 170 else 105))
            if (bottom - top > limit) view.layoutParams = view.layoutParams.apply { height = limit }
        }
        dialog.setContentView(frame)
    }

    fun add(view: View, height: Int = -2, bottom: Int = 8) {
        if (first == null && view.isFocusable) first = view
        stack.addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else host.dp(height)).apply {
            bottomMargin = host.dp(bottom)
        })
    }

    fun text(value: String, muted: Boolean = true) =
        add(host.label(value, 15, if (muted) Colours.muted else Colours.strong).apply { setLineSpacing(host.dp(2).toFloat(), 1.05f) })

    fun section(value: String) {
        stack.space(7)
        add(host.label(value, 15, Colours.sky, weight = true).apply { isAccessibilityHeading = true })
    }

    fun action(title: String, icon: Symbol? = null, primary: Boolean = false, close: Boolean = true,
               onClick: () -> Unit): Control {
        val button = host.control(title, icon, primary = primary) {
            if (close) dialog.dismiss()
            onClick()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        add(button)
        return button
    }

    fun field(hint: String, start: String? = null, type: Int = InputType.TYPE_CLASS_TEXT,
              maxLength: Int = 4096, ime: Int = EditorInfo.IME_ACTION_DONE): EditText {
        val input = EditText(host).apply {
            isSingleLine = true
            setTextColor(Colours.strong)
            setHintTextColor(Colours.muted)
            background = host.states(13)
            setPadding(host.dp(13), 0, host.dp(13), 0)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO
            }
            this.hint = hint
            textSize = 16f
            inputType = type
            imeOptions = ime or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            setText(start.orEmpty())
        }
        add(input, 53)
        return input
    }

    fun show() {
        if (host.isFinishing || host.isDestroyed) return
        val original = host.currentFocus
        openCount++
        dialog.setOnDismissListener {
            openCount = (openCount - 1).coerceAtLeast(0)
            afterDismiss()
            original?.post { if (original.isShown) original.requestFocus() }
        }
        dialog.show()
        val size = host.resources.configuration.screenWidthDp
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(if (host.isTv) .76f else .66f)
            setLayout(host.dp((size - if (host.wide) 95 else 24).coerceIn(230, if (host.wide) 680 else 500)), -2)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (keyboard && !host.isTv) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                else WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
            if (Build.VERSION.SDK_INT < 33) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= 30 && host.isTv && !keyboard) {
                insetsController?.hide(android.view.WindowInsets.Type.systemBars())
            }
        }
        val focus = initialFocus ?: first
        focus?.requestFocus()
        if (keyboard && !host.isTv && focus is EditText) {
            focus.postDelayed({
                if (dialog.isShowing) host.getSystemService(InputMethodManager::class.java)
                    .showSoftInput(focus, InputMethodManager.SHOW_IMPLICIT)
            }, 140)
        }
    }

    fun dismiss() = dialog.dismiss()

    companion object {
        /** How many panels are on screen, so the update box never opens over another one. */
        @Volatile var openCount = 0
    }
}

internal fun MainActivity.panel(title: String, detail: String = "", keyboard: Boolean = false, body: Panel.() -> Unit) =
    Panel(this, title, detail, keyboard).also { it.body(); it.show() }

internal fun MainActivity.showMessagePanel(title: String, detail: String, action: String = "Done", onDone: () -> Unit = {}) {
    panel(title, detail) { this.action(action, Symbol.CHECK, primary = true, onClick = onDone) }
}

internal fun MainActivity.location(current: String? = null) {
    val keyboardType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    panel("Address bar", keyboard = true) {
        val input = field("Search or enter a web address", current, keyboardType, maxLength = MAX_WEB_URL, ime = EditorInfo.IME_ACTION_GO)
        initialFocus = input
        if (current != null) input.selectAll()
        val shortcutScroll = HorizontalScrollView(this@location).apply { isHorizontalScrollBarEnabled = false }
        val shortcuts = row()
        shortcutScroll.addView(shortcuts, FrameLayout.LayoutParams(-2, -2))
        for (value in listOf("https://", ".com", ".co.uk", ".org", "Paste")) {
            val btn = control(value, small = true) {
                val content = if (value == "Paste") paste() else value
                if (!content.isNullOrEmpty()) {
                    val start = input.selectionStart.coerceAtLeast(0)
                    val end = input.selectionEnd.coerceAtLeast(0)
                    if (value == "https://" && start == end && input.text.isNotEmpty()) {
                        if (!input.text.startsWith("https://") && !input.text.startsWith("http://")) input.text.insert(0, content)
                    } else input.text.replace(minOf(start, end), maxOf(start, end), content)
                    input.requestFocus()
                    input.setSelection(input.text.length)
                } else message("No text to paste")
            }
            shortcuts.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        add(shortcutScroll)
        val submit = {
            val value = input.text.toString()
            if (value.isBlank()) input.error = "Enter an address or search"
            else { dismiss(); openUserAddress(value) }
        }
        action("Go", Symbol.SEARCH, primary = true, close = false, onClick = submit)
        input.setOnEditorActionListener { _, action, key ->
            if (key == null && action == EditorInfo.IME_ACTION_GO) {
                submit()
                true
            } else if (key != null && key.hasNoModifiers() &&
                (key.keyCode == android.view.KeyEvent.KEYCODE_ENTER || key.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) submit()
                true
            } else false
        }
        val matches = column()
        add(matches, bottom = 0)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                matches.removeAllViews()
                for (favourite in store.suggestions(s.toString())) {
                    matches.addView(control(favourite.title, Symbol.STAR) {
                        dismiss(); openSavedAddress(favourite.url)
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
                }
            }
            override fun afterTextChanged(p0: Editable?) = Unit
        })
    }
}

internal fun MainActivity.enginePanel(onChosen: (SearchEngine) -> Unit = {}) {
    panel("Search engine", "Your queries are sent to the provider you select when you submit a search.") {
        for (engine in SearchEngine.entries) {
            action(engine.label + if (store.engine == engine) "  ·  Selected" else "", Symbol.SEARCH) {
                store.engine = engine
                onChosen(engine)
            }
        }
        action("Choose later", Symbol.CLOSE) {}
    }
}

internal fun MainActivity.confirmHttp(url: String, proceed: () -> Unit) =
    panel("Unsecured HTTP", "${Address.origin(url)} uses an unencrypted connection. Allow this page address for the session. Other people on the network may see or alter what it sends, including content loaded by the page.") {
        action("Cancel", Symbol.CLOSE, primary = true) {}
        action("Open HTTP site", Symbol.ALERT, onClick = proceed)
    }

internal fun MainActivity.confirmExternal(uri: String) {
    if (!Address.external(uri)) return
    val target = Uri.parse(uri)
    val label = target.schemeSpecificPart.substringBefore('?').take(140)
    panel("Open another app?", label) {
        action("Cancel", Symbol.CLOSE, primary = true) {}
        action("Open", Symbol.LINK) {
            try {
                val mode = if (target.scheme == "mailto") Intent.ACTION_SENDTO else Intent.ACTION_VIEW
                startActivity(Intent(mode, target))
            } catch (_: ActivityNotFoundException) {
                showMessagePanel("No compatible app", label, "Copy address") { copy("Address", label) }
            }
        }
    }
}

internal fun MainActivity.confirmHttpAuth(tab: BrowserTab, handler: HttpAuthHandler, host: String, realm: String) {
    val origin = tab.authenticationOrigin()
    val web = tab.view
    if (web == null || origin?.startsWith("https://") != true || !isTabVisible(tab) ||
        !Address.host(origin).removeSurrounding("[", "]").equals(host.removeSurrounding("[", "]"), ignoreCase = true)) {
        handler.cancel()
        return
    }
    val revision = tab.navigationRevision
    var resolved = false
    val popup = panel("Site sign-in", "$origin · ${realm.take(100)}", keyboard = true) {
        val user = field("Username", ime = EditorInfo.IME_ACTION_NEXT)
        val secret = field("Password", type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        initialFocus = user
        action("Sign in", Symbol.LOCK, primary = true, close = false) {
            if (!resolved && isTabVisible(tab) && tab.view === web && tab.navigationRevision == revision &&
                tab.authenticationOrigin() == origin) {
                resolved = true
                handler.proceed(user.text.toString(), secret.text.toString())
            }
            secret.text.clear()
            dismiss()
        }
    }
    val cancel = {
        if (!resolved) {
            resolved = true
            handler.cancel()
        }
        popup.dismiss()
    }
    tab.watchAuthentication(cancel)
    popup.afterDismiss = {
        tab.forgetAuthentication(cancel)
        if (!resolved) {
            resolved = true
            handler.cancel()
        }
    }
    if (!popup.dialog.isShowing) cancel()
}

internal fun MainActivity.tabsPanel() {
    panel("Tabs", "${tabs.size} of 8 open · tabs are cleared when the session ends.") {
        action("New tab", Symbol.PLUS, primary = true) { if (addTab() != null) location() }
        for ((position, tab) in tabs.withIndex()) {
            val item = row()
            val heading = tab.title.ifBlank { "Web page" }.take(100)
            val selector = control(if (position == index) "$heading  ·  Current" else heading, Symbol.TABS, selected = position == index) {
                dismiss()
                selectTab(position)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            item.addView(selector, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control("Close $heading", Symbol.CLOSE, text = false) {
                dismiss(); closeTab(position); tabsPanel()
            }, LinearLayout.LayoutParams(dp(50), -2).apply { marginStart = dp(8) })
            add(item)
        }
        action("End session", Symbol.END) { endPanel() }
    }
}

internal fun MainActivity.saveCurrent() {
    val url = active.url ?: return
    val existing = store.favourites().firstOrNull { it.url == url }
    editFavourite(existing ?: Favourite(active.title, url), updating = existing != null)
}

internal fun MainActivity.editFavourite(item: Favourite?, updating: Boolean = item != null) {
    panel(if (updating) "Edit favourite" else "Add a favourite", keyboard = true) {
        val name = field("Name", item?.title, maxLength = 160, ime = EditorInfo.IME_ACTION_NEXT)
        val address = field("Web address", item?.url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, maxLength = MAX_WEB_URL)
        val folder = field("Folder name (optional)", item?.folder, maxLength = BookmarkFile.MAX_FOLDER)
        initialFocus = name
        action("Save favourite", Symbol.CHECK, primary = true, close = false) {
            val dest = Address.webEntry(address.text.toString())
            if (dest == null) { address.error = "Enter a valid web address"; return@action }
            val value = Favourite(name.text.toString().trim().ifBlank { Address.host(dest) },
                dest, folder.text.toString().split('/').map(String::trim).filter(String::isNotEmpty).joinToString("/"))
            when (store.editFavourite(item.takeIf { updating }, value)) {
                FavouriteEdit.SAVED -> { dismiss(); rebuildHome(); message("Favourite saved") }
                FavouriteEdit.DUPLICATE -> {
                    folder.error = "This address is already in this folder. Choose another folder or address."
                    folder.requestFocus()
                }
                FavouriteEdit.FULL -> message("Favourites are full.")
                FavouriteEdit.MISSING -> message("This favourite has changed. Close and reopen the editor.")
            }
        }
        if (updating && item != null) action("Remove favourite", Symbol.CLOSE) {
            store.saveFavourites(store.favourites().filterNot { it == item })
            rebuildHome()
        }
    }
}

internal fun MainActivity.favouritesPanel(folder: String? = null, page: Int = 0) {
    val groups = store.favourites().groupBy { it.folder }.toSortedMap()
    val entries = groups[folder ?: ""].orEmpty()
    val visible = entries.drop(page * 24).take(24)
    panel(folder ?: "Favourites") {
        if (folder != null) action("All favourites", Symbol.BACK) { favouritesPanel() }
        else {
            action("Add a favourite", Symbol.PLUS, primary = true) { editFavourite(null) }
            val folders = groups.keys.filter(String::isNotEmpty)
            if (folders.isNotEmpty()) {
                section("Folders")
                val visibleFolders = folders.drop(page * 12).take(12)
                for (name in visibleFolders) action(name, Symbol.FOLDER) { favouritesPanel(name) }
            }
        }
        if (groups.isEmpty()) text("Favourites you save appear here and on Home.")
        for (entry in visible) {
            val item = row()
            item.addView(control(entry.title, Symbol.STAR) {
                dismiss(); openSavedAddress(entry.url)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control("Edit ${entry.title}", Symbol.MORE, text = false) {
                dismiss(); editFavourite(entry)
            }, LinearLayout.LayoutParams(dp(48), -2).apply { marginStart = dp(7) })
            add(item)
        }
        val moreFolders = folder == null && groups.keys.count(String::isNotEmpty) > (page + 1) * 12
        if (page > 0) action("Previous page", Symbol.BACK) { favouritesPanel(folder, page - 1) }
        if (moreFolders || entries.size > (page + 1) * 24) action("Next page", Symbol.NEXT) { favouritesPanel(folder, page + 1) }
        if (folder == null) {
            section("Files")
            action("Import favourites", Symbol.UPLOAD) { files.importFavourites() }
            action("Export favourites", Symbol.DOWNLOAD) {
                panel("Export favourites", "Choose where to put the bookmark file.") {
                    action("Save to Downloads", Symbol.DOWNLOAD, primary = true) { files.exportFavourites(true) }
                    action("Choose another location", Symbol.FOLDER) { files.exportFavourites() }
                }
            }
        }
    }
}

internal fun MainActivity.historyPanel(page: Int = 0) {
    if (!store.historyEnabled) {
        showMessagePanel("History is off", "Turn on local history in Settings to see visits from the last 30 days.")
        return
    }
    panel("Browsing history", "Showing visits from the last 30 days. Older entries are removed when Torus starts or reads history.") {
        val visits = store.history()
        if (visits.isEmpty()) text("There are no saved visits.")
        for (visit in visits.drop(page * 24).take(24)) {
            val item = row()
            val date = DateFormat.getDateInstance(DateFormat.SHORT).format(Date(visit.at))
            item.addView(control("${visit.title}  ·  $date", Symbol.BOOK) {
                dismiss(); openSavedAddress(visit.url)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control("Remove ${visit.title}", Symbol.CLOSE, text = false) {
                store.forgetVisit(visit.url)
                dismiss(); historyPanel(page)
            }, LinearLayout.LayoutParams(dp(48), -2).apply { marginStart = dp(7) })
            add(item)
        }
        if (page > 0) action("Previous page", Symbol.BACK) { historyPanel(page - 1) }
        if (visits.size > (page + 1) * 24) action("Next page", Symbol.NEXT) { historyPanel(page + 1) }
        if (visits.isNotEmpty()) action("Clear browsing history", Symbol.CLOSE) {
            panel("Clear browsing history?", "All locally saved visits will be deleted.") {
                action("Keep history", Symbol.BACK, primary = true) {}
                action("Clear history", Symbol.CLOSE) { store.clearHistory(); message("Browsing history cleared") }
            }
        }
    }
}

internal fun MainActivity.settingsPanel() {
    panel("Settings") {
        section("Browsing")
        action("Search engine  ·  ${store.engine?.label ?: "Choose"}", Symbol.SEARCH) { enginePanel { settingsPanel() } }
        action("Favourites", Symbol.STAR) { favouritesPanel() }
        section("Privacy")
        action("Local history  ·  ${if (store.historyEnabled) "On" else "Off"}", Symbol.BOOK) {
            val enable = !store.historyEnabled
            panel(if (enable) "Turn on local history?" else "Turn off local history?",
                if (enable) "Torus shows up to 30 days of visits. Older entries are removed when Torus starts or reads history."
                else "This also deletes previously saved visits.") {
                action("Cancel", Symbol.CLOSE, primary = true) {}
                action(if (enable) "Turn on history" else "Turn off and clear", Symbol.CHECK) {
                    store.historyEnabled = enable
                    rebuildHome()
                    settingsPanel()
                }
            }
        }
        if (store.historyEnabled) action("View browsing history", Symbol.BOOK) { historyPanel() }
        action("Website ad blocking  ·  ${if (store.adsBlocked) "On" else "Off"}", Symbol.LOCK) {
            store.adsBlocked = !store.adsBlocked
            shield.blockAds = store.adsBlocked
            settingsPanel()
        }
        action("Safe Browsing  ·  ${if (store.safeBrowsing) "On" else "Off"}", Symbol.LOCK) {
            fun applyChoice(enabled: Boolean) {
                store.safeBrowsing = enabled
                tabs.forEach { it.view?.settings?.safeBrowsingEnabled = enabled }
                settingsPanel()
            }
            if (store.safeBrowsing) applyChoice(false)
            else panel("Enable Safe Browsing?", "Android System WebView may send information about sites you visit to its Safe Browsing provider to check for harmful pages.") {
                action("Keep off", Symbol.CLOSE, primary = true) { settingsPanel() }
                action("Enable Safe Browsing", Symbol.CHECK) { applyChoice(true) }
            }
        }
        action("Remembered sites", Symbol.LOCK) { rememberedPanel() }
        action("End session", Symbol.END) { endPanel() }
        action("Browser privacy details", Symbol.INFO) { localPrivacyPanel() }
        section("Torus TV Browser")
        action("Updates  ·  ${SelfUpdate.waiting()?.let { "$it ready" } ?: if (store.autoUpdate) "Automatic" else "Off"}", Symbol.DOWNLOAD) { updatesPanel() }
        action("Remote and keyboard controls", Symbol.INFO) { helpPanel() }
        action("About", Symbol.INFO) { aboutPanel() }
    }
}

internal fun MainActivity.aboutPanel() {
    panel("About", "$BRAND_NAME  ·  Version ${BuildConfig.VERSION_NAME}\nDeveloped by Jonathan Jackson ©") {
        action("Website", Symbol.LINK) { openSupportPage(SupportPage.WEBSITE) }
        action("Check for updates", Symbol.REFRESH) { updatesPanel() }
        action("More apps", Symbol.LINK) { openSavedAddress(HOME_SITE) }
        action("Privacy policy", Symbol.LOCK) { openSupportPage(SupportPage.PRIVACY) }
        action("Email", Symbol.LINK) { confirmExternal(CONTACT) }
        action("Open source (GPL-3.0) · view source and licence", Symbol.LINK) { openSavedAddress("https://github.com/CustomGPTer/torus-tv-browser") }
        text("Torus TV Browser by Jonathan Jackson – torusapps.com. Free software under GPL-3.0.")
    }
}

internal fun MainActivity.localPrivacyPanel() {
    panel("Torus TV Browser privacy", "Developed by Jonathan Jackson ©") {
        text("Torus stores settings and favourites on this device. Browsing history is off by default. If enabled, older visits are removed when Torus starts or reads history.")
        text("Sites you open and the search provider you choose receive your connections and searches. Torus has no account, ads, analytics or crash reporting.")
        text("Safe Browsing is off by default. If you enable it, Android System WebView may send site information to its Safe Browsing provider for reputation checks. Torus’s own tracker blocking works independently.")
        text("On a TV, the browser tells torusapps.com, and no other site, that it is running on a TV, so that site can show its TV layout.")
        text("Updates: when it is opened, every hour while its home screen is showing and twice a day, unless you switch it off, the browser downloads the public signed app list from torusapps.com and, when there is a new version, the new app file. Nothing about you, your TV or what you browse is sent.")
        text("End session closes tabs and starts temporary website data cleanup. Remembered sign-ins remain only for the sites you enable. You can remove those in Settings.")
        action("Torus Apps privacy page", Symbol.LINK) { openUserAddress(SITE_PRIVACY_GENERAL) }
        action("Email Torus Apps", Symbol.LINK) { confirmExternal(CONTACT) }
    }
}

internal fun MainActivity.helpPanel() =
    panel("Remote and keyboard controls") {
        text("On TV, use Page links to move between controls. Press OK to open a link or edit a field. Press Up or Down to leave a field. Use Pointer for embedded players and controls the page-link mode cannot reach.")
        text("In Pointer mode, hold OK over a link and release to open its actions.")
        text(if (isTv) "Web pages fill the screen. Press Back to bring up the browser buttons, then Up to return to the page, or Back again for the previous page or Home."
            else "Press Back to leave fullscreen or return to the browser controls. A second Back goes to the previous page or Home.")
        text("On a physical keyboard, Ctrl+L opens the address bar, Ctrl+T opens a tab and Ctrl+F finds text on a page.")
        text("Use Play/Pause and Fast-forward/Rewind with supported web video. Some embedded players handle remote keys themselves.")
        action("Done", Symbol.CHECK, primary = true) {}
    }

internal fun MainActivity.browserPanel() {
    panel("Browser menu") {
        action("Home", Symbol.HOME) { showHome() }
        action("Add or edit favourite", Symbol.STAR) { saveCurrent() }
        action("Find in page", Symbol.SEARCH) { findPanel() }
        action("Send page to phone", Symbol.QR) { qrPanel() }
        action("Copy page address", Symbol.COPY) { active.url?.let { copy("Web address", it) } }
        action(if (active.desktop) "Use mobile site" else "Use desktop site", Symbol.FULL) { active.changeDesktop() }
        action("Page zoom", Symbol.ZOOM) { zoomPanel() }
        action("Site privacy", Symbol.LOCK) { sitePanel() }
        action("Settings", Symbol.SETTINGS) { settingsPanel() }
        action("End session", Symbol.END) { endPanel() }
    }
}

internal fun MainActivity.endPanel() =
    panel("End session?", "Close every tab and clear temporary site data. Saved favourites, remembered sign-ins and any history you enabled stay on this device.") {
        action("Keep browsing", Symbol.BACK, primary = true) {}
        action("End session", Symbol.END) { endSession() }
    }

internal fun MainActivity.sitePanel() {
    val url = active.url ?: return
    val origin = Address.origin(url) ?: return
    val excepted = origin in shield.exceptions
    val remembered = store.rememberedKey(origin)
    val pending = store.pendingKey(origin)
    panel("Site privacy", origin) {
        text("Torus blocks known third-party trackers. A temporary exception lasts until the session ends.")
        action(if (excepted) "Restore blocking for this site" else "Pause blocking for this site", Symbol.LOCK) {
            if (excepted) shield.exceptions.remove(origin) else shield.exceptions.add(origin)
            openTabAddress(active, url, true)
        }
        if (pending != null) {
            action("Finish removing site data", Symbol.CLOSE) { forgetSite(pending, url) }
        } else if (remembered != null) action("Forget sign-in and site data", Symbol.CLOSE) { forgetSite(remembered, url) }
        else if (siteData.canRemember && url.startsWith("https://")) {
            action("Remember sign-in for this site", Symbol.LOCK) {
                panel("Remember sign-in?", "$origin will use its own local site data across sessions. Sign in again after the page reloads.") {
                    action("Cancel", Symbol.CLOSE, primary = true) {}
                    action("Remember and reload", Symbol.CHECK) {
                        if (!store.remember(origin)) {
                            message("Torus could not save this site. Check pending removals and try again.")
                            return@action
                        }
                        tabs.filter { Address.origin(it.url) == origin }.forEach { it.release() }
                        openTabAddress(active, url, true)
                    }
                }
            }
        } else text("Remembering sign-ins requires HTTPS and a compatible Android System WebView.")
    }
}

private fun MainActivity.forgetSite(origin: String, reopen: String? = null) {
    panel("Forget saved site data?", "Remove sign-in information, cookies and storage for $origin.") {
        action("Cancel", Symbol.CLOSE, primary = true) {}
        action("Forget this site", Symbol.CLOSE) {
            if (!siteData.canRemember) { message("Update Android System WebView and reopen Torus to manage this saved sign-in."); return@action }
            val canonical = Address.origin(origin) ?: origin
            val matching = tabs.filter { Address.origin(it.url) == canonical }
            val selected = active
            matching.forEach { it.release() }
            if (selected in matching) showHome()
            val revision = selected.navigationRevision
            val screen = screenGeneration
            siteData.forget(origin) { cleared ->
                message(if (cleared) "Saved site data cleared."
                    else "Removal is pending. Reopen Torus to retry if the site still appears in Settings.")
                if (cleared && reopen != null && !isDestroyed && !isFinishing && active === selected &&
                    revision == selected.navigationRevision && screen == screenGeneration) {
                    openTabAddress(selected, reopen, true)
                }
            }
        }
    }
}

internal fun MainActivity.rememberedPanel() {
    panel("Remembered sites", "Only sites you explicitly choose can retain sign-ins after a session ends.") {
        val pending = store.pendingRemovals.map(store::siteKey).distinct().sorted()
        val saved = (store.remembered.map(store::siteKey).toSet() - pending.toSet()).sorted()
        if (saved.isEmpty() && pending.isEmpty()) text("No sites are remembered.")
        for (origin in saved) action(origin, Symbol.LOCK) { forgetSite(origin) }
        if (pending.isNotEmpty()) section("Pending removal")
        for (origin in pending) action(origin, Symbol.REFRESH) { forgetSite(origin) }
    }
}

internal fun MainActivity.findPanel() {
    val tab = active
    val web = tab.view ?: return
    var keepHighlights = false
    panel("Find in page", keyboard = true) {
        afterDismiss = {
            if (tab.view === web) {
                web.setFindListener(null)
                if (!keepHighlights) web.clearMatches()
            }
        }
        val input = field("Text to find", maxLength = 180, ime = EditorInfo.IME_ACTION_SEARCH)
        initialFocus = input
        val result = label("Enter text to find matches", 15, Colours.muted)
        result.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        add(result)
        web.setFindListener { current, count, done ->
            if (done) result.text = if (count == 0) "No matches" else "${current + 1} of $count matches"
        }
        var searched = ""
        val find = {
            val value = input.text.toString().trim()
            if (value.isEmpty()) { web.clearMatches(); result.text = "Enter text to find matches"; searched = "" }
            else if (value == searched) web.findNext(true)
            else { searched = value; web.findAllAsync(value) }
        }
        action("Find or next match", Symbol.SEARCH, primary = true, close = false, onClick = find)
        action("Previous match", Symbol.BACK, close = false) { if (searched.isNotEmpty()) web.findNext(false) }
        action("Show page", Symbol.FULL, close = false) { keepHighlights = true; dismiss() }
        input.setOnEditorActionListener { _, action, event ->
            val enter = event?.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.keyCode in setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
            if (enter || event == null && action == EditorInfo.IME_ACTION_SEARCH) { find(); true } else false
        }
    }
}

internal fun MainActivity.zoomPanel() {
    val web = active.view ?: return
    panel("Page zoom") {
        action("Zoom in", Symbol.PLUS, close = false) { if (!web.zoomIn()) message("Maximum zoom reached") }
        action("Zoom out", Symbol.ZOOM, close = false) { if (!web.zoomOut()) message("Minimum zoom reached") }
    }
}

internal fun MainActivity.qrPanel() {
    val url = active.url ?: return
    val image = runCatching { Transfers.qr(url, 550) }.getOrElse {
        showMessagePanel("Address too long for QR", "Copy the address to share it manually.", "Copy address") { copy("Web address", url) }
        return
    }
    panel("Send page to phone", "Scan with your phone's camera to open this page. Anyone who scans can read its full address.") {
        val holder = row().apply { gravity = Gravity.CENTER }
        holder.addView(ImageView(this@qrPanel).apply {
            setImageBitmap(image)
            contentDescription = "QR code for ${Address.host(url)}"
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(228), dp(228)))
        add(holder)
        action("Copy page address", Symbol.COPY, close = false) { copy("Web address", url) }
    }
}

internal fun MainActivity.linkMenu(url: String) {
    panel("Link", Address.host(url)) {
        action("Open in this tab", Symbol.LINK) { openSavedAddress(url) }
        action("Open in new tab", Symbol.TABS) { openSavedAddress(url, true) }
        action("Copy link", Symbol.COPY) { copy("Web address", url) }
    }
}

internal fun MainActivity.download(tab: BrowserTab, raw: String, userAgent: String, disposition: String?, mime: String?, length: Long) {
    if (!isTabVisible(tab)) return
    val url = Address.validated(raw)
    val origin = Address.origin(url)
    if (url == null || origin == null || url.startsWith("http://") && origin !in shield.httpOrigins) {
        message("This download needs a direct HTTP or HTTPS address.")
        return
    }
    val type = mime?.substringBefore(';')?.takeIf { it.contains('/') } ?: "application/octet-stream"
    val name = URLUtil.guessFileName(url, disposition, type).replace(Regex("[/\\\\\\p{Cc}\\p{Cf}]"), "_").take(155).ifBlank { "download" }
    val bytes = if (length > 0) " · " + android.text.format.Formatter.formatFileSize(this, length) else ""
    panel("Save this file?", "$name$bytes\n${Address.host(url)}") {
        action("Cancel", Symbol.CLOSE, primary = true) {}
        fun save(useDownloads: Boolean) {
            val cookies = if (isTabVisible(tab) && Address.origin(tab.url) == origin)
                siteData.downloadCookies(tab.view) else null
            files.save(DownloadRequest(url, name, type, userAgent, cookies, length,
                origin.takeIf { it in shield.httpOrigins }), useDownloads)
        }
        action("Save to Downloads", Symbol.DOWNLOAD) { save(true) }
        action("Choose another location", Symbol.FOLDER) { save(false) }
    }
}

internal fun MainActivity.chooseUpload(tab: BrowserTab, view: WebView, callback: ValueCallback<Array<Uri>>,
                                      params: WebChromeClient.FileChooserParams): Boolean {
    if (!isTabVisible(tab) || tab.view !== view) { callback.onReceiveValue(null); return true }
    val document = tab.uploadDocument(view) ?: run { callback.onReceiveValue(null); return true }
    var accepted = false
    val popup = panel("Upload a file?",
        "The page at ${Address.host(tab.url)} requested a file. Embedded content can also make this request. Choose a file only if you meant to share it with this page.") {
        action("Cancel", Symbol.CLOSE, primary = true) {}
        action("Choose a local file", Symbol.UPLOAD, close = false) {
            accepted = true
            dismiss()
            if (isTabVisible(tab) && tab.uploadDocument(view) == document) {
                files.pick(view, document, callback, params)
            } else callback.onReceiveValue(null)
        }
    }
    popup.afterDismiss = { if (!accepted) callback.onReceiveValue(null) }
    return true
}
