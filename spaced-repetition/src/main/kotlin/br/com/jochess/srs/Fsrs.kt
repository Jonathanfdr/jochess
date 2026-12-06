package br.com.jochess.srs

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable

const val DAY_MS: Long = 86_400_000L

enum class Rating(val grade: Int) { AGAIN(1), HARD(2), GOOD(3), EASY(4) }

/** Scheduling state of one item. The permanent history lives in the attempt log, not here. */
@Serializable
data class MemoryState(
    val itemId: String,
    val stability: Double,
    val difficulty: Double,
    val lastReviewAt: Long,
    val dueAt: Long,
    val reps: Int,
    val lapses: Int,
    /** Consecutive successful reviews made on different days. */
    val spacedSuccesses: Int,
)

/**
 * FSRS-5 (Free Spaced Repetition Scheduler) with its published default weights.
 * Chess adaptations: the first interval is capped because one success does not show mastery,
 * and a failed item comes back within the same study day.
 */
class Fsrs(
    private val desiredRetention: Double = 0.9,
    private val maxIntervalDays: Double = 730.0,
    private val firstIntervalCapDays: Double = 4.0,
) {
    private val w = doubleArrayOf(
        0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604, 0.0046, 1.54575, 0.1192,
        1.01925, 1.9395, 0.11, 0.29605, 2.2698, 0.2315, 2.9898, 0.51655, 0.6621,
    )

    private fun initialDifficulty(g: Int) = w[4] - exp(w[5] * (g - 1)) + 1

    private fun clampDifficulty(d: Double) = min(10.0, max(1.0, d))

    fun retrievability(state: MemoryState, now: Long): Double {
        val days = max(0L, now - state.lastReviewAt).toDouble() / DAY_MS
        return (1 + FACTOR * days / state.stability).pow(DECAY)
    }

    fun intervalDays(stability: Double): Double =
        min(maxIntervalDays, max(1.0, stability / FACTOR * (desiredRetention.pow(1 / DECAY) - 1)))

    fun review(previous: MemoryState?, itemId: String, rating: Rating, now: Long): MemoryState {
        val g = rating.grade
        val stability: Double
        val difficulty: Double
        var spaced = previous?.spacedSuccesses ?: 0
        val newDay = previous == null || now - previous.lastReviewAt >= DAY_MS / 2
        if (previous == null) {
            stability = w[g - 1]
            difficulty = clampDifficulty(initialDifficulty(g))
        } else {
            val d = previous.difficulty
            val delta = -w[6] * (g - 3)
            val damped = d + delta * (10 - d) / 9
            difficulty = clampDifficulty(w[7] * initialDifficulty(4) + (1 - w[7]) * damped)
            val s = previous.stability
            val r = retrievability(previous, now)
            stability = when {
                !newDay -> s * exp(w[17] * (g - 3 + w[18]))
                rating == Rating.AGAIN -> min(s, w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp(w[14] * (1 - r)))
                else -> {
                    val hard = if (rating == Rating.HARD) w[15] else 1.0
                    val easy = if (rating == Rating.EASY) w[16] else 1.0
                    s * (1 + exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp(w[10] * (1 - r)) - 1) * hard * easy)
                }
            }
        }
        val safeStability = max(0.1, stability)
        spaced = when {
            rating == Rating.AGAIN -> 0
            newDay -> spaced + 1
            else -> spaced
        }
        val dueAt = if (rating == Rating.AGAIN) {
            now + RELEARN_MS
        } else {
            var days = intervalDays(safeStability)
            if (spaced <= 1) days = min(days, firstIntervalCapDays)
            now + (days * DAY_MS).roundToLong()
        }
        return MemoryState(
            itemId, safeStability, difficulty, now, dueAt,
            reps = (previous?.reps ?: 0) + 1,
            lapses = (previous?.lapses ?: 0) + if (rating == Rating.AGAIN && previous != null) 1 else 0,
            spacedSuccesses = spaced,
        )
    }

    companion object {
        private const val DECAY = -0.5
        private const val FACTOR = 19.0 / 81.0
        const val RELEARN_MS: Long = 10 * 60_000L
    }
}

/** Performance signals of one solving attempt. */
data class Performance(
    val solved: Boolean,
    val wrongTries: Int,
    val hints: Int,
    val timeMs: Long,
    val expectedTimeMs: Long,
)

/** Maps chess solving behaviour to an FSRS grade. */
object ChessGrader {
    fun grade(p: Performance): Rating = when {
        // A wrong first move means the pattern was not recognised, even if found later.
        !p.solved || p.wrongTries > 0 || p.hints >= 2 -> Rating.AGAIN
        p.hints == 1 || p.timeMs > p.expectedTimeMs * 2 -> Rating.HARD
        p.timeMs < p.expectedTimeMs * 0.4 -> Rating.EASY
        else -> Rating.GOOD
    }

    /** Typical solving time for a stronger-than-guessing attempt, from difficulty and line length. */
    fun expectedTimeMs(difficulty: Int, studentMoves: Int): Long {
        val base = 20_000L + (difficulty - 800).coerceAtLeast(0) * 50L
        return base + (studentMoves - 1).coerceAtLeast(0) * 12_000L
    }
}
