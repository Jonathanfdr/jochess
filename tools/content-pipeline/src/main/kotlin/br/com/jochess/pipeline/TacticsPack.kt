package br.com.jochess.pipeline

import br.com.jochess.library.*
import java.io.File

private data class Puzzle(
    val id: String, val fen: String, val moves: List<String>, val rating: Int,
    val popularity: Int, val plays: Int, val themes: List<String>,
)

private val THEME_CONCEPT = linkedMapOf(
    "fork" to "fork", "pin" to "pin", "skewer" to "skewer", "discoveredAttack" to "discovered-attack",
    "discoveredCheck" to "discovered-attack", "doubleCheck" to "double-check", "deflection" to "deflection",
    "attraction" to "attraction", "capturingDefender" to "remove-defender", "intermezzo" to "intermezzo",
    "hangingPiece" to "hanging-piece", "trappedPiece" to "trapped-piece", "clearance" to "clearance",
    "interference" to "interference", "xRayAttack" to "xray", "backRankMate" to "back-rank", "mate" to "mate-patterns",
    "sacrifice" to "sacrifice", "quietMove" to "quiet-move", "defensiveMove" to "zwischenzug-defense",
    "zugzwang" to "zugzwang", "promotion" to "promotion", "advancedPawn" to "passed-pawn", "kingsideAttack" to "king-attack",
    "exposedKing" to "king-attack", "pawnEndgame" to "pawn-endgame", "rookEndgame" to "rook-endgame",
    "bishopEndgame" to "minor-endgame", "knightEndgame" to "minor-endgame", "queenEndgame" to "queen-endgame",
    "long" to "calculation", "veryLong" to "calculation",
)

private fun concepts(p: Puzzle): List<String> {
    val c = p.themes.mapNotNull { THEME_CONCEPT[it] }.distinct()
    return c.ifEmpty { listOf("tactics-basics") }
}

private fun exercise(p: Puzzle, bookId: String, chapterId: String, order: Int, concepts: List<String>): Exercise {
    val solution = p.moves.drop(1)
    return Exercise(
        // The id is derived from the puzzle only, so a puzzle keeps its history even if sets are reorganised.
        id = "lichess/${p.id}", bookId = bookId, chapterId = chapterId, type = ExerciseType.TACTIC, fen = p.fen,
        setupMove = p.moves.first(), solution = solution, prompt = "", explanation = tacticExplanation(p.fen, p.moves, p.themes, concepts), difficulty = p.rating, concepts = concepts,
        order = order, source = "Lichess puzzle #${p.id} (CC0)",
    )
}

fun tacticsPack(file: File): ContentPack {
    val pool = ArrayList<Puzzle>(400_000)
    val process = ProcessBuilder("zstd", "-dc", file.absolutePath).start()
    process.inputStream.bufferedReader().useLines { lines ->
        for (line in lines.drop(1)) {
            val f = line.split(',')
            if (f.size < 8) continue
            val rating = f[3].toIntOrNull() ?: continue
            val deviation = f[4].toIntOrNull() ?: continue
            val popularity = f[5].toIntOrNull() ?: continue
            val plays = f[6].toIntOrNull() ?: continue
            // Only well established, well liked puzzles.
            if (rating !in 800..2000 || deviation > 80 || popularity < 92 || plays < 2500) continue
            pool.add(Puzzle(f[0], f[1], f[2].split(' '), rating, popularity, plays, f[7].split(' ')))
        }
    }
    process.waitFor()
    println("candidatos: ${pool.size}")
    // Deterministic order: the sets are frozen, never random.
    pool.sortWith(compareByDescending<Puzzle> { it.popularity }.thenByDescending { it.plays }.thenBy { it.id })
    val used = HashSet<String>()

    fun pick(count: Int, ratings: IntRange, perTheme: Int, filter: (Puzzle) -> Boolean): List<Puzzle> {
        val taken = ArrayList<Puzzle>(count)
        val themeCount = HashMap<String, Int>()
        for (p in pool) {
            if (taken.size == count) break
            if (p.rating !in ratings || p.id in used || !filter(p)) continue
            val main = concepts(p).first()
            if ((themeCount[main] ?: 0) >= perTheme) continue
            themeCount.merge(main, 1, Int::plus)
            used.add(p.id)
            taken.add(p)
        }
        require(taken.size == count) { "faltam puzzles: ${taken.size}/$count $ratings" }
        return taken.sortedWith(compareBy({ it.rating }, { it.id }))
    }

    val chapters = ArrayList<Chapter>()
    val exercises = ArrayList<Exercise>()
    val woodpecker = "woodpecker-open"
    val tiers = listOf(
        Triple("easy", "Fácil", Triple(222, 850..1199, 1100)),
        Triple("intermediate", "Intermediário", Triple(762, 1200..1549, 1380)),
        Triple("advanced", "Avançado", Triple(144, 1550..1850, 1700)),
    )
    for ((i, tier) in tiers.withIndex()) {
        val (key, label, spec) = tier
        val chapter = "$woodpecker/$key"
        chapters.add(Chapter(chapter, woodpecker, "Conjunto $label (${spec.first} exercícios)", i + 1, "Conjunto fixo para ciclos de repetição.", spec.third))
        val picked = pick(spec.first, spec.second, spec.first / 6) { "mateIn1" !in it.themes }
        // Interleave themes so consecutive exercises are not all alike, keeping rising difficulty by blocks.
        picked.chunked(30).flatMap { block -> block.sortedBy { it.id } }
            .forEachIndexed { n, p -> exercises.add(exercise(p, woodpecker, chapter, n, concepts(p))) }
    }

    val motifs = "motifs"
    val motifList = listOf(
        "hanging-piece", "fork", "pin", "skewer", "discovered-attack", "double-check", "deflection", "attraction",
        "remove-defender", "intermezzo", "trapped-piece", "clearance", "interference", "xray", "back-rank",
        "mate-patterns", "sacrifice", "quiet-move", "zwischenzug-defense", "king-attack",
    )
    val names = CONCEPTS.associateBy { it.id }
    motifList.forEachIndexed { i, concept ->
        val chapter = "$motifs/$concept"
        chapters.add(Chapter(chapter, motifs, names.getValue(concept).name, i + 1, names.getValue(concept).summary, 1200))
        val available = pool.count { concept in concepts(it) && it.id !in used }
        val picked = pick(minOf(60, available), 800..1850, 1000) { concept in concepts(it) }
        picked.forEachIndexed { n, p -> exercises.add(exercise(p, motifs, chapter, n, listOf(concept) + (concepts(p) - concept))) }
    }

    val calc = "calculation-lines"
    chapters.add(Chapter("$calc/long", calc, "Variantes longas", 1, "Quatro ou mais lances seus em sequência.", 1400))
    pick(200, 1000..1850, 60) { "veryLong" in it.themes || "long" in it.themes }
        .forEachIndexed { n, p -> exercises.add(exercise(p, calc, "$calc/long", n, listOf("calculation") + (concepts(p) - "calculation"))) }

    val endings = "endgame-tactics"
    listOf(
        "pawnEndgame" to "pawn-endgame", "rookEndgame" to "rook-endgame", "bishopEndgame" to "minor-endgame",
        "knightEndgame" to "minor-endgame", "queenEndgame" to "queen-endgame", "zugzwang" to "zugzwang",
    ).forEachIndexed { i, (theme, concept) ->
        val chapter = "$endings/$theme"
        val title = mapOf(
            "pawnEndgame" to "Peões", "rookEndgame" to "Torres", "bishopEndgame" to "Bispos",
            "knightEndgame" to "Cavalos", "queenEndgame" to "Damas", "zugzwang" to "Zugzwang",
        ).getValue(theme)
        chapters.add(Chapter(chapter, endings, title, i + 1, "Finais práticos de partidas reais.", 1300))
        pick(60, 850..1850, 1000) { theme in it.themes }
            .forEachIndexed { n, p -> exercises.add(exercise(p, endings, chapter, n, listOf(concept) + (concepts(p) - concept))) }
    }

    val license = "Base de puzzles do Lichess, CC0 1.0 (https://database.lichess.org/#puzzles)."
    return ContentPack(
        id = "tactics", version = 1,
        authors = listOf(Author("lichess", "Comunidade Lichess")),
        books = listOf(
            Book(
                woodpecker, "Ciclos Woodpecker — conjuntos abertos", listOf("lichess"), Category.TACTICS, Provenance.CC0,
                "Treino em ciclos segundo o método descrito por Axel Smith e Hans Tikkanen: um conjunto fixo é resolvido repetidas vezes, cada ciclo buscando mais precisão em menos tempo. Os exercícios NÃO são os do livro: são 1.128 puzzles do Lichess, na mesma proporção de níveis. Importe seus exercícios do livro em PGN para treiná-los aqui.",
                "Método: A. Smith e H. Tikkanen, The Woodpecker Method, Quality Chess, 2018. Exercícios: database.lichess.org.",
                license, order = 1,
            ),
            Book(motifs, "Padrões táticos", listOf("lichess"), Category.TACTICS, Provenance.CC0, "Exercícios agrupados por motivo, usados para corrigir deficiências específicas.", "database.lichess.org", license, order = 4),
            Book(calc, "Cálculo de variantes", listOf("lichess"), Category.CALCULATION, Provenance.CC0, "Sequências longas para treinar cálculo e visualização.", "database.lichess.org", license, order = 5),
            Book(endings, "Finais na prática", listOf("lichess"), Category.ENDGAMES, Provenance.CC0, "Decisões de final extraídas de partidas reais.", "database.lichess.org", license, order = 6),
        ),
        chapters = chapters, exercises = exercises,
    )
}
