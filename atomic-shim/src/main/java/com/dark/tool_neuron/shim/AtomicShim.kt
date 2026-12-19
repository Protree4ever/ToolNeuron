package com.dark.tool_neuron.shim

import org.json.JSONObject

/**
 * Lazy JNI bridge to the Atomic Engine.
 *
 * The engine is statically linked into `libatomic_shim.so`, so nothing is
 * mapped into the process until [initialize] is called. Callers decide when
 * that happens: loading it at startup would defeat the point of keeping it
 * separate from the gguf_lib engine.
 */
object AtomicShim {

    private const val LIBRARY = "atomic_shim"

    @Volatile
    private var initialized = false

    @Volatile
    private var status: JSONObject? = null

    private external fun nativeGetBackendInfo(): String
    private external fun nativeIsTurboQuantAvailable(): Boolean
    private external fun nativeIsMtpAvailable(): Boolean
    private external fun nativeGetTurboQuantLevel(): Int

    /**
     * Loads the engine and caches its capability report. Safe to call from any
     * thread and any number of times; never throws.
     */
    @Synchronized
    fun initialize(): Boolean {
        if (initialized) return true

        val info = try {
            System.loadLibrary(LIBRARY)
            runCatching { JSONObject(nativeGetBackendInfo()) }
                .getOrElse { JSONObject().put("error", it.message ?: "invalid backend info") }
        } catch (e: UnsatisfiedLinkError) {
            JSONObject().put("error", e.message ?: "library not found")
        } catch (e: SecurityException) {
            JSONObject().put("error", e.message ?: "library load denied")
        }

        status = info
        initialized = !info.has("error")
        return initialized
    }

    /** True once the engine has loaded and reported no error. */
    val isAvailable: Boolean get() = initialized

    val backendName: String
        get() = status?.optString("backend", "unknown") ?: "unknown"

    val engineCommit: String
        get() = status?.optString("engine_commit", "unknown") ?: "unknown"

    val isTurboQuantAvailable: Boolean
        get() = initialized && nativeIsTurboQuantAvailable()

    val turboQuantLevel: Int
        get() = if (initialized) nativeGetTurboQuantLevel() else 0

    val isMtpAvailable: Boolean
        get() = initialized && nativeIsMtpAvailable()

    /** Full capability report, including `{"error": "..."}` when unavailable. */
    val statusJson: JSONObject
        get() = status ?: JSONObject().put("error", "not initialized")
}
