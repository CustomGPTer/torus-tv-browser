# Torus TV Browser security

This page explains how Torus TV Browser protects you, in plain terms, with pointers to the code so anyone can check it.

## How it works

Pages are shown by Android System WebView, which the TV's own updates keep patched. Torus TV Browser adds a remote-friendly interface around it.

## What it protects against

- **Your browsing being kept.** History is off by default. Favourites and settings stay on the TV. Android backup is switched off.
- **Browsing showing in the recent-apps screen.** Browsing and dialogs are hidden from task snapshots (`MainActivity.kt`).
- **A tampered update.** The browser updates itself from torusapps.com. It checks the Ed25519 signature on the app list, the SHA-256 of the downloaded APK, and that the new APK is signed with the same key, before asking Android to install it (`SelfUpdate.kt`). Android then checks the signature again.

## What goes online

Only the sites you visit and the search engine you choose, plus the signed app list from torusapps.com twice a day (you can switch this off). Nothing about you, your TV or what you browse is sent.

## Permissions

Internet for browsing, permission to install its own updates, and starting after a restart so the update check keeps working. No adverts, trackers or analytics.

## Check the APK matches this code

Every release is checked automatically: the **Verify release** workflow builds Torus TV Browser from this source and compares every file inside the published APK with its own build. The only files allowed to differ are the signature files, which only the original signing key can make, and Android's start-up speed hints in `assets/dexopt/`, which the build tools write slightly differently on each machine. You can run the same check yourself with `.github/verify_apk.py`.

## Reporting a problem

If you find a security problem, please email **hello@torusapps.com** with "Torus TV Browser security" in the subject, rather than opening a public issue. Reports are read by the developer, and confirmed issues are fixed and credited (with your permission) on torusapps.com.
