package app.tela.browser

/**
 * JNI surface of the Rust adblock bridge (rust/adblock-jni).
 * The engine is Brave's adblock-rust, MPL-2.0. Handles are opaque pointers;
 * 0 means "no engine", and every call fails open in that case.
 */
object NativeAdblock {

    /** Why the native library failed to load, if it did. Shown in
     *  Settings -> About: a dead engine must never be silent. */
    var loadError: String? = null
        private set

    val available: Boolean = try {
        System.loadLibrary("tela_adblock")
        true
    } catch (e: Throwable) {
        loadError = "${e.javaClass.simpleName}: ${e.message}"
        false
    }

    @JvmStatic external fun nativeCreate(rules: String): Long
    @JvmStatic external fun nativeCreateFromSerialized(data: ByteArray): Long
    @JvmStatic external fun nativeSerialize(handle: Long): ByteArray?
    @JvmStatic external fun nativeShouldBlock(
        handle: Long,
        url: String,
        sourceUrl: String,
        requestType: String
    ): Boolean

    /** Packed: selectors \u0001 injected script \u0001 generichide \u0001 exceptions. */
    @JvmStatic external fun nativeCosmetic(handle: Long, url: String): String?
    @JvmStatic external fun nativeHiddenSelectors(
        handle: Long,
        classes: String,
        ids: String,
        exceptions: String
    ): String?

    @JvmStatic external fun nativeDestroy(handle: Long)
    @JvmStatic external fun nativeVersion(): String?
}
