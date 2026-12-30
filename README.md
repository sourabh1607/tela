# Tela — a quiet browser for Android TV

Tela is a minimal, remote-first web browser built only for Android TV.
No accounts, no telemetry, no news feed, no crypto wallet — just search,
bookmarks, strong ad blocking, and video playback that doesn't buffer.

- **Homepage:** Google search/address bar + cinematic bookmark cards with
  real favicons (fetched for bookmarked domains only, cached on the TV).
  Nothing else. Inter typeface bundled (SIL OFL 1.1).
- **Ad blocking on by default**, powered by Brave's `adblock-rust` engine
  (the same engine inside Brave Shields) with EasyList, EasyPrivacy,
  uBlock filters, Peter Lowe's list and the cookie-banner list bundled so
  the first launch blocks offline. Lists update weekly in the foreground.
  Per-site shield toggle in the menu (remembered per domain), global switch
  in Settings, blocked count shown per page.
- **Video:** when a page loads an HLS/DASH/direct stream, Tela offers
  "Play in player" and hands it to a native Media3 ExoPlayer with your
  session cookies/headers — hardware decoding, a big tuned buffer
  (~30–75 s), hardware-codec-first track selection, 1080p cap by default,
  quality/audio/subtitle selection, resume positions. The web page is
  frozen during playback so nothing competes with the stream.
- **Remote-first:** D-pad focus navigation, a virtual cursor mode
  (long-press OK) for sites that need a pointer, media keys, menu key.
- **Light:** system WebView (Chromium, updated by Google), Kotlin + plain
  Views, one live tab in memory (other tabs hibernate as URL + title),
  per-ABI APKs. Budget: ≤ 50 MB per ABI (actual size ~3.5 MB).

## Install on the TV (sideload)

You get two APKs, one per CPU type. If you're not sure which your TV is,
try the `arm64-v8a` one first; if it refuses to install, use `armeabi-v7a`.

**USB stick (easiest):**
1. Copy the APK to a USB stick and plug it into the TV.
2. Open the TV's file manager (or install a free one like "File Commander"
   from the Play Store) and open the APK.
3. Android TV will ask to allow installs from that app — allow it
   (Settings → Apps → Special app access → Install unknown apps).
4. Install, then find **Tela** in the apps row on the home screen.

**ADB over Wi-Fi (if you prefer):**
1. On the TV: Settings → Device Preferences → About → tap Build 7 times to
   enable Developer options, then enable USB/Network debugging.
2. From a computer on the same network:
   `adb connect <TV-IP>:5555` then `adb install tela-0.1.2-arm64-v8a.apk`.

First launch takes a few seconds while the adblock engine compiles the
bundled filter lists; after that it's cached and starts instantly.

## Using it

| Remote | Action |
|---|---|
| D-pad + OK | Move focus, open links |
| Long-press OK (on a page) | Cursor mode (D-pad = pointer, OK = click, Back exits) |
| Menu (or long-press Back) | Browser menu: shield, desktop site, bookmark, tabs, settings |
| D-pad Up at top of page | Show the top bar |
| Back | Page back → home → press again to exit |
| Play/Pause, FF, RW | Control in-page video |
| In player: OK / ◀ ▶ / ▲ | Play-pause / seek 10 s / quality-audio-subtitles |

## Known limits (honest list)

- **YouTube/Twitch ads:** many are served first-party from the same domains
  as the video, so no list-based blocker (Brave included) removes 100% of
  them in a browser. Everything else — banners, popunders, trackers,
  cookie walls — is blocked.
- **Netflix/Prime/Hotstar web:** DRM is enabled in the WebView, but those
  services usually cap or block browser playback. Use their native TV apps.
- **Scriptlets/redirect stubs:** filter rules that need uBlock Origin's
  scriptlet resources are not executed in v0.1; network blocking and
  cosmetic element hiding are fully active.
- **Some sites** detect WebView and refuse (banking, some sign-in flows).
  Desktop user-agent is the default; toggle per site in the menu.
- A bad streaming server can still be slow — Tela drops quality early
  instead of buffering, but it can't give a random site Netflix's CDN.

## Build from source

Needs JDK 17+, Android SDK 35, Rust with Android targets, cargo-ndk, NDK.

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk
./build-rust.sh          # adblock-rust JNI libs -> app/src/main/jniLibs
./gradlew assembleRelease
```

Signing: put a `keystore.properties` (storeFile/storePassword/keyAlias/
keyPassword) in the project root; without it the release build is unsigned.

## Licences & attribution

- Tela's own code: see `LICENSE` if present; the JNI bridge in
  `rust/adblock-jni` is MPL-2.0.
- **adblock-rust** by Brave Software — MPL-2.0.
- **EasyList / EasyPrivacy** — GPLv3 / CC BY-SA 3.0, by the EasyList authors.
- **EasyList Cookie (Fanboy's Cookie Monster)** — CC BY 3.0.
- **uBlock filters** — GPLv3, by Raymond Hill and contributors.
- **Peter Lowe's ad/tracking server list** — free to use with attribution.
- **Media3 ExoPlayer** — Apache-2.0, Google.
- Filter lists are downloaded from their upstream URLs at update time and
  bundled as a seed snapshot for offline first launch.
