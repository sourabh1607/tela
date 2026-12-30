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

## Budgets (relaxed 29 Dec 2026 at Sourabh's direction)

Sourabh called the original budgets too strict ("going too hard on the RAM
and storage constraints, be a bit lenient"; "apk upto 50 mb is fine too").
Design quality now wins over starvation; still no bloatware (no accounts,
sync, feeds, analytics).

- APK: **≤ 50 MB** per ABI. Real favicons, a bundled font, richer artwork
  and uncompressed native libs are all allowed; don't pad for its own sake.
- Cold start to homepage: **< 1 s** target on the Motorola.
- RAM: homepage idle **< 150 MB PSS** target; browsing one tab **< 400 MB**;
  one live WebView, other tabs hibernate as URL + title.
- Storage: app data **< 100 MB** excluding bounded caches (WebView cache,
  192 MB video segment cache, 8 MB favicon cache).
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

### v0.1.1 (29 Dec 2026, same night)

Bookmark tile width now computed from screen width in dp so all 6 columns
fit at TV density (fixed 168dp tiles would clip on a ~960dp-wide 1080p TV),
plus a UI redesign pass at Sourabh's request ("make UI much better"):
drawn radial-glow background, homepage top row (wordmark, shield pill,
clock), hero search pill with icon, bookmark cards with gradient avatars +
domain lines + focus scale/shadow, key-hint chips; floating pill top bar
with colour-coded shield state; menu/settings/tabs moved from AlertDialog
lists to a right-side panel with value pills; player overlay with gradient
scrim, quality badge, thicker seek bar with knob, time-remaining, hint
chips and buffering pill/spinner. No new dependencies, no blur/bitmaps;
ad blocking and video behaviour untouched. APKs: arm64-v8a **3,257,246
bytes (3.1 MB)**, armeabi-v7a **3,118,548 bytes (3.0 MB)**, versionCode 2.
Mockups (not screenshots) regenerated by `ui-mockups.py`:
`tela-ui-home/browsing/player/panel.png` in `~/workspace/your_files/`.
Build note: Gradle daemon communication fails in this sandbox unless the
client+daemon run with `-Djava.net.preferIPv4Stack=true` (Java loopback
otherwise returns empty); with that, `assembleRelease` succeeds offline
using the cached dependencies.

### v0.1.2 (29 Dec 2026, late night) — crash fix + new identity

v0.1.1 installed on Sourabh's Motorola but crashed to the homescreen on
loading ANY page/search. Root cause (code-verified): `shouldInterceptRequest`
(WebView background thread) and the cosmetic JS bridge both called
`shieldOnForCurrentSite()` → `webView.url`, touching the WebView off the UI
thread on the first subresource request; no `onRenderProcessGone` recovery;
adblock/native failures caught only `Exception`, not `Throwable`; R8 had no
keep rule for the JS bridge. Fix: volatile current-page URL/title cache
written only on the UI thread, intercept/bridge read cache only and fail
open on `Throwable`, renderer-death recreation + reload, ProGuard keeps,
crash breadcrumb (Settings → About shows last crash). Rust not rebuilt:
JNI signatures audited correct, Kotlin fail-open covers Java-side errors;
a native panic/abort would still kill the process (no catch_unwind yet).

Sourabh also rejected the v0.1.1 UI/icon outright and relaxed budgets
(APK ≤50 MB). New identity: deep ink + ivory + violet→blue accent (orange
gone), bundled Inter (OFL), wide cinematic bookmark cards with real
favicons (bounded 8 MB disk cache, letter fallback), new T/play-triangle
adaptive icon + Leanback banner, restyled bar/panel/player/cursor.
APKs: arm64-v8a **3,405,556 bytes**, armeabi-v7a **3,266,858 bytes**,
versionCode 3 — the extra ~150 KB over v0.1.1 bought Inter (4 weights),
banner artwork and favicon/test code; nowhere near the 50 MB ceiling.

Testing: 10 JVM unit tests pass (Urls + ShieldPolicy, run via JUnitCore —
Gradle's test executor NPEs under the sandbox in-process init script).
Robolectric homepage-render test written+compiled, not executed here for
the same executor reason. Instrumentation `CrashPathTest` (homepage →
bookmark click → Google load → menu panel → second page, D-pad driven,
screenshots) built as `tela-0.1.2-androidTest.apk` (607,466 bytes, same
signing cert as release) for Firebase Test Lab: upload arm64 APK + test
APK, instrumentation test, virtual Arm device API 30+; leanback
uses-feature is store filtering, not an install block, but if Test Lab
refuses, that is the first suspect. On-device confirmation still pending:
Sourabh installs v0.1.2 (same ABI as before) and loads Google/YouTube.

Test Lab harness fix (30 Dec 2026): two runs died before tests executed —
`NoClassDefFoundError: Lkotlin/jvm/internal/Lambda;`, then after keeping
kotlin.**, `Landroidx/lifecycle/Lifecycle$State;` in
`ActivityScenario.<clinit>`. Cause: AGP excludes app-provided classes
from the test APK, so the runner resolves them by name against the app
APK, where R8 had renamed/shrunk them. General fix in
`app/proguard-rules.pro`: `-dontobfuscate` for release (shrinking/
optimization stay on) plus keeps for `androidx.**`,
`app.tela.browser.**`, `kotlin.**` and
`com.google.common.util.concurrent.**` so the shrinker cannot remove
harness-only classes. Dex cross-check (class_defs vs type_ids): all 563
test-referenced kotlin/androidx/app classes and all 1,267 other
non-platform references resolve to definitions in app+test dexes, 0
unresolved (previously 7 + 1 unresolved). Cost: arm64 APK
3,971,420 → 5,270,859 bytes, armeabi-v7a 3,832,722 → 5,132,165
(+~1.30 MB each, well within the 50 MB budget); version stays
0.1.2/code 3, same signing cert across app + test APKs, JNI/JS-bridge/
manifest names verified intact. No app behaviour change.

Test Lab run 4 (30 Dec 2026, Medium Phone Arm API 36): homepage and
bookmark-click/Google-load tests PASSED (v0.1.1 crash fix holds on a real
device); deep-link test failed because Back with the menu panel open
destroyed the activity. Cause: Back was handled only in
dispatchKeyEvent, but API 33+ predictive back (default-on at targetSdk
36) delivers system Back via OnBackInvokedCallback and bypasses key
dispatch, so the platform finished the activity instead of closing the
panel. Fix: register OnBackInvokedCallback (API 33+, PRIORITY_DEFAULT,
manifest enableOnBackInvokedCallback) routing into the same
handleBackPress logic as the key path (player -> panel -> handleBack),
with cross-route duplicate delivery within 500 ms dropped and
same-route long-press repeats preserved. CrashPathTest now asserts
panel closed + activity alive after Back. Rebuilt matched set, version
stays 0.1.2/code 3.

### v0.1.3 (30 Dec 2026) — navigation overhaul + auto player + browser icon

Sourabh's on-TV verdict on v0.1.2: works, but (1) the website player
lags — native HLS player must be the default, (2) navigation on
streaming sites (YouTube, 7movies.mn) is bad: scroll down erratic,
scroll up opens the top strip, (3) icon must be full-size and look
like a browser, not a video player. His Motorola remote (photo,
30 Dec) has only power/input/profile/mic/gear, D-pad+OK, Back, Home,
TV/guide, volume, Netflix/YouTube/blue/red hotkeys — **no Menu, no
channel +/-, no media keys**. Everything below is designed for that
remote; volume/Home/power/hotkeys are never hijacked.

- **Cursor navigation is the browsing default** (Store
  `cursorByDefault`, default on; homepage stays D-pad focus).
  Continuous handler-driven motion (~60 fps frames, speed ramps
  ~300→1260 dp/s the longer a direction is held), generous 90 dp
  edge zone with smooth proportional page scroll, hover mouse-move
  events dispatched to the page, OK clicks at the cursor (on release,
  so long-press doesn't click through), cursor visible immediately
  centre-ish on page load. Back is page-back again (no longer exits
  cursor mode).
- **DPAD_UP top-strip reveal removed entirely.** Top bar flashes
  briefly on page load then hides; scroll up only scrolls up.
  **Hold OK opens the browser menu** (hint chip on page load: "Hold
  OK for menu · Back to go back"); cursor/focus toggle lives in the
  menu and persists globally. Gear (KEYCODE_SETTINGS) → settings,
  TV/guide/input → menu, mic/search/assist → home search, if the
  system delivers them. Channel/FF/RW page-scroll remains as a bonus
  for other remotes; D-pad edge scroll is the real path.
- **YouTube → leanback:** youtube.com/www/m home and
  watch/shorts/live/embed redirect to youtube.com/tv
  (`#/watch/video/<id>`), TV user-agent so leanback is actually
  served, D-pad focus mode there (no cursor), Settings toggle
  "YouTube TV interface" default on. Account/studio/feed/results
  pass through; /tv never loops. URL mapping unit-tested.
- **Auto native player** (Store `autoPlayer`, default on; menu +
  settings toggle "Auto-play in Tela player"): sniffed HLS/DASH/file
  candidate + intent (injected <video> play observer incl.
  same-origin iframes best-effort, OK/cursor click within 20 s, or
  fullscreen request) → native player after ~1.2 s debounce, web
  video paused first. Guards: once per page per candidate, backing
  out dismisses that candidate for the page, never while panel open
  / homepage / player active, sniff alone never opens (ads/previews).
  Fullscreen request with a candidate goes native instead of web
  fullscreen. Decision is a pure function (`AutoPlayerPolicy`),
  unit-tested. YouTube MSE has no sniffable manifest — stays web
  (leanback UI is the fix there), chip only when a candidate exists.
- **Icon:** original full-bleed globe + compass needle + tick ring
  (browser language, no play triangle), globe ~80% of canvas.
  Adaptive foreground/background/monochrome vectors, legacy mipmap
  PNGs + round icon, 640x360 banner with globe + wordmark.
  `icon-gen.py` renders previews (`tela-icon.png` 1024,
  `tela-banner.png`) and legacy/banner PNGs; vectors mirror it.
  Visually QA'd from the rendered PNGs.
- Page helpers injected on finish: focus outline, no tap flash,
  overscroll, video observer. Ad blocking unchanged, on by default.
- Tests: 17 JVM unit tests pass via JUnitCore (6 Urls + 4
  ShieldPolicy + 7 new NavigationPolicy: YouTube mapping,
  auto-player intent/guards). CrashPathTest now 4 tests: previous 3
  adjusted for cursor default + new navigation test (cursor visible,
  top bar auto-hides, DPAD_UP neither reveals it nor steals focus,
  cursor moves, long-press OK opens menu). Test Lab can prove
  homepage/page-load/panel/cursor/long-press on a virtual Arm phone;
  it cannot prove real streaming sites (7movies-class), YouTube
  leanback sign-in/playback, auto-player against real manifests, or
  remote feel on the Motorola — those need Sourabh's TV.
- APKs: arm64-v8a **5,487,131 bytes**, armeabi-v7a **5,348,433
  bytes**, androidTest **657,401 bytes**, versionCode 4 /
  versionName 0.1.3, same signing cert (installs over v0.1.2),
  dontobfuscate/keep rules unchanged. aapt/apksigner/dex
  spot-checks pass (Lambda, Lifecycle$State, MainActivity,
  AutoPlayerPolicy, bridge methods, CrashPathTest + new test).


### v0.1.4 (30 Dec 2026) — ad-blocking overhaul

Sourabh installed v0.1.3 and reported "Ad blocker is not working on
7movies.mn or youtube or anything", clarified: on 7movies it is
POP-UPS. Diagnosis (evidence): engine+lists verified in vitro against
the real bundled lists (doubleclick/googlesyndication/popads/exoclick/
realsrv all block; compile ~95 ms on host); .so present per ABI, 8 JNI
symbols, libc/libdl only, arm64 16 KB-aligned. What actually failed
around the engine: (1) onCreateWindow opened user-gesture popunders as
new tabs — the click aimed at the play button counted as gesture;
(2) shouldOverrideUrlLoading allowed every http main-frame navigation,
so click-catcher redirects to ad domains sailed through, and the
document itself was never checked; (3) YouTube instream ads are
first-party (googlevideo) — lists cannot block them; (4) cosmetic
filtering ran once at page finish, missing late/SPA ads, and uBO
scriptlet resources were never loaded (injected_script empty);
(5) request typing by extension misclassified iframe documents and
extensionless scripts as xmlhttprequest; (6) engine init failure was
silent fail-open with only a Log line, and the warm-up window had zero
blocking. Fixes: same-site-only popups + window.open guard injected at
page start/finish + full-viewport transparent click-catcher
neutralisation; page-initiated main-frame navigation to ad hosts
blocked (typed/bookmark loads bypass the callback, unaffected);
FallbackBlocklist (curated popunder/ad/tracker hosts + hosts derived
from plain ||host^ rules, third-party only) checked before the engine
in shouldInterceptRequest; AdBlocker state machine (warming/ready/
failed+reason) with self-test, retry, and UI surfacing in homepage
pill, menu subtitle, Settings and About; Accept-header request typing;
cosmetic re-run at +3 s and generic scans at 0/1.5/4 s; YouTube JS
mitigation (skip auto-click, mute+16x unskippable, overlay hiding) —
mitigation, not removal. Tests: +11 JVM unit tests (fallback matcher,
navigation/popup policy, request typing); instrumentation +1
(adBlockingAndPopupDenialActuallyWork: doubleclick script + popads
window.open on example.com, menu must report blocked>=1 and
popups>=1, still on example.com). Parent runs Test Lab before install.


### v0.2.0 (30 Dec 2026) — phone support + WireGuard VPN

Sourabh confirmed v0.1.4 "works perfectly" on TV and asked for a phone
version with needed features + "free vpns". Same app/codebase,
form-factor adaptive via FormFactor (UiModeManager TV mode or leanback
feature = TV; everything else = phone, so a phone can never get the
remote-only UI and the Motorola keeps v0.1.4 behaviour). Manifest:
leanback/touchscreen optional, orientation set at runtime (TV landscape
lock, phone free), VIEW/BROWSABLE already present for default-browser.

Phone: always-visible address bar (lock/private state, reload) + bottom
toolbar (back/forward/tabs/shield/menu), pull-to-refresh (observed
gesture, no SwipeRefreshLayout dep), swipe toolbar to switch tabs,
bottom-sheet menu (new/private tab, bookmarks, history, downloads,
find-in-page, share, desktop toggle, text size 85-130%), homepage
phone-sized (compact bookmark tiles), mobile UA default, YouTube NOT
redirected to /tv, cursor never on phone, auto native player still on
with touch controls (tap pause, double-tap sides seek, swipe
brightness/volume, fullscreen/rotate button, seekable bar). History
local-only capped 300, clearable; private tab = no history + no disk
cache (cookies shared, WebView limit, stated in UI). Downloads list
from DownloadManager ids Tela started. Effective defaults: explicit
user toggle wins, else form-factor default (Store nullable getters).

VPN, honest engineering: no trustworthy embeddable free fleet exists
and free-VPN SDKs sell data, so none bundled. Real WireGuard client
via official com.wireguard.android:tunnel 1.0.20260102 (Apache-2.0,
minSdk 24, both ABIs, ~3.4 MB native/ABI): import .conf (file picker +
paste, validated by Config.parse before saving, private key in
app-private file), connect/disconnect via VpnService consent,
always-on/kill-switch guidance + VPN settings intent. Providers ranked
for geo/streaming in Settings + README: 1) Windscribe Free (choose
country US/UK/CA/DE/NL/FR/CH/NO/RO/HK, 10 GB/mo with email, best free
streaming unblocking; import WG config if plan allows), 2) Proton Free
(unlimited, audited no-logs, random country from ~10, 1 device,
streaming not guaranteed), 3) RiseupVPN/Calyx (nonprofit open-source,
no account/cap, no country choice, not for streaming). Self-hosted WG
on cheap/free VPS noted as most reliable. System VPN covers Tela;
Android one VPN at a time. DoH: WebView exposes no DoH setting, so
Private DNS (DoT) guidance + settings intent; WG config DNS applies in
tunnel. Ad blocking unaffected (in-app, pre-tunnel).

Tests: +9 JVM unit tests (form-factor detection/defaults, history
policy, WG config parse/summary/no-key-leak, tunnel-name sanitising,
provider ranking); instrumentation now 6 (existing 5 made
form-factor-conditional — cursor assertions only on TV, phone chrome
assertions on phone — plus phoneChromeMenuAndTabsSmoke). Parent runs
Test Lab before install; repo publish waits for that pass.

### v0.2.1 (30 Dec 2026) — YouTube seek bug fix, Brave-style pruning

Sourabh on phone v0.2.0: playing a YouTube video fast-forwarded and
ended the MAIN video. Root cause: v0.1.4 YouTube JS detected ads via
`.ytp-ad-module`/`[class*="AdOverlay"]`, present in DOM with no ad, so
it always muted + playbackRate=16 + seeked currentTime=duration-0.1.
Fix (YouTubeAdPolicy.kt, unit-tested): seek removed entirely (never seek
YouTube video); strict detection only (`#movie_player.ad-showing` /
`.html5-video-player.ad-showing` PLUS visible ad evidence with text);
skip click only on a visible, enabled, specifically-classed skip button;
mute+rate capped 4x only during a strict ad, user's prior mute/rate
saved and restored on ad end/visibilitychange/ended/pagehide;
Brave/uBO-style JSON pruning injected with the ad guard (JSON.parse
wrapper recursively deletes adPlacements/adSlots/playerAds/
adBreakHeartbeatParams, depth-limited, fail-open; ytInitialPlayerResponse
pruned + setter trapped) — this is what actually prevents most instream
ads; overlay-hiding CSS kept. Honest limit: first-party YouTube ads are
mitigated/pruned, not guaranteed removed (server-stitched or new key
names can slip through); uncertain detection now does nothing instead
of harming playback. Tests: +4 JVM (prune keys, strict selectors,
no-seek/no-16x regression, restore logic) = 41 total.

### v0.2.2 (30 Dec 2026) — Sourabh's toggles, reviewed

Sourabh uploaded his own modified source (zip incl. .git; extracted
source-only, .git excluded, build files verified identical to v0.2.1).
Changes: UiStyle design tokens + 15 vector icons replacing emoji/text
glyphs, phone insets + host-only address + tab badge, player centre
button/seek-preview/fullscreen-insets, find match counts, VPN filename
via OpenableColumns, AdBlocker ref-counted engine swap + atomic cache,
FallbackBlocklist multi-part-TLD registrable domain + replaceDerived,
intent links require gesture, popup temp-WebView cleanup, favicon
LruCache, homepage WebView pause, overlay-guard throttling, CrashPathTest
content-description assertions. Review fixes: restored curated fallback
hosts dropped in upload (sharethrough/yandex.ru/clarity.microsoft.com/
ad.doubleclick.net etc.), phone shield pill still shows fallback-only on
engine failure, CRLF normalised. Tests 42 JVM (+1 multi-part TLD, shorts
trailing-slash). Test Lab + publish by parent per standing rule.

## Design principles (Sourabh, 30 Dec 2026)

Avoid vibecoded tells: purple-blue gradient everywhere, gradient hero
text, emojis in headings, Inter everywhere without display treatment,
colored-border/glassmorphism cards, low-contrast dark mode, 3 icon boxes,
badge above headline, Lucide-style icons everywhere, fade-in on scroll,
inconsistent spacing, em dashes in copy, buzzword copy, serif italic
accents, grain over gradient. His ribbon icon is gradient/glass by his
choice and stays; UI must not become gradient/glass soup: solid navy
surfaces, one accent sparingly (cyan, peach as tiny highlight), high
contrast, consistent spacing. Transitions: few, cheap, 150-250ms,
transform/alpha only, no library, no heavy blur: toggle squash,
origin-aware menu, search expand, tap-pill/focus glide, skeleton
handoff, button-to-progress where cheap. Skip liquid heart, velocity
tilt, magnetic button on TV. Ponytail principles throughout.
v0.2.2 icon: Sourabh's flowing glass ribbon artwork, cropped (no text),
adaptive foreground + navy background, legacy/round mipmaps, monochrome
silhouette, 640x360 banner. UI: navy #0A1030, cyan accent, peach glow
hint, solid surfaces, panel origin animation + shield toggle squash.

Themes v0.2.2: Theme.kt palettes Ribbon/Ink/Paper/Forest/Sunset/Mono, UiStyle tokens applied at start, Settings picker with swatch dots, recreate with restoreUrl so page survives, contrast unit tests.

### v0.2.3 (30 Dec 2026) — phone polish, TV untouched

Sourabh verdict on v0.2.2: TV good, phone issues. Fixes: (1) true
immersive fullscreen for HTML5 + native player: WindowInsetsController
hide systemBars, BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE, cutout
SHORT_EDGES, black window bg/status/nav in fullscreen (no theme strip),
sensor-landscape from video aspect (HTML5 via JS videoWidth/Height,
player via onVideoSizeChanged), portrait video respected, previous
orientation/bars/chrome restored on exit; player fit/zoom toggle
(RESIZE_MODE_FIT default). (2) Chrome auto-hide: PhonePolicy
ChromeHidePolicy threshold state machine, touch+scrollY deltas (inner
scrollers covered), 220ms animator translating bars while WebView
margins shrink in sync (no jump), guarded while typing/find/panel/
player/fullscreen/homepage, pull-refresh only with chrome shown.
(3) Tab manager grid: snapshot bitmap of live tab only (hibernation
kept), favicon/host/private/current, X + swipe-dismiss, new/private
buttons, TabClosePolicy neighbour logic, last tab -> home.
Audit fixes: address editor + local suggestions (none private),
long-press link/image menu, reload->Stop, download % + open file,
private chrome tint, Paper hardcoded-white text, 52dp targets,
adjustResize + configChanges density/fontScale/keyboard/navigation,
onConfigurationChanged relayout, theme recreate preserves full tab
session (TabSession encode/decode), Back order editor>manager>player>
panel(find clears)>fullscreen>history. Tests: +5 PhonePolicyTest.
