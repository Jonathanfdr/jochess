package br.com.jochess.core

/** Engine score from the point of view of the side to move. */
data class Score(val centipawns: Int? = null, val mateIn: Int? = null) {
    /** Comparable value in centipawns; mates are large and nearer mates are larger. */
    val value: Int
        get() = when {
            mateIn != null && mateIn > 0 -> 100_000 - mateIn * 100
            mateIn != null -> -100_000 - mateIn * 100
            else -> centipawns ?: 0
        }

    /** Expected score in 0..1 (logistic model widely used for accuracy estimates). */
    fun winProbability(): Double = when {
        mateIn != null -> if (mateIn > 0) 1.0 else 0.0
        else -> 1.0 / (1.0 + kotlin.math.exp(-0.00368208 * (centipawns ?: 0)))
    }

    operator fun unaryMinus(): Score = Score(centipawns?.let { -it }, mateIn?.let { -it })

    fun display(sideToMove: Color): String {
        val sign = if (sideToMove == Color.WHITE) 1 else -1
        mateIn?.let { return "M${kotlin.math.abs(it)}" + if (it * sign >= 0) " (brancas)" else " (pretas)" }
        val v = (centipawns ?: 0) * sign / 100.0
        return (if (v > 0) "+" else "") + String.format(java.util.Locale.US, "%.2f", v)
    }
}

data class EngineLine(val score: Score, val depth: Int, val pv: List<String>)

data class Analysis(val fen: String, val lines: List<EngineLine>) {
    val best: EngineLine? get() = lines.firstOrNull()
    val bestMove: Move? get() = best?.pv?.firstOrNull()?.let { Move.fromUci(it) }
    val score: Score get() = best?.score ?: Score(0)
}

data class SearchLimit(val depth: Int? = null, val moveTimeMs: Long? = null)

/** Abstraction over a UCI engine so that analysis logic can be tested on the JVM. */
interface Engine {
    suspend fun analyse(position: Position, limit: SearchLimit, multiPv: Int = 1): Analysis

    /** Move chosen at a limited strength; [skill] is the UCI "Skill Level" (0..20). */
    suspend fun playMove(position: Position, limit: SearchLimit, skill: Int = 20): Move?
}
