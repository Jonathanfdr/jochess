package br.com.jochess.coach

import br.com.jochess.analytics.Analytics
import br.com.jochess.analytics.GameEvidence
import br.com.jochess.exercises.Attempt
import br.com.jochess.library.*
import br.com.jochess.training.SessionComposer
import br.com.jochess.training.StudentSnapshot
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class CoachTest {
    private val dir = File("../app/src/main/assets/content")
    private val library by lazy {
        Library(
            dir.listFiles()!!.filter { it.name.endsWith(".json") && it.name != "openings-eco.json" }.sorted()
                .map { ContentJson.decodeFromString(ContentPack.serializer(), it.readText()) },
        )
    }
    private val now = 1_800_000_000_000L

    private fun coach() = Coach(library, Analytics(library), SessionComposer(library, Analytics(library)))

    @Test fun admitsWhenThereIsNoEvidence() {
        assumeTrue(File(dir, "tactics.json").exists())
        val report = coach().report(StudentSnapshot(), now)
        assertTrue("pouca evidência" in report.summary)
        assertTrue(report.diagnoses.isEmpty())
    }

    @Test fun diagnosisCarriesEvidenceAndRecommendationIsComplete() {
        assumeTrue(File(dir, "tactics.json").exists())
        val forks = library.exercisesOfChapter("motifs/fork").take(8)
        val deflections = library.exercisesOfChapter("motifs/deflection").take(8)
        val attempts = (forks.map { it to true } + deflections.map { it to false }).mapIndexed { i, (e, ok) ->
            Attempt("a$i", e.id, startedAt = now - 1000 + i, durationMs = 40_000, solved = ok, wrongTries = if (ok) 0 else 2, hints = 0)
        }
        val evidence = (1..3).map { GameEvidence("deflection", "g$it", now, 0.3, "perdeu peça") }
        val report = coach().report(StudentSnapshot(attempts, evidence = evidence), now)
        assertTrue(report.diagnoses.any { !it.positive && it.concept == "deflection" && "%" in it.evidence })
        assertTrue(report.diagnoses.any { it.positive && it.concept == "fork" })
        val top = report.recommendations.first()
        assertTrue(top.concept == "deflection")
        assertTrue(top.what.isNotBlank() && top.why.isNotBlank() && top.material.isNotEmpty())
        assertTrue(top.deficiency.isNotBlank() && top.success.isNotBlank() && top.exerciseIds.isNotEmpty())
    }

    @Test fun localTutorAnswersWithReferencesAndAdmitsIgnorance() {
        assumeTrue(File(dir, "endgames.json").exists())
        val tutor = LocalTutor(library)
        val a = tutor.answer("Como funciona a oposição nos finais de peões?")
        assertTrue(a.references.any { it.sectionId.isNotEmpty() })
        assertTrue("posi" in a.text.lowercase())
        assertTrue(tutor.answer("xyzzy qwerty").references.isEmpty())
    }
}
