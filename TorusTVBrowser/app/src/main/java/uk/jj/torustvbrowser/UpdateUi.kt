// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

import android.widget.TextView

/** One line saying where an update has got to. */
internal fun updateLine(s: SelfUpdate.State): String = when (s.phase) {
    SelfUpdate.Phase.CHECKING -> "Checking torusapps.com…"
    SelfUpdate.Phase.UP_TO_DATE -> "You have the newest version."
    SelfUpdate.Phase.DOWNLOADING -> "Downloading ${s.version}  ·  ${(s.progress * 100).toInt()}%"
    SelfUpdate.Phase.READY -> "Version ${s.version} is downloaded and checked, ready to install."
    SelfUpdate.Phase.INSTALLING -> "Installing ${s.version}…"
    SelfUpdate.Phase.FAILED -> s.message ?: "The update check didn't finish. Try again later."
    SelfUpdate.Phase.IDLE -> if (s.version != null) "Version ${s.version} is available." else "Press Check for updates to look now."
}

internal fun MainActivity.updatesPanel() {
    updatePanel?.dialog?.dismiss()
    updatePanel = panel("Updates", "$BRAND_NAME  ·  Version ${BuildConfig.VERSION_NAME}") {
        val line: TextView = host.label(updateLine(SelfUpdate.state), 16, Colours.strong).apply { setLineSpacing(host.dp(2).toFloat(), 1.05f) }
        add(line)
        host.updateText = line
        afterDismiss = { if (host.updateText === line) { host.updateText = null; host.updatePanel = null } }
        SelfUpdate.waiting()?.let { v -> action("Update to $v now", Symbol.DOWNLOAD, primary = true) { startUpdate() } }
        action("Check for updates", Symbol.REFRESH, close = false) { checkForUpdates() }
        action("Install updates by themselves  ·  ${if (store.autoUpdate) "On" else "Off"}", Symbol.CHECK) {
            store.autoUpdate = !store.autoUpdate
            if (store.autoUpdate) UpdateJob.schedule(this@updatesPanel)
            updatesPanel()
        }
        text(if (store.autoUpdate)
            "Twice a day the browser checks torusapps.com for a new version and downloads it. On Android 12 and later it installs while the browser is closed. Older TVs show one Update box the next time you press Update."
        else "Automatic updates are off, so the browser only checks when you press Check for updates.")
        text("Updates come only from torusapps.com. Each one must match the signed app list and be signed with this browser's own key, or it is thrown away. Nothing about you or what you browse is sent.")
        action("What's new on torusapps.com", Symbol.LINK) { openSupportPage(SupportPage.WEBSITE) }
    }
}

/** Android needs a one-time OK before the browser may install its own updates. */
internal fun MainActivity.askInstallPermission(then: Boolean) {
    store.askedInstallPermission = true
    panel("Let the browser update itself",
        "The TV needs your OK once. In its settings, find Install unknown apps (on some TVs Unknown sources, under Security & restrictions) and switch Torus TV Browser on, then press Back.") {
        action("Open the TV's settings", Symbol.SETTINGS, primary = true) {
            val opened = SelfUpdate.permissionIntents(this@askInstallPermission).any { runCatching { startActivity(it) }.isSuccess }
            if (opened) waitingForInstallPermission = then
            else message("Open the TV's Settings and look for Install unknown apps or Unknown sources.")
        }
        action("Not now", Symbol.CLOSE) {}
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
            message("Getting the update…")
            val app = applicationContext
            Thread { SelfUpdate.check(app, fetch = true) }.apply { name = "torus-update"; start() }
        }
    }
}

internal fun MainActivity.installNow() {
    updateWanted = false
    if (SelfUpdate.install(this, quiet = false)) message("Installing. The browser closes for a moment; open it again from the home screen.")
    else message(SelfUpdate.state.message ?: "The update couldn't start. Try again.")
}

internal fun MainActivity.checkForUpdates() {
    checkWanted = true
    val app = applicationContext
    val fetch = store.autoUpdate
    Thread { SelfUpdate.check(app, fetch) }.apply { name = "torus-update"; start() }
}
