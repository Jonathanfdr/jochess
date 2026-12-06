package br.com.jochess.exercises

import br.com.jochess.core.ChessGame
import br.com.jochess.core.Color
import br.com.jochess.core.Move
import br.com.jochess.core.Position
import br.com.jochess.core.Score
import br.com.jochess.library.Exercise
import br.com.jochess.library.ExerciseType
import br.com.jochess.library.Goal
import br.com.jochess.srs.Rating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExerciseTest {
    private val twoMover = Exercise(
        id = "a", bookId = "b", chapterId = "c", type = ExerciseType.TACTIC,
        fen = "6k1/5ppp/8/8/8/8/5PPP/3RR1K1 w - - 0 1", solution = listOf("e1e8"),
    )
    private val line = Exercise(
        id = "l", bookId = "b", chapterId = "c", type = ExerciseType.TACTIC,
        fen = Position.START_FEN, solution = listOf("e2e4", "e7e5", "g1f3"),
    )

    private fun m(u: String) = Move.fromUci(u)!!

    @Test fun solvesWithAutomaticReply() {
        val (s1, v1) = Solver.attempt(SolverState(line), m("e2e4"))
        assertEquals(MoveVerdict.CORRECT, v1)
        assertEquals(listOf("e2e4", "e7e5"), s1.played)
        val (s2, v2) = Solver.attempt(s1, m("g1f3"))
        assertEquals(MoveVerdict.SOLVED, v2)
        assertTrue(s2.solved)
    }

    @Test fun recordsWrongMovesAndIllegalOnes() {
        val (s, v) = Solver.attempt(SolverState(line), m("d2d4"))
        assertEquals(MoveVerdict.WRONG, v)
        assertEquals(listOf("0:d2d4"), s.errors)
        assertEquals(MoveVerdict.ILLEGAL, Solver.attempt(s, m("e2e5")).second)
    }

    @Test fun anyMateIsAccepted() {
        val (s, v) = Solver.attempt(SolverState(twoMover), m("d1d8"))
        assertEquals(MoveVerdict.SOLVED, v)
        assertTrue(s.solved)
    }

    @Test fun hintsAndRevealAffectGrade() {
        val (h1, first) = Solver.hint(SolverState(line))
        assertEquals(-1, first!!.to)
        val (s, _) = Solver.attempt(h1, m("e2e4"))
        val done = Solver.attempt(s, m("g1f3")).first
        assertEquals(Rating.HARD, Solver.grade(Solver.toAttempt(done, "1", 0, 20_000), line))
        val revealed = Solver.reveal(SolverState(line))
        assertTrue(!Solver.toAttempt(revealed, "2", 0, 1).solved)
        assertNull(Solver.hint(revealed).second)
    }

    @Test fun playoutMateStalemateAndDefence() {
        val start = Position.fromFen("7k/8/6K1/8/8/8/8/R7 w - - 0 1")
        val mate = ChessGame(start).play(m("a1a8"))
        assertTrue(PlayoutJudge.judge(mate, Goal.MATE, Color.WHITE, null) is PlayoutResult.Success)
        val stale = ChessGame(Position.fromFen("7k/8/6K1/8/8/8/8/5Q2 w - - 0 1")).play(m("f1f7"))
        assertTrue(PlayoutJudge.judge(stale, Goal.MATE, Color.WHITE, Score(0)) is PlayoutResult.Failure)
        val ongoing = ChessGame(start)
        assertEquals(PlayoutResult.Ongoing, PlayoutJudge.judge(ongoing, Goal.DRAW, Color.WHITE, Score(0)))
        assertTrue(PlayoutJudge.judge(ongoing, Goal.DRAW, Color.WHITE, Score(-500)) is PlayoutResult.Failure)
    }

    @Test fun playoutPromotionNeedsASurvivingPiece() {
        val g = ChessGame(Position.fromFen("8/P7/8/8/8/8/6k1/K7 w - - 0 1"))
            .play(m("a7a8q")).play(m("g2g3"))
        assertTrue(PlayoutJudge.judge(g, Goal.PROMOTE, Color.WHITE, Score(900)) is PlayoutResult.Success)
    }

    @Test fun woodpeckerCyclesResumeAndAdvance() {
        val set = (1..3).map { line.copy(id = "e$it", order = it) }
        fun at(e: String, cycle: Int, t: Long, solved: Boolean = true) =
            Attempt("$e-$cycle-$t", e, startedAt = t, durationMs = 10_000, solved = solved, wrongTries = 0, hints = 0, setId = "s", cycle = cycle)
        var st = Woodpecker.status("s", set, emptyList())
        assertEquals(1, st.currentCycle)
        assertEquals("e1", st.next!!.id)
        val log = mutableListOf(at("e1", 1, 1), at("e2", 1, 2, solved = false))
        st = Woodpecker.status("s", set, log)
        assertEquals("e3", st.next!!.id)
        assertEquals(listOf("e2"), st.difficult.map { it.id })
        log.add(at("e3", 1, 3))
        log.add(at("e2", 1, 4)) // repeating inside the cycle does not rewrite its result
        st = Woodpecker.status("s", set, log)
        assertEquals(2, st.currentCycle)
        assertEquals("e1", st.next!!.id)
        assertEquals(2.0 / 3, st.previous!!.accuracy, 1e-9)
        assertEquals(15_000L, st.referenceTimeMs)
    }
}
