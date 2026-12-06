package br.com.jochess.exercises

import br.com.jochess.library.Exercise

data class CycleSummary(
    val cycle: Int,
    val total: Int,
    val done: Int,
    val solvedClean: Int,
    val timeMs: Long,
    val startedAt: Long,
    val finishedAt: Long,
) {
    val complete: Boolean get() = total > 0 && done >= total
    val accuracy: Double get() = if (done == 0) 0.0 else solvedClean.toDouble() / done
    val averageTimeMs: Long get() = if (done == 0) 0 else timeMs / done
    /** Calendar span of the cycle, counting the first day. */
    val days: Int get() = ((finishedAt - startedAt) / DAY_MS).toInt() + 1
}

private const val DAY_MS = 86_400_000L
private const val FIRST_CYCLE_DAYS = 28
private const val LAST_CYCLE = 7

data class WoodpeckerStatus(
    val setId: String,
    val currentCycle: Int,
    /** All cycles with at least one attempt, oldest first. */
    val cycles: List<CycleSummary>,
    /** Next exercise of the current cycle, in the fixed order of the set. */
    val next: Exercise?,
    val remaining: List<Exercise>,
    /** Exercises that were missed or slow in the latest cycle in which they appeared. */
    val difficult: List<Exercise>,
) {
    val current: CycleSummary? get() = cycles.firstOrNull { it.cycle == currentCycle }
    val previous: CycleSummary? get() = cycles.firstOrNull { it.cycle == currentCycle - 1 }

    /** Reference pace of the method: each cycle aims at half the time of the previous one. Informative only. */
    val referenceTimeMs: Long? get() = previous?.takeIf { it.complete }?.let { it.timeMs / 2 }

    /** Four weeks for the first cycle, then half the days of the previous one, rounded up. Informative only. */
    val referenceDays: Int get() = previous?.takeIf { it.complete }?.let { (it.days + 1) / 2 } ?: FIRST_CYCLE_DAYS

    /** The set was solved within one day, or seven cycles were completed. */
    val methodComplete: Boolean get() = cycles.any { it.complete && (it.cycle >= LAST_CYCLE || (it.cycle > 1 && it.days <= 1)) }

    /** The method asks for at least a day away from chess between cycles. */
    fun restSuggested(now: Long): Boolean =
        current == null && previous?.let { it.complete && now - it.finishedAt < DAY_MS } == true
}

/**
 * The Woodpecker method: the same fixed set, in the same order, repeated in cycles.
 * State is derived entirely from the attempt log, so interrupted cycles resume exactly.
 */
object Woodpecker {
    fun status(setId: String, set: List<Exercise>, attempts: List<Attempt>): WoodpeckerStatus {
        val ids = set.mapTo(HashSet()) { it.id }
        // Only the first attempt of an exercise within a cycle measures that cycle.
        val firstPerCycle = attempts.filter { it.setId == setId && it.cycle > 0 && it.exerciseId in ids }
            .sortedBy { it.startedAt }.groupBy { it.cycle }
            .mapValues { (_, list) -> list.distinctBy { it.exerciseId } }
        val cycles = firstPerCycle.toSortedMap().map { (cycle, list) ->
            CycleSummary(
                cycle, set.size, list.size, list.count { it.clean }, list.sumOf { it.durationMs },
                list.first().startedAt, list.last().startedAt + list.last().durationMs,
            )
        }
        val last = cycles.lastOrNull()
        val currentCycle = when {
            last == null -> 1
            last.complete -> last.cycle + 1
            else -> last.cycle
        }
        val doneNow = firstPerCycle[currentCycle].orEmpty().mapTo(HashSet()) { it.exerciseId }
        val remaining = set.filter { it.id !in doneNow }
        val latest = HashMap<String, Attempt>()
        firstPerCycle.toSortedMap().values.forEach { list -> list.forEach { latest[it.exerciseId] = it } }
        val difficult = set.filter { e ->
            latest[e.id]?.let { !it.clean || it.durationMs > Solver.expectedTimeMs(e) * 2 } == true
        }
        return WoodpeckerStatus(setId, currentCycle, cycles, remaining.firstOrNull(), remaining, difficult)
    }
}
