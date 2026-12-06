package br.com.jochess.training

import br.com.jochess.exercises.MoveVerdict
import br.com.jochess.exercises.Solver
import br.com.jochess.library.*
import br.com.jochess.core.Move
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every position, line and game shipped in the app must be legal, and every line exercise solvable. */
class ShippedContentTest {
    private val packs = File("../app/src/main/assets/content").listFiles()!!
        .filter { it.name.endsWith(".json") && it.name != "openings-eco.json" }.sorted()
        .map { ContentJson.decodeFromString(ContentPack.serializer(), it.readText()) }
    private val library = Library(packs)

    @Test fun allPacksAreValid() {
        assertTrue(packs.size >= 6)
        val issues = packs.flatMap { ContentValidator.validate(it, library) }
        assertEquals(emptyList<Any>(), issues.take(20))
    }

    @Test fun idsAreUniqueAcrossPacks() {
        val exercises = packs.flatMap { it.exercises }.map { it.id }
        assertEquals(exercises.size, exercises.toSet().size)
        val sections = packs.flatMap { it.sections }.map { it.id }
        assertEquals(sections.size, sections.toSet().size)
    }

    @Test fun everyLineExerciseCanBeSolvedByPlayingItsSolution() {
        val line = library.exercises.values.filter { it.type != ExerciseType.PLAYOUT && it.type != ExerciseType.EVALUATION }
        assertTrue(line.size > 3000)
        assertTrue(line.any { it.type == ExerciseType.GAME_MOVE })
        assertTrue(line.any { it.blind > 0 })
        for (e in line) {
            assertEquals(e.id, emptyList<Any>(), ContentValidator.validateExercise(e))
            var state = Solver.initial(e)
            var verdict = MoveVerdict.CORRECT
            var guard = 0
            while (!state.finished && guard++ < 80) {
                val (next, v) = Solver.attempt(state, Move.fromUci(e.solution[state.ply])!!)
                state = next
                verdict = v
            }
            assertEquals(e.id, MoveVerdict.SOLVED, verdict)
        }
    }
}
