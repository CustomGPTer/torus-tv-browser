// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.widget.TextView

/** One line saying where an update has got to. */
internal fun updateLine(s: SelfUpdate.State): String = when (s.phase) {
    SelfUpdate.Phase.CHECKING -> Str.t(R.string.checking_torusapps_com)
    SelfUpdate.Phase.UP_TO_DATE -> Str.t(R.string.you_have_the_newest_version)
    SelfUpdate.Phase.DOWNLOADING -> Str.f(R.string.downloading_2, s.version.toString(), (s.progress * 100).toInt())
    SelfUpdate.Phase.READY -> Str.f(R.string.version_is_downloaded_and_checked_ready, s.version.toString())
    SelfUpdate.Phase.INSTALLING -> Str.f(R.string.installing, s.version.toString())
    SelfUpdate.Phase.FAILED -> s.message?.let(Words::show) ?: Str.t(R.string.the_update_check_didnt_finish_try)
    SelfUpdate.Phase.IDLE -> if (s.version != null) Str.f(R.string.version_is_available, s.version) else Str.t(R.string.press_check_for_updates_to_look)
}

internal fun MainActivity.updatesPanel() {
    updatePanel?.dialog?.dismiss()
    updatePanel = panel(Str.t(R.string.updates), Str.f(R.string.version, BRAND_NAME, BuildConfig.VERSION_NAME)) {
        val line: TextView = host.label(updateLine(SelfUpdate.state), 16, Colours.strong).apply { setLineSpacing(host.dp(2).toFloat(), 1.05f) }
        add(line)
        host.updateText = line
        afterDismiss = { if (host.updateText === line) { host.updateText = null; host.updatePanel = null } }
        SelfUpdate.waiting()?.let { v -> action(Str.f(R.string.update_to_now, v), Symbol.DOWNLOAD, primary = true) { startUpdate() } }
        action(Str.t(R.string.check_for_updates), Symbol.REFRESH, close = false) { checkForUpdates() }
        action(if (store.autoUpdate) Str.t(R.string.install_updates_by_themselves_on) else Str.t(R.string.install_updates_by_themselves_off), Symbol.CHECK) {
            store.autoUpdate = !store.autoUpdate
            if (store.autoUpdate) UpdateJob.schedule(this@updatesPanel)
            updatesPanel()
        }
        text(if (store.autoUpdate)
            Str.t(R.string.twice_a_day_the_browser_checks)
        else Str.t(R.string.automatic_updates_are_off_so_the))
        text(Str.t(R.string.updates_come_only_from_torusapps_com))
        action(Str.t(R.string.whats_new_on_torusapps_com), Symbol.LINK) { openSupportPage(SupportPage.WEBSITE) }
    }
}

/** Android needs a one-time OK before the browser may install its own updates. */
internal fun MainActivity.askInstallPermission(then: Boolean) {
    store.askedInstallPermission = true
    panel(Str.t(R.string.let_the_browser_update_itself),
        Str.t(R.string.the_tv_needs_your_ok_once)) {
        action(Str.t(R.string.open_the_tvs_settings), Symbol.SETTINGS, primary = true) {
            val opened = SelfUpdate.permissionIntents(this@askInstallPermission).any { runCatching { startActivity(it) }.isSuccess }
            if (opened) waitingForInstallPermission = then
            else message(Str.t(R.string.open_the_tvs_settings_and_look))
        }
        action(Str.t(R.string.not_now), Symbol.CLOSE) {}
    }
}

/** Downloads (if needed) and installs the waiting version, asking for the one-time OK first. */
internal fun MainActivity.startUpdate() {
    if (!SelfUpdate.allowed(this)) { askInstallPermission(then = true); return }
    val s = SelfUpdate.state
    when (s.phase) {
        SelfUpdate.Phase.READY -> installNow()
        SelfUpdate.Phase.DOWNLOADING, SelfUpdate.Phase.INSTALLING, SelfUpdate.Phase.CHECKING -> { updateWanted = true; message(updateLine(s)) }
        else -> {
            updateWanted = true
            message(Str.t(R.string.getting_the_update))
            val app = applicationContext
            Thread { SelfUpdate.check(app, fetch = true) }.apply { name = "torus-update"; start() }
        }
    }
}

internal fun MainActivity.installNow() {
    updateWanted = false
    if (SelfUpdate.install(this, quiet = false)) message(Str.t(R.string.installing_the_browser_closes_for_a))
    else message(SelfUpdate.state.message?.let(Words::show) ?: Str.t(R.string.the_update_couldnt_start_try_again))
}

internal fun MainActivity.checkForUpdates() {
    checkWanted = true
    val app = applicationContext
    val fetch = store.autoUpdate
    Thread { SelfUpdate.check(app, fetch) }.apply { name = "torus-update"; start() }
}
