<div align="center">

# Roo7 Liquid Player — Android

**A quiet place for your music. On your phone too.**

Offline-first music player for Android 11+, built by **Zeyad Mousa**. Native playback, a liquid-glass interface and your whole library — no account, no ads, no telemetry.

[![Version](https://img.shields.io/badge/Version-v1.2.0-38bdf8?style=for-the-badge&labelColor=0b0b12)](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases/tag/v1.2.0)
[![Android](https://img.shields.io/badge/Android-11%2B-34d399?style=for-the-badge&labelColor=0b0b12&logo=android&logoColor=white)](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases/tag/v1.2.0)
[![Offline](https://img.shields.io/badge/Offline-100%25-f59e0b?style=for-the-badge&labelColor=0b0b12)](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android)

### Downloads

| File | Version | Link |
| --- | --- | --- |
| Signed release APK | v1.2.0 | [Download](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases/download/v1.2.0/Roo7-Liquid-Player-1.2.0.apk) |
| Debug APK | v1.2.0 | [Download](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases/download/v1.2.0/Roo7-Liquid-Player-1.2.0-debug.apk) |
| All builds | — | [Releases](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-android/releases) |

</div>

---

## What's in v1.2.0

- **Native playback** — `MediaPlayer` + `MediaSession`, so notification and lock-screen controls stay in sync with the app.
- **Fullscreen listening** — edge-to-edge coverflow, lyrics, queue and transport. The backdrop is a live, moving motion wallpaper driven by the artwork.
- **Your library, your structure** — real nested folders (`Music / Artist / Album`), playlists, Favorites and search in every list.
- **5-band equalizer** — Normal, Bass Boost, Rock, Vocal and Electronic presets, a clean boost up to 200% and a limiter.
- **Make it yours** — Dark/Light themes, R007 backdrop presets, background opacity, glass blur and a UI-size slider for readable titles.

## Screenshots

**Make it yours** — appearance, backdrop presets, opacity, blur, crossfade and EQ in one place.

![Settings appearance](promo/01-settings-appearance.jpg)

**Fullscreen, made for listening** — lyrics, queue and transport in one immersive view.

![Fullscreen with lyrics](promo/02-fullscreen-lyrics.jpg)

**Live motion backdrop** — the background moves and breathes with every track.

![Motion backdrop](promo/03-motion-backdrop.jpg)

**Real folder tree** — 48 folders, 551 songs, nested exactly as on the phone.

![Folder tree](promo/04-folder-tree.jpg)

**Text that fits you** — the UI-size slider enlarges titles without stretching the layout.

![UI size control](promo/05-ui-size.jpg)

**Your collections** — Favorites and hand-picked playlists, one tap away.

![Playlists](promo/06-playlists.jpg)

---

## Build from source

Requires **JDK 17** and **Android SDK 34**.

```
set JAVA_HOME=D:\ROO7_ANDROID\toolchain\jdk\jdk-17.0.21.1+2
set ANDROID_HOME=D:\ROO7_ANDROID\toolchain
cd source
node build-offline-html.js
gradlew.bat --no-daemon assembleDebug assembleRelease
```

APKs are written to `app/build/outputs/apk/`.

## Source layout

| Path | Purpose |
| --- | --- |
| `source-html/mobile.html` | The complete UI — CSS and JavaScript in one file |
| `app/src/main/java/com/zeyadmousa/roo7player/` | Native media service, JS bridge and activity |
| `build-offline-html.js` | Inlines the HTML into the WebView asset |

## Notes

- The signing keystore is intentionally not committed.
- `app/src/main/assets/public/index.html` is a generated build artifact.
- Windows edition: [roo7-liquid-player-releases](https://github.com/EL-ZOOZ-XR1/roo7-liquid-player-releases).

Developed by **Zeyad Mousa** · Version **1.2.0**
