# Third-party notices

Auvalys is free software by DAPZ.DEV, released under the GNU General Public License version 3 (see `LICENSE`). It uses
the open-source components below; each keeps its own licence.

## GPL-3.0 projects credited

| Project | Licence | What Auvalys owes it |
|---|---|---|
| Metrolist (https://github.com/MetrolistGroup/Metrolist) | GPL-3.0 | some translations and constant values that came into Auvalys through the old Auralys app |
| SongRec (https://github.com/marin-m/SongRec) | GPL-3.0 | the audio fingerprint method used by music recognition |

**Where the notices live.** `app/licenses/components.json` lists every third-party component of the APK, and
`app/licenses/texts/` holds the licence texts, copyright lines and NOTICE files exactly as the projects ship them. On every
build the task `generate<Variant>Notices` (in `app/build.gradle.kts`) writes the APK's one notices file,
`assets/licenses/NOTICES.txt`, plus the index the in-app page reads (`assets/licenses/index.json`). The build fails when
a library, font, picture, raw file or asset of the APK has no entry, or when an entry does not list a licence its library
declares. In the app the notices are under Tentang > Lisensi sumber terbuka.

## Libraries (from Maven, checked by app.cash.licensee)

| Component | Licence | Use |
|---|---|---|
| AndroidX (Jetpack, Compose, Media3, CameraX, Room, DataStore, Palette, ...) | Apache 2.0 | app framework, player, camera, database, settings |
| libyuv, inside CameraX core (androidx.camera:camera-core) | BSD 3-Clause | image conversion in CameraX's native library |
| Protocol Buffers, inside DataStore Preferences | BSD 3-Clause | settings file format |
| Material Icons Rounded (androidx.compose.material:material-icons-extended) | Apache 2.0 | in-app icons, "Round" style (the default); R8 keeps only the icons the app names |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlinx.atomicfu, JetBrains annotations (JetBrains) | Apache 2.0 (with NOTICE files) | language runtime, concurrency, JSON |
| OkHttp, Okio (Square) | Apache 2.0; OkHttp's bundled public suffix data: MPL 2.0 | HTTP client |
| Coil | Apache 2.0 | image loading |
| Guava, Dagger, javax.inject, Jakarta Inject, Error Prone / J2ObjC / AutoValue / JSR-305 annotations, JSpecify, Accompanist | Apache 2.0 | brought along by CameraX, Media3 and Coil |
| Checker Framework qualifiers (checker-qual only) | MIT | annotations brought along by Guava |
| ZXing core | Apache 2.0 (with NOTICE) | reading the PC sync QR code |
| Backdrop and Shapes (Kyant0, io.github.kyant0) | Apache 2.0 | Liquid Glass blur and lens, smooth shapes |
| MaterialKolor (com.materialkolor:material-kolor 5.0.1), Copyright (c) 2025 Jordon de Hoog | MIT | the Material scheme of a picked colour ("Kustom") and the scoring of the cover colour's swatches |
| Material Color Utilities, Kotlin port inside MaterialKolor (com.materialkolor:material-color-utilities 5.0.1), Copyright 2021 Google LLC | **Apache 2.0** (its POM says MIT; MaterialKolor's README at tag 5.0.1 says Apache 2.0) | MaterialKolor's colour engine |
| Colormath, Poko annotations, JetBrains Compose Multiplatform (Android parts) | MIT (Colormath), Apache 2.0 (the others) | brought along by MaterialKolor |
| Kuromoji (Atilika) | Apache 2.0 (with NOTICE) | Japanese readings for lyrics romanization |
| IPADIC dictionary (mecab-ipadic-2.7.0-20070801, inside kuromoji-ipadic), Copyright 2000-2003 NAIST | IPADIC licence (permissive; copyright line and paragraphs must be kept) | dictionary of the romanization |
| ONNX Runtime for Android (Microsoft), com.microsoft.onnxruntime:onnxruntime-android 1.31.1 | MIT; contains third-party code under Apache 2.0, BSD, MIT and MPL 2.0 (Eigen), listed in Microsoft's ThirdPartyNotices.txt | runs the poster cut-out network on the phone (arm64-v8a and armeabi-v7a only) |

## Not from Maven

| Component | Licence | Use |
|---|---|---|
| MODNet portrait matting (Zhanghan Ke, Jiayu Sun, Kaican Li, Qiong Yan, Rynson W.H. Lau; AAAI 2022), https://github.com/ZHKKKe/MODNet, ONNX conversion https://huggingface.co/Xenova/modnet (onnx/model.onnx, SHA-256 07c308cf...84df9) | Apache 2.0 (MODNet README: "The code, models, and demos in this repository ... are released under the Apache License 2.0"; model card licence: apache-2.0) | poster and sticker cut-out. Modified: the convolution weights are stored as 6-bit palettes (`app/src/main/assets/poster/modnet.aumn`, made with `tools/modnet/pack_modnet.py`); the network is unchanged |
| Lucide (lucide-icons/lucide) | ISC; the icons derived from Feather: MIT | in-app icons, "Line" style, and the 2.2-stroke icons the "Round" style adds (SVG path data converted to vectors), the launcher shortcut icons and the widget heart |
| Ionicons (ionic-team/ionicons) | MIT | in-app icons, "iOS" style (SVG path data converted to vectors) |
| 17 fonts from the official Google Fonts repository (below) | SIL Open Font License 1.1 | app fonts |
| yt-dlp (https://github.com/yt-dlp/yt-dlp) | Unlicense (public domain) | reference only for YouTube client names and versions; nothing of it is in the APK |

## Fonts

Byte-identical copies of the variable fonts in the official Google Fonts repository (github.com/google/fonts, git blob
hashes checked on 25 Nov 2026), unchanged, in `app/src/main/res/font`. All are under the SIL Open Font License 1.1;
each font's `OFL.txt` (identical to the repository's) is in `app/licenses/texts/ofl-*.txt` and in the APK's notices.
"Playfair Display" is a Reserved Font Name; the font is unchanged, so the name may be used.
One more font is not byte-identical: Bricolage Grotesque, the recap's display type (round b58), is a static instance of
`BricolageGrotesque[opsz,wdth,wght].ttf` (opsz 96, wdth 75, wght 800) subset to Latin with fontTools, in
`res/font/recap_bricolage.ttf`; its licence names no Reserved Font Name, so a modified version may keep the name.

| Font | Resource |
|---|---|
| Plus Jakarta Sans (the app's default font) | plus_jakarta_sans.ttf |
| Inter | inter.ttf |
| Nunito | nunito.ttf |
| Arimo | arimo.ttf |
| Albert Sans | albert_sans.ttf |
| Nunito Sans | nunito_sans.ttf |
| Jost | jost.ttf |
| Figtree | figtree.ttf |
| Newsreader | newsreader.ttf |
| Gelasio | gelasio.ttf |
| Playfair Display | playfair_display.ttf |
| Space Grotesk | space_grotesk.ttf |
| Rubik | rubik.ttf |
| DM Sans | dm_sans.ttf |
| JetBrains Mono | jetbrains_mono.ttf |
| Caveat | caveat.ttf |
| Bricolage Grotesque (static instance, Latin subset) | recap_bricolage.ttf |

## The owner's own assets

The logo (carried over from Auralys) and its launcher variants, the developer banner video (`res/raw/dev_banner.mp4`), the avatar
(`res/drawable-nodpi/dapz_avatar.png`) and the QRIS code (`res/drawable-nodpi/qris.png`) belong to the owner
(DAPZ.DEV); no third-party licence applies to them. They are included so that this source builds the app as released.

## Trademarks

YouTube and YouTube Music are trademarks of Google LLC. Spotify is a trademark of Spotify AB. Apple Music and Shazam are
trademarks of Apple Inc. Telegram and TikTok are trademarks of their respective owners. Auvalys is not affiliated with,
sponsored or endorsed by any of them.

## Modifications

Rinn Musik is a modified version of Auvalys 5.0.0 by DAPZ.DEV, changed on 24 December 2026: app name, application id, default dark colours and server address. Licensed under GPL-3.0.
Also changed on 24 December 2026: developer card, avatar and social links, share watermarks removed, some menu entries removed, donation QR.
