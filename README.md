# Auvalys

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

Auvalys is an Android music app by DAPZ.DEV: it plays music from YouTube Music, with synced lyrics from several
sources, music recognition, an equaliser, downloads, a widget, a poster maker, listening stats and the social features
Dengar Bersama (listen together) and Titik Temu (shared taste mix). The app speaks Indonesian and English.

This repository is the complete source code of **Auvalys 5.0.0** (version code 500), the version that was released as an
APK. Website: https://auvalys.id

## Licence

Auvalys is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License
version 3, as published by the Free Software Foundation. See [`LICENSE`](LICENSE) for the full text. It comes with
ABSOLUTELY NO WARRANTY.

The third-party libraries, fonts, icons and models inside the app keep their own licences. They are listed in
[`NOTICE.md`](NOTICE.md) and in `app/licenses/` (the build writes the same list into the APK, shown in the app under
Tentang > Lisensi sumber terbuka).

## Building

You need a JDK 17 or newer (5.0.0 was built with JDK 21) and the Android SDK with the platform for API 37.

1. Tell Gradle where the Android SDK is: set `ANDROID_HOME`, or create `local.properties` in this folder with
   `sdk.dir=/path/to/Android/Sdk`.
2. Build a debug APK:
   - Linux / macOS: `./gradlew :app:assembleDebug`
   - Windows: `gradlew.bat :app:assembleDebug`
3. The APK is in `app/build/outputs/apk/debug/`. A debug build has the application id `com.auvalys.music.preview`, so it
   installs next to the official app instead of replacing it.

Every build checks the licences of all libraries (`app.cash.licensee`) and writes the in-app notices; it fails when a
component has no licence entry in `app/licenses/components.json`.

### Optional build properties

These are read from `~/.gradle/gradle.properties` or `-P...` on the command line. None of them is in this repository and
none is needed for a debug build.

| Property | What it does | Without it |
|---|---|---|
| `auvalysApiKey` | the key of the Hi-Fi streaming API on the Auvalys server | Hi-Fi is not used, playback falls back to YouTube |
| `auvalysReleaseStoreFile`, `auvalysReleaseKeyAlias`, `auvalysReleaseStorePassword` | the release signing key (PKCS12) | the release build is not signed |

`gradle.properties` holds three public values: the beta number, the public Google sign-in client id
(`auvalysGoogleWebClientId`; empty it to hide "Masuk dengan Google") and the salt of the sealed strings.

The app's server address, routes and user agents are kept in `app/seal/strings.txt` and encrypted into the APK at build
time with a key derived from the signing certificate of the build (see `SealTask` in `app/build.gradle.kts`). This only
keeps them out of a plain-text search of the APK; it is not a secret. Your own builds are sealed with your own key
automatically.

## The server is separate

This repository contains the Android app only. The server at `srv.auvalys.id` (Akun Auvalys, Dengar Bersama, Titik Temu,
chat, shared playlists, update checks, crash reports and the Hi-Fi streaming API) is a separate, closed service run by
DAPZ.DEV. Its code is not part of this release and is not covered by this licence. If you publish a modified app, please
use your own server or turn those features off, and respect the server's rules.

## About this source release

- Some comments, and the text of the notices file the build writes into the APK, still describe Auvalys as
  closed-source. That was its status before this release; this source is released under GPL-3.0. They are left as they
  were so the source matches the released 5.0.0 APK.
- Not included, because they are not needed to build the app: internal design notes and specifications, the developer's
  release and server tools, and one test class (`SourcesOfflineTest`) with its saved answers of lyrics services, which
  contain the full lyrics of copyrighted songs.
- Small changes to tests only (no app code): placeholder e-mail addresses, names and IP addresses in a few unit tests,
  session ids removed from saved YouTube answers, and portable temporary folders for the live comparison tests.

## Credits

- **Metrolist** (GPL-3.0, https://github.com/MetrolistGroup/Metrolist): some translations and constant values that came
  into Auvalys through the old Auralys app.
- **SongRec** (GPL-3.0, https://github.com/marin-m/SongRec): the audio fingerprint method used by music recognition.
- **yt-dlp** (Unlicense): reference for YouTube client names and versions.
- AndroidX (Jetpack Compose, Media3, CameraX, Room, DataStore), Kotlin and kotlinx, OkHttp and Okio, Coil, ZXing,
  Backdrop and Shapes by Kyant0, MaterialKolor, Concentus, Kuromoji with the IPADIC dictionary, ONNX Runtime, the MODNet
  portrait matting model, the Real-ESRGAN super-resolution model, Lucide icons, Ionicons, Material Icons and 17 fonts
  from Google Fonts (SIL Open Font License). Details, versions and licence texts: [`NOTICE.md`](NOTICE.md) and
  `app/licenses/`.

## Trademarks

"Auvalys" and the Auvalys logo are the name and marks of DAPZ.DEV. The GPL-3.0 licence covers the code; it does not give
permission to use the Auvalys name or logo for another app. If you publish a modified version, give it your own name and
icon.

YouTube and YouTube Music are trademarks of Google LLC. Spotify is a trademark of Spotify AB. Apple Music and Shazam are
trademarks of Apple Inc. Auvalys is not affiliated with, sponsored or endorsed by any of them.
