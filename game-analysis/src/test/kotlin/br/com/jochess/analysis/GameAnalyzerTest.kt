package br.com.jochess.analysis

import br.com.jochess.core.*
import br.com.jochess.library.ContentValidator
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GameAnalyzerTest {
    private val stockfish = File("../third_party/host/stockfish")

    /** Runs against the real engine built for the host. */
    @Test fun findsABlunderAndCreatesAnExercise() = runBlocking {
        assumeTrue(stockfish.canExecute())
        UciProcessEngine(listOf(stockfish.absolutePath)).use { engine ->
            val game = Pgn.parse("1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. d3 g6 0-1").games.single()
            val report = GameAnalyzer(engine, depth = 11).analyse("g", game, Color.WHITE, 1)
            assertTrue(report.findings.any { it.loss >= GameAnalyzer.BLUNDER })
            assertTrue(report.findings.any { "mate-patterns" in it.concepts })
            assertTrue(report.accuracy in 1..90)
            assertEquals(8, report.evaluations.size)
            val exercises = GameAnalyzer.exercisesFrom(report, "teste", 1100)
            assertTrue(exercises.isNotEmpty())
            assertTrue(exercises.all { ContentValidator.validateExercise(it).isEmpty() })
            assertEquals(exercises.map { it.id }, GameAnalyzer.exercisesFrom(report, "teste", 1100).map { it.id })
        }
    }

    @Test fun onlineSourcesParseAndRejectBadNames() {
        val fake = HttpFetcher { url, _ ->
            if (url.endsWith("archives")) """{"archives":["https://api.chess.com/pub/player/a/games/2025/01"]}"""
            else """{"games":[{"rules":"chess","pgn":"[Event \"x\"]\n\n1. e4 *"},{"rules":"chess960","pgn":"zz"}]}"""
        }
        val pgn = OnlineSources(fake).chessCom("Abc")
        assertEquals(1, Pgn.parse(pgn).games.size)
        assertTrue(runCatching { OnlineSources(fake).lichess("../x") }.isFailure)
    }
}
