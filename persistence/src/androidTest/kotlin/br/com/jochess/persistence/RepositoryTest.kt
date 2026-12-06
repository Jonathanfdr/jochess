package br.com.jochess.persistence

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jochess.exercises.Attempt
import br.com.jochess.library.*
import br.com.jochess.training.BlockKind
import br.com.jochess.training.ItemType
import br.com.jochess.training.SessionBlock
import br.com.jochess.training.SessionItem
import br.com.jochess.training.SessionPlan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val exercise = Exercise(
        "x/1", "b", "c", type = ExerciseType.TACTIC, fen = "6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1", solution = listOf("d1d8"),
    )
    private fun pack(version: Int, vararg e: Exercise) = ContentPack(
        "p", version, books = listOf(Book("b", "B", emptyList(), Category.TACTICS, Provenance.CC0, "", "", "")),
        chapters = listOf(Chapter("c", "b", "C", 1)), exercises = e.toList(),
    )

    private fun attempt(id: String, at: Long = 1000) =
        Attempt(id, exercise.id, startedAt = at, durationMs = 20_000, solved = true, wrongTries = 0, hints = 0)

    private fun memoryRepo() = StudyRepository(Room.inMemoryDatabaseBuilder(context, JochessDatabase::class.java).build())

    @Test fun attemptsSurviveContentUpdatesAndAreNotDuplicated() = runBlocking {
        val repo = memoryRepo()
        repo.installPack(pack(1, exercise), false, 0)
        repo.record(attempt("a"), exercise)
        val state = repo.record(attempt("a"), exercise)!!
        assertEquals(1, repo.attempts().size)
        assertEquals(1, state.reps)
        repo.installPack(pack(2, exercise.copy(explanation = "novo"), exercise.copy(id = "x/2")), false, 1)
        assertEquals(1, repo.attempts().size)
        assertEquals(1, repo.memory().size)
        assertEquals("novo", repo.library().exercises.getValue(exercise.id).explanation)
    }

    @Test fun historySurvivesClosingAndReopeningTheDatabase() = runBlocking {
        val name = "reopen-test.db"
        context.deleteDatabase(name)
        var db = JochessDatabase.open(context, name)
        var repo = StudyRepository(db)
        repo.installPack(pack(1, exercise), false, 0)
        repo.record(attempt("a"), exercise)
        val plan = SessionPlan("s", 0, 10, "h", listOf(SessionBlock(BlockKind.REVIEW, "t", "r", listOf(SessionItem(ItemType.EXERCISE, exercise.id, 30)))))
        repo.saveSession(plan, 5)
        repo.markRead("sec", 6)
        db.close()
        db = JochessDatabase.open(context, name)
        repo = StudyRepository(db)
        assertEquals(1, repo.attempts().size)
        assertNotNull(repo.openSession())
        assertEquals(setOf("sec"), repo.readSections())
        repo.saveSession(plan.markDone(exercise.id), 7)
        assertNull(repo.openSession())
        db.close()
        context.deleteDatabase(name)
        Unit
    }

    @Test fun backupMergesWithoutDuplicates() = runBlocking {
        val a = memoryRepo()
        val b = memoryRepo()
        for (r in listOf(a, b)) r.installPack(pack(1, exercise), false, 0)
        a.record(attempt("a", 1000), exercise)
        b.record(attempt("b", 200_000_000), exercise)
        a.addOwnGames("[White \"eu\"]\n[Black \"x\"]\n\n1. e4 e5 2. Nf3 *", "arquivo", "eu", 1)
        assertEquals(1, b.restore(a.export(10), 11))
        assertEquals(0, b.restore(a.export(12), 13))
        assertEquals(2, b.attempts().size)
        assertEquals(1, b.ownGames().size)
        // The schedule reflects both reviews, replayed in order.
        assertEquals(2, b.memory().getValue(exercise.id).reps)
        assertEquals(0 to 0, b.addOwnGames("[White \"eu\"]\n[Black \"x\"]\n\n1. e4 e5 2. Nf3 *", "arquivo", "eu", 2))
    }
}
