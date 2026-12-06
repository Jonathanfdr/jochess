package br.com.jochess.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jochess.app.data.AnalysisWorker
import br.com.jochess.core.Position
import br.com.jochess.core.SearchLimit
import br.com.jochess.library.ExerciseType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real application, with its shipped content, database and engine. */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val container get() = (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as JochessApp).container

    private fun exists(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitForTag(tag: String, ms: Long = 60_000) = rule.waitUntil(ms) { exists(tag) }

    private fun click(tag: String) = rule.onAllNodesWithTag(tag).onFirst().also { runCatching { it.performScrollTo() } }.performClick()

    @Test
    fun shippedLibraryIsInstalled() = runBlocking {
        val library = container.services().library
        assertTrue(library.exercises.size > 4000)
        assertTrue(library.games.size >= 200)
        assertNotNull(library.books["endgame-course"])
        assertTrue(library.exercises.values.any { it.chapterId.startsWith("woodpecker-open/") })
        assertTrue(library.exercises.values.any { it.type == ExerciseType.EVALUATION })
        assertNotNull(container.openingName(listOf("e2e4", "e7e5", "g1f3")))
    }

    @Test
    fun stockfishRunsOnTheDevice() = runBlocking {
        val analysis = withTimeout(60_000) { container.engine.analyse(Position.fromFen("6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1"), SearchLimit(depth = 10)) }
        assertEquals("d1d8", analysis.bestMove?.uci)
        assertEquals(1, analysis.score.mateIn)
    }

    @Test
    fun aStudySessionRecordsAttemptsAndCanBeFinished() {
        waitForTag("study-now", 180_000)
        val before = runBlocking { container.repository.attempts().size }
        rule.onNodeWithText("5 min").performClick()
        click("study-now")
        var steps = 0
        val order = listOf("session-finish", "game-start", "to-critical", "continue-game", "next-item", "verdict-2", "reveal", "close-game")
        while (steps++ < 150) {
            rule.waitUntil(60_000) { order.any { exists(it) } }
            val tag = order.first { exists(it) }
            if (tag == "session-finish") break
            // A disabled button is retried on the next pass.
            runCatching { click(tag) }
            rule.mainClock.advanceTimeBy(800)
            Thread.sleep(250)
        }
        waitForTag("session-finish")
        click("session-finish")
        val after = runBlocking { container.repository.attempts().size }
        assertTrue("attempts recorded: $before -> $after", after > before)
        // The activity is rebuilt from storage.
        rule.activityRule.scenario.recreate()
        waitForTag("study-now")
        runBlocking { assertEquals(after, container.repository.attempts().size) }
    }

    @Test
    fun everyMainScreenOpens() {
        waitForTag("study-now", 180_000)
        for (tab in listOf("Biblioteca", "Partidas", "Progresso", "Treinador", "Início")) {
            rule.onAllNodesWithText(tab).onFirst().performClick()
            rule.waitForIdle()
        }
        waitForTag("study-now")
        rule.onAllNodesWithText("Treinador").onFirst().performClick()
        waitForTag("question")
        rule.onNodeWithTag("question").performScrollTo().performTextInput("O que é a oposição?")
        click("ask")
        rule.waitUntil(30_000) { rule.onAllNodesWithText("Referências da biblioteca:").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun anImportedGameIsAnalysedAndBecomesTraining() {
        val pgn = """
            [Event "Teste"]
            [White "Aluno"]
            [Black "Rival"]
            [Result "0-1"]
            [Date "2026.12.01"]

            1. e4 e5 2. Bc4 Nc6 3. Qh5 Nf6 4. d3 g6 0-1
        """.trimIndent()
        runBlocking {
            container.services()
            container.repository.addOwnGames(pgn, "teste", "Aluno", System.currentTimeMillis())
            val id = container.repository.ownGames().first { it.white == "Aluno" }.id
            AnalysisWorker.enqueue(InstrumentationRegistry.getInstrumentation().targetContext, listOf(id))
            val report = withTimeout(240_000) {
                var found = container.repository.analyses()[id]
                while (found == null) {
                    delay(1000)
                    found = container.repository.analyses()[id]
                }
                found
            }
            assertTrue(report.findings.isNotEmpty())
            assertTrue(container.services().library.exercises.keys.any { it.startsWith("own/") })
            assertTrue(container.repository.evidence().isNotEmpty())
        }
    }

    @Test
    fun backupRoundTripKeepsHistory() = runBlocking {
        container.services()
        val data = container.repository.export(System.currentTimeMillis())
        val attempts = container.repository.attempts().size
        assertEquals(0, container.repository.restore(data, System.currentTimeMillis()))
        assertEquals(attempts, container.repository.attempts().size)
    }
}
