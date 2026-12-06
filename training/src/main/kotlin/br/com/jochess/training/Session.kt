package br.com.jochess.training

import kotlinx.serialization.Serializable

@Serializable
enum class ItemType { EXERCISE, GAME, READING }

@Serializable
enum class BlockKind(val label: String) {
    REVIEW("Revisão"), FOCUS("Correção de deficiência"), WOODPECKER("Ciclo Woodpecker"),
    ENDGAME("Finais"), CLASSIC("Partida clássica"), STUDY("Estudo de capítulo"), RELATED("Exercícios relacionados"),
    EVALUATION("Avaliação"), NEW("Conteúdo novo"),
}

@Serializable
data class SessionItem(
    val type: ItemType,
    val refId: String,
    val estimateSeconds: Int,
    /** Woodpecker set this item advances, if any. */
    val setId: String = "",
    val cycle: Int = 0,
    val done: Boolean = false,
)

@Serializable
data class SessionBlock(
    val kind: BlockKind,
    val title: String,
    /** Why this block was chosen. */
    val reason: String,
    val items: List<SessionItem>,
)

/** A resumable plan. Progress is stored in the items themselves. */
@Serializable
data class SessionPlan(
    val id: String,
    val createdAt: Long,
    /** 0 means free time. */
    val minutes: Int,
    val headline: String,
    val blocks: List<SessionBlock>,
    val finished: Boolean = false,
) {
    val items: List<SessionItem> get() = blocks.flatMap { it.items }
    val doneCount: Int get() = items.count { it.done }
    val next: Pair<SessionBlock, SessionItem>?
        get() = blocks.firstNotNullOfOrNull { b -> b.items.firstOrNull { !it.done }?.let { b to it } }
    val estimatedSeconds: Int get() = items.sumOf { it.estimateSeconds }

    fun markDone(refId: String): SessionPlan {
        var marked = false
        val updated = blocks.map { b ->
            b.copy(items = b.items.map { if (!marked && !it.done && it.refId == refId) it.copy(done = true).also { marked = true } else it })
        }
        val plan = copy(blocks = updated)
        return plan.copy(finished = plan.next == null)
    }
}
