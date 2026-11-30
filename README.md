# Roo7 Liquid Player — Android

[Download v1.2.0 APK](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases/tag/v1.2.0)

Offline-first Android music player (WebView + native media service). Targets Android 11+.

## Build

Requires JDK 17 and Android SDK 34.

`
set JAVA_HOME=D:\ROO7_ANDROID\toolchain\jdk\jdk-17.0.21.1+2
set ANDROID_HOME=D:\ROO7_ANDROID\toolchain
cd source
node build-offline-html.js
gradlew.bat --no-daemon assembleDebug assembleRelease
`

APKs are written to pp/build/outputs/apk/.

## Source layout

- source-html/mobile.html — single-file UI (CSS + JS).
- pp/src/main/java/... — native media service, bridge, activity.
- uild-offline-html.js — inlines the HTML into the WebView asset.

## Notes

- Signing keystore (
elease-keystore.jks) is intentionally not committed.
- The generated pp/src/main/assets/public/index.html is a build artifact.
