package com.dark.tool_neuron.tmp

/**
 * Minimal reader for the flat JSON objects the model sends as tool arguments.
 * Deliberately avoids org.json so the dispatcher stays JVM-testable.
 */
internal object TmpToolJson {

    fun string(json: String, key: String): String? {
        val match = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
            .find(json) ?: return null
        return unescape(match.groupValues[1])
    }

    fun int(json: String, key: String): Int? =
        Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
            .find(json)?.groupValues?.get(1)?.toIntOrNull()

    fun partition(json: String, key: String, default: TmpPartition): TmpPartition =
        string(json, key)?.lowercase()?.let { value ->
            TmpPartition.entries.firstOrNull { it.name.lowercase() == value }
        } ?: default

    fun pinMode(json: String, key: String, default: PinMode): PinMode =
        string(json, key)?.lowercase()?.let { value ->
            PinMode.entries.firstOrNull { it.name.lowercase() == value }
        } ?: default

    fun writeMode(json: String, key: String, default: WriteMode): WriteMode =
        string(json, key)?.lowercase()?.let { value ->
            WriteMode.entries.firstOrNull { it.name.lowercase() == value }
        } ?: default

    fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    private fun unescape(value: String): String {
        if (!value.contains('\\')) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\' || i + 1 >= value.length) {
                out.append(c)
                i++
                continue
            }
            when (val next = value[i + 1]) {
                '"', '\\', '/' -> { out.append(next); i += 2 }
                'n' -> { out.append('\n'); i += 2 }
                'r' -> { out.append('\r'); i += 2 }
                't' -> { out.append('\t'); i += 2 }
                'b' -> { out.append('\b'); i += 2 }
                'f' -> { out.append('\u000C'); i += 2 }
                'u' -> {
                    val hex = value.substring(i + 2, minOf(i + 6, value.length))
                    val code = hex.toIntOrNull(16)
                    if (code == null) { out.append(c); i++ } else { out.append(code.toChar()); i += 6 }
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}
