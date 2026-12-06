package br.com.jochess.pipeline

import br.com.jochess.core.*
import br.com.jochess.library.*
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val BOOK = "morphy"

/** Runs [work] over [items] with one engine per worker. */
suspend fun <A, B> withEngines(path: String, items: List<A>, work: suspend (Engine, A) -> B): List<B> = coroutineScope {
    val workers = Runtime.getRuntime().availableProcessors().coerceAtMost(8)
    val results = arrayOfNulls<Any>(items.size)
    val next = AtomicInteger()
    (0 until workers).map {
        async(Dispatchers.IO) {
            UciProcessEngine(listOf(path), hashMb = 64).use { engine ->
                while (true) {
                    val i = next.getAndIncrement()
                    if (i >= items.size) break
                    results[i] = work(engine, items[i])
                }
            }
        }
    }.awaitAll()
    @Suppress("UNCHECKED_CAST")
    results.map { it as B }
}

private data class Candidate(val moment: KeyMoment, val weight: Double)

private fun pawns(score: Score, side: Color) = score.display(side)

private suspend fun moments(engine: Engine, game: PgnGame, hero: Color): List<KeyMoment> {
    val line = game.mainLine()
    val found = ArrayList<Candidate>()
    for ((ply, node) in line.withIndex()) {
        val before = node.parent!!.positionAfter
        if (before.sideToMove != hero || ply < 8 || before.legalMoves().size < 3) continue
        val previous = node.parent!!
        // Obvious recaptures teach nothing as predictions.
        if (previous.move != null && node.move!!.to == previous.move!!.to && previous.parent!!.positionAfter.isCapture(previous.move!!)) continue
        val analysis = engine.analyse(before, SearchLimit(depth = 13), multiPv = 3)
        val best = analysis.best ?: continue
        val played = node.move!!
        val playedScore = analysis.lines.firstOrNull { it.pv.firstOrNull() == played.uci }?.score
            ?: -engine.analyse(node.positionAfter, SearchLimit(depth = 12)).score
        val bestP = best.score.winProbability()
        val playedP = playedScore.winProbability()
        val second = analysis.lines.getOrNull(1)?.score?.winProbability() ?: 0.0
        val insights = MoveInsight.describe(before, played)
        val sacrifice = insights.any { it.concept == "sacrifice" }
        val critical = bestP - playedP < 0.04 && bestP - second >= 0.12
        val mistake = bestP - playedP >= 0.15
        val weight = when {
            sacrifice && bestP - playedP < 0.12 -> 3.0 + playedP
            critical -> 2.0 + (bestP - second)
            mistake -> 1.0 + (bestP - playedP)
            insights.any { it.concept in setOf("development", "king-attack", "initiative", "center", "open-files") } && bestP - playedP < 0.05 -> 0.5
            else -> continue
        }
        val san = San.toPortuguese(node.san)
        val text = StringBuilder()
        text.append(MoveInsight.summary(before, played))
        val bestMove = analysis.bestMove
        val alternatives = analysis.lines.joinToString("\n") { l ->
            "${pawns(l.score, hero)}: ${San.toPortuguese(San.numberedLine(before, l.pv.take(6)))}"
        }
        when {
            mistake && bestMove != null -> text.append(
                "\n\nO Stockfish considera $san inferior: preferia ${San.toPortuguese(San.format(before, bestMove))}. ${MoveInsight.summary(before, bestMove)}",
            )
            critical -> text.append("\n\nEra o momento crítico: as outras opções analisadas eram claramente piores.")
            bestMove != null && bestMove != played -> text.append(
                "\n\nOutra boa opção segundo o Stockfish: ${San.toPortuguese(San.format(before, bestMove))}.",
            )
        }
        val question = when {
            sacrifice -> "Há material em jogo e iniciativa disponível. Qual é o seu plano? Escolha o lance."
            critical -> "Posição crítica: só um caminho é realmente bom. Avalie antes de jogar."
            mistake -> "Momento de reflexão. O que você jogaria aqui?"
            else -> "Como melhorar a posição? Declare o plano e jogue."
        }
        val alsoGood = analysis.lines.filter { bestP - it.score.winProbability() < 0.04 }
            .mapNotNull { it.pv.firstOrNull() }.filter { it != played.uci }
        found.add(Candidate(KeyMoment(ply, question, text.toString(), insights.map { it.concept }.distinct(), alternatives, alsoGood), weight))
    }
    val chosen = ArrayList<KeyMoment>()
    for (c in found.sortedByDescending { it.weight }) {
        if (chosen.size == 5) break
        if (chosen.none { kotlin.math.abs(it.ply - c.moment.ply) < 4 }) chosen.add(c.moment)
    }
    return chosen.sortedBy { it.ply }
}

private data class Note(val title: String, val context: String, val plans: String)

private fun note(game: PgnGame): Note? {
    val w = game.header("White")
    val b = game.header("Black")
    val sans = game.mainLine().map { it.san }
    return when {
        w.startsWith("Morphy") && sans.lastOrNull() == "Rd8#" && sans.size == 33 -> Note(
            "A partida da Ópera",
            "Jogada em Paris, em 1858, num camarote da Ópera, contra o Duque de Brunswick e o Conde Isouard em consulta. É provavelmente a partida mais usada no mundo para ensinar desenvolvimento.",
            "Desenvolver cada peça uma vez, abrir linhas enquanto o adversário perde tempo, trazer a última torre e decidir contra o rei que ficou no centro.",
        )
        b.startsWith("Morphy") && w.startsWith("Paulsen") && "Qxf3" in sans -> Note(
            "Paulsen × Morphy, 1857: o sacrifício de dama",
            "Do Primeiro Congresso Americano de Xadrez, em Nova York, 1857, vencido por Morphy.",
            "Aproveitar o atraso de desenvolvimento das brancas na ala da dama e abrir a posição do rei, mesmo ao preço da dama.",
        )
        else -> null
    }
}

suspend fun morphyPack(file: File, stockfish: String): ContentPack {
    val parsed = Pgn.parse(file.readText(Charsets.ISO_8859_1))
    parsed.errors.forEach { println("PGN ignorado: $it") }
    val unique = parsed.games.filter { g ->
        (g.header("White").startsWith("Morphy, Paul") || g.header("Black").startsWith("Morphy, Paul")) && g.mainLine().size >= 20
    }.distinctBy { g -> g.mainLine().joinToString { it.san } }
    println("partidas: ${unique.size}")
    fun year(g: PgnGame) = g.header("Date").take(4).toIntOrNull() ?: 0
    val ordered = unique.sortedWith(compareBy({ year(it) }, { it.header("White") }, { it.header("Black") }))
    fun chapterOf(g: PgnGame) = when {
        year(g) in 1..1856 -> "early"
        year(g) == 1857 -> "1857"
        year(g) == 1858 -> "1858"
        else -> "later"
    }
    val chapters = listOf(
        Chapter("$BOOK/early", BOOK, "Juventude em Nova Orleans (até 1856)", 1, level = 1000),
        Chapter("$BOOK/1857", BOOK, "Nova York e o Congresso Americano (1857)", 2, level = 1150),
        Chapter("$BOOK/1858", BOOK, "A viagem à Europa (1858)", 3, level = 1250),
        Chapter("$BOOK/later", BOOK, "Últimos anos (1859 em diante)", 4, level = 1300),
    )
    val done = AtomicInteger()
    val games = withEngines(stockfish, ordered.withIndex().toList()) { engine, (index, g) ->
        val white = g.header("White").trim()
        val black = g.header("Black").trim()
        val hero = if (white.startsWith("Morphy, Paul")) Color.WHITE else Color.BLACK
        val keys = moments(engine, g, hero)
        done.incrementAndGet().also { if (it % 25 == 0) println("  $it analisadas") }
        val y = year(g)
        val sans = g.mainLine().map { it.san }
        val note = note(g)
        val concepts = (keys.flatMap { it.concepts }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(6).map { it.key } + "classics").distinct()
        fun short(n: String) = n.substringBefore(',')
        val moveCount = (sans.size + 1) / 2
        val context = note?.context ?: buildString {
            append("$white contra $black")
            if (g.header("Site").isNotEmpty() && g.header("Site") != "?") append(", ${g.header("Site")}")
            if (y > 0) append(", $y")
            append(". Resultado ${g.result}, em $moveCount lances. Morphy conduz as ${if (hero == Color.WHITE) "brancas" else "pretas"}.")
            if (white.contains("NN") || black.contains("NN")) append(" O adversário não foi registrado.")
        }
        // The id depends on the moves, so it survives re-imports and re-ordering.
        val id = "$BOOK/" + java.security.MessageDigest.getInstance("SHA-1").digest(sans.joinToString(" ").toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        ClassicGame(
            id = id, bookId = BOOK, chapterId = "$BOOK/${chapterOf(g)}", white = white, black = black,
            event = g.header("Event"), year = y, result = g.result,
            pgn = Pgn.write(
                mapOf("Event" to g.header("Event"), "Site" to g.header("Site"), "Date" to g.header("Date"), "White" to white, "Black" to black, "Result" to g.result, "ECO" to g.header("ECO")),
                sans, g.result, g.startPosition,
            ),
            title = note?.title ?: "${short(white)} × ${short(black)}" + if (y > 0) ", $y" else "",
            context = context, hero = if (hero == Color.WHITE) "w" else "b", moments = keys, concepts = concepts,
            plans = note?.plans ?: "", difficulty = if (moveCount <= 30) 1100 else 1300,
            order = if (note != null) -1000 + index else index, opening = g.header("ECO"),
        )
    }
    require(games.map { it.id }.distinct().size == games.size)
    return ContentPack(
        id = "morphy", version = 1,
        authors = listOf(Author("morphy", "Paul Morphy", "Nova Orleans, 1837–1884. Considerado o melhor jogador do mundo em 1858–1859.")),
        books = listOf(
            Book(
                BOOK, "Paul Morphy — Partidas clássicas", listOf("morphy"), Category.CLASSICS, Provenance.PUBLIC_DOMAIN,
                "Partidas históricas para estudo ativo. As perguntas e explicações são geradas pelo aplicativo (regras de análise + Stockfish 19); não são comentários históricos.",
                "Lances: coleção PGN de Paul Morphy obtida em pgnmentor.com.", "Registros de partidas históricas (século XIX).", order = 0,
            ),
        ),
        chapters = chapters, games = games,
    )
}

/** Quiet positions from classic games where the student judges who stands better. */
suspend fun evaluationPack(file: File, stockfish: String): ContentPack {
    val book = "evaluation"
    val games = Pgn.parse(file.readText(Charsets.ISO_8859_1)).games
    val positions = games.flatMapIndexed { i, g ->
        g.mainLine().filterIndexed { ply, _ -> ply >= 15 && (ply + i) % 9 == 0 }
            .map { it.positionAfter to "${g.header("White").substringBefore(',')} × ${g.header("Black").substringBefore(',')}, ${g.header("Date").take(4)}, após o lance ${(it.positionAfter.fullmoveNumber)}" }
    }.distinctBy { it.first.key() }.filter { !it.first.isCheck() && it.first.legalMoves().isNotEmpty() }
    println("posições candidatas: ${positions.size}")
    val rated = withEngines(stockfish, positions) { engine, (pos, source) ->
        val shallow = engine.analyse(pos, SearchLimit(depth = 8))
        val deep = engine.analyse(pos, SearchLimit(depth = 15))
        val best = deep.bestMove ?: return@withEngines null
        // Skip positions with pending tactics: they test calculation rather than judgement.
        if (pos.isCapture(best) || deep.score.mateIn != null) return@withEngines null
        val white = (deep.score.centipawns ?: 0) * if (pos.sideToMove == Color.WHITE) 1 else -1
        val early = (shallow.score.centipawns ?: 0) * if (pos.sideToMove == Color.WHITE) 1 else -1
        // Clear bands only; boundaries are ambiguous and would be unfair.
        val index = when {
            white <= -250 -> 0
            white in -180..-80 -> 1
            white in -35..35 -> 2
            white in 80..180 -> 3
            white >= 250 -> 4
            else -> return@withEngines null
        }
        if (kotlin.math.abs(white - early) > 150) return@withEngines null
        Triple(pos, index, Triple(source, white, deep.best!!.pv.take(6)))
    }.filterNotNull()
    val perBand = rated.groupBy { it.second }.mapValues { it.value.take(50) }
    val chapters = listOf(Chapter("$book/judge", book, "Quem está melhor?", 1, "Julgue a posição antes de calcular lances.", 1200))
    var n = 0
    val exercises = perBand.values.flatten().sortedBy { it.first.toFen().hashCode() }.map { (pos, index, info) ->
        val (source, cp, pv) = info
        val features = PositionFeatures.describe(pos).joinToString(" ")
        val score = String.format(java.util.Locale.US, "%+.1f", cp / 100.0)
        Exercise(
            id = "$book/" + java.security.MessageDigest.getInstance("SHA-1").digest(pos.key().toByteArray()).take(6).joinToString("") { "%02x".format(it) },
            bookId = book, chapterId = "$book/judge", type = ExerciseType.EVALUATION, fen = pos.toFen(), answerIndex = index,
            prompt = "Avalie a posição: quem está melhor?",
            explanation = "Stockfish 19: $score (positivo favorece as brancas). $features Continuação principal: ${San.toPortuguese(San.numberedLine(pos, pv))}.",
            difficulty = if (index == 0 || index == 4) 1100 else 1350, concepts = listOf("evaluation"), order = n++,
            source = "Posição de $source",
        )
    }
    return ContentPack(
        id = "evaluation", version = 1,
        books = listOf(
            Book(book, "Avaliação de posições", listOf("jochess"), Category.EVALUATION, Provenance.APP_ORIGINAL, "Posições de partidas clássicas julgadas com Stockfish; a justificativa lista fatos objetivos da posição.", "Posições de partidas de Paul Morphy; avaliação Stockfish 19.", "GPL-3.0", order = 7),
        ),
        chapters = chapters, exercises = exercises,
    )
}
