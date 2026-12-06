package br.com.jochess.training

import br.com.jochess.analytics.Analytics
import br.com.jochess.analytics.GameEvidence
import br.com.jochess.exercises.Attempt
import br.com.jochess.library.*
import br.com.jochess.srs.DAY_MS
import br.com.jochess.srs.Fsrs
import br.com.jochess.srs.MemoryState
import br.com.jochess.srs.Rating
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Exercises the composer against the real content shipped with the app. */
class ComposerTest {
    private val dir = File("../app/src/main/assets/content")
    private val library by lazy {
        Library(
            dir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != "openings-eco.json" }.sorted()
                .map { ContentJson.decodeFromString(ContentPack.serializer(), it.readText()) },
        )
    }
    private val composer by lazy { SessionComposer(library, Analytics(library)) }
    private val now = 1_800_000_000_000L

    private fun requireContent() = assumeTrue(File(dir, "tactics.json").exists() && File(dir, "morphy.json").exists())

    private fun history(n: Int, daysAgo: Int, solved: Boolean = true): StudentSnapshot {
        val fsrs = Fsrs()
        val exercises = library.exercisesOfChapter("woodpecker-open/easy").take(n)
        val at = now - daysAgo * DAY_MS
        val attempts = exercises.mapIndexed { i, e ->
            Attempt("a$i", e.id, startedAt = at + i, durationMs = 30_000, solved = solved, wrongTries = 0, hints = 0, setId = "woodpecker-open/easy", cycle = 1)
        }
        val memory = exercises.associate { it.id to fsrs.review(null, it.id, if (solved) Rating.GOOD else Rating.AGAIN, at) }
        return StudentSnapshot(attempts, memory)
    }

    @Test fun everyDurationProducesAFittingSessionForANewStudent() {
        requireContent()
        for (minutes in listOf(0, 5, 10, 15, 30, 45, 60)) {
            val plan = composer.compose(StudentSnapshot(), minutes, now, "s$minutes")
            assertTrue("empty $minutes", plan.items.isNotEmpty())
            val seconds = (if (minutes == 0) 25 else minutes) * 60
            assertTrue("$minutes -> ${plan.estimatedSeconds}", plan.estimatedSeconds <= seconds * 1.4)
            assertTrue("$minutes -> ${plan.estimatedSeconds}", plan.estimatedSeconds >= seconds * 0.6)
            assertEquals(plan.items.size, plan.items.map { it.refId }.distinct().size)
        }
    }

    @Test fun thirtyMinutesMixesTacticsEndgameAndClassic() {
        requireContent()
        val kinds = composer.compose(StudentSnapshot(), 30, now, "s").blocks.map { it.kind }
        assertTrue(BlockKind.ENDGAME in kinds)
        assertTrue(BlockKind.CLASSIC in kinds)
        assertTrue(kinds.any { it == BlockKind.WOODPECKER || it == BlockKind.FOCUS })
    }

    @Test fun dueReviewsComeFirstEvenAfterAMonthAway() {
        requireContent()
        val plan = composer.compose(history(80, 35), 10, now, "s")
        assertEquals(BlockKind.REVIEW, plan.blocks.first().kind)
        // The backlog is capped by the available time instead of being dumped on the student.
        assertTrue(plan.items.size < 30)
    }

    @Test fun woodpeckerResumesAtTheNextExercise() {
        requireContent()
        val s = history(3, 0)
        val block = composer.compose(s, 30, now, "s").blocks.first { it.kind == BlockKind.WOODPECKER }
        assertEquals(library.exercisesOfChapter("woodpecker-open/easy")[3].id, block.items.first().refId)
        assertEquals(1, block.items.first().cycle)
    }

    @Test fun weaknessFromOwnGamesDrivesTheFocus() {
        requireContent()
        val evidence = (1..4).map { GameEvidence("deflection", "g$it", now - DAY_MS, 0.4, "") }
        val s = StudentSnapshot(evidence = evidence)
        assertEquals("deflection", composer.focusCandidates(s, now).first().concept.id)
        val plan = composer.compose(s, 10, now, "s")
        val focus = plan.blocks.first { it.kind == BlockKind.FOCUS }
        assertTrue("partidas" in focus.reason)
        assertTrue(focus.items.all { "deflection" in library.exercises.getValue(it.refId).concepts })
    }

    @Test fun markDoneAndResume() {
        requireContent()
        var plan = composer.compose(StudentSnapshot(), 15, now, "s")
        val first = plan.next!!.second
        plan = plan.markDone(first.refId)
        assertEquals(1, plan.doneCount)
        val json = ContentJson.encodeToString(SessionPlan.serializer(), plan)
        assertEquals(plan, ContentJson.decodeFromString(SessionPlan.serializer(), json))
        plan.items.forEach { plan = plan.markDone(it.refId) }
        assertTrue(plan.finished)
    }
}
