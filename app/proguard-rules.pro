# Firebase Test Lab class resolution (general fix, 30 Dec 2026):
# The instrumentation test APK does not package classes AGP considers
# app-provided (kotlin.*, androidx.* from the app's dependency graph, and
# app classes) — the test runner resolves them BY NAME against this APK at
# runtime. R8 renaming therefore breaks the harness before any test runs:
# first NoClassDefFoundError: Lkotlin/jvm/internal/Lambda;, then, after
# keeping kotlin.**, NoClassDefFoundError:
# Landroidx/lifecycle/Lifecycle$State; in ActivityScenario.<clinit>.
# Stop whack-a-mole: disable obfuscation entirely for the release build.
# Shrinking/optimization stay on, but the keep rules below additionally
# stop the shrinker from removing kotlin/androidx/app classes that only
# the test harness references. Cost is a larger APK, well within the
# 50 MB budget; no app behaviour change.
-dontobfuscate
-keep class androidx.** { *; }
-keep class app.tela.browser.** { *; }
# App-provided via Media3's listenablefuture dependency and referenced by
# androidx.concurrent.futures signatures the test harness loads; same
# by-name resolution, same fix (dex cross-check, 30 Dec 2026).
-keep class com.google.common.util.concurrent.** { *; }

# JNI entry points are called by name from the native adblock library.
-keep class app.tela.browser.NativeAdblock { *; }
-keep class app.tela.browser.NativeAdblock$* { *; }

# JS bridge: called by name from injected JavaScript; R8 must not rename it.
-keep class app.tela.browser.MainActivity$CosmeticBridge { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Please add these rules to your existing keep rules in order to suppress warnings.
# This is generated automatically by the Android Gradle plugin.
-dontwarn com.google.errorprone.annotations.CanIgnoreReturnValue
-dontwarn com.google.errorprone.annotations.MustBeClosed
# Instrumentation test APK (release test build type): keep test runner intact.
-keep class androidx.test.** { *; }
-keep class org.junit.** { *; }
-keep class app.tela.browser.CrashPathTest { *; }

# Instrumentation (Firebase Test Lab): the test APK does not package
# kotlin.* itself — AGP treats classes present in the app APK as provided
# by the app — so the runner/test code resolves kotlin.* by name against
# this APK. If R8 renames the stdlib here, AndroidJUnitRunner dies with
# NoClassDefFoundError: Lkotlin/jvm/internal/Lambda; before any test runs
# (observed 30 Dec 2026). Keep stdlib names intact; cost is well under
# the 50 MB APK budget.
-keep class kotlin.** { *; }

# WireGuard tunnel library: JNI (libwg-go) + VpnService declared in its
# manifest by name; keep everything.
-keep class com.wireguard.** { *; }
