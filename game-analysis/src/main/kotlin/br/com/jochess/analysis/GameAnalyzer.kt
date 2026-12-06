package br.com.jochess.analysis

import br.com.jochess.core.*
import br.com.jochess.library.Exercise
import br.com.jochess.library.ExerciseType
import br.com.jochess.library.MoveInsight
import br.com.jochess.library.Phase
import br.com.jochess.library.PositionFeatures
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable
enum class ErrorKind(val label: String) {
    BLUNDER("Erro grave"), MISTAKE("Erro"), INACCURACY("Imprecisão"), MISSED_OPPORTUNITY("Oportunidade perdida"),
}

@Serializable
enum class ProblemType(val label: String) {
    TACTICAL("Tático"), CALCULATION("Cálculo"), POSITIONAL("Posicional"), ENDGAME("Final"), OPENING("Abertura"),
}

@Serializable
data class Finding(
    val ply: Int,
    val moveNumber: Int,
    val fenBefore: String,
    val played: String,
    val best: String,
    val kind: ErrorKind,
    val problem: ProblemType,
    /** Expected score lost, 0..1. */
    val loss: Double,
    val concepts: List<String>,
    val explanation: String,
    val bestLine: List<String>,
    val refutation: List<String>,
    /** Other moves practically as good as the best one. */
    val alsoGood: List<String> = emptyList(),
    /** True when only one or two moves were good, so the position makes a fair exercise. */
    val clearBest: Boolean,
)

@Serializable
data class PlyEvaluation(val ply: Int, val san: String, val whiteWinProbability: Double)

@Serializable
data class GameReport(
    val gameId: String,
    val studentIsWhite: Boolean,
    val findings: List<Finding>,
    val evaluations: List<PlyEvaluation>,
    /** Accuracy 0..100 of the student's moves. */
    val accuracy: Int,
    val analyzedAt: Long,
    val depth: Int,
)

class GameAnalyzer(private val engine: Engine, private val depth: Int = 14) {

    suspend fun analyse(
        gameId: String,
        game: PgnGame,
        student: Color,
        now: Long,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): GameReport {
        val line = game.mainLine()
        val findings = ArrayList<Finding>()
        val evals = ArrayList<PlyEvaluation>()
        var accuracySum = 0.0
        var studentMoves = 0
        var current = engine.analyse(game.startPosition, SearchLimit(depth = depth), 3)
        for ((ply, node) in line.withIndex()) {
            progress(ply, line.size)
            val before = node.parent!!.positionAfter
            val next = engine.analyse(node.positionAfter, SearchLimit(depth = depth), 3)
            val afterForMover = -next.score
            val whiteScore = if (node.positionAfter.sideToMove == Color.WHITE) next.score else -next.score
            val whiteProbability = if (node.positionAfter.isCheckmate()) {
                if (node.positionAfter.sideToMove == Color.WHITE) 0.0 else 1.0
            } else {
                whiteScore.winProbability()
            }
            evals.add(PlyEvaluation(ply, node.san, whiteProbability))
            if (before.sideToMove == student) {
                studentMoves++
                val bestMove = current.bestMove
                val playedBest = bestMove == node.move || node.positionAfter.isCheckmate()
                val loss = if (playedBest) 0.0 else {
                    (current.score.winProbability() - afterForMover.winProbability()).coerceAtLeast(0.0)
                }
                accuracySum += moveAccuracy(loss)
                if (!playedBest && bestMove != null && loss >= INACCURACY) {
                    findings.add(classify(ply, before, node, current, next, loss))
                }
            }
            current = next
        }
        progress(line.size, line.size)
        val accuracy = if (studentMoves == 0) 0 else (accuracySum / studentMoves).roundToInt().coerceIn(0, 100)
        return GameReport(gameId, student == Color.WHITE, findings, evals, accuracy, now, depth)
    }

    private fun moveAccuracy(loss: Double): Double = (103.1668 * kotlin.math.exp(-4.354 * loss) - 3.1669).coerceIn(0.0, 100.0)

    private fun classify(ply: Int, before: Position, node: PgnNode, current: Analysis, next: Analysis, loss: Double): Finding {
        val played = node.move!!
        val after = node.positionAfter
        val bestMove = current.bestMove!!
        val bestLine = current.best!!.pv
        val reply = next.best?.pv.orEmpty()
        val bestInsights = MoveInsight.describe(before, bestMove)
        val replyMove = reply.firstOrNull()?.let { Move.fromUci(it) }?.takeIf { after.isLegal(it) }
        val replyInsights = replyMove?.let { MoveInsight.describe(after, it) }.orEmpty()
        val phase = PositionFeatures.phase(before)

        val missedMate = (current.score.mateIn ?: 0) > 0 && (-next.score).mateIn.let { it == null || it <= 0 }
        val allowedMate = (next.score.mateIn ?: 0) > 0
        val bestWinsMaterial = materialSwing(before, bestLine) >= 2
        val refutationWinsMaterial = materialSwing(after, reply) >= 2
        val leftHanging = MoveInsight.hanging(after, before.sideToMove).isNotEmpty() &&
            replyMove != null && after.isCapture(replyMove)

        val concepts = LinkedHashSet<String>()
        val text = StringBuilder()
        val playedSan = San.toPortuguese(node.san)
        val bestSan = San.toPortuguese(San.format(before, bestMove))
        var problem: ProblemType
        var kind = when {
            loss >= BLUNDER -> ErrorKind.BLUNDER
            loss >= MISTAKE -> ErrorKind.MISTAKE
            else -> ErrorKind.INACCURACY
        }

        if (allowedMate) {
            problem = ProblemType.TACTICAL
            concepts.add("mate-patterns")
            if (replyInsights.any { it.concept == "back-rank" }) concepts.add("back-rank")
            text.append("$playedSan permite mate forçado.")
        } else if (!missedMate && refutationWinsMaterial && replyMove != null) {
            val longLine = !after.isCapture(replyMove) || reply.size >= 3 && !leftHanging
            problem = ProblemType.TACTICAL
            val motifs = replyInsights.map { it.concept }.filter { it in TACTICAL_CONCEPTS }
            concepts.addAll(motifs)
            if (leftHanging && motifs.isEmpty()) concepts.add("hanging-piece")
            if (longLine && motifs.isEmpty() && !leftHanging) {
                concepts.add("calculation")
                problem = ProblemType.CALCULATION
            }
            text.append("Depois de $playedSan o adversário ganha material com ")
                .append(San.toPortuguese(San.format(after, replyMove))).append(". ")
            replyInsights.firstOrNull()?.let { text.append(it.text) }
        } else if (missedMate || bestWinsMaterial) {
            problem = ProblemType.TACTICAL
            kind = ErrorKind.MISSED_OPPORTUNITY
            if (missedMate) concepts.add("mate-patterns")
            concepts.addAll(bestInsights.map { it.concept }.filter { it in TACTICAL_CONCEPTS })
            if (concepts.isEmpty()) concepts.add(if (bestLine.size >= 5) "calculation" else "tactics-basics")
            text.append(if (missedMate) "Havia mate forçado com $bestSan. " else "Havia ganho de material com $bestSan. ")
            bestInsights.firstOrNull()?.let { text.append(it.text) }
        } else if (phase == Phase.ENDGAME) {
            problem = ProblemType.ENDGAME
            text.append("Em um final, $playedSan piora o resultado esperado. O motor preferia $bestSan. ")
            bestInsights.firstOrNull()?.let { text.append(it.text) }
        } else if (phase == Phase.OPENING) {
            problem = ProblemType.OPENING
            concepts.add("opening-principles")
            concepts.addAll(bestInsights.map { it.concept }.filter { it in setOf("development", "center", "king-safety") })
            text.append("Na abertura, $playedSan é inferior a $bestSan. ")
            bestInsights.firstOrNull()?.let { text.append(it.text) }
        } else {
            problem = ProblemType.POSITIONAL
            concepts.addAll(bestInsights.map { it.concept }.filter { it !in TACTICAL_CONCEPTS })
            concepts.add("evaluation")
            if (concepts.size == 1) concepts.add("planning")
            text.append("Sem perda imediata de material: $playedSan cede posição. O motor preferia $bestSan. ")
            bestInsights.firstOrNull()?.let { text.append(it.text) }
        }
        if (phase == Phase.ENDGAME) {
            endgameConcept(before)?.let { concepts.add(it) }
            if (problem != ProblemType.ENDGAME) text.append(" (ocorreu em um final)")
        }
        text.append("\nVariante recomendada: ").append(San.toPortuguese(San.numberedLine(before, bestLine.take(6))))
        if (reply.isNotEmpty()) text.append("\nContra o lance jogado: ").append(San.toPortuguese(San.numberedLine(after, reply.take(6))))

        val good = current.lines.drop(1).filter { current.score.winProbability() - it.score.winProbability() < 0.07 }
            .mapNotNull { it.pv.firstOrNull() }.filter { it != played.uci }
        // With three or more comparable moves there is no single idea to learn.
        val clear = good.size <= 1
        return Finding(
            ply, before.fullmoveNumber, before.toFen(), played.uci, bestMove.uci, kind, problem, loss,
            concepts.toList(), text.toString().trim(), bestLine.take(9), reply.take(9), good, clear,
        )
    }

    /** Material gained by the side to move over a principal variation, measured after an even number of exchanges. */
    private fun materialSwing(start: Position, pv: List<String>): Int {
        val us = start.sideToMove
        fun balance(p: Position) = p.material(us) - p.material(us.opposite)
        var p = start
        var last = 0
        for ((i, u) in pv.take(7).withIndex()) {
            val m = Move.fromUci(u)?.takeIf { p.isLegal(it) } ?: break
            p = p.play(m)
            // Measure after the opponent had the chance to recapture.
            if (i % 2 == 1) last = balance(p) - balance(start)
            else if (i == pv.lastIndex) last = balance(p) - balance(start)
        }
        return last
    }

    private fun endgameConcept(p: Position): String? {
        val types = p.pieces().map { it.second.type }.filter { it != PieceType.KING && it != PieceType.PAWN }.toSet()
        return when {
            types.isEmpty() -> "pawn-endgame"
            types == setOf(PieceType.ROOK) -> "rook-endgame"
            PieceType.QUEEN in types -> "queen-endgame"
            PieceType.ROOK !in types -> "minor-endgame"
            else -> "king-activity"
        }
    }

    companion object {
        const val INACCURACY = 0.07
        const val MISTAKE = 0.14
        const val BLUNDER = 0.25
        private val TACTICAL_CONCEPTS = setOf(
            "fork", "pin", "skewer", "discovered-attack", "hanging-piece", "back-rank", "mate-patterns", "sacrifice", "tactics-basics",
        )

        const val OWN_BOOK = "own-games"
        const val OWN_CHAPTER = "own-games/mistakes"

        /** Turns clear mistakes into exercises with stable ids, so re-analysis never duplicates them. */
        fun exercisesFrom(report: GameReport, label: String, rating: Int): List<Exercise> =
            report.findings.filter { it.clearBest && it.loss >= MISTAKE }.map { f ->
                val pos = Position.fromFen(f.fenBefore)
                val tactical = f.problem == ProblemType.TACTICAL || f.problem == ProblemType.CALCULATION
                // Keep up to three plies when the continuation is forcing.
                var solution = listOf(f.best)
                if (tactical && f.alsoGood.isEmpty() && f.bestLine.size >= 3) {
                    val first = Move.fromUci(f.best)!!
                    if (pos.play(first).isCheck() || pos.isCapture(first)) solution = f.bestLine.take(3)
                }
                Exercise(
                    id = "own/" + java.security.MessageDigest.getInstance("SHA-1").digest((pos.key() + f.best).toByteArray())
                        .take(8).joinToString("") { "%02x".format(it) },
                    bookId = OWN_BOOK, chapterId = OWN_CHAPTER, type = ExerciseType.TACTIC, fen = f.fenBefore, solution = solution,
                    alternatives = if (f.alsoGood.isEmpty()) emptyMap() else mapOf(0 to f.alsoGood),
                    prompt = "Da sua partida: você jogou ${San.toPortuguese(San.format(pos, Move.fromUci(f.played)!!))}. Encontre algo melhor.",
                    explanation = f.explanation, difficulty = rating, concepts = f.concepts, source = "$label, lance ${f.moveNumber}",
                )
            }
    }
}
