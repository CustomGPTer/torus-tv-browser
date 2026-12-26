<p align="center"><img src="screens/torus-tv-browser-icon.svg" width="96" height="96" alt="Torus TV Browser icon"></p>

<h1 align="center">Torus TV Browser</h1>

<p align="center"><b>A private web browser made for the TV remote.</b><br>A free Android app. No adverts, no tracking.</p>

<p align="center"><a href="https://torusapps.com/torus-tv-browser/"><b>Download Torus TV Browser APK</b></a> &nbsp;·&nbsp; <a href="https://torusapps.com/apps/">All Torus apps</a> &nbsp;·&nbsp; <a href="https://torusapps.com/torus-tv-browser/privacy/">Privacy policy</a></p>

<p align="center"><img src="screens/torus-tv-browser-1.webp" width="380" alt="Torus TV Browser screen 1"> <img src="screens/torus-tv-browser-2.webp" width="380" alt="Torus TV Browser screen 2"></p>

## Open source

Torus TV Browser is free and open source under the [GNU GPL version 3](LICENSE), with the additional terms in [NOTICE](NOTICE). Anyone can read the code, check what it does and build it themselves.

- **Source code:** the [`TorusTVBrowser/`](TorusTVBrowser/) folder.
- **How it is secured:** [SECURITY.md](SECURITY.md) explains what it protects against and how.
- **Every release is checked:** the [Verify release](../../actions/workflows/verify.yml) workflow builds Torus TV Browser from this code and confirms the published APK matches it file for file (apart from its signature).
- **Forks are welcome,** but they must keep the credit "Based on Torus TV Browser by Jonathan Jackson – torusapps.com" in their About screen, use their own name and icon, and stay under GPL-3.0.
- **Questions and ideas:** [Torus Apps community](https://github.com/CustomGPTer/torus-community/discussions).

### Build it yourself

JDK 21 and the Android SDK:

```
cd TorusTVBrowser
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleRelease
python3 ../.github/verify_apk.py TorusTVBrowser.apk app/build/outputs/apk/release/app-release-unsigned.apk
```

Without the signing files the build is left unsigned. The last line compares your build with an APK downloaded from torusapps.com or the Releases page.

## About Torus TV Browser

Torus TV Browser is a private web browser for Android TV that also works on phones and tablets. It is built for the remote, with a pointer mode and easy link picking, keeps favourites in folders, and keeps history off unless you switch it on. No adverts, no account and no tracking.

### Made for the TV

- **Pages fill the screen:** The browser buttons stay out of the way while you read. Press Back to bring them up.
- **Pointer mode:** Move a cursor around the page with the D-pad. Hold OK over a link to see its actions.
- **Link picking:** Step from link to link and control to control without a pointer.
- **Remote and keyboard controls:** Zoom, scroll, back and find on the page, all from the remote.
- **Send a page to your phone:** Show the page's address as a QR code to carry on reading on your phone.
- **Updates itself:** New versions download from torusapps.com and install on their own, so you never have to put an app file on the TV again.
- **Eleven languages:** English, French, Spanish, German, Portuguese (Brazil), Russian, Hindi, Simplified Chinese, Indonesian, Turkish and Italian. It follows your TV or phone, or pick one in Settings > Language.

### Browsing

- **Up to eight tabs:** Open links in a new tab or the same one.
- **Favourites in folders:** Shown on Home, with import and export of bookmark files.
- **Downloads:** Save files to Downloads, including from sites you are signed in to.
- **Find on page:** Search the page and step through the matches.

### Privacy

- **History off by default:** Turn it on if you want it, and clear it any time.
- **Sessions that clear themselves:** Tabs and temporary site data are cleared when a session ends.
- **Remembered sign-ins only by choice:** Only sites you pick can keep you signed in, and you can forget any of them.
- **Safe Browsing when you want it:** Android WebView's Safe Browsing is off until you switch it on.

## Download the Torus TV Browser APK

- **Official download:** [torusapps.com/torus-tv-browser](https://torusapps.com/torus-tv-browser/), with the app's screens, release notes and privacy X-ray.
- **From GitHub:** the APK is attached to each release on the [Releases page](https://github.com/CustomGPTer/torus-tv-browser/releases).
- **Needs:** Android 10 or later. **Works on:** Android TV.
- **Update box:** When a new version is out on torusapps.com, a box offers Update now or Later. Update now downloads it, checks it is genuine and installs it; Later asks again the next time the app is opened.
- **Updates:** the free [Torus Apps](https://torusapps.com/torusapps/) app installs every Torus app and keeps them up to date.

## Privacy

| Adverts | Trackers | Internet access |
| :---: | :---: | :---: |
| None | None | Yes |

Full details: [privacy policy](https://torusapps.com/torus-tv-browser/privacy/) and [terms of use](https://torusapps.com/torus-tv-browser/terms/).

---

Torus TV Browser is developed by Jonathan Jackson and is one of the free Android apps at [Torus Apps](https://torusapps.com/), all with no adverts and no tracking. Questions: [hello@torusapps.com](mailto:hello@torusapps.com).

If it's useful to you, you can [buy me a coffee](https://torusapps.com/coffee?from=github). Even one helps, and nothing is ever locked.
