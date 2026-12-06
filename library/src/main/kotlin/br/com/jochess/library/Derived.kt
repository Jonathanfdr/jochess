package br.com.jochess.library

import br.com.jochess.core.Move
import br.com.jochess.core.Pgn

/**
 * Exercises computed from installed content. Their ids depend only on the source item, so history
 * survives content updates and they are never stored twice.
 */
object Derived {
    const val VISUALIZATION_BOOK = "visualization"
    private const val VISUALIZATION_COUNT = 200

    fun momentId(gameId: String, ply: Int) = "$gameId@$ply"
    fun visualizationId(exerciseId: String) = "viz/$exerciseId"

    fun packs(installed: List<ContentPack>): List<ContentPack> {
        val concepts = installed.flatMap { it.concepts }.map { it.id }.toSet()
        val out = ArrayList<ContentPack>()
        val moments = installed.flatMap { it.games }.flatMap { moments(it, concepts) }
        if (moments.isNotEmpty()) out.add(ContentPack("derived-moments", 1, exercises = moments))
        visualization(installed, concepts)?.let { out.add(it) }
        return out
    }

    /** Each key moment of a classic game is also a reviewable position. */
    private fun moments(g: ClassicGame, concepts: Set<String>): List<Exercise> {
        if (g.moments.isEmpty()) return emptyList()
        val line = Pgn.parse(g.pgn).games.firstOrNull()?.mainLine() ?: return emptyList()
        return g.moments.mapNotNull { m ->
            val node = line.getOrNull(m.ply) ?: return@mapNotNull null
            val before = node.parent!!
            val opponent = before.move
            Exercise(
                id = momentId(g.id, m.ply), bookId = g.bookId, chapterId = g.chapterId, sectionId = g.id,
                type = ExerciseType.GAME_MOVE,
                fen = (if (opponent != null) before.parent!!.positionAfter else before.positionAfter).toFen(),
                setupMove = opponent?.uci.orEmpty(), solution = listOf(node.move!!.uci),
                alternatives = if (m.alsoGood.isEmpty()) emptyMap() else mapOf(0 to m.alsoGood),
                prompt = m.question, explanation = m.explanation + if (m.alternatives.isEmpty()) "" else "\n\nStockfish:\n${m.alternatives}",
                difficulty = g.difficulty + 100, concepts = (m.concepts.filter { it in concepts } + "classics").distinct().filter { it in concepts },
                order = 10_000 + m.ply, source = "${g.title}, lance ${m.ply / 2 + 1}",
            )
        }
    }

    private fun visualization(installed: List<ContentPack>, concepts: Set<String>): ContentPack? {
        val source = installed.flatMap { it.exercises }
            .filter { it.type == ExerciseType.TACTIC && it.solution.size >= 3 && it.bookId == "calculation-lines" }
            .sortedWith(compareBy({ it.difficulty }, { it.id })).take(VISUALIZATION_COUNT)
        if (source.isEmpty() || "visualization" !in concepts) return null
        val chapter = "$VISUALIZATION_BOOK/lines"
        return ContentPack(
            id = "derived-visualization", version = 1,
            books = listOf(
                Book(
                    VISUALIZATION_BOOK, "Visualização", emptyList(), Category.CALCULATION, Provenance.CC0,
                    "Os primeiros lances são apenas anunciados; o tabuleiro não se mexe. Encontre a continuação imaginando a posição.",
                    "Derivado dos puzzles do Lichess.", "CC0 1.0", order = 9,
                ),
            ),
            chapters = listOf(Chapter(chapter, VISUALIZATION_BOOK, "Sem mover as peças", 1, level = 1200)),
            exercises = source.mapIndexed { i, e ->
                e.copy(
                    id = visualizationId(e.id), bookId = VISUALIZATION_BOOK, chapterId = chapter, blind = 2, order = i,
                    concepts = listOf("visualization") + e.concepts.filter { it != "visualization" && it in concepts },
                    prompt = "Imagine os lances anunciados e jogue a continuação.",
                )
            },
        )
    }

    /** Validates that a blind prefix is playable; used by tests. */
    fun blindMoves(e: Exercise): List<Move> = e.solution.take(e.blind).mapNotNull { Move.fromUci(it) }
}
