package br.com.jochess.coach

import br.com.jochess.analytics.Analytics
import br.com.jochess.analytics.ConceptStats
import br.com.jochess.analytics.Confidence
import br.com.jochess.library.*
import br.com.jochess.training.FocusChoice
import br.com.jochess.training.SessionComposer
import br.com.jochess.training.StudentSnapshot
import br.com.jochess.srs.DAY_MS
import kotlinx.serialization.Serializable

@Serializable
data class Diagnosis(
    /** Stable for the same finding, so history does not fill with repetitions. */
    val key: String,
    val title: String,
    val text: String,
    val evidence: String,
    val positive: Boolean,
    val concept: String = "",
)

@Serializable
data class Recommendation(
    val key: String,
    val concept: String,
    /** What to study. */
    val what: String,
    /** Why. */
    val why: String,
    /** Which material it comes from. */
    val material: List<String>,
    /** Which deficiency it addresses. */
    val deficiency: String,
    /** What will count as evidence of improvement. */
    val success: String,
    val exerciseIds: List<String> = emptyList(),
    val sectionId: String = "",
    val gameId: String = "",
)

data class Report(val summary: String, val diagnoses: List<Diagnosis>, val recommendations: List<Recommendation>)

class Coach(
    private val library: Library,
    private val analytics: Analytics,
    private val composer: SessionComposer,
) {
    private fun name(concept: String) = library.concepts[concept]?.name ?: concept
    private fun percent(v: Double) = "${(v * 100).toInt()}%"

    fun report(s: StudentSnapshot, now: Long): Report {
        val stats = analytics.concepts(s.attempts, s.memory, now)
        val diagnoses = ArrayList<Diagnosis>()
        val reliable = stats.values.filter { it.attempts >= 5 }
        val strong = reliable.filter { it.recentAccuracy >= 0.8 }.sortedByDescending { it.attempts }.take(3)
        val weak = reliable.filter { it.recentAccuracy < 0.65 }.sortedBy { it.recentAccuracy }.take(4)
        for (st in strong) {
            diagnoses.add(
                Diagnosis(
                    "strong:${st.concept}", "Bom reconhecimento: ${name(st.concept)}",
                    "Você vem resolvendo bem os exercícios de ${name(st.concept).lowercase()}." +
                        if (st.mastered) " O conceito atende aos critérios de domínio." else " Ainda falta confirmar em revisões espaçadas.",
                    evidence(st), true, st.concept,
                ),
            )
        }
        for (st in weak) {
            diagnoses.add(
                Diagnosis(
                    "weak:${st.concept}", "Dificuldade: ${name(st.concept)}",
                    "Você apresenta dificuldade em ${name(st.concept).lowercase()}." +
                        if (st.slowingDown) " Seu tempo de resolução também aumentou nesse tipo de exercício." else "",
                    evidence(st), false, st.concept,
                ),
            )
        }
        reliable.filter { it.slowingDown && weak.none { w -> w.concept == it.concept } }.take(2).forEach { st ->
            diagnoses.add(
                Diagnosis("slow:${st.concept}", "Tempo maior: ${name(st.concept)}", "A precisão se mantém, mas você está mais lento.", evidence(st), false, st.concept),
            )
        }
        reliable.filter { it.forgotten }.take(2).forEach { st ->
            diagnoses.add(
                Diagnosis(
                    "forgot:${st.concept}", "Memória esfriando: ${name(st.concept)}",
                    "Há um tempo desde a última prática; uma revisão curta recupera o padrão.", evidence(st), false, st.concept,
                ),
            )
        }
        calculationDiagnosis(s)?.let { diagnoses.add(it) }
        val recent = s.evidence.filter { now - it.playedAt < 180 * DAY_MS }
        recent.groupBy { it.concept }.filter { it.value.size >= 2 }.entries.sortedByDescending { it.value.size }.take(4).forEach { (concept, list) ->
            val games = list.map { it.gameId }.distinct().size
            diagnoses.add(
                Diagnosis(
                    "games:$concept", "Recorrente nas suas partidas: ${name(concept)}",
                    "O tema apareceu repetidamente nos erros das partidas analisadas.",
                    "${list.size} ocorrência(s) em $games partida(s). Exemplo: ${list.last().description.lineSequence().first()}", false, concept,
                ),
            )
        }
        val recommendations = composer.focusCandidates(s, now)
            .filter { it.score > 0.3 }.take(4).map { recommendation(it, stats[it.concept.id], s, now) }
        return Report(summary(s, strong, weak, now), diagnoses, recommendations)
    }

    private fun evidence(st: ConceptStats): String {
        val sb = StringBuilder("${percent(st.recentAccuracy)} de acerto limpo nas últimas ${minOf(st.attempts, 15)} tentativas (${st.distinctExercises} exercícios diferentes)")
        st.previousAccuracy?.let { sb.append("; antes: ${percent(it)}") }
        sb.append("; ritmo ${String.format(java.util.Locale.US, "%.1f", st.recentPace)}× o tempo de referência")
        if (st.hintRate > 0) sb.append("; dicas em ${percent(st.hintRate)}")
        return sb.append('.').toString()
    }

    private fun calculationDiagnosis(s: StudentSnapshot): Diagnosis? {
        val failed = s.attempts.takeLast(150).filter { it.errors.isNotEmpty() }
        val late = failed.count { a -> a.errors.first().substringBefore(':').toIntOrNull()?.let { it > 0 } == true }
        if (failed.size < 8 || late * 3 < failed.size) return null
        return Diagnosis(
            "calc:late", "Variantes interrompidas cedo",
            "Em muitos erros o primeiro lance estava certo e a falha veio na continuação: calcule até a posição ficar tranquila.",
            "$late de ${failed.size} exercícios errados recentemente falharam depois do primeiro lance.", false, "calculation",
        )
    }

    private fun summary(s: StudentSnapshot, strong: List<ConceptStats>, weak: List<ConceptStats>, now: Long): String {
        if (s.attempts.size < Analytics.MIN_EVIDENCE && s.evidence.isEmpty()) {
            return "Ainda há pouca evidência para um diagnóstico. Resolva alguns exercícios ou analise partidas suas; " +
                "as conclusões aparecerão com os dados que as justificam."
        }
        val sb = StringBuilder()
        if (strong.isNotEmpty()) sb.append("Você está reconhecendo bem ${strong.joinToString(" e ") { name(it.concept).lowercase() }}")
        if (weak.isNotEmpty()) {
            sb.append(if (sb.isEmpty()) "Você apresenta" else ", mas apresenta")
            sb.append(" dificuldade em ${weak.take(2).joinToString(" e ") { name(it.concept).lowercase() }}")
        }
        if (sb.isNotEmpty()) sb.append(". ")
        val skills = analytics.skills(s.attempts, s.evidence, now).filter { it.confidence != Confidence.NONE }
        skills.filter { (it.trend ?: 0.0) > 0.1 }.forEach { sb.append("${it.skill.label}: em melhora. ") }
        skills.filter { (it.trend ?: 0.0) < -0.1 }.forEach { sb.append("${it.skill.label}: precisão em queda. ") }
        if (sb.isEmpty()) sb.append("Os resultados recentes não apontam uma deficiência destacada. Continue alternando revisões e material novo.")
        return sb.toString().trim()
    }

    /** Places in the library where a concept is taught and practised. */
    fun materialFor(concept: String): List<String> {
        val out = ArrayList<String>()
        library.sectionsFor(concept).take(3).forEach { s ->
            val book = library.books[library.chapters[s.chapterId]?.bookId]
            out.add("Leitura: ${book?.title} — ${s.title}")
        }
        library.exercisesFor(concept).groupBy { it.bookId }.entries.sortedByDescending { it.value.size }.take(3).forEach { (book, list) ->
            out.add("Exercícios: ${library.books[book]?.title ?: book} (${list.size})")
        }
        library.gamesFor(concept).sortedBy { it.order }.take(2).forEach { g -> out.add("Partida: ${g.title}") }
        return out
    }

    private fun recommendation(choice: FocusChoice, st: ConceptStats?, s: StudentSnapshot, now: Long): Recommendation {
        val concept = choice.concept
        val attempted = s.attempts.mapTo(HashSet()) { it.exerciseId }
        val exercises = library.exercisesFor(concept.id)
            .filter { it.id !in attempted || (s.memory[it.id]?.dueAt ?: Long.MAX_VALUE) <= now }
            .sortedWith(compareBy({ if (it.bookId == "own-games") 0 else 1 }, { it.difficulty }, { it.id })).take(12)
        val baseline = st?.takeIf { it.attempts >= 4 }
        val success = if (baseline != null) {
            "Pelo menos 80% de acerto limpo em exercícios de ${concept.name.lowercase()} (hoje ${percent(baseline.recentAccuracy)}), " +
                "em dois dias diferentes e sem aumento do tempo."
        } else {
            "Pelo menos 80% de acerto limpo em 5 ou mais exercícios diferentes, confirmado em outro dia."
        }
        val ownGames = s.evidence.count { it.concept == concept.id }
        return Recommendation(
            key = "rec:${concept.id}", concept = concept.id, what = concept.name,
            why = choice.reasons.joinToString("; ").replaceFirstChar { it.uppercase() }.ifEmpty { concept.summary } + ".",
            material = materialFor(concept.id),
            deficiency = if (ownGames > 0) "Erros em partidas próprias ligados a ${concept.name.lowercase()}." else concept.summary,
            success = success,
            exerciseIds = exercises.map { it.id },
            sectionId = library.sectionsFor(concept.id).firstOrNull { it.id !in s.readSections }?.id
                ?: library.sectionsFor(concept.id).firstOrNull()?.id.orEmpty(),
            gameId = library.gamesFor(concept.id).minByOrNull { it.order }?.id.orEmpty(),
        )
    }
}
