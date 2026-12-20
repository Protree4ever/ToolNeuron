package com.dark.tool_neuron.ctx

enum class ContextStrategy {
    FULL,
    HARD_TRUNCATE,
    SLIDING_WINDOW,
    SINK_WINDOW,
    ROLLING_SUMMARY,
    RETRIEVAL,
    HYBRID,
    ;

    companion object {
        fun from(value: String?): ContextStrategy =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: FULL
    }
}

enum class ContextTurnKind { TEXT, TOOL, SUMMARY }

data class ContextTurn(
    val role: String,
    val content: String,
    val tokens: Int = (content.length + 3) / 4,
    val kind: ContextTurnKind = ContextTurnKind.TEXT,
    val archived: Boolean = false,
    val name: String? = null,
)

data class AssembledContext(
    val turns: List<ContextTurn>,
    val omittedTurns: Int,
    val omittedTokens: Int,
    val marker: String?,
    val estimatedTokens: Int,
)

/**
 * Applies a [ContextStrategy] to chat turns. The persona/system layer is
 * deliberately not passed here: it is always present and never managed by a
 * strategy. Every omission is reported through [AssembledContext.marker].
 */
object ContextAssembler {
    private const val SINK_TOKENS = 256
    private const val MIN_BUDGET = 256

    private data class Item(val index: Int, val turn: ContextTurn)

    fun assemble(
        turns: List<ContextTurn>,
        strategy: ContextStrategy,
        budgetTokens: Int,
        userMessage: String = "",
    ): AssembledContext {
        val live = turns.filterNot { it.archived }.mapIndexed { i, t -> Item(i, t) }
        if (strategy == ContextStrategy.FULL) {
            return assembled(live, 0, 0, null)
        }
        val budget = budgetTokens.coerceAtLeast(MIN_BUDGET)
        val (kept, omitted, omittedTokens) = when (strategy) {
            ContextStrategy.HARD_TRUNCATE -> headTail(live, budget)
            ContextStrategy.SLIDING_WINDOW -> tail(live, budget)
            ContextStrategy.SINK_WINDOW -> sinkTail(live, budget)
            ContextStrategy.ROLLING_SUMMARY -> summaryTail(live, budget)
            ContextStrategy.RETRIEVAL -> retrieval(live, budget, userMessage)
            ContextStrategy.HYBRID -> hybrid(live, budget, userMessage)
            ContextStrategy.FULL -> Triple(live, 0, 0)
        }
        val marker = if (omitted == 0) null else {
            "[context: $omitted earlier turn(s) omitted (~$omittedTokens tokens) " +
                "by ${strategy.name.lowercase()} policy]"
        }
        return assembled(kept, omitted, omittedTokens, marker)
    }

    private fun assembled(
        items: List<Item>,
        omitted: Int,
        omittedTokens: Int,
        marker: String?,
    ): AssembledContext {
        val turns = items.sortedBy { it.index }.map { it.turn }
        return AssembledContext(
            turns = turns,
            omittedTurns = omitted,
            omittedTokens = omittedTokens,
            marker = marker,
            estimatedTokens = turns.sumOf { it.tokens },
        )
    }

    private fun tail(items: List<Item>, budget: Int): Triple<List<Item>, Int, Int> {
        var used = 0
        val kept = ArrayDeque<Item>()
        for (item in items.asReversed()) {
            if (used + item.turn.tokens > budget) break
            kept.addFirst(item)
            used += item.turn.tokens
        }
        return Triple(kept.toList(), items.size - kept.size, items.sumOf { it.turn.tokens } - used)
    }

    private fun headTail(items: List<Item>, budget: Int): Triple<List<Item>, Int, Int> {
        val headBudget = minOf(SINK_TOKENS, budget / 2)
        var used = 0
        val head = ArrayList<Item>()
        for (item in items) {
            if (head.isNotEmpty() && used + item.turn.tokens > headBudget) break
            head.add(item)
            used += item.turn.tokens
        }
        val (tailItems, _, _) = tail(items.drop(head.size), budget - used)
        val kept = head + tailItems
        val keptTokens = kept.sumOf { it.turn.tokens }
        return Triple(kept, items.size - kept.size, items.sumOf { it.turn.tokens } - keptTokens)
    }

    private fun sinkTail(items: List<Item>, budget: Int): Triple<List<Item>, Int, Int> =
        headTail(items, budget)

    private fun summaryTail(items: List<Item>, budget: Int): Triple<List<Item>, Int, Int> {
        val summaries = items.filter { it.turn.kind == ContextTurnKind.SUMMARY }
        val rest = items.filterNot { it.turn.kind == ContextTurnKind.SUMMARY }
        val summaryTokens = summaries.sumOf { it.turn.tokens }
        val (tailItems, _, _) = tail(rest, (budget - summaryTokens).coerceAtLeast(0))
        val kept = (summaries + tailItems).sortedBy { it.index }
        val keptTokens = kept.sumOf { it.turn.tokens }
        return Triple(kept, items.size - kept.size, items.sumOf { it.turn.tokens } - keptTokens)
    }

    private fun retrieval(items: List<Item>, budget: Int, userMessage: String): Triple<List<Item>, Int, Int> {
        val query = terms(userMessage)
        if (query.isEmpty()) return headTail(items, budget)

        val tailBudget = budget / 2
        val (recent, _, _) = tail(items, tailBudget)
        val recentIndexes = recent.map { it.index }.toSet()
        val older = items.filter { it.index !in recentIndexes }
        val scored = older
            .map { item -> item to score(query, item.turn.content) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }

        var remaining = budget - recent.sumOf { it.turn.tokens }
        val picked = ArrayList<Item>()
        for ((item, _) in scored) {
            if (item.turn.tokens > remaining) continue
            picked.add(item)
            remaining -= item.turn.tokens
        }
        val kept = (picked + recent).sortedBy { it.index }
        val keptTokens = kept.sumOf { it.turn.tokens }
        return Triple(kept, items.size - kept.size, items.sumOf { it.turn.tokens } - keptTokens)
    }

    private fun hybrid(items: List<Item>, budget: Int, userMessage: String): Triple<List<Item>, Int, Int> {
        val summaries = items.filter { it.turn.kind == ContextTurnKind.SUMMARY }
        val nonSummary = items.filterNot { it.turn.kind == ContextTurnKind.SUMMARY }
        val summaryTokens = summaries.sumOf { it.turn.tokens }
        val (retrieved, _, _) = retrieval(nonSummary, (budget - summaryTokens).coerceAtLeast(0), userMessage)
        val kept = (summaries + retrieved).sortedBy { it.index }
        val keptTokens = kept.sumOf { it.turn.tokens }
        return Triple(kept, items.size - kept.size, items.sumOf { it.turn.tokens } - keptTokens)
    }

    private fun terms(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .toSet()

    private fun score(query: Set<String>, text: String): Int =
        terms(text).count { it in query }
}
