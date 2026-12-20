package com.dark.tool_neuron.tmp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Decides where a piece of user input belongs. Explicit instructions win;
 * otherwise first-person facts go to Memory and task-shaped requests go to
 * Notes. Anything ambiguous is kept in the Notes inbox rather than dropped.
 */
object TmpRouter {
    private val LORE_EXPLICIT = listOf(
        Regex("""(?i)\b(put|add|write|save|store|move)\b[^.\n]{0,40}\b(lore|world ?building|story bible)\b"""),
        Regex("""(?i)\b(for|into|in)\s+the\s+lore\b"""),
        Regex("""(?i)\blore:\s"""),
    )

    private val NOTES_EXPLICIT = listOf(
        Regex("""(?i)\b(put|add|write|save|note)\b[^.\n]{0,40}\bnotes?\b"""),
        Regex("""(?i)\b(note|jot)\s+(this|that|it)\s+down\b"""),
        Regex("""(?i)\b(make|create|write|draft)\s+(a\s+)?plan\b"""),
        Regex("""(?i)\b(plan|break)\s+(this|it)\s+(out|down)\b"""),
    )

    private val MEMORY_EXPLICIT = listOf(
        Regex("""(?i)\b(remember|memorize|keep in mind)\b"""),
        Regex("""(?i)\b(add|save|put)\b[^.\n]{0,30}\b(memory|memories)\b"""),
    )

    private val USER_FACT = listOf(
        Regex("""(?i)\b(i am|i'm)\b"""),
        Regex("""(?i)\bmy (name|age|job|work|home|family|wife|husband|partner|kids?|dog|cat|birthday)\b"""),
        Regex("""(?i)\bi (live|work|study|prefer|like|love|hate|use|own|have|was born|grew up)\b"""),
        Regex("""(?i)\bi (always|never|usually|often)\b"""),
    )

    private val TASK_SIGNAL = listOf(
        Regex("""(?i)\b(then|after that|next|finally|first|second|third)\b"""),
        Regex("""^\s*\d+[.)]\s""", RegexOption.MULTILINE),
        Regex("""(?i)\b(build|create|implement|fix|debug|refactor|design|research|compare|write|generate|deploy|test|plan)\b"""),
        Regex("""(?i)\b(step by step|step-by-step|checklist|roadmap)\b"""),
    )

    fun route(text: String, modelId: String, now: Long = System.currentTimeMillis()): RouteResult {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return RouteResult(TmpPartition.NOTES, "inbox.md", WriteMode.APPEND, "empty input", 0.0)
        }

        if (LORE_EXPLICIT.any { it.containsMatchIn(trimmed) }) {
            return RouteResult(
                TmpPartition.LORE, "inbox.md", WriteMode.APPEND,
                "explicit lore instruction", 0.95,
            )
        }

        if (NOTES_EXPLICIT.any { it.containsMatchIn(trimmed) }) {
            val planning = Regex("""(?i)\bplan\b""").containsMatchIn(trimmed)
            return RouteResult(
                TmpPartition.NOTES,
                if (planning) "tasks/${stamp(now)}.md" else "inbox.md",
                if (planning) WriteMode.REPLACE else WriteMode.APPEND,
                "explicit notes instruction",
                0.9,
                needsPlanning = planning,
            )
        }

        if (MEMORY_EXPLICIT.any { it.containsMatchIn(trimmed) }) {
            return RouteResult(
                TmpPartition.MEMORY, "profile.md", WriteMode.APPEND,
                "explicit memory instruction", 0.95,
            )
        }

        val factHits = USER_FACT.count { it.containsMatchIn(trimmed) }
        val taskHits = TASK_SIGNAL.count { it.containsMatchIn(trimmed) }

        if (factHits > 0 && factHits >= taskHits) {
            return RouteResult(
                TmpPartition.MEMORY, "profile.md", WriteMode.APPEND,
                "first-person fact ($factHits signal(s))",
                0.6 + 0.1 * factHits,
            )
        }

        if (taskHits >= 2) {
            return RouteResult(
                TmpPartition.NOTES, "tasks/${stamp(now)}.md", WriteMode.REPLACE,
                "task-shaped request ($taskHits signal(s))",
                0.55 + 0.1 * taskHits,
                needsPlanning = true,
            )
        }

        return RouteResult(
            TmpPartition.NOTES, "inbox.md", WriteMode.APPEND,
            "unrouted, kept in notes inbox", 0.3,
        )
    }

    /** Verbatim block written before any model-authored plan. */
    fun taskScaffold(userText: String, now: Long = System.currentTimeMillis()): String = buildString {
        append("# Task\n\n")
        append("Created: ").append(stamp(now)).append("\n\n")
        append("## Original request (verbatim)\n\n")
        append("```text\n").append(userText.trim()).append("\n```\n\n")
        append("## Plan\n\n")
        append("<!-- The model fills this in: ordered steps, one checkbox each, with acceptance criteria. -->\n")
    }

    private fun stamp(now: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
}
