//! Thin JNI bridge to Brave's adblock-rust engine (MPL-2.0).
//!
//! Kotlin side: `app.tela.browser.NativeAdblock`. The engine handle is a
//! boxed `Mutex<Engine>` passed around as a `jlong`. All entry points catch
//! bad input and fail open (allow the request) rather than crash the browser:
//! a broken filter list must never take the whole app down.

use adblock::{
    lists::{FilterSet, ParseOptions},
    request::Request,
    Engine,
};
use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::collections::HashSet;
use std::sync::Mutex;

type SharedEngine = Mutex<Engine>;

/// Build an engine from one or more filter lists concatenated with newlines.
pub fn engine_from_rules(rules: &str) -> Engine {
    let mut filter_set = FilterSet::new(false);
    filter_set.add_filter_list(rules.to_owned(), ParseOptions::default());
    Engine::new_with_filter_set(filter_set)
}

/// Returns true when the request should be blocked.
pub fn should_block(engine: &Engine, url: &str, source_url: &str, request_type: &str) -> bool {
    let request = match Request::new(url, source_url, request_type, "") {
        Ok(request) => request,
        Err(_) => return false,
    };
    engine.check_network_request(&request).should_block()
}

/// Cosmetic resources for a page, packed for the JNI boundary:
/// hide selectors (newline-joined) \x01 injected script \x01 generichide (0/1)
/// \x01 exceptions (newline-joined).
pub fn cosmetic_packed(engine: &Engine, url: &str) -> String {
    let resources = engine.url_cosmetic_resources(url);
    let mut selectors: Vec<&String> = resources.hide_selectors.iter().collect();
    selectors.sort();
    let mut exceptions: Vec<&String> = resources.exceptions.iter().collect();
    exceptions.sort();
    format!(
        "{}\u{1}{}\u{1}{}\u{1}{}",
        selectors
            .iter()
            .map(|s| s.as_str())
            .collect::<Vec<_>>()
            .join("\n"),
        resources.injected_script,
        if resources.generichide { "1" } else { "0" },
        exceptions
            .iter()
            .map(|s| s.as_str())
            .collect::<Vec<_>>()
            .join("\n")
    )
}

/// Generic element-hiding selectors for the classes/ids present on a page.
pub fn hidden_selectors(
    engine: &Engine,
    classes: &[&str],
    ids: &[&str],
    exceptions: &HashSet<String>,
) -> Vec<String> {
    engine.hidden_class_id_selectors(classes.iter().copied(), ids.iter().copied(), exceptions)
}

fn engine_ref<'a>(handle: jlong) -> Option<&'a SharedEngine> {
    if handle == 0 {
        None
    } else {
        // Safety: handle comes from nativeCreate/nativeCreateFromSerialized
        // and stays alive until nativeDestroy, which Kotlin calls once.
        Some(unsafe { &*(handle as *const SharedEngine) })
    }
}

fn read_string(env: &mut JNIEnv, value: &JString) -> String {
    match env.get_string(value) {
        Ok(java_str) => java_str.into(),
        Err(_) => String::new(),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeCreate(
    mut env: JNIEnv,
    _class: JClass,
    rules: JString,
) -> jlong {
    let rules = read_string(&mut env, &rules);
    let engine = engine_from_rules(&rules);
    Box::into_raw(Box::new(Mutex::new(engine))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeCreateFromSerialized(
    env: JNIEnv,
    _class: JClass,
    data: JByteArray,
) -> jlong {
    let bytes = match env.convert_byte_array(&data) {
        Ok(bytes) => bytes,
        Err(_) => return 0,
    };
    let mut engine = Engine::default();
    if engine.deserialize(&bytes).is_err() {
        return 0;
    }
    Box::into_raw(Box::new(Mutex::new(engine))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeSerialize(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jbyteArray {
    let Some(shared) = engine_ref(handle) else {
        return JObject::null().into_raw();
    };
    let bytes = match shared.lock() {
        Ok(engine) => engine.serialize(),
        Err(_) => return JObject::null().into_raw(),
    };
    match env.byte_array_from_slice(&bytes) {
        Ok(array) => array.into_raw(),
        Err(_) => JObject::null().into_raw(),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeShouldBlock(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    url: JString,
    source_url: JString,
    request_type: JString,
) -> jboolean {
    let Some(shared) = engine_ref(handle) else {
        return JNI_FALSE;
    };
    let url = read_string(&mut env, &url);
    let source_url = read_string(&mut env, &source_url);
    let request_type = read_string(&mut env, &request_type);
    match shared.lock() {
        Ok(engine) => {
            if should_block(&engine, &url, &source_url, &request_type) {
                JNI_TRUE
            } else {
                JNI_FALSE
            }
        }
        Err(_) => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeCosmetic(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    url: JString,
) -> jstring {
    let Some(shared) = engine_ref(handle) else {
        return JObject::null().into_raw();
    };
    let url = read_string(&mut env, &url);
    let packed = match shared.lock() {
        Ok(engine) => cosmetic_packed(&engine, &url),
        Err(_) => return JObject::null().into_raw(),
    };
    match env.new_string(packed) {
        Ok(value) => value.into_raw(),
        Err(_) => JObject::null().into_raw(),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeHiddenSelectors(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    classes: JString,
    ids: JString,
    exceptions: JString,
) -> jstring {
    let Some(shared) = engine_ref(handle) else {
        return JObject::null().into_raw();
    };
    let classes_text = read_string(&mut env, &classes);
    let ids_text = read_string(&mut env, &ids);
    let exceptions_text = read_string(&mut env, &exceptions);
    let class_list: Vec<&str> = classes_text.split('\n').filter(|s| !s.is_empty()).collect();
    let id_list: Vec<&str> = ids_text.split('\n').filter(|s| !s.is_empty()).collect();
    let exception_set: HashSet<String> = exceptions_text
        .split('\n')
        .filter(|s| !s.is_empty())
        .map(|s| s.to_owned())
        .collect();
    let selectors = match shared.lock() {
        Ok(engine) => hidden_selectors(&engine, &class_list, &id_list, &exception_set),
        Err(_) => return JObject::null().into_raw(),
    };
    match env.new_string(selectors.join("\n")) {
        Ok(value) => value.into_raw(),
        Err(_) => JObject::null().into_raw(),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        // Safety: paired with the Box::into_raw in the create functions.
        drop(unsafe { Box::from_raw(handle as *mut SharedEngine) });
    }
}

/// Kept so the Kotlin side can sanity-check the library version in settings.
#[no_mangle]
pub extern "system" fn Java_app_tela_browser_NativeAdblock_nativeVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    match env.new_string("adblock-rust 0.14") {
        Ok(value) => value.into_raw(),
        Err(_) => JObject::null().into_raw(),
    }
}

// jint is part of the JNI surface even when unused in signatures above.
#[allow(dead_code)]
fn _unused(_: jint) {}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_engine() -> Engine {
        engine_from_rules(
            "||doubleclick.net^\n\
             ||google-analytics.com^\n\
             ||ads.example.com^\n\
             @@||ads.example.com/allowed.js\n\
             ##.ad-banner\n\
             example.com##.sponsored-box\n",
        )
    }

    #[test]
    fn blocks_known_ad_and_tracker_hosts() {
        let engine = test_engine();
        assert!(should_block(
            &engine,
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://news.example.com/article",
            "script"
        ));
        assert!(should_block(
            &engine,
            "https://www.google-analytics.com/analytics.js",
            "https://news.example.com/article",
            "script"
        ));
        assert!(should_block(
            &engine,
            "https://ads.example.com/banner.png",
            "https://news.example.com/",
            "image"
        ));
    }

    #[test]
    fn allows_normal_requests() {
        let engine = test_engine();
        assert!(!should_block(
            &engine,
            "https://www.youtube.com/watch?v=abc",
            "https://www.youtube.com/",
            "document"
        ));
        assert!(!should_block(
            &engine,
            "https://cdn.example.com/video-1080p.m3u8",
            "https://example.com/watch",
            "xmlhttprequest"
        ));
    }

    #[test]
    fn exception_rule_wins() {
        let engine = test_engine();
        assert!(!should_block(
            &engine,
            "https://ads.example.com/allowed.js",
            "https://news.example.com/",
            "script"
        ));
    }

    #[test]
    fn cosmetic_selectors_returned() {
        let engine = test_engine();
        let packed = cosmetic_packed(&engine, "https://example.com/page");
        assert!(packed.contains(".sponsored-box"), "packed: {packed}");
        let selectors = hidden_selectors(
            &engine,
            &["ad-banner", "article-body"],
            &["content"],
            &HashSet::new(),
        );
        assert!(
            selectors.iter().any(|s| s.contains("ad-banner")),
            "selectors: {selectors:?}"
        );
    }

    #[test]
    fn serialize_round_trip() {
        let engine = test_engine();
        let bytes = engine.serialize();
        let mut restored = Engine::default();
        restored.deserialize(&bytes).expect("deserialize");
        assert!(should_block(
            &restored,
            "https://googleads.g.doubleclick.net/pagead/id",
            "https://news.example.com/",
            "script"
        ));
    }
}
