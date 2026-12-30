# TV Browser — Plan (working name: Tela)

A Brave-like browser built only for Android TV: minimal, snappy, strong ad
blocking on by default, remote-first, and genuinely good at streaming video.
Target device first: Sourabh's Motorola 55" Android TV (build RTM8.240401.121,
July 2024 patch; likely ~2–2.25 GB RAM / 16 GB storage class — design for
2 GB RAM, 32-bit or 64-bit ARM, weak quad-core).

## The one decision everything hangs on: engine

| Option | APK | RAM | Ad blocking | Verdict |
|---|---|---|---|---|
| Fork Chromium (real Brave route) | 150 MB+ | Heavy | Best possible | Rejected — kills the whole point |
| GeckoView (Firefox engine) | +50–90 MB | Heavy (~345 MB in one TV test) | Real uBlock Origin | Rejected — bloat |
| **System WebView (Chromium, already on the TV)** | **~0 MB engine** | Lightest | Via request interception + Brave's adblock-rust | **Chosen** |

WebView is updated by Google through the Play Store independent of the OS, so
the rendering engine stays modern even on a 2024-patch TV. We ship only the
shell: UI, remote handling, ad blocker, video player. That is how the app
stays single-digit MB.

Known WebView limits, accepted upfront:
- No extensions. Ad blocking is ours to build (below).
- Some sites detect WebView and refuse (banking, some Google sign-in flows).
  Mitigation: desktop Chrome user-agent by default; per-site UA toggle.
- Netflix/Prime/Hotstar web players: DRM (Widevine) can be enabled in
  WebView, but those services usually cap or block browser playback anyway.
  The TV already has their native apps — not our fight. We target the open
  streaming web: YouTube, Twitch, news/live TV sites, and any site with an
  HTML5/HLS/DASH player.

## Stack (ponytail: fewest moving parts)

- **Kotlin + plain Android Views**, single Activity. No Compose, no Leanback
  library, no Firebase/analytics/crash SDKs, no image-loading library.
  Views = smallest APK, fastest cold start, full control of D-pad focus.
- **System WebView** for pages. `androidx.webkit` only if a feature needs it.
- **Brave `adblock-rust`** (MPL-2.0) via a thin JNI bridge — the actual
  engine inside Brave Shields, not a hand-rolled parser. Proven feasible in
  ~3–5 MB WebView browsers.
- **Media3 ExoPlayer** (only `exoplayer`, `exoplayer-hls`, `exoplayer-dash`,
  `ui` modules) for native video handoff.
- **SQLite via Android's built-in API** (no Room) for bookmarks/history, or
  plain files if simpler. SharedPreferences for settings.
- minSdk 26 (Android 8) covers virtually all Android TVs still in use;
  targetSdk current. Per-ABI APKs (arm64-v8a + armeabi-v7a) so no device
  carries the other's native library.

## Hard budgets (the anti-bloat contract)

- APK: **≤ 8 MB** per ABI (goal ~5 MB: shell ~1 MB + adblock .so ~2 MB +
  ExoPlayer ~2–3 MB). Any dependency that breaks this needs explicit approval.
- Cold start to homepage: **< 1 s** on the Motorola. Homepage renders before
  WebView/adblock finish warming up (lazy-init both).
- RAM: homepage idle **< 80 MB PSS**; browsing one tab **< 250 MB**;
  hard cap **3 live tabs**, older tabs hibernate (WebView destroyed, URL +
  scroll saved, reload on return).
- Storage: app data **< 25 MB** excluding page cache; WebView cache capped
  (~100 MB) with auto-trim; filter lists stored as one compiled binary blob,
  not raw text.
- No background services, no wake locks except during video playback,
  no telemetry, no accounts, no sync. Ever.

## Ad blocking (Brave-grade, on by default)

- Engine: adblock-rust checking every request in `shouldInterceptRequest`
  before it leaves the TV — network rules, exceptions, `$domain=` options,
  redirect stubs and scriptlets where the lists provide them.
- Lists (same core Brave/uBO ship): **EasyList, EasyPrivacy, uBlock filters
  (ads/privacy/unbreak/quick-fixes/badware), Peter Lowe's list**, plus
  **EasyList Cookie** for cookie-banner annoyances. Nothing else by default;
  regional lists are opt-in later only if needed.
- Cosmetic filtering: element-hiding CSS + scriptlets injected at document
  start, so empty ad boxes and popups don't linger.
- Popup/popunder blocking: `window.open` denied unless it follows a real
  remote OK press; new-window requests become tabs only when user-initiated.
- **Per-site shield toggle** in the menu (on by default everywhere; one press
  to allow ads on a site that breaks, remembered per domain). Global off
  switch in Settings. Blocked-count shown per page in the menu — quiet,
  no badge spam.
- List updates: check weekly in foreground (no background job), download
  only when changed, compile to binary cache off the main thread, swap
  atomically. Bundled seed lists so first launch blocks immediately offline.
- Honest limit: YouTube/Twitch serve many ads first-party from the same
  domains as the video, so no list-based blocker (Brave included) removes
  100% in-browser. Scriptlets help; expectations set accordingly.

## Video (the reason this exists)

Two playback paths, automatic:
1. **Native handoff (preferred):** while browsing, sniff page requests for
   HLS (`.m3u8`), DASH (`.mpd`) and direct files (`.mp4/.webm/.mkv`). When
   found, show a small "Play in player" chip; OK opens fullscreen ExoPlayer
   with the session's cookies/UA/Referer attached so tokenised streams work.
   Gains over WebView playback: correct A/V sync over long films, tunneled
   playback where the TV supports it, real quality/audio/subtitle track
   selection, hardware decode up to the panel's capability (1080p guaranteed
   target; 4K when the stream + codec allow).
2. **In-page HTML5 (fallback):** fullscreen API supported properly, screen
   kept awake, media keys (play/pause/ff/rw) forwarded to the page player,
   Widevine permission granted so DRM web players that allow browsers work.

Player UX (remote-only, no fiddling): OK = play/pause, Left/Right = ∓10 s
(hold = scrub faster), Up = quality/subtitles/audio sheet, Down/Back = exit
to page exactly where you left it, resume position remembered per URL.
Auto quality with a "prefer 1080p" cap setting so it doesn't waste bandwidth
or choke the decoder. Subtitle size/offset adjustable. No PiP, no casting,
no download manager in v1.

### Anti-buffering spec (why browser video stutters and Netflix doesn't)

Buffering on a good network is usually not bandwidth — it is the player.
Native apps use ExoPlayer + hardware decode + big buffers + a CDN built for
video. A random TV browser plays inside WebView: a JavaScript player
(hls.js/Shaka over MSE) fetching segments, often software-decoding VP9/AV1
on a weak TV SoC, with a small buffer, while the page's ads/trackers/timers
compete for CPU, RAM and network. The fix, in impact order:

1. **Native ExoPlayer handoff** (above) — removes JS/MSE from playback
   entirely; segments fetched natively, decoded by the TV's hardware
   decoder via MediaCodec, tunneled playback where supported.
2. **Hardware-codec-first track selection:** probe `MediaCodecList` at
   startup; prefer codecs with hardware decode at the target resolution
   (typically H.264/HEVC on this TV class), avoid VP9/AV1 renditions that
   would software-decode even if their bitrate is lower. A 1080p H.264
   stream beats a 720p software-decoded one. Cap frame rate to what the
   decoder sustains (prefer 30 fps rendition over 60 if drops appear).
3. **Big, tuned buffer (VOD):** `DefaultLoadControl` with minBuffer ~30 s,
   maxBuffer ~60–90 s, start after ~2.5 s, resume after rebuffer ~5 s,
   back-buffer ~10 s max. Buffer is RAM, so cap by bytes too and shrink on
   low-memory devices; live streams use a smaller window (~15–30 s) to
   stay near the live edge. Trade-off accepted: ~1–2 s slower start for
   near-zero mid-video stalls.
4. **Sane adaptive bitrate:** start at a rendition the measured throughput
   can sustain (not the max), require headroom (~1.3× bitrate) before
   upswitching, downswitch fast when buffer health drops, hysteresis so
   quality doesn't oscillate. Default cap 1080p; user can lock a quality.
5. **Freeze the web page during native playback:** pause WebView timers/JS
   and stop its network activity so nothing competes with the player;
   ad blocking already removed most competing requests before that.
6. **Efficient networking:** keep-alive + HTTP/2 where the server offers
   it, connection reuse, DNS prefetch/preconnect to the stream host while
   the user is still on the page, correct UA/Referer/cookies so the CDN
   serves the good rendition instead of throttling an unknown client.
7. **Segment disk cache (bounded):** ~128–256 MB LRU cache so seeks back
   and replays don't re-download; counted inside the storage budget,
   clearable in Settings, off for incognito. Never cache DRM licences.
8. **Diagnostics overlay (hidden, for us):** buffer seconds, throughput,
   codec + decoder type (HW/SW), resolution, dropped frames — so a stall
   on the Motorola is debuggable instead of guesswork.
9. **Honest limit:** the source still matters. Netflix/Hotstar serve from
   CDNs inside/near the ISP with per-device encoding ladders; a random
   site may serve from one far-away origin that throttles. We can make the
   player Netflix-grade; we cannot give a bad server Netflix's CDN. When
   throughput is genuinely below the rendition bitrate, the player drops
   quality early instead of buffering at 720p.

## Remote & navigation (make or break on TV)

Two modes, one button apart:
- **Focus mode (default):** D-pad moves a visible focus ring link-to-link /
  control-to-control (spatial navigation over the page's focusable elements).
  Feels native, fast on well-built sites.
- **Cursor mode (toggle, e.g. long-press OK or Menu):** virtual pointer
  driven by D-pad with acceleration, OK = click, for sites focus mode can't
  handle. This is the escape hatch every good TV browser needs.
- Back = page back → exit fullscreen → homepage → exit app (with the usual
  double-press guard only at homepage). Menu/≡ or long-press Back opens the
  browser menu: shield toggle, desktop/mobile UA, bookmark this page, tabs,
  reload, settings. Number/colour keys unused in v1.
- On-screen keyboard is the TV's own; omnibox supports voice search via the
  remote mic if the TV exposes it (free win, check on device).

## UI (pleasant, 10-foot, almost nothing on screen)

- **Homepage:** centred Google search/address bar, one row/grid of bookmarks
  (favicon + name, D-pad navigable, long-press OK to edit/remove), and
  nothing else. No news feed, no shortcuts spam, no wallpaper carousel.
  Dark, calm background; one accent colour; large type readable from a sofa.
- **Browsing:** slim top bar that auto-hides (back, address, shield state,
  tabs, menu) — reappears on Up-at-top or Menu press. Page gets the full
  55 inches the rest of the time.
- **Tabs:** simple horizontal strip of titles/favicons, max 3 live + hibernated
  rest; no thumbnail grid (thumbnails cost RAM and storage for nothing).
- **Settings:** one short list — shield on/off, search engine (Google
  default; DuckDuckGo/Bing optional), desktop UA default, video quality cap,
  clear data, filter-list status/update. If a setting needs explaining, it
  probably shouldn't exist.
- History: kept locally, shown only as omnibox suggestions; clearable;
  incognito tab optional in v1.1, not v1.

## Explicitly NOT building (anti-bloat list)

Accounts/sync, extensions, built-in VPN/crypto/wallet (Brave's bloat),
news feed, download manager beyond "hand file to system", PDF viewer,
password manager, translator, AI anything, phone/tablet layouts. Each can be
re-argued later with a RAM/storage price tag attached.

## Build order

1. **Shell + homepage + omnibox + bookmarks** (Views, focus handling,
   Leanback launcher banner so it sits properly on the TV home screen).
2. **WebView browsing**: desktop UA, fullscreen video, media keys, popups
   denied, cursor mode, tabs with hibernation, per-site settings store.
3. **Adblock**: adblock-rust JNI bridge (arm64 + armv7), seed lists,
   interception + cosmetic injection, shield toggle + counter, weekly update.
4. **Native player**: stream sniffing, ExoPlayer handoff with session
   headers, quality/subtitle/audio sheets, resume positions.
5. **Polish + budgets**: measure APK/RAM/cold-start on the Motorola via ADB,
   trim until budgets hold; favicon cache; error pages that say something
   useful; sideload APK + GitHub release (Play Store for TV browsers is a
   policy minefield — decide after it works at home).

Each step ends with an installable APK tested on the real TV, not just an
emulator — WebView version, decoder and remote quirks are device-specific.

## Testing checklist (on the Motorola)

- Cold start, homepage focus order, search → results → open → back.
- Ad-heavy news site with shield on/off; blocked count sane; no broken layout.
- YouTube web: search, play 1080p, fullscreen, seek, pause with remote.
- An HLS live stream + a DASH VOD: native handoff, quality switch to 1080p,
  subtitles, A/V sync over 30+ minutes, resume after exit.
- A site that needs cursor mode; a login form with the TV keyboard.
- RAM (PSS) homepage / 1 tab / 3 tabs / video; storage after a week of use.
- Kill/restart: tabs and bookmarks survive; filter update applies cleanly.

## Open choices for Sourabh

1. Name (working title "Tela") and accent colour.
2. Google as default search (asked for) — keep DuckDuckGo as a setting only.
3. Sideload-only for v1, or aim for Play Store later (affects some choices).
4. Whether the TV is 32-bit or 64-bit — check via ADB/`getprop` at first
   install; plan already builds both.

## v0.1 status (29 Dec 2026)

Built and signed. **Tela 0.1.0** (`app.tela.browser`, minSdk 26, targetSdk 36):

- APKs: arm64-v8a **3,251,386 bytes (3.1 MB)**, armeabi-v7a **3,112,688 bytes
  (3.0 MB)** — well under the 8 MB budget. In `~/workspace/your_files/`
  with a source ZIP (no keystore/build outputs).
- **Ad blocking shipped as planned, not a fallback:** Brave `adblock-rust`
  0.14 via a hand-written JNI bridge (`rust/adblock-jni`, MPL-2.0), built
  for both ABIs. Bundled seed lists (EasyList 202612291633, EasyPrivacy
  202612291622, EasyList Cookie, uBlock filters/privacy/unbreak/quick-fixes/
  badware, Peter Lowe's) ≈ **81,046 rules**; network blocking in
  `shouldInterceptRequest`, cosmetic hiding (URL-specific + generic
  class/id scan), per-site shield toggle, global switch, per-page blocked
  count, weekly foreground updates, compiled-engine cache (4.45 MB).
  Deferred: uBO scriptlet/redirect resources are not executed in v0.1.
- Homepage (Google search + bookmarks grid, editable), Leanback banner,
  desktop UA default + per-site mobile toggle, fullscreen HTML5 video,
  media keys, popups denied unless user-initiated, cursor mode,
  auto-hiding top bar, tabs with one live WebView (rest hibernate as
  URL+title, reload on switch).
- Video: HLS/DASH/MP4/WebM/MKV sniffing with "Play in player" chip,
  Media3 ExoPlayer handoff with cookies/UA/Referer, anti-buffering spec
  implemented (30 s min / 75 s max buffer capped at 64 MB, 2.5 s start,
  5 s after rebuffer, hardware-codec-first via MediaCodecList, 1080p cap
  default, WebView frozen during playback, 192 MB segment cache,
  quality/audio/subtitle selection, resume, diagnostics toggle).
- Settings: shield, search engine, desktop UA, quality cap, diagnostics,
  filter status/update, clear data, about/licences.
- Verified here: clean Gradle release build, aapt (package, leanback,
  ABIs, min/target SDK), apksigner, dependency list is Kotlin stdlib +
  Media3 only (no telemetry), 6 JVM unit tests (URL/search/stream) and
  5 Rust engine tests + a real-seed-list check (doubleclick/analytics/
  facebook pixel blocked, YouTube/Wikipedia/Google/HLS allowed).
  Gradle's test executor can't fork in this sandbox, so JVM tests were run
  directly with JUnitCore — same compiled classes, all passing.
- **Not yet verified: anything on a real TV.** No emulator/device here.
  First on-device checks: install (which ABI?), homepage focus order,
  shield on an ad-heavy site, YouTube web playback, HLS handoff + sync,
  cursor mode, RAM on the Motorola.
- Signing keystore: `~/workspace/tv-browser/signing/tela-release.jks`
  (+ `keystore.properties`), gitignored, excluded from the source ZIP.
  Keep it — future updates must use the same key to install over v0.1.
