# MDM by Sufyan

**MDM by Sufyan** is an Android port of **Mister Download Manager**, the
open-source desktop download manager. It pairs the original's Rust download
engine (`mdm-engine`) with a brand-new native Kotlin/Jetpack Compose app,
connected through a small JNI bridge crate — so the phone gets the desktop
engine's behaviour (multi-connection acceleration, resumable state files,
torrent support) behind a touch-first Android interface.

arm64-v8a only, Android 8.0 (API 26) and above.

## Features

- **Multi-connection HTTP downloads** — up to 32 connections per file
  (configurable per download), with pause/resume backed by on-disk state
  files; an interrupted download continues where it left off, even after
  the app or phone restarts.
- **Torrent downloads** — add a magnet link or a `.torrent` file; peers,
  upload/download speeds and progress are shown per torrent.
- **Video downloads via yt-dlp** — paste a video page URL and download it
  (360p / 720p / best quality caps, ffmpeg merging of separate video and
  audio streams included).
- **Foreground download service** with a live progress notification, so
  downloads keep running with the app closed; a boot receiver restores
  unfinished downloads after a reboot.
- **Export to Downloads** — finished files can be copied into the public
  Download folder (manually per file, or automatically).
- Per-download speed limits, a battery-optimisation exemption prompt, and
  a download history that survives restarts.

### New in 1.1.0 (Feature Round)

- **Capture links from anywhere** — share a link to MDM from any app, or
  pick up the link on your clipboard; paste several links at once to add
  them all.
- **Queue & caps** — cap how many downloads run at once (the rest wait as
  Queued) and set one total speed cap shared by all HTTP downloads.
- **Wi-Fi only + scheduler** — downloads hold on metered connections and
  resume on Wi-Fi; a daily scheduler can start everything waiting at a
  set time (e.g. overnight).
- **Link grabber** — give it a web page and tick which of its links to
  download.
- **Details screen** — full source, server, connections, dates, headers,
  a live speed graph, and checksum verification (MD5/SHA-1/SHA-256/SHA-512).
- **Categories, search, sort** for the downloads list.
- **Auto-extract** finished zip / tar / tar.gz archives.
- **Real-Debrid** — an account token in Settings unlocks supported file
  hosts automatically.
- **Advanced add fields** — Referer, User-Agent, Cookie and custom headers
  per download; **update an expired link** on a paused/failed download and
  keep its progress.
- **Video choices** — pick the exact yt-dlp format, or download audio only
  (original or MP3).
- **Auto-retry** failed downloads with backoff (optional).

## Layout

| Path | What it is |
|---|---|
| `app/` | The Kotlin Android app (Jetpack Compose UI, foreground service). |
| `bridge/` | `mdm-bridge`, a Rust `cdylib` crate exposing the engine to Kotlin over JNI. It lives outside the upstream workspace on purpose (the workspace denies `unsafe_code`; JNI needs it). |
| `upstream/` | Git submodule: the original Mister Download Manager repo. The bridge depends on its `crates/engine` and `crates/torrent` by path. |

## Building

You need: JDK 21, the Android SDK (platform 35), Rust (via rustup,
`aarch64-linux-android` target, Rust ≥ 1.98), Android NDK r27, and
libclang 18 (for bindgen).

```sh
# 1. Get the upstream engine source (pinned submodule)
git submodule update --init

# 2. Build the Rust bridge -> app/src/main/jniLibs/arm64-v8a/libmdm_bridge.so
#    (a prebuilt .so is committed there, so this step is only needed when
#    you change the bridge or the engine)
export ANDROID_NDK_HOME=/path/to/android-ndk-r27
export LIBCLANG_PATH=/path/to/llvm-18/lib
bridge/build-android.sh

# 3. Build the app
cd app
gradle assembleDebug      # debug APK
gradle assembleRelease    # release APK (unsigned unless signing is set up)
```

Release signing is read from `../release/keystore.properties` (outside this
repo) when that file exists; see `app/build.gradle.kts`. No keystore or
password is part of this repository.

## Credits

Based on Mister Download Manager by Ahmed Nefzaoui (https://github.com/anefzaoui/misterdownloadmanager), licensed under GPL-3.0. Android port by Sufyan.

Video downloads use [yt-dlp](https://github.com/yt-dlp/yt-dlp) through the
[youtube-dl-android](https://github.com/yausername/youtubedl-android)
library, with ffmpeg for stream merging.

## License

This Android port is free software, licensed under the **GNU General
Public License v3.0** — the same license as the original Mister Download
Manager. See [LICENSE](LICENSE) for the full text.
