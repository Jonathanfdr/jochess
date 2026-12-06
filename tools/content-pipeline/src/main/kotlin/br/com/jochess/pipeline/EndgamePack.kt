package br.com.jochess.pipeline

import br.com.jochess.core.Engine
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.core.Score
import br.com.jochess.core.SearchLimit
import br.com.jochess.library.*

private const val BOOK = "endgame-course"

private fun achieves(goal: Goal, score: Score): Boolean = when (goal) {
    Goal.WIN, Goal.MATE, Goal.PROMOTE -> (score.mateIn ?: 0) > 0 || (score.centipawns ?: 0) >= 300
    Goal.DRAW -> score.mateIn == null && kotlin.math.abs(score.centipawns ?: 0) <= 90
    Goal.NONE -> true
}

suspend fun endgamePack(engine: Engine): ContentPack {
    val chapters = PARTS.map {
        Chapter("$BOOK/p${it.number}", BOOK, it.title, it.number, "Faixa de estudo organizada segundo as classes de rating do curso de Silman.", it.level)
    }
    val sections = ArrayList<Section>()
    val exercises = ArrayList<Exercise>()
    val problems = ArrayList<String>()
    for ((t, topic) in TOPICS.withIndex()) {
        val chapter = "$BOOK/p${topic.part}"
        val sectionId = "$BOOK/${topic.key}"
        sections.add(
            Section(
                sectionId, chapter, topic.title, t, topic.text, topic.concepts,
                "Tema situado na faixa de rating proposta por J. Silman em Silman's Complete Endgame Course (Siles Press, 2007). Texto e posições são do aplicativo.",
                topic.drills.firstOrNull()?.fen.orEmpty(),
            ),
        )
        for ((i, d) in topic.drills.withIndex()) {
            val pos = requireNotNull(Position.parseFen(d.fen)) { "FEN inválida ${d.key}" }
            val analysis = engine.analyse(pos, SearchLimit(moveTimeMs = 6000), multiPv = if (d.type == ExerciseType.KEY_MOVE) 6 else 1)
            val score = analysis.score
            var solution = emptyList<String>()
            var alternatives = emptyMap<Int, List<String>>()
            // "front-opp" is intentionally a lost defence kept for contrast; it is turned into the winning side below.
            var fen = d.fen
            var goal = d.goal
            var prompt = d.prompt
            var explanation = d.explanation
            if (d.key == "front-opp") {
                goal = Goal.PROMOTE
                fen = "4k3/8/8/4K3/4P3/8/8/8 w - - 0 1"
                prompt = "Rei uma fileira à frente do peão, mas com um lance de rei disponível. Vença."
                explanation = "Conquiste a sexta fileira com o rei ou retome a oposição antes de avançar o peão."
                val s = engine.analyse(Position.fromFen(fen), SearchLimit(moveTimeMs = 6000)).score
                if (!achieves(goal, s)) problems.add("${d.key}: $s")
            } else if (d.theoretical) {
                // Drawn fortresses keep a nominal edge and long mates stay unproven; check the sign only.
                val ok = if (d.goal == Goal.DRAW) kotlin.math.abs(score.centipawns ?: 999) <= 160 else score.value > 0
                if (!ok) problems.add("${d.key}: $score")
            } else if (!achieves(d.goal, score)) {
                problems.add("${d.key}: objetivo ${d.goal} mas motor diz $score pv=${analysis.best?.pv?.take(4)}")
            }
            if (d.type == ExerciseType.KEY_MOVE) {
                val good = analysis.lines.filter { achieves(d.goal, it.score) }.mapNotNull { it.pv.firstOrNull() }
                if (d.solution !in good) problems.add("${d.key}: lance ${d.solution} não cumpre o objetivo; bons=$good")
                solution = listOf(d.solution)
                val others = good.filter { it != d.solution }
                if (others.isNotEmpty()) alternatives = mapOf(0 to others)
                val line = analysis.lines.firstOrNull { it.pv.firstOrNull() == d.solution }?.pv.orEmpty().take(10)
                if (line.isNotEmpty()) explanation += " Linha do Stockfish: " + San.toPortuguese(San.numberedLine(pos, line)) + "."
                if (others.isNotEmpty()) {
                    explanation += " Também cumprem o objetivo: " + others.joinToString { San.toPortuguese(San.format(pos, br.com.jochess.core.Move.fromUci(it)!!)) } + "."
                }
            }
            exercises.add(
                Exercise(
                    id = "$BOOK/${d.key}", bookId = BOOK, chapterId = chapter, sectionId = sectionId, type = d.type, fen = fen,
                    solution = solution, alternatives = alternatives, goal = goal, prompt = prompt, explanation = explanation,
                    difficulty = d.difficulty, concepts = topic.concepts, order = t * 10 + i,
                    source = if (d.theoretical) "Posição teórica; resultado conhecido da teoria de finais" else "Posição teórica; verificada com Stockfish 19",
                ),
            )
        }
    }
    problems.forEach { println("PROBLEMA $it") }
    require(problems.isEmpty()) { "Posições de finais reprovadas na verificação" }
    return ContentPack(
        id = "endgames", version = 1,
        authors = listOf(Author("jochess", "Jochess (material original)"), Author("silman", "Jeremy Silman", "Mestre Internacional e autor de livros de xadrez.")),
        books = listOf(
            Book(
                BOOK, "Finais — percurso na progressão de Silman", listOf("jochess"), Category.ENDGAMES, Provenance.APP_ORIGINAL,
                "Finais teóricos organizados pelas faixas de rating usadas em Silman's Complete Endgame Course. Estude a sua faixa e as anteriores até dominá-las antes de subir. Explicações e exercícios são originais do aplicativo; o texto do livro não está incluído.",
                "Referência de leitura: Jeremy Silman, Silman's Complete Endgame Course: From Beginner to Master, Siles Press, 2007.",
                "Texto original (GPL-3.0 junto ao aplicativo). Posições teóricas de domínio comum.", order = 2,
            ),
        ),
        chapters = chapters, sections = sections, exercises = exercises,
    )
}
