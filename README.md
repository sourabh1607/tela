# Tela — a quiet browser for Android TV and phone

<p align="center">
  <img src="docs/images/tela-banner.png" alt="Tela banner" width="640">
</p>

<p align="center">
  <img src="docs/images/tela-icon.png" alt="Tela icon" width="96">
</p>

**A personal project by [Sourabh](https://github.com/sourabh1607).**
Built because TV browsers are either ad-riddled, buffer constantly, or
assume a remote full of buttons nobody has anymore.

Tela is a minimal web browser for Android TV and phone, one codebase,
form-factor adaptive: remote-first on TV, touch-first on phone.
No accounts, no telemetry, no news feed, no crypto wallet — just search,
bookmarks, strong ad blocking, and video playback that doesn't buffer.

## Download

Latest release: **[Tela v0.2.3](https://github.com/sourabh1607/tela/releases/tag/v0.2.3)**
— same APK works on TV and phone; the UI adapts to the device.

| APK | For |
|---|---|
| [tela-0.2.3-arm64-v8a.apk](https://github.com/sourabh1607/tela/releases/download/v0.2.3/tela-0.2.3-arm64-v8a.apk) | Most modern TVs and phones — try this first |
| [tela-0.2.3-armeabi-v7a.apk](https://github.com/sourabh1607/tela/releases/download/v0.2.3/tela-0.2.3-armeabi-v7a.apk) | Older 32-bit devices — use if the arm64 APK refuses to install |

Every version's APKs are on the
[Releases page](https://github.com/sourabh1607/tela/releases).
Install steps are under [Install on the TV](#install-on-the-tv-sideload) below.

## Screenshots

UI mockups rendered from the layout code (homepage, browsing, player, menu panel):

<p align="center">
  <img src="docs/images/tela-ui-home.png" alt="Tela homepage" width="420">
  <img src="docs/images/tela-ui-browsing.png" alt="Tela browsing" width="420">
</p>
<p align="center">
  <img src="docs/images/tela-ui-player.png" alt="Tela native player" width="420">
  <img src="docs/images/tela-ui-panel.png" alt="Tela menu panel" width="420">
</p>

Phone (v0.2.0):

<p align="center">
  <img src="docs/images/tela-phone-home.png" alt="Tela phone homepage" width="240">
  <img src="docs/images/tela-phone-browser.png" alt="Tela phone browser" width="240">
  <img src="docs/images/tela-phone-menu.png" alt="Tela phone menu" width="240">
</p>

## Why I built it

- A random TV browser buffered heavily at 720p on the same network where
  Netflix/Hotstar streamed 4K smoothly — the website's player was the
  problem, so Tela hands streams to a native player instead.
- Streaming sites bury the real play button under invisible ad layers;
  the first click fires a popunder. Tela kills those layers and denies
  cross-site popups, so the click lands where you aimed it.
- My remote has D-pad + OK, Back and Home — no Menu, channel or media
  keys. Tela is designed for exactly that remote: cursor navigation by
  default, **hold OK for the menu**.

## Tech stack

| Layer | Choice |
|---|---|
| Language / UI | Kotlin + plain Android Views (no Compose — leanback-friendly, light) |
| Web engine | System WebView (Chromium, updated by Google) |
| Ad blocking | Brave `adblock-rust` 0.14 via a hand-written JNI bridge (Rust) + Kotlin fallback blocklist |
| Video | Media3 ExoPlayer — HLS/DASH/MP4, hardware decoding, tuned buffer |
| Tabs | One live tab in memory; others hibernate as URL + title |
| Testing | JVM unit tests + Firebase Test Lab instrumentation (CrashPathTest) |
| VPN | Official WireGuard tunnel library — import your own `.conf`; no bundled free-VPN SDK |
| APK size | ~7 MB per ABI (arm64-v8a / armeabi-v7a) |

## Versions

Every version is a commit on `main`, a tag, a `release/*` branch, and a
GitHub Release with both APKs attached.

| Version | What changed | Release / APKs | Branch |
|---|---|---|---|
| **v0.2.3** | Phone polish: true immersive landscape fullscreen (HTML5 + native player, fit/zoom), auto-hiding address/toolbar, Chrome-like tab manager (accent New Tab button, count pill, search your tabs, thumbnail cards, swipe to close), address editor with local suggestions, long-press link menu, theme switch keeps all tabs | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.2.3) | `release/0.2.3` |
| v0.2.2 | UI polish (vector icons, shared UiStyle, phone insets/host-only address, player centre button + seek preview), engine ref-counting, multi-part-TLD same-site fix, intent-gesture guard | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.2.2) | `release/0.2.2` |
| v0.2.1 | YouTube seek bug fix (main video no longer fast-forwarded/ended), Brave/uBO-style JSON ad pruning, strict ad detection | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.2.1) | `release/0.2.1` |
| v0.2.0 | Phone support (touch chrome, history/downloads/find/share, private tabs, player touch controls) + WireGuard VPN client with ranked free providers | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.2.0) | `release/0.2.0` |
| v0.1.4 | Popunder/click-catcher/ad-redirect blocking, fallback blocklist, shield diagnostics, YouTube ad mitigation. Test Lab 5/5 | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.1.4) | `release/0.1.4` |
| v0.1.3 | Cursor-first navigation, hold-OK menu, YouTube leanback, auto native player, new icon. Test Lab 4/4 | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.1.3) | `release/0.1.3` |
| v0.1.2 | Page-load crash fix, new identity, favicons. Test Lab 3/3, verified on a real TV | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.1.2) | `release/0.1.2` |
| v0.1.1 | UI redesign, bookmark tile fix | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.1.1) | `release/0.1.1` |
| v0.1.0 | First build: WebView shell, adblock-rust, ExoPlayer handoff | [Release](https://github.com/sourabh1607/tela/releases/tag/v0.1.0) | `release/0.1.0` |

Full details per version are in the [Changelog](#changelog) below.

- **Homepage:** Google search/address bar + cinematic bookmark cards with
  real favicons (fetched for bookmarked domains only, cached on the TV).
  Nothing else. Inter typeface bundled (SIL OFL 1.1).
- **Ad blocking on by default**, powered by Brave's `adblock-rust` engine
  (the same engine inside Brave Shields) with EasyList, EasyPrivacy,
  uBlock filters, Peter Lowe's list and the cookie-banner list bundled so
  the first launch blocks offline. Lists update weekly in the foreground.
  Per-site shield toggle in the menu (remembered per domain), global switch
  in Settings, blocked count shown per page.
- **Video:** when a page loads an HLS/DASH/direct stream and you press
  play / click / go fullscreen, Tela automatically hands it to a native
  Media3 ExoPlayer (the website player is not used) with your
  session cookies/headers — hardware decoding, a big tuned buffer
  (~30–75 s), hardware-codec-first track selection, 1080p cap by default,
  quality/audio/subtitle selection, resume positions. The web page is
  frozen during playback so nothing competes with the stream.
- **Remote-first:** cursor (pointer) navigation by default on web
  pages — hold a direction to accelerate, push to the edge to scroll —
  with D-pad focus on the homepage and in YouTube's TV interface.
  Designed for remotes with only D-pad+OK/Back/Home: **hold OK for the
  menu**. YouTube home/watch opens the leanback youtube.com/tv UI.
- **Light:** system WebView (Chromium, updated by Google), Kotlin + plain
  Views, one live tab in memory (other tabs hibernate as URL + title),
  per-ABI APKs. Budget: ≤ 50 MB per ABI (actual size ~5.3 MB).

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
   `adb connect <TV-IP>:5555` then `adb install tela-0.2.3-arm64-v8a.apk`.

First launch takes a few seconds while the adblock engine compiles the
bundled filter lists; after that it's cached and starts instantly.

## Using it

| Remote | Action |
|---|---|
| D-pad (on a page) | Move cursor (hold = faster; edge = scroll page) |
| OK | Click at cursor |
| **Hold OK** | **Browser menu** (shield, player, cursor/focus, tabs, settings) |
| Back | Page back → home → press again to exit |
| Settings gear / TV / mic (if delivered to the app) | Settings / menu / home search |
| In player: OK / ◀ ▶ / ▲ | Play-pause / seek 10 s / quality-audio-subtitles |

No Menu, channel or media keys are required. If your remote has them,
channel +/− and FF/RW also page-scroll outside the player.

## Known limits (honest list)

- **YouTube/Twitch ads:** many are served first-party from the same domains
  as the video, so no list-based blocker (Brave included) removes 100% of
  them in a browser. Tela mitigates in-page: auto-clicks Skip, mutes and
  fast-forwards unskippable instream ads, hides ad overlays. That is
  mitigation, not guaranteed removal. Banners, popunders, trackers and
  cookie walls are blocked at the network layer.
- **Netflix/Prime/Hotstar web:** DRM is enabled in the WebView, but those
  services usually cap or block browser playback. Use their native TV apps.
- **Scriptlets/redirect stubs:** filter rules that need uBlock Origin's
  scriptlet resources are not executed in v0.1; network blocking and
  cosmetic element hiding are fully active.
- **Some sites** detect WebView and refuse (banking, some sign-in flows).
  Desktop user-agent is the default; toggle per site in the menu.
- A bad streaming server can still be slow — Tela drops quality early
  instead of buffering, but it can't give a random site Netflix's CDN.

## Phone + VPN (v0.2.0)

On a phone Tela is a touch browser: address bar with lock/shield state,
bottom toolbar (back, forward, tabs, shield, menu), pull-to-refresh,
swipe the toolbar to switch tabs, menu sheet with new/private tab,
bookmarks, history, downloads, find-in-page, share, desktop-site
toggle and text size. Mobile sites by default, normal YouTube, player
touch controls (tap, double-tap sides, swipe brightness/volume).
Private tabs record no history and use no disk cache (cookies still
shared — a WebView limit, stated in the UI).

**VPN, honestly:** no trustworthy free VPN fleet can be embedded
without accounts/keys, and "free VPN" SDKs sell user data — Tela
bundles none. It ships a real **WireGuard client** (official
wireguard-android tunnel library): import a `.conf` by file or paste,
connect/disconnect, always-on/kill-switch guidance. Free providers
ranked for geo/streaming: **1) Windscribe Free** (choose country
US/UK/CA/DE/NL/FR/CH/NO/RO/HK, 10 GB/month with email, best free
streaming unblocking; import its WireGuard config if your plan
allows), **2) Proton VPN Free** (unlimited, audited no-logs, but
random country from ~10, 1 device, streaming not guaranteed),
**3) RiseupVPN/Calyx** (nonprofit, open-source, no account/cap, no
country choice, not for streaming). Most reliable geo option:
self-hosted WireGuard on a cheap/free VPS in the target country.
A system VPN app also covers Tela — Android allows one VPN at a time.

## Changelog

- **0.2.3** — Phone browser polish (TV unchanged). Fullscreen video is
  truly fullscreen: status/navigation bars hidden (transient on edge
  swipe), video fills the display including under the cutout, black
  window background in every theme, landscape auto-rotation from the
  video's own aspect (portrait video never forced sideways), native
  player fit/zoom toggle, Back restores chrome/bars/orientation exactly.
  Address bar + bottom toolbar auto-hide on scroll down and return on
  scroll up or at the top, content resizing smoothly in sync; never
  hidden while typing, finding, or on the homepage. Chrome-like tab
  manager: card grid with snapshot, favicon, host, private badge,
  current highlight, close button and swipe-to-dismiss; last tab closes
  to home. Address editor with local history/bookmark suggestions (none
  in private tabs), long-press link/image menu (new/private tab, copy,
  share, download image), reload becomes Stop while loading, download
  progress percent + tap to open the file, private-tab chrome tint,
  Paper-theme text fixes, 52dp toolbar targets, rotation keeps page/
  tabs/scroll, theme switch now preserves the whole tab session.
  49 JVM unit tests.

- **0.2.2** — Sourabh's own toggles, reviewed and fixed before shipping:
  proper vector icons everywhere (no emoji glyphs), shared `UiStyle`
  design tokens, phone system-bar/cutout insets, host-only phone address
  bar with lock/incognito/warning icons and tab-count badge, bottom-sheet
  grab handle, player centre play/pause + seek preview (seeks once on
  release) + fullscreen label/insets, find-in-page match counts, VPN
  import filename via OpenableColumns. Robustness: ref-counted native
  adblock engine swap (no use-after-free), atomic engine-cache write,
  derived fallback hosts replaced not accumulated, multi-part TLDs
  (bbc.co.uk vs adskeeper.co.uk no longer "same site"), external
  tel:/intent: links require a user gesture, popup temp WebView always
  destroyed, favicon LruCache, WebView paused on homepage. Review fixes:
  restored curated fallback hosts dropped in the upload, shield-failure
  state stays visible on phone. 44 JVM unit tests. Six themes in Settings (Ribbon, Ink, Paper light, Forest, Sunset, Mono), persisted, applied immediately, high-contrast focus in every theme. New icon: Sourabh's flowing glass ribbon artwork (cropped, no text) with navy adaptive background, round/legacy icons, monochrome layer and TV banner; UI refreshed to solid navy with sparing cyan accent and cheap origin-aware panel / toggle-squash transitions.

- **0.2.1** — YouTube bug fix: v0.2.0 could fast-forward and end the
  main video (ad detection matched always-present DOM nodes, then
  seeked to the end). Seek removed entirely; ads pruned Brave/uBO style
  from player JSON (`adPlacements`/`adSlots`/`playerAds`), strict
  `ad-showing`-on-player detection plus visible ad evidence before any
  mute/rate change (capped 4x, prior mute/rate restored), skip clicked
  only when visibly shown. First-party YouTube ads mitigated, not
  guaranteed removed. 41 JVM unit tests.
- **0.2.0** — Phone support + WireGuard VPN (see above). TV behaviour
  unchanged (form-factor detection; explicit settings win over
  form-factor defaults). 37 JVM unit tests; instrumentation expanded
  to 6 with form-factor-conditional assertions + phone smoke test.
- **0.1.4** — Ad-blocking overhaul after on-TV report that ads showed
  everywhere (pop-ups on streaming sites). Diagnosis: engine+lists were
  fine; popunders opened as tabs, main-frame ad redirects were allowed,
  cosmetic filtering ran once, and engine failure would have been
  silent. Now: popups/popunders denied (same-site windows only,
  window.open guard injected at page start, full-viewport click-catcher
  overlays neutralised so the click reaches the real play button),
  page-initiated redirects to ad hosts blocked, Kotlin fallback host
  blocklist (curated popunder/ad networks + ~21k hosts derived from the
  bundled lists) active from the first millisecond and if the native
  engine fails, visible engine state + self-test in menu/Settings/About
  (never silent fail-open), Accept-aware request typing, cosmetic
  re-runs for late ads, YouTube skip/mute/fast-forward mitigation.
  New instrumentation test proves blocking + popup denial on-device.

- **0.1.3** — Cursor navigation is now the browsing default (continuous
  hold-to-accelerate pointer, edge auto-scroll, hover events); D-pad Up
  no longer opens the top strip. **Hold OK opens the menu** (remotes
  without a Menu key). Streams auto-open in the native player on
  play/click/fullscreen intent (toggle in menu/settings; backing out
  never re-auto-opens). YouTube home/watch redirects to the leanback
  youtube.com/tv interface (toggle in settings). New full-size
  globe+compass browser icon and banner.
- **0.1.2** — Page-load crash fix, ink/violet-blue identity, favicons,
  predictive-back fix. Verified 3/3 on Firebase Test Lab.
- **0.1.1** — UI redesign, bookmark tile-width fix.
- **0.1.0** — First build: WebView shell, adblock-rust, ExoPlayer handoff.

## Architecture

```
┌─────────────────────────────────────────────────────────┐
│  Tela (Kotlin, plain Views, leanback launcher)          │
│                                                         │
│  Homepage ── search + bookmark cards (real favicons)    │
│  Browser  ── system WebView, cursor/focus navigation    │
│      │                                                  │
│      ├─ AdBlocker ── fallback host blocklist (instant)  │
│      │               + adblock-rust engine via JNI      │
│      │               (network + cosmetic filtering,     │
│      │                per-site shield, diagnostics)     │
│      │                                                  │
│      ├─ Popup/redirect policy ── cross-site popunders   │
│      │               denied, click-catchers removed     │
│      │                                                  │
│      └─ Stream sniffer ── HLS/DASH/MP4 + user intent    │
│                      │                                  │
│                      ▼                                  │
│               Media3 ExoPlayer (native)                 │
│               HW decoding, 30–75 s buffer, 1080p cap,   │
│               quality/audio/subtitles, resume           │
│               (web page frozen during playback)         │
└─────────────────────────────────────────────────────────┘
```

Key design decisions:

- **Native player by default.** Website players buffer; ExoPlayer with a
  tuned buffer, hardware-codec-first track selection and a frozen WebView
  does not.
- **Blocking is never silently off.** A Kotlin fallback blocklist
  (~21k hosts derived from the bundled lists) covers the engine warm-up
  window and any native failure, and the shield state is always visible
  in the UI with a self-test.
- **Remote honesty.** No Menu/media/channel keys are required anywhere.
  Hold OK is the menu; the cursor is the default way to move on a page.
- **Light by construction.** System WebView, one live tab, per-ABI APKs
  at ~5 MB — built for TVs with modest RAM and storage.

## Testing

- **41 JVM unit tests** (v0.2.1): fallback-blocklist matching, host
  extraction, popup/navigation policy, request typing.
- **Firebase Test Lab instrumentation** (`CrashPathTest`, virtual Arm
  device, API 36) before every install: homepage render, bookmark page
  load, deep-link + menu + Back flow, cursor-default/hold-OK navigation,
  and a runtime test that injects a tracker script + popunder into a real
  page and asserts both are blocked.
- **On-device verdicts** on a Motorola 55" Android TV drive each release:
  v0.1.2 fixed the crash found on the TV, v0.1.3 fixed the navigation
  complaints, v0.1.4 fixed the popups reported on streaming sites.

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
