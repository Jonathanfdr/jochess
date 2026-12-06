package br.com.jochess.importer

import br.com.jochess.core.*
import br.com.jochess.library.*
import java.security.MessageDigest

data class ImportRequest(
    val title: String,
    val author: String,
    /** Bibliographic reference supplied by the student. */
    val reference: String,
    val category: Category,
    /** Treat the exercises as a fixed Woodpecker set, preserving their order. */
    val woodpecker: Boolean = false,
)

/** Text of one part of an imported document. */
data class TextChapter(val title: String, val text: String)

data class ImportResult(
    val pack: ContentPack,
    val exercises: Int,
    val games: Int,
    val sections: Int,
    val duplicates: Int,
    val warnings: List<String>,
)

fun stableId(vararg parts: String): String =
    MessageDigest.getInstance("SHA-1").digest(parts.joinToString("|").toByteArray()).take(8).joinToString("") { "%02x".format(it) }

/** Identity of an exercise independent of where it came from; used to avoid duplicates. */
fun exerciseFingerprint(e: Exercise): String {
    val pos = Position.parseFen(e.fen) ?: return e.fen
    val start = if (e.setupMove.isEmpty()) pos else Move.fromUci(e.setupMove)?.takeIf { pos.isLegal(it) }?.let { pos.play(it) } ?: pos
    return start.key() + "#" + e.solution.firstOrNull().orEmpty()
}

fun gameFingerprint(pgn: String): String =
    Pgn.parse(pgn).games.firstOrNull()?.let { g -> g.startPosition.key() + g.mainLine().joinToString(" ") { it.san } } ?: pgn

/** Builds a user library pack from PGN, plain text or extracted document text. Same input, same ids. */
class ContentImporter(private val existing: Library) {

    private val knownExercises: Set<String> by lazy { existing.exercises.values.mapTo(HashSet()) { exerciseFingerprint(it) } }
    private val knownGames: Set<String> by lazy { existing.games.values.mapTo(HashSet()) { gameFingerprint(it.pgn) } }

    private class Builder(val request: ImportRequest) {
        val bookId = "user/" + stableId(request.title.trim().lowercase(), request.author.trim().lowercase())
        val chapters = LinkedHashMap<String, Chapter>()
        val sections = ArrayList<Section>()
        val exercises = LinkedHashMap<String, Exercise>()
        val games = LinkedHashMap<String, ClassicGame>()
        val warnings = ArrayList<String>()
        var duplicates = 0

        fun chapter(key: String, title: String): String {
            val id = "$bookId/" + (if (request.woodpecker) "woodpecker-" else "") + key
            chapters.getOrPut(id) { Chapter(id, bookId, title, chapters.size + 1) }
            return id
        }

        fun result(): ImportResult {
            val authorId = "user-author/" + stableId(request.author.trim().lowercase())
            val book = Book(
                bookId, request.title.trim(), listOf(authorId), request.category, Provenance.USER_IMPORT,
                "Material importado por você a partir de um arquivo próprio.",
                request.reference.trim().ifEmpty { "${request.author}, ${request.title}" },
                "Uso pessoal; os direitos pertencem aos respectivos titulares.", order = 50,
            )
            val used = (exercises.values.map { it.chapterId } + games.values.map { it.chapterId } + sections.map { it.chapterId }).toSet()
            val pack = ContentPack(
                id = bookId, version = 1,
                authors = listOf(Author(authorId, request.author.trim().ifEmpty { "Autor não informado" })),
                books = listOf(book), chapters = chapters.values.filter { it.id in used }, sections = sections,
                exercises = exercises.values.toList(), games = games.values.toList(),
            )
            return ImportResult(pack, pack.exercises.size, pack.games.size, pack.sections.size, duplicates, warnings)
        }
    }

    private fun conceptsFor(pos: Position, solution: List<String>, fallback: String): List<String> {
        var p = pos
        val found = LinkedHashSet<String>()
        for ((i, u) in solution.take(5).withIndex()) {
            val m = Move.fromUci(u) ?: break
            if (!p.isLegal(m)) break
            if (i % 2 == 0) MoveInsight.describe(p, m).forEach { if (it.concept in existing.concepts) found.add(it.concept) }
            p = p.play(m)
        }
        if (solution.size >= 5 && "calculation" in existing.concepts) found.add("calculation")
        if (found.isEmpty()) found.add(fallback)
        return found.toList()
    }

    private fun Builder.addExercise(
        chapterId: String, start: Position, solution: List<String>, prompt: String, explanation: String, source: String,
    ) {
        val e = Exercise(
            id = "$bookId/e-" + stableId(start.key(), solution.joinToString(" ")),
            bookId = bookId, chapterId = chapterId, type = ExerciseType.TACTIC, fen = start.toFen(), solution = solution,
            prompt = prompt, explanation = explanation, difficulty = 1200,
            concepts = conceptsFor(start, solution, "tactics-basics"), order = exercises.size, source = source,
        )
        if (exerciseFingerprint(e) in knownExercises && existing.exercises[e.id] == null || e.id in exercises) {
            duplicates++
            return
        }
        exercises[e.id] = e
    }

    private fun Builder.addGame(chapterId: String, game: PgnGame, label: String) {
        val sans = game.mainLine().map { it.san }
        val pgn = Pgn.write(game.headers.filterKeys { it != "FEN" && it != "SetUp" }, sans, game.result, game.startPosition)
        val id = "$bookId/g-" + stableId(game.startPosition.key(), sans.joinToString(" "))
        if (id in games || gameFingerprint(pgn) in knownGames && existing.games[id] == null) {
            duplicates++
            return
        }
        // Key moments: positions the source annotated, otherwise forcing or structurally meaningful moves.
        val line = game.mainLine()
        val annotated = line.indices.filter { line[it].comment.isNotBlank() && it >= 4 }
        val derived = line.indices.filter { i ->
            i >= 8 && MoveInsight.describe(line[i].parent!!.positionAfter, line[i].move!!)
                .any { it.concept in setOf("sacrifice", "fork", "discovered-attack", "pin", "king-attack", "back-rank") }
        }
        val chosen = ArrayList<Int>()
        for (i in annotated + derived) if (chosen.size < 6 && chosen.none { kotlin.math.abs(it - i) < 4 }) chosen.add(i)
        val moments = chosen.sorted().map { i ->
            val before = line[i].parent!!.positionAfter
            val insights = MoveInsight.describe(before, line[i].move!!)
            val explanation = buildString {
                if (line[i].comment.isNotBlank()) append("Comentário do arquivo: ").append(line[i].comment).append("\n\n")
                append(MoveInsight.summary(before, line[i].move!!))
            }
            KeyMoment(i, "O que você jogaria aqui? Declare o plano.", explanation, insights.map { it.concept })
        }
        val white = game.header("White").ifEmpty { "Brancas" }
        val black = game.header("Black").ifEmpty { "Pretas" }
        games[id] = ClassicGame(
            id, bookId, chapterId, white, black, game.header("Event"), game.header("Date").take(4).toIntOrNull() ?: 0,
            game.result, pgn, "$white × $black", "Importada de $label.", hero = if (game.result == "0-1") "b" else "w",
            moments = moments, concepts = (moments.flatMap { it.concepts }.distinct().filter { it in existing.concepts } + "classics").distinct(),
            order = games.size, opening = game.header("ECO"),
        )
    }

    /** Games with a custom starting position become exercises; complete games become study games. */
    private fun Builder.addPgn(chapterId: String, games: List<PgnGame>, label: String) {
        for (g in games) {
            val line = g.mainLine()
            if (line.isEmpty()) continue
            if ("FEN" in g.headers && line.size <= 16) {
                val comments = (listOf(g.root.comment) + line.map { it.comment }).filter { it.isNotBlank() }.joinToString(" ")
                // The solution is kept to an odd number of plies so that it ends on the student's move.
                val solution = line.map { it.move!!.uci }.let { if (it.size % 2 == 0) it.dropLast(1) else it }
                addExercise(chapterId, g.startPosition, solution, g.header("Event"), comments, "$label ${g.header("White")}".trim())
            } else {
                addGame(chapterId, g, label)
            }
        }
    }

    fun importPgn(text: String, request: ImportRequest): ImportResult {
        val parsed = Pgn.parse(text)
        val b = Builder(request)
        parsed.errors.take(20).forEach { b.warnings.add("Partida ${it.gameIndex + 1} ignorada: ${it.message}") }
        b.addPgn(b.chapter("pgn", "Conteúdo PGN"), parsed.games, request.title)
        return b.result()
    }

    /** Imports document text: reading sections, exercises given as FEN followed by a solution, and embedded PGN. */
    fun importDocument(chapters: List<TextChapter>, request: ImportRequest): ImportResult {
        val b = Builder(request)
        chapters.forEachIndexed { index, chapter ->
            if (chapter.text.isBlank()) return@forEachIndexed
            val id = b.chapter("c${index + 1}", chapter.title.ifBlank { "Parte ${index + 1}" })
            val found = extractPositions(chapter.text)
            for ((n, p) in found.withIndex()) {
                if (p.solution.isEmpty()) {
                    b.warnings.add("${chapter.title}: posição sem solução reconhecida (${p.position.toFen()})")
                } else {
                    val solution = p.solution.let { if (it.size % 2 == 0) it.dropLast(1) else it }
                    b.addExercise(id, p.position, solution, "", "", "${request.title}, ${chapter.title}, posição ${n + 1}")
                }
            }
            if (chapter.text.contains("[Event ")) {
                val pgnStart = chapter.text.indexOf("[Event ")
                b.addPgn(id, Pgn.parse(chapter.text.substring(pgnStart)).games, chapter.title)
            }
            chunk(chapter.text).forEachIndexed { part, text ->
                val title = chapter.title.ifBlank { "Parte ${index + 1}" } + if (part > 0) " (${part + 1})" else ""
                b.sections.add(
                    Section(
                        "$id/s$part", id, title, index * 1000 + part, text,
                        conceptsMentioned(title + " " + text.take(4000)), "${request.title} — $title",
                    ),
                )
            }
        }
        return b.result()
    }

    private fun conceptsMentioned(text: String): List<String> {
        val lower = text.lowercase()
        return KEYWORDS.entries.map { (concept, words) -> concept to words.sumOf { Regex("\\b$it").findAll(lower).count() } }
            .filter { it.second >= 2 && it.first in existing.concepts }.sortedByDescending { it.second }.take(3).map { it.first }
    }

    private fun chunk(text: String, size: Int = 6000): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        for (paragraph in text.split(Regex("\n\\s*\n"))) {
            if (current.isNotEmpty() && current.length + paragraph.length > size) {
                out.add(current.toString().trim()); current.setLength(0)
            }
            current.append(paragraph).append("\n\n")
        }
        if (current.isNotBlank()) out.add(current.toString().trim())
        return out
    }

    companion object {
        private val KEYWORDS = mapOf(
            "opposition" to listOf("opposition", "oposição"), "lucena" to listOf("lucena"), "philidor" to listOf("philidor"),
            "rook-endgame" to listOf("rook ending", "rook endgame", "final de torre", "finais de torre"),
            "pawn-endgame" to listOf("pawn ending", "pawn endgame", "final de pe", "finais de pe"),
            "fork" to listOf("fork", "garfo"), "pin" to listOf("pinned", "cravada"), "deflection" to listOf("deflection", "desvio"),
            "initiative" to listOf("initiative", "iniciativa"), "development" to listOf("development", "desenvolvimento"),
            "king-attack" to listOf("attack on the king", "ataque ao rei"), "passed-pawn" to listOf("passed pawn", "peão passado"),
            "pawn-structure" to listOf("pawn structure", "estrutura de pe"), "zugzwang" to listOf("zugzwang"),
        )

        data class FoundPosition(val position: Position, val solution: List<String>)

        private val FEN = Regex("""((?:[pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8})(\s+[wb](\s+(?:-|[KQkq]{1,4})(\s+(?:-|[a-h][36])(\s+\d+\s+\d+)?)?)?)?""")
        private val SOLUTION_LABEL = Regex("""(?i)\b(solu[çc][ãa]o|solution|resposta|answer)\s*:?""")

        /** Finds FEN strings in free text and reads the legal move sequence that follows each one. */
        fun extractPositions(text: String): List<FoundPosition> {
            val matches = FEN.findAll(text).toList()
            return matches.mapIndexedNotNull { i, m ->
                val pos = Position.parseFen(m.value) ?: return@mapIndexedNotNull null
                val end = matches.getOrNull(i + 1)?.range?.first ?: text.length
                var tail = text.substring(m.range.last + 1, end).take(600)
                SOLUTION_LABEL.find(tail)?.let { tail = tail.substring(it.range.last + 1) }
                FoundPosition(pos, readMoves(pos, tail))
            }
        }

        /** Reads consecutive legal SAN moves (English letters, or Portuguese R D T B C) from the start of [text]. */
        fun readMoves(start: Position, text: String): List<String> {
            fun read(translate: Boolean): List<String> {
                var pos = start
                val out = ArrayList<String>()
                for (raw in text.split(Regex("\\s+"))) {
                    val token = raw.replace(Regex("^\\d+\\.(\\.\\.)?"), "").trim('.', ',', ';', ')', '(', '"', '\'')
                    if (token.isEmpty() || token.all { it.isDigit() }) continue
                    val normalized = if (translate) fromPortuguese(token) else token
                    val move = San.parse(pos, normalized)
                    if (move == null) {
                        if (out.isEmpty()) continue else break
                    }
                    out.add(move.uci)
                    pos = pos.play(move)
                    if (out.size == 15) break
                }
                return out
            }
            val english = read(false)
            val portuguese = read(true)
            return if (portuguese.size > english.size) portuguese else english
        }

        private fun fromPortuguese(token: String): String {
            val map = mapOf('R' to 'K', 'D' to 'Q', 'T' to 'R', 'C' to 'N', 'B' to 'B')
            val first = token.first()
            var out = if (first in map) map.getValue(first) + token.drop(1) else token
            val eq = out.indexOf('=')
            if (eq >= 0 && eq + 1 < out.length) out = out.substring(0, eq + 1) + (map[out[eq + 1]] ?: out[eq + 1]) + out.substring(eq + 2)
            return out
        }
    }
}
