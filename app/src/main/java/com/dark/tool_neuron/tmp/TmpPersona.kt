package com.dark.tool_neuron.tmp

/**
 * Wraps the model-written persona so it is a distinct, always-on layer in the
 * system prompt. It is intentionally outside the context-window strategies:
 * those may slide/summarise chat turns, never this block.
 */
object TmpPersona {
    fun wrap(text: String?): String =
        text?.takeIf { it.isNotBlank() }?.let { "<self>\n$it\n</self>" } ?: ""
}
