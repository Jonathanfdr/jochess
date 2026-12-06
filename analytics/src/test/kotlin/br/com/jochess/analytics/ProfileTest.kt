package br.com.jochess.analytics

import br.com.jochess.exercises.Attempt
import br.com.jochess.library.*
import br.com.jochess.srs.DAY_MS
import br.com.jochess.srs.MemoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTest {
    private val library = Library(
        listOf(
            ContentPack(
                "p", 1,
                concepts = listOf(Concept("fork", "Garfo", Skill.TACTICS, "", "")),
                books = listOf(Book("b", "B", emptyList(), Category.TACTICS, Provenance.CC0, "", "", "")),
                exercises = (1..20).map {
                    Exercise("e$it", "b", "c", type = ExerciseType.TACTIC, fen = "8/8/8/8/8/8/8/K6k w - - 0 1", solution = listOf("a1a2"), difficulty = 1100, concepts = listOf("fork"))
                },
            ),
        ),
    )
    private val analytics = Analytics(library)
    private val now = 1_700_000_000_000L

    private fun attempt(i: Int, solved: Boolean, daysAgo: Int = 0, time: Long = 20_000) =
        Attempt("a$i-$daysAgo", "e$i", startedAt = now - daysAgo * DAY_MS + i, durationMs = time, solved = solved, wrongTries = 0, hints = 0)

    @Test fun noRatingWithoutEvidence() {
        val few = analytics.skills(listOf(attempt(1, true)), emptyList(), now).first { it.skill == Skill.TACTICS }
        assertNull(few.performance)
        assertEquals(Confidence.NONE, few.confidence)
        val endgames = analytics.skills(emptyList(), emptyList(), now).first { it.skill == Skill.ENDGAMES }
        assertNull(endgames.accuracy)
    }

    @Test fun performanceFollowsResults() {
        val good = analytics.skills((1..12).map { attempt(it, true) }, emptyList(), now).first { it.skill == Skill.TACTICS }
        val bad = analytics.skills((1..12).map { attempt(it, false) }, emptyList(), now).first { it.skill == Skill.TACTICS }
        assertNotNull(good.performance)
        assertTrue(good.performance!! > 1100 && bad.performance!! < 1100)
    }

    @Test fun oneSuccessIsNotMasteryOfAConcept() {
        val stats = analytics.concepts(listOf(attempt(1, true)), emptyMap(), now).getValue("fork")
        assertTrue(!stats.mastered)
        val many = (1..6).map { attempt(it, true, daysAgo = 5) } + (7..9).map { attempt(it, true) }
        assertTrue(analytics.concepts(many, emptyMap(), now).getValue("fork").mastered)
    }

    @Test fun detectsSlowingDown() {
        val log = (1..15).map { attempt(it, true, daysAgo = 20, time = 15_000) } + (1..15).map { attempt(it, true, time = 90_000) }
        assertTrue(analytics.concepts(log, emptyMap(), now).getValue("fork").slowingDown)
    }

    @Test fun itemStatus() {
        val mastered = MemoryState("e1", 40.0, 5.0, now, now + DAY_MS, 5, 0, 4)
        assertEquals(ItemStatus.MASTERED, analytics.itemStatus(mastered, now))
        assertEquals(ItemStatus.FORGOTTEN, analytics.itemStatus(mastered, now + 900 * DAY_MS))
        assertEquals(ItemStatus.NEW, analytics.itemStatus(null, now))
    }
}
