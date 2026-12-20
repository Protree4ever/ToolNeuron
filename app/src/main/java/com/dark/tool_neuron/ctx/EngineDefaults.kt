package com.dark.tool_neuron.ctx

/**
 * Engine policy fixed by the product owner.
 *
 * D1: sliding window is disabled for every model, always. The engine must run
 * with `swa_full = true` so sliding-window layers keep a full-size KV cache.
 * There is deliberately no per-model override.
 */
object EngineDefaults {
    const val SWA_FULL: Boolean = true
    const val NEVER_TRUNCATE: Boolean = true
    const val ALLOW_SWA_OVERRIDE: Boolean = false
}
