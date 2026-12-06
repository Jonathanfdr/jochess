package br.com.jochess.exercises

import br.com.jochess.core.Move
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.core.Square
import br.com.jochess.library.Exercise
import br.com.jochess.library.ExerciseType
import br.com.jochess.srs.ChessGrader
import br.com.jochess.srs.Performance
import br.com.jochess.srs.Rating

enum class MoveVerdict { CORRECT, SOLVED, WRONG, ILLEGAL }

/** Snapshot of a line exercise being solved; immutable so it can be saved and restored. */
data class SolverState(
    val exercise: Exercise,
    val ply: Int = 0,
    val wrongTries: Int = 0,
    val hints: Int = 0,
    val errors: List<String> = emptyList(),
    val played: List<String> = emptyList(),
    val solved: Boolean = false,
    val revealed: Boolean = false,
) {
    val finished: Boolean get() = solved || revealed

    /** What the board shows: in visualization the announced moves are not played out. */
    val displayPosition: Position
        get() = if (exercise.blind > 0 && !finished) startPosition else position

    val startPosition: Position get() = Solver.startPosition(exercise)

    val position: Position
        get() = played.fold(startPosition) { p, u -> p.play(Move.fromUci(u)!!) }
}

object Solver {
    fun initial(e: Exercise): SolverState =
        SolverState(e, ply = e.blind, played = e.solution.take(e.blind))

    fun startPosition(e: Exercise): Position {
        val p = Position.fromFen(e.fen)
        return if (e.setupMove.isEmpty()) p else p.play(Move.fromUci(e.setupMove)!!)
    }

    /** In opening drills the student plays both sides; elsewhere the replies are automatic. */
    private fun automaticReplies(e: Exercise) = e.type != ExerciseType.OPENING

    fun studentMoveCount(e: Exercise): Int =
        if (!automaticReplies(e)) e.solution.size else (e.solution.size + 1) / 2

    fun attempt(state: SolverState, move: Move): Pair<SolverState, MoveVerdict> {
        if (state.finished) return state to MoveVerdict.ILLEGAL
        val pos = state.position
        if (!pos.isLegal(move)) return state to MoveVerdict.ILLEGAL
        val e = state.exercise
        val expected = e.solution.getOrNull(state.ply)
        val mates = pos.play(move).isCheckmate()
        val accepted = move.uci == expected || move.uci in e.alternatives[state.ply].orEmpty() || mates
        if (!accepted) {
            return state.copy(wrongTries = state.wrongTries + 1, errors = state.errors + "${state.ply}:${move.uci}") to MoveVerdict.WRONG
        }
        val played = state.played + move.uci
        // An accepted deviation ends the exercise: the stored continuation no longer applies.
        val deviated = move.uci != expected
        var next = state.copy(played = played, ply = state.ply + 1)
        if (mates || deviated || next.ply >= e.solution.size) return next.copy(solved = true) to MoveVerdict.SOLVED
        if (automaticReplies(e)) {
            next = next.copy(played = next.played + e.solution[next.ply], ply = next.ply + 1)
            if (next.ply >= e.solution.size) return next.copy(solved = true) to MoveVerdict.SOLVED
        }
        return next to MoveVerdict.CORRECT
    }

    /** First hint: the piece to move. Second: the destination too. */
    fun hint(state: SolverState): Pair<SolverState, Hint?> {
        val uci = state.exercise.solution.getOrNull(state.ply) ?: return state to null
        if (state.finished) return state to null
        val move = Move.fromUci(uci) ?: return state to null
        val level = state.hints + 1
        val from = Square.name(move.from)
        val hint = if (level == 1) {
            Hint(move.from, Square.NONE, "Pense na peça em $from.")
        } else {
            Hint(move.from, move.to, "A peça de $from vai para ${Square.name(move.to)}.")
        }
        return state.copy(hints = level) to hint
    }

    fun reveal(state: SolverState): SolverState {
        if (state.finished) return state
        val played = state.played + state.exercise.solution.drop(state.ply)
        return state.copy(played = played, ply = state.exercise.solution.size, revealed = true)
    }

    fun solutionText(e: Exercise): String = San.toPortuguese(San.numberedLine(startPosition(e), e.solution))

    fun expectedTimeMs(e: Exercise): Long = when (e.type) {
        ExerciseType.PLAYOUT -> 180_000L + (e.difficulty - 800).coerceAtLeast(0) * 150L
        ExerciseType.EVALUATION -> 60_000L
        ExerciseType.OPENING -> 8_000L + e.solution.size * 4_000L
        else -> ChessGrader.expectedTimeMs(e.difficulty, studentMoveCount(e))
    }

    fun toAttempt(
        state: SolverState, id: String, startedAt: Long, durationMs: Long,
        sessionId: String = "", setId: String = "", cycle: Int = 0,
    ) = Attempt(
        id, state.exercise.id, sessionId, startedAt, durationMs,
        solved = state.solved && !state.revealed, wrongTries = state.wrongTries, hints = state.hints,
        errors = state.errors, setId = setId, cycle = cycle,
    )

    fun grade(attempt: Attempt, exercise: Exercise): Rating = ChessGrader.grade(
        Performance(attempt.solved, attempt.wrongTries, attempt.hints, attempt.durationMs, expectedTimeMs(exercise)),
    )
}

data class Hint(val from: Int, val to: Int, val text: String)
