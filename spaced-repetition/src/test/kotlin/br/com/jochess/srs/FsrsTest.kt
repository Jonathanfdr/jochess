package br.com.jochess.srs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrsTest {
    private val fsrs = Fsrs()
    private val t0 = 1_700_000_000_000L

    @Test fun retrievabilityIsNinetyPercentAtStability() {
        val s = MemoryState("x", 10.0, 5.0, t0, t0, 1, 0, 1)
        assertEquals(0.9, fsrs.retrievability(s, t0 + 10 * DAY_MS), 1e-6)
        assertEquals(10.0, fsrs.intervalDays(10.0), 1e-6)
    }

    @Test fun firstSuccessNeverSchedulesFarAway() {
        val s = fsrs.review(null, "x", Rating.EASY, t0)
        assertTrue(s.dueAt - t0 <= 4 * DAY_MS)
        assertEquals(1, s.spacedSuccesses)
    }

    @Test fun intervalsGrowWithSpacedSuccess() {
        var s = fsrs.review(null, "x", Rating.GOOD, t0)
        val gaps = ArrayList<Long>()
        repeat(4) {
            val at = s.dueAt
            s = fsrs.review(s, "x", Rating.GOOD, at)
            gaps.add(s.dueAt - at)
        }
        assertTrue(gaps.zipWithNext().all { (a, b) -> b > a })
        assertEquals(5, s.spacedSuccesses)
    }

    @Test fun failureComesBackSoonAndCountsLapse() {
        var s = fsrs.review(null, "x", Rating.GOOD, t0)
        val before = s.stability
        s = fsrs.review(s, "x", Rating.AGAIN, t0 + 5 * DAY_MS)
        assertEquals(t0 + 5 * DAY_MS + Fsrs.RELEARN_MS, s.dueAt)
        assertEquals(1, s.lapses)
        assertEquals(0, s.spacedSuccesses)
        assertTrue(s.stability <= before)
    }

    @Test fun sameDayRepetitionDoesNotCountAsSpaced() {
        var s = fsrs.review(null, "x", Rating.GOOD, t0)
        s = fsrs.review(s, "x", Rating.GOOD, t0 + 60_000)
        assertEquals(1, s.spacedSuccesses)
    }

    @Test fun longAbsenceKeepsStateAndRewardsRecall() {
        val s = fsrs.review(null, "x", Rating.GOOD, t0)
        val later = t0 + 45 * DAY_MS
        assertTrue(fsrs.retrievability(s, later) in 0.0..0.7)
        val after = fsrs.review(s, "x", Rating.GOOD, later)
        assertTrue(after.stability > s.stability)
    }

    @Test fun grading() {
        fun p(solved: Boolean = true, wrong: Int = 0, hints: Int = 0, time: Long = 30_000) =
            ChessGrader.grade(Performance(solved, wrong, hints, time, 40_000))
        assertEquals(Rating.GOOD, p())
        assertEquals(Rating.EASY, p(time = 5_000))
        assertEquals(Rating.HARD, p(time = 100_000))
        assertEquals(Rating.HARD, p(hints = 1))
        assertEquals(Rating.AGAIN, p(wrong = 1))
        assertEquals(Rating.AGAIN, p(solved = false))
    }
}
