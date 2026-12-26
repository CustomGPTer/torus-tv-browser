# Torus TV Browser

Torus TV Browser is an Android TV and Google TV web browser with a touch layout for Android phones and tablets. The Kotlin application uses Android System WebView, local settings, and on-device QR generation.

## Build

Install JDK 17 or 21, Android SDK Platform 35 and Android SDK Build Tools 35. Set ANDROID_HOME, or set sdk.dir in a local.properties file. Keep the two signing files supplied with the hand-back in the directory beside this project.

Run `./gradlew assembleRelease :app:testReleaseUnitTest` from this directory. The signed APK is at `app/build/outputs/apk/release/app-release.apk`. On Windows use `gradlew.bat`. Read the adjacent handover for release verification, dependencies, permissions and signing details.

## Source

- `MainActivity.kt`, `BrowserUi.kt` and `Panels.kt` contain the screen layouts, opening animation, navigation and controls.
- `BrowserTab.kt`, `RemotePage.kt` and `Address.kt` implement browsing, URL validation and remote interaction. On a TV a page has the whole screen and Back brings the browser buttons up. torusapps.com alone is told it is on a TV (`window.__torusTV`) and moves the selection itself (`window.torusRemote`).
- `SiteData.kt` and `BrowserStore.kt` implement site profiles, session cleanup, request filtering and local user settings.
- `Transfers.kt`, `BrowserFiles.kt` and `BookmarkFile.kt` implement QR codes and confirmed file actions.
- `Str.kt` and `app/src/main/res/values*/strings.xml` hold the on-screen wording in eleven languages. The address, download, bookmark and update code writes its messages in English; `Words.kt` puts them into the language being shown.
- `SelfUpdate.kt`, `UpdateUi.kt`, `ApkSigner.kt` and `Ed25519Verify.java` let the browser update itself from the signed torusapps.com catalogue: a check when the browser is opened, hourly on its home screen and twice a day, download, size/SHA-256/signing-key checks, and install through Android's package installer.

Developed by Jonathan Jackson ©
