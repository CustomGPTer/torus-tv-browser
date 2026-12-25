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
        header.addView(host.control(Str.t(R.string.close), Symbol.CLOSE, small = true, text = false) { dialog.dismiss() },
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
               own: Boolean = false, onClick: () -> Unit): Control {
        val button = host.control(title, icon, primary = primary, own = own) {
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

internal fun MainActivity.showMessagePanel(title: String, detail: String, action: String = Str.t(R.string.done), onDone: () -> Unit = {}) {
    panel(title, detail) { this.action(action, Symbol.CHECK, primary = true, onClick = onDone) }
}

private const val PASTE = "Paste"

internal fun MainActivity.location(current: String? = null) {
    val keyboardType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    panel(Str.t(R.string.address_bar), keyboard = true) {
        val input = field(Str.t(R.string.search_or_enter_a_web_address), current, keyboardType, maxLength = MAX_WEB_URL, ime = EditorInfo.IME_ACTION_GO)
        initialFocus = input
        if (current != null) input.selectAll()
        val shortcutScroll = HorizontalScrollView(this@location).apply { isHorizontalScrollBarEnabled = false }
        val shortcuts = row()
        shortcutScroll.addView(shortcuts, FrameLayout.LayoutParams(-2, -2))
        for (value in listOf("https://", ".com", ".co.uk", ".org", PASTE)) {
            val btn = control(if (value == PASTE) Str.t(R.string.paste) else value, small = true) {
                val content = if (value == PASTE) paste() else value
                if (!content.isNullOrEmpty()) {
                    val start = input.selectionStart.coerceAtLeast(0)
                    val end = input.selectionEnd.coerceAtLeast(0)
                    if (value == "https://" && start == end && input.text.isNotEmpty()) {
                        if (!input.text.startsWith("https://") && !input.text.startsWith("http://")) input.text.insert(0, content)
                    } else input.text.replace(minOf(start, end), maxOf(start, end), content)
                    input.requestFocus()
                    input.setSelection(input.text.length)
                } else message(Str.t(R.string.no_text_to_paste))
            }
            shortcuts.addView(btn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        add(shortcutScroll)
        val submit = {
            val value = input.text.toString()
            if (value.isBlank()) input.error = Str.t(R.string.enter_an_address_or_search)
            else { dismiss(); openUserAddress(value) }
        }
        action(Str.t(R.string.go), Symbol.SEARCH, primary = true, close = false, onClick = submit)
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
                    matches.addView(control(favourite.title, Symbol.STAR, own = true) {
                        dismiss(); openSavedAddress(favourite.url)
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(5) })
                }
            }
            override fun afterTextChanged(p0: Editable?) = Unit
        })
    }
}

internal fun MainActivity.enginePanel(onChosen: (SearchEngine) -> Unit = {}) {
    panel(Str.t(R.string.search_engine), Str.t(R.string.your_queries_are_sent_to_the)) {
        for (engine in SearchEngine.entries) {
            action(if (store.engine == engine) Str.f(R.string.selected, engine.label) else engine.label, Symbol.SEARCH) {
                store.engine = engine
                onChosen(engine)
            }
        }
        action(Str.t(R.string.choose_later), Symbol.CLOSE) {}
    }
}

internal fun MainActivity.confirmHttp(url: String, proceed: () -> Unit) =
    panel(Str.t(R.string.unsecured_http_2), Str.f(R.string.uses_an_unencrypted_connection_allow_this, Address.origin(url).toString())) {
        action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
        action(Str.t(R.string.open_http_site), Symbol.ALERT, onClick = proceed)
    }

internal fun MainActivity.confirmExternal(uri: String) {
    if (!Address.external(uri)) return
    val target = Uri.parse(uri)
    val label = target.schemeSpecificPart.substringBefore('?').take(140)
    panel(Str.t(R.string.open_another_app), label) {
        action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
        action(Str.t(R.string.open), Symbol.LINK) {
            try {
                val mode = if (target.scheme == "mailto") Intent.ACTION_SENDTO else Intent.ACTION_VIEW
                startActivity(Intent(mode, target))
            } catch (_: ActivityNotFoundException) {
                showMessagePanel(Str.t(R.string.no_compatible_app), label, Str.t(R.string.copy_address)) { copy(Str.t(R.string.address), label) }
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
    val popup = panel(Str.t(R.string.site_sign_in), "$origin · ${realm.take(100)}", keyboard = true) {
        val user = field(Str.t(R.string.username), ime = EditorInfo.IME_ACTION_NEXT)
        val secret = field(Str.t(R.string.password), type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        initialFocus = user
        action(Str.t(R.string.sign_in), Symbol.LOCK, primary = true, close = false) {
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
    panel(Str.t(R.string.tabs), Str.f(R.string.of_8_open_tabs_are_cleared, tabs.size)) {
        action(Str.t(R.string.new_tab), Symbol.PLUS, primary = true) { if (addTab() != null) location() }
        for ((position, tab) in tabs.withIndex()) {
            val item = row()
            val heading = tab.shownTitle.ifBlank { Str.t(R.string.web_page) }.take(100)
            val selector = control(if (position == index) Str.f(R.string.current, heading) else heading, Symbol.TABS, selected = position == index, own = true) {
                dismiss()
                selectTab(position)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            item.addView(selector, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control(Str.f(R.string.close_2, heading), Symbol.CLOSE, text = false) {
                dismiss(); closeTab(position); tabsPanel()
            }, LinearLayout.LayoutParams(dp(50), -2).apply { marginStart = dp(8) })
            add(item)
        }
        action(Str.t(R.string.end_session), Symbol.END) { endPanel() }
    }
}

internal fun MainActivity.saveCurrent() {
    val url = active.url ?: return
    val existing = store.favourites().firstOrNull { it.url == url }
    editFavourite(existing ?: Favourite(active.title, url), updating = existing != null)
}

internal fun MainActivity.editFavourite(item: Favourite?, updating: Boolean = item != null) {
    panel(if (updating) Str.t(R.string.edit_favourite) else Str.t(R.string.add_a_favourite), keyboard = true) {
        val name = field(Str.t(R.string.name), item?.title, maxLength = 160, ime = EditorInfo.IME_ACTION_NEXT)
        val address = field(Str.t(R.string.web_address), item?.url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, maxLength = MAX_WEB_URL)
        val folder = field(Str.t(R.string.folder_name_optional), item?.folder, maxLength = BookmarkFile.MAX_FOLDER)
        initialFocus = name
        action(Str.t(R.string.save_favourite), Symbol.CHECK, primary = true, close = false) {
            val dest = Address.webEntry(address.text.toString())
            if (dest == null) { address.error = Str.t(R.string.enter_a_valid_web_address); return@action }
            val value = Favourite(name.text.toString().trim().ifBlank { Address.host(dest) },
                dest, folder.text.toString().split('/').map(String::trim).filter(String::isNotEmpty).joinToString("/"))
            when (store.editFavourite(item.takeIf { updating }, value)) {
                FavouriteEdit.SAVED -> { dismiss(); rebuildHome(); message(Str.t(R.string.favourite_saved)) }
                FavouriteEdit.DUPLICATE -> {
                    folder.error = Str.t(R.string.this_address_is_already_in_this)
                    folder.requestFocus()
                }
                FavouriteEdit.FULL -> message(Str.t(R.string.favourites_are_full))
                FavouriteEdit.MISSING -> message(Str.t(R.string.this_favourite_has_changed_close_and))
            }
        }
        if (updating && item != null) action(Str.t(R.string.remove_favourite), Symbol.CLOSE) {
            store.saveFavourites(store.favourites().filterNot { it == item })
            rebuildHome()
        }
    }
}

internal fun MainActivity.favouritesPanel(folder: String? = null, page: Int = 0) {
    val groups = store.favourites().groupBy { it.folder }.toSortedMap()
    val entries = groups[folder ?: ""].orEmpty()
    val visible = entries.drop(page * 24).take(24)
    panel(folder ?: Str.t(R.string.favourites)) {
        if (folder != null) action(Str.t(R.string.all_favourites), Symbol.BACK) { favouritesPanel() }
        else {
            action(Str.t(R.string.add_a_favourite), Symbol.PLUS, primary = true) { editFavourite(null) }
            val folders = groups.keys.filter(String::isNotEmpty)
            if (folders.isNotEmpty()) {
                section(Str.t(R.string.folders))
                val visibleFolders = folders.drop(page * 12).take(12)
                for (name in visibleFolders) action(name, Symbol.FOLDER, own = true) { favouritesPanel(name) }
            }
        }
        if (groups.isEmpty()) text(Str.t(R.string.favourites_you_save_appear_here_and))
        for (entry in visible) {
            val item = row()
            item.addView(control(entry.title, Symbol.STAR, own = true) {
                dismiss(); openSavedAddress(entry.url)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control(Str.f(R.string.edit, entry.title), Symbol.MORE, text = false) {
                dismiss(); editFavourite(entry)
            }, LinearLayout.LayoutParams(dp(48), -2).apply { marginStart = dp(7) })
            add(item)
        }
        val moreFolders = folder == null && groups.keys.count(String::isNotEmpty) > (page + 1) * 12
        if (page > 0) action(Str.t(R.string.previous_page), Symbol.BACK) { favouritesPanel(folder, page - 1) }
        if (moreFolders || entries.size > (page + 1) * 24) action(Str.t(R.string.next_page), Symbol.NEXT) { favouritesPanel(folder, page + 1) }
        if (folder == null) {
            section(Str.t(R.string.files))
            action(Str.t(R.string.import_favourites), Symbol.UPLOAD) { files.importFavourites() }
            action(Str.t(R.string.export_favourites), Symbol.DOWNLOAD) {
                panel(Str.t(R.string.export_favourites), Str.t(R.string.choose_where_to_put_the_bookmark)) {
                    action(Str.t(R.string.save_to_downloads), Symbol.DOWNLOAD, primary = true) { files.exportFavourites(true) }
                    action(Str.t(R.string.choose_another_location), Symbol.FOLDER) { files.exportFavourites() }
                }
            }
        }
    }
}

internal fun MainActivity.historyPanel(page: Int = 0) {
    if (!store.historyEnabled) {
        showMessagePanel(Str.t(R.string.history_is_off), Str.t(R.string.turn_on_local_history_in_settings))
        return
    }
    panel(Str.t(R.string.browsing_history), Str.t(R.string.showing_visits_from_the_last_30)) {
        val visits = store.history()
        if (visits.isEmpty()) text(Str.t(R.string.there_are_no_saved_visits))
        for (visit in visits.drop(page * 24).take(24)) {
            val item = row()
            val date = DateFormat.getDateInstance(DateFormat.SHORT, Str.dates()).format(Date(visit.at))
            item.addView(control("${visit.title}  ·  $date", Symbol.BOOK, own = true) {
                dismiss(); openSavedAddress(visit.url)
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(control(Str.f(R.string.remove, visit.title), Symbol.CLOSE, text = false) {
                store.forgetVisit(visit.url)
                dismiss(); historyPanel(page)
            }, LinearLayout.LayoutParams(dp(48), -2).apply { marginStart = dp(7) })
            add(item)
        }
        if (page > 0) action(Str.t(R.string.previous_page), Symbol.BACK) { historyPanel(page - 1) }
        if (visits.size > (page + 1) * 24) action(Str.t(R.string.next_page), Symbol.NEXT) { historyPanel(page + 1) }
        if (visits.isNotEmpty()) action(Str.t(R.string.clear_browsing_history), Symbol.CLOSE) {
            panel(Str.t(R.string.clear_browsing_history_2), Str.t(R.string.all_locally_saved_visits_will_be)) {
                action(Str.t(R.string.keep_history), Symbol.BACK, primary = true) {}
                action(Str.t(R.string.clear_history), Symbol.CLOSE) { store.clearHistory(); message(Str.t(R.string.browsing_history_cleared)) }
            }
        }
    }
}

internal fun MainActivity.settingsPanel() {
    panel(Str.t(R.string.settings)) {
        section(Str.t(R.string.browsing))
        action(store.engine?.let { Str.f(R.string.search_engine_2, it.label) } ?: Str.t(R.string.search_engine_choose), Symbol.SEARCH) { enginePanel { settingsPanel() } }
        action(Str.t(R.string.favourites), Symbol.STAR) { favouritesPanel() }
        section(Str.t(R.string.privacy))
        action(if (store.historyEnabled) Str.t(R.string.local_history_on) else Str.t(R.string.local_history_off), Symbol.BOOK) {
            val enable = !store.historyEnabled
            panel(if (enable) Str.t(R.string.turn_on_local_history) else Str.t(R.string.turn_off_local_history),
                if (enable) Str.t(R.string.torus_shows_up_to_30_days)
                else Str.t(R.string.this_also_deletes_previously_saved_visits)) {
                action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
                action(if (enable) Str.t(R.string.turn_on_history) else Str.t(R.string.turn_off_and_clear), Symbol.CHECK) {
                    store.historyEnabled = enable
                    rebuildHome()
                    settingsPanel()
                }
            }
        }
        if (store.historyEnabled) action(Str.t(R.string.view_browsing_history), Symbol.BOOK) { historyPanel() }
        action(if (store.adsBlocked) Str.t(R.string.website_ad_blocking_on) else Str.t(R.string.website_ad_blocking_off), Symbol.LOCK) {
            store.adsBlocked = !store.adsBlocked
            shield.blockAds = store.adsBlocked
            settingsPanel()
        }
        action(if (store.safeBrowsing) Str.t(R.string.safe_browsing_on) else Str.t(R.string.safe_browsing_off), Symbol.LOCK) {
            fun applyChoice(enabled: Boolean) {
                store.safeBrowsing = enabled
                tabs.forEach { it.view?.settings?.safeBrowsingEnabled = enabled }
                settingsPanel()
            }
            if (store.safeBrowsing) applyChoice(false)
            else panel(Str.t(R.string.enable_safe_browsing), Str.t(R.string.android_system_webview_may_send_information)) {
                action(Str.t(R.string.keep_off), Symbol.CLOSE, primary = true) { settingsPanel() }
                action(Str.t(R.string.enable_safe_browsing_2), Symbol.CHECK) { applyChoice(true) }
            }
        }
        action(Str.t(R.string.remembered_sites), Symbol.LOCK) { rememberedPanel() }
        action(Str.t(R.string.end_session), Symbol.END) { endPanel() }
        action(Str.t(R.string.browser_privacy_details), Symbol.INFO) { localPrivacyPanel() }
        section("Torus TV Browser")
        action(SelfUpdate.waiting()?.let { Str.f(R.string.updates_ready, it) } ?: if (store.autoUpdate) Str.t(R.string.updates_automatic) else Str.t(R.string.updates_off), Symbol.DOWNLOAD) { updatesPanel() }
        action(Str.f(R.string.language_row, Str.name(Str.language())), Symbol.BOOK) { languagePanel() }
        action(Str.t(R.string.remote_and_keyboard_controls), Symbol.INFO) { helpPanel() }
        action(Str.t(R.string.about), Symbol.INFO) { aboutPanel() }
    }
}

/** Automatic follows the TV or phone; anything else keeps the browser in that language. Web pages are not affected. */
internal fun MainActivity.languagePanel() {
    val now = Str.language()
    panel(Str.t(R.string.language)) {
        for (tag in listOf("") + Str.LANGUAGES.map { it.first }) {
            val row = action(if (tag == now) Str.f(R.string.selected, Str.name(tag)) else Str.name(tag)) {
                if (tag != now) {
                    Str.choose(tag)
                    languageChanged()
                }
                settingsPanel()
            }
            if (tag == now) initialFocus = row
        }
    }
}

internal fun MainActivity.aboutPanel() {
    panel(Str.t(R.string.about), Str.f(R.string.version_developed_by_jonathan_jackson, BRAND_NAME, BuildConfig.VERSION_NAME)) {
        action(Str.t(R.string.website), Symbol.LINK) { openSupportPage(SupportPage.WEBSITE) }
        action(Str.t(R.string.check_for_updates), Symbol.REFRESH) { updatesPanel() }
        action(Str.t(R.string.more_apps), Symbol.LINK) { openSavedAddress(HOME_SITE) }
        action(Str.t(R.string.privacy_policy), Symbol.LOCK) { openSupportPage(SupportPage.PRIVACY) }
        action(Str.t(R.string.email), Symbol.LINK) { confirmExternal(CONTACT) }
        action(Str.t(R.string.open_source_gpl_3_0_view), Symbol.LINK) { openSavedAddress("https://github.com/CustomGPTer/torus-tv-browser") }
        text(Str.t(R.string.torus_tv_browser_by_jonathan_jackson))
    }
}

internal fun MainActivity.localPrivacyPanel() {
    panel(Str.t(R.string.torus_tv_browser_privacy), Str.t(R.string.developed_by_jonathan_jackson)) {
        text(Str.t(R.string.torus_stores_settings_and_favourites_on))
        text(Str.t(R.string.sites_you_open_and_the_search))
        text(Str.t(R.string.safe_browsing_is_off_by_default))
        text(Str.t(R.string.on_a_tv_the_browser_tells))
        text(Str.t(R.string.updates_when_it_is_opened_every))
        text(Str.t(R.string.end_session_closes_tabs_and_starts))
        action(Str.t(R.string.torus_apps_privacy_page), Symbol.LINK) { openUserAddress(SITE_PRIVACY_GENERAL) }
        action(Str.t(R.string.email_torus_apps), Symbol.LINK) { confirmExternal(CONTACT) }
    }
}

internal fun MainActivity.helpPanel() =
    panel(Str.t(R.string.remote_and_keyboard_controls)) {
        text(Str.t(R.string.on_tv_use_page_links_to))
        text(Str.t(R.string.in_pointer_mode_hold_ok_over))
        text(if (isTv) Str.t(R.string.web_pages_fill_the_screen_press)
            else Str.t(R.string.press_back_to_leave_fullscreen_or))
        text(Str.t(R.string.on_a_physical_keyboard_ctrl_l))
        text(Str.t(R.string.use_play_pause_and_fast_forward))
        action(Str.t(R.string.done), Symbol.CHECK, primary = true) {}
    }

internal fun MainActivity.browserPanel() {
    panel(Str.t(R.string.browser_menu)) {
        action(Str.t(R.string.home), Symbol.HOME) { showHome() }
        action(Str.t(R.string.add_or_edit_favourite), Symbol.STAR) { saveCurrent() }
        action(Str.t(R.string.find_in_page), Symbol.SEARCH) { findPanel() }
        action(Str.t(R.string.send_page_to_phone), Symbol.QR) { qrPanel() }
        action(Str.t(R.string.copy_page_address), Symbol.COPY) { active.url?.let { copy(Str.t(R.string.web_address), it) } }
        action(if (active.desktop) Str.t(R.string.use_mobile_site) else Str.t(R.string.use_desktop_site), Symbol.FULL) { active.changeDesktop() }
        action(Str.t(R.string.page_zoom), Symbol.ZOOM) { zoomPanel() }
        action(Str.t(R.string.site_privacy), Symbol.LOCK) { sitePanel() }
        action(Str.t(R.string.settings), Symbol.SETTINGS) { settingsPanel() }
        action(Str.t(R.string.end_session), Symbol.END) { endPanel() }
    }
}

internal fun MainActivity.endPanel() =
    panel(Str.t(R.string.end_session_2), Str.t(R.string.close_every_tab_and_clear_temporary)) {
        action(Str.t(R.string.keep_browsing), Symbol.BACK, primary = true) {}
        action(Str.t(R.string.end_session), Symbol.END) { endSession() }
    }

internal fun MainActivity.sitePanel() {
    val url = active.url ?: return
    val origin = Address.origin(url) ?: return
    val excepted = origin in shield.exceptions
    val remembered = store.rememberedKey(origin)
    val pending = store.pendingKey(origin)
    panel(Str.t(R.string.site_privacy), origin) {
        text(Str.t(R.string.torus_blocks_known_third_party_trackers))
        action(if (excepted) Str.t(R.string.restore_blocking_for_this_site) else Str.t(R.string.pause_blocking_for_this_site), Symbol.LOCK) {
            if (excepted) shield.exceptions.remove(origin) else shield.exceptions.add(origin)
            openTabAddress(active, url, true)
        }
        if (pending != null) {
            action(Str.t(R.string.finish_removing_site_data), Symbol.CLOSE) { forgetSite(pending, url) }
        } else if (remembered != null) action(Str.t(R.string.forget_sign_in_and_site_data), Symbol.CLOSE) { forgetSite(remembered, url) }
        else if (siteData.canRemember && url.startsWith("https://")) {
            action(Str.t(R.string.remember_sign_in_for_this_site), Symbol.LOCK) {
                panel(Str.t(R.string.remember_sign_in), Str.f(R.string.will_use_its_own_local_site, origin)) {
                    action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
                    action(Str.t(R.string.remember_and_reload), Symbol.CHECK) {
                        if (!store.remember(origin)) {
                            message(Str.t(R.string.torus_could_not_save_this_site))
                            return@action
                        }
                        tabs.filter { Address.origin(it.url) == origin }.forEach { it.release() }
                        openTabAddress(active, url, true)
                    }
                }
            }
        } else text(Str.t(R.string.remembering_sign_ins_requires_https_and))
    }
}

private fun MainActivity.forgetSite(origin: String, reopen: String? = null) {
    panel(Str.t(R.string.forget_saved_site_data), Str.f(R.string.remove_sign_in_information_cookies_and, origin)) {
        action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
        action(Str.t(R.string.forget_this_site), Symbol.CLOSE) {
            if (!siteData.canRemember) { message(Str.t(R.string.update_android_system_webview_and_reopen)); return@action }
            val canonical = Address.origin(origin) ?: origin
            val matching = tabs.filter { Address.origin(it.url) == canonical }
            val selected = active
            matching.forEach { it.release() }
            if (selected in matching) showHome()
            val revision = selected.navigationRevision
            val screen = screenGeneration
            siteData.forget(origin) { cleared ->
                message(if (cleared) Str.t(R.string.saved_site_data_cleared)
                    else Str.t(R.string.removal_is_pending_reopen_torus_to))
                if (cleared && reopen != null && !isDestroyed && !isFinishing && active === selected &&
                    revision == selected.navigationRevision && screen == screenGeneration) {
                    openTabAddress(selected, reopen, true)
                }
            }
        }
    }
}

internal fun MainActivity.rememberedPanel() {
    panel(Str.t(R.string.remembered_sites), Str.t(R.string.only_sites_you_explicitly_choose_can)) {
        val pending = store.pendingRemovals.map(store::siteKey).distinct().sorted()
        val saved = (store.remembered.map(store::siteKey).toSet() - pending.toSet()).sorted()
        if (saved.isEmpty() && pending.isEmpty()) text(Str.t(R.string.no_sites_are_remembered))
        for (origin in saved) action(origin, Symbol.LOCK, own = true) { forgetSite(origin) }
        if (pending.isNotEmpty()) section(Str.t(R.string.pending_removal))
        for (origin in pending) action(origin, Symbol.REFRESH, own = true) { forgetSite(origin) }
    }
}

internal fun MainActivity.findPanel() {
    val tab = active
    val web = tab.view ?: return
    var keepHighlights = false
    panel(Str.t(R.string.find_in_page), keyboard = true) {
        afterDismiss = {
            if (tab.view === web) {
                web.setFindListener(null)
                if (!keepHighlights) web.clearMatches()
            }
        }
        val input = field(Str.t(R.string.text_to_find), maxLength = 180, ime = EditorInfo.IME_ACTION_SEARCH)
        initialFocus = input
        val result = label(Str.t(R.string.enter_text_to_find_matches), 15, Colours.muted)
        result.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        add(result)
        web.setFindListener { current, count, done ->
            if (done) result.text = if (count == 0) Str.t(R.string.no_matches) else Str.f(R.string.of_matches, current + 1, count)
        }
        var searched = ""
        val find = {
            val value = input.text.toString().trim()
            if (value.isEmpty()) { web.clearMatches(); result.text = Str.t(R.string.enter_text_to_find_matches); searched = "" }
            else if (value == searched) web.findNext(true)
            else { searched = value; web.findAllAsync(value) }
        }
        action(Str.t(R.string.find_or_next_match), Symbol.SEARCH, primary = true, close = false, onClick = find)
        action(Str.t(R.string.previous_match), Symbol.BACK, close = false) { if (searched.isNotEmpty()) web.findNext(false) }
        action(Str.t(R.string.show_page), Symbol.FULL, close = false) { keepHighlights = true; dismiss() }
        input.setOnEditorActionListener { _, action, event ->
            val enter = event?.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.keyCode in setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
            if (enter || event == null && action == EditorInfo.IME_ACTION_SEARCH) { find(); true } else false
        }
    }
}

internal fun MainActivity.zoomPanel() {
    val web = active.view ?: return
    panel(Str.t(R.string.page_zoom)) {
        action(Str.t(R.string.zoom_in), Symbol.PLUS, close = false) { if (!web.zoomIn()) message(Str.t(R.string.maximum_zoom_reached)) }
        action(Str.t(R.string.zoom_out), Symbol.ZOOM, close = false) { if (!web.zoomOut()) message(Str.t(R.string.minimum_zoom_reached)) }
    }
}

internal fun MainActivity.qrPanel() {
    val url = active.url ?: return
    val image = runCatching { Transfers.qr(url, 550) }.getOrElse {
        showMessagePanel(Str.t(R.string.address_too_long_for_qr), Str.t(R.string.copy_the_address_to_share_it), Str.t(R.string.copy_address)) { copy(Str.t(R.string.web_address), url) }
        return
    }
    panel(Str.t(R.string.send_page_to_phone), Str.t(R.string.scan_with_your_phones_camera_to)) {
        val holder = row().apply { gravity = Gravity.CENTER }
        holder.addView(ImageView(this@qrPanel).apply {
            setImageBitmap(image)
            contentDescription = Str.f(R.string.qr_code_for, Address.host(url))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(228), dp(228)))
        add(holder)
        action(Str.t(R.string.copy_page_address), Symbol.COPY, close = false) { copy(Str.t(R.string.web_address), url) }
    }
}

internal fun MainActivity.linkMenu(url: String) {
    panel(Str.t(R.string.link), Address.host(url)) {
        action(Str.t(R.string.open_in_this_tab), Symbol.LINK) { openSavedAddress(url) }
        action(Str.t(R.string.open_in_new_tab), Symbol.TABS) { openSavedAddress(url, true) }
        action(Str.t(R.string.copy_link), Symbol.COPY) { copy(Str.t(R.string.web_address), url) }
    }
}

internal fun MainActivity.download(tab: BrowserTab, raw: String, userAgent: String, disposition: String?, mime: String?, length: Long) {
    if (!isTabVisible(tab)) return
    val url = Address.validated(raw)
    val origin = Address.origin(url)
    if (url == null || origin == null || url.startsWith("http://") && origin !in shield.httpOrigins) {
        message(Str.t(R.string.this_download_needs_a_direct_http))
        return
    }
    val type = mime?.substringBefore(';')?.takeIf { it.contains('/') } ?: "application/octet-stream"
    val name = URLUtil.guessFileName(url, disposition, type).replace(Regex("[/\\\\\\p{Cc}\\p{Cf}]"), "_").take(155).ifBlank { "download" }
    val bytes = if (length > 0) " · " + android.text.format.Formatter.formatFileSize(Str.context(), length) else ""
    panel(Str.t(R.string.save_this_file), "$name$bytes\n${Address.host(url)}") {
        action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
        fun save(useDownloads: Boolean) {
            val cookies = if (isTabVisible(tab) && Address.origin(tab.url) == origin)
                siteData.downloadCookies(tab.view) else null
            files.save(DownloadRequest(url, name, type, userAgent, cookies, length,
                origin.takeIf { it in shield.httpOrigins }), useDownloads)
        }
        action(Str.t(R.string.save_to_downloads), Symbol.DOWNLOAD) { save(true) }
        action(Str.t(R.string.choose_another_location), Symbol.FOLDER) { save(false) }
    }
}

internal fun MainActivity.chooseUpload(tab: BrowserTab, view: WebView, callback: ValueCallback<Array<Uri>>,
                                      params: WebChromeClient.FileChooserParams): Boolean {
    if (!isTabVisible(tab) || tab.view !== view) { callback.onReceiveValue(null); return true }
    val document = tab.uploadDocument(view) ?: run { callback.onReceiveValue(null); return true }
    var accepted = false
    val popup = panel(Str.t(R.string.upload_a_file),
        Str.f(R.string.the_page_at_requested_a_file, Address.host(tab.url))) {
        action(Str.t(R.string.cancel), Symbol.CLOSE, primary = true) {}
        action(Str.t(R.string.choose_a_local_file), Symbol.UPLOAD, close = false) {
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
