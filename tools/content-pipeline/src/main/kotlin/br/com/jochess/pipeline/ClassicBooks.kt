package br.com.jochess.pipeline

import br.com.jochess.core.*
import br.com.jochess.library.*
import java.io.File

/** Public domain books from Project Gutenberg: Edward Lasker's Chess Strategy and Capablanca's annotated games. */

private fun gutenbergBody(file: File): List<String> {
    val lines = file.readText().replace("\r", "").split('\n')
    val start = lines.indexOfFirst { it.startsWith("*** START OF THE PROJECT GUTENBERG") }
    val end = lines.indexOfFirst { it.startsWith("*** END OF THE PROJECT GUTENBERG") }
    require(start >= 0 && end > start)
    return lines.subList(start + 1, end)
}

private fun isDiagramLine(l: String) = l.contains('|') || l.trim().startsWith("-----") || Regex("^\\s*A\\s+B\\s+C\\s+D").containsMatchIn(l) ||
    Regex("^\\s*Diag\\.?\\s+\\d+\\s*$").containsMatchIn(l)

private fun diagramFen(lines: List<String>): String? {
    val rows = HashMap<Int, String>()
    for (l in lines) {
        val m = Regex("^\\s*([1-8])\\s*\\|(.*)$").find(l) ?: continue
        val cells = m.groupValues[2].split('|')
        val sb = StringBuilder()
        var empty = 0
        for (i in 0 until 8) {
            val c = cells.getOrElse(i) { "" }.trim()
            val piece = Regex("^([#^])\\s*(Kt|[PBRQK])$").find(c)
            if (piece == null) {
                if (c.isNotEmpty() && c != ".") return null
                empty++
            } else {
                if (empty > 0) sb.append(empty)
                empty = 0
                val letter = if (piece.groupValues[2] == "Kt") "n" else piece.groupValues[2].lowercase()
                sb.append(if (piece.groupValues[1] == "^") letter.uppercase() else letter)
            }
        }
        if (empty > 0) sb.append(empty)
        rows[m.groupValues[1].toInt()] = sb.toString()
    }
    if (rows.size != 8) return null
    val fen = (8 downTo 1).joinToString("/") { rows.getValue(it) } + " w - - 0 1"
    if (Position.parseFen(fen) == null) return null
    return fen.substringBefore(' ')
}

/** Reflows hard wrapped text, keeping printed scores and turning ASCII boards into [[fen:…]] markers. */
private fun prose(lines: List<String>): List<String> {
    val out = ArrayList<String>()
    var i = 0
    val block = ArrayList<String>()
    fun flush() {
        if (block.isEmpty()) return
        val score = block.all { it.startsWith("     ") }
        val text = if (score) block.joinToString("\n") { it.trim().replace(Regex("\\s{2,}"), "   ") }
        else block.joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ")
        val clean = text.replace(Regex("\\{\\d+}\\s*"), "").replace("_", "").replace("[Illustration]", "").trim()
        if (clean.isNotEmpty() && !clean.all { it == '*' || it == ' ' || it == '-' }) out.add(clean)
        block.clear()
    }
    while (i < lines.size) {
        val l = lines[i]
        if (isDiagramLine(l)) {
            flush()
            val diagram = ArrayList<String>()
            while (i < lines.size && (isDiagramLine(lines[i]) || (lines[i].isBlank() && i + 1 < lines.size && isDiagramLine(lines[i + 1])))) diagram.add(lines[i++])
            diagramFen(diagram)?.let { out.add("[[fen:$it]]") }
            continue
        }
        if (l.isBlank()) flush() else block.add(l)
        i++
    }
    flush()
    return out
}

private class BookPart(val book: String, val chapter: String, val title: String, val from: Int, val to: Int, val concepts: String)

private fun sectionsOf(part: BookPart, body: List<String>, reference: String): List<Section> {
    val blocks = prose(body.subList(part.from, part.to))
    val chunks = ArrayList<StringBuilder>()
    for (b in blocks) {
        if (chunks.isEmpty() || (chunks.last().length > 3800 && !b.startsWith("[[") && !b.contains('\n'))) chunks.add(StringBuilder())
        chunks.last().append(b).append("\n\n")
    }
    return chunks.mapIndexed { i, c ->
        Section(
            "${part.chapter}/s${i + 1}", part.chapter, if (chunks.size == 1) part.title else "${part.title} (${i + 1}/${chunks.size})",
            i + 1, c.toString().trim(), part.concepts.split(' '), reference,
        )
    }
}

private class BookGame(
    val id: String, val title: String, val white: String, val black: String, val event: String, val year: Int,
    val opening: String, val moves: List<Move>, val notes: Map<Int, String>, val text: String, val result: String,
    /** Last ply of each stretch of moves -> the "▶" line that shows it in the text. */
    val chunks: Map<Int, String> = emptyMap(),
) {
    fun withOpening(name: String) = BookGame(id, title, white, black, event, year, name, moves, notes, text, result, chunks)
    fun withResult(r: String) = BookGame(id, title, white, black, event, year, opening, moves, notes, text, r, chunks)
}

/** Results the books give only in prose, or that the transcription got wrong (checked against each game's text). */
private val RESULTS = mapOf(
    "capablanca-games/g3" to "1-0", "capablanca-games/g6" to "1-0", "capablanca-games/g14" to "0-1",
    "lasker-games/g2" to "0-1", "lasker-games/g9" to "0-1", "lasker-games/g16" to "1-0", "lasker-games/g19" to "0-1",
    "lasker-games/g23" to "0-1", "lasker-games/g34" to "1/2-1/2", "lasker-games/g38" to "0-1", "lasker-games/g48" to "1-0",
)

private fun BookGame.checked() = RESULTS[id]?.let { withResult(it) } ?: this

/**
 * Moments reviewed one by one and left out because the author's note criticizes the move that was played
 * (the student would be asked to "find" a move the book calls a mistake) or does not explain it.
 * Format: game id, ply, reason.
 */
private val EXCLUDED: Set<Pair<String, Int>> by lazy {
    val f = File("tools/content-pipeline/moments-excluded.txt")
    if (!f.exists()) emptySet() else f.readLines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
        .map { it.split(Regex("\\s+")).let { (id, ply) -> id to ply.toInt() } }.toSet()
}

/** When a note opens with the move it is about ("22... Txc3!!"), the question is asked at that move. */
private fun labelledPly(note: String, from: Int, to: Int, sans: List<String>): Int? {
    val m = Regex("^(\\d+)(\\.\\.\\.|\\.)\\s*([^\\s,;:()]+)").find(note) ?: return null
    val ply = (m.groupValues[1].toInt() - 1) * 2 + if (m.groupValues[2] == "...") 1 else 0
    if (ply !in from..to || ply >= sans.size) return null
    fun bare(x: String) = x.trimEnd('!', '?', '+', '#', '.')
    return ply.takeIf { bare(m.groupValues[3]) == bare(San.toPortuguese(sans[ply])) }
}

private fun scoreLines(lines: List<String>): List<ScoreLine> {
    val out = ArrayList<ScoreLine>()
    var inNote = 0
    for ((i, raw) in lines.withIndex()) {
        // Footnotes quote other games.
        if (raw.contains("[Footnote")) inNote++
        if (inNote > 0) {
            if (raw.trimEnd().endsWith("]")) inNote--
            continue
        }
        if (isDiagramLine(raw) || !raw.startsWith("     ")) continue
        val numbered = Regex("^\\s*(\\d{1,3})\\s*\\.(?!\\d)\\s*((?:\\.\\s*){2,}|…)?(.*)$").find(raw)
        if (numbered != null) {
            val rest = numbered.groupValues[3].replace(Regex("\\s+"), "").replace('X', 'x').replace("×", "x").replace("KT", "Kt")
            if (rest.isNotEmpty() && !rest.startsWith("Resign", true) && !rest.startsWith("Drawn", true)) out.add(ScoreLine(numbered.groupValues[1].toInt(), numbered.groupValues[2].isNotEmpty(), rest, i))
        } else if (raw.startsWith("          ")) {
            val rest = raw.replace(Regex("\\s+"), "").replace('X', 'x').replace("×", "x").replace("KT", "Kt")
            if (rest.length in 2..24) out.add(ScoreLine(0, false, rest, i))
        }
    }
    return out
}

/**
 * The commented game as the student reads it: the moves in algebraic notation, a board after every
 * stretch of play and the author's comments. The printed descriptive notation never reaches the screen.
 */
private fun annotatedText(moves: List<Move>, segments: List<Pair<Int, List<String>>>, opening: String, event: String, complete: Boolean, chunks: MutableMap<Int, String>): String {
    val out = ArrayList<String>()
    out.add("Cada trecho traz os lances em notação algébrica (C = cavalo, B = bispo, T = torre, D = dama, R = rei) e o tabuleiro logo abaixo, com o último lance marcado. Os comentários do autor foram traduzidos e adaptados para o português.")
    if (opening.isNotBlank() || event.isNotBlank()) out.add(listOf(opening, event).filter { it.isNotBlank() }.joinToString(" · "))
    var position = Position.start()
    var from = 0
    for ((index, segment) in segments.withIndex()) {
        val (plies, blocks) = segment
        val last = index == segments.lastIndex
        if (plies <= from && blocks.isEmpty()) continue
        // Quiet stretches are merged so that a board does not follow every pair of moves.
        if (blocks.isEmpty() && plies - from < 8 && !last) continue
        val chunk = moves.subList(from, minOf(plies, moves.size))
        if (chunk.isNotEmpty()) {
            val start = position
            val ucis = chunk.map { it.uci }
            val line = "▶ " + San.toPortuguese(San.numberedLine(start, ucis))
            out.add(line)
            chunks[from + chunk.size - 1] = line
            for (m in chunk) position = position.play(m)
            if (blocks.none { it.startsWith("[[fen:") }) out.add("[[fen:${position.toFen().substringBefore(' ')}@${chunk.last().uci}]]")
        }
        val game = ArrayList<Position>().apply { var q = Position.start(); add(q); for (m in moves) { q = q.play(m); add(q) } }
        val beforeLast = if (chunk.isNotEmpty()) game[minOf(plies, moves.size) - 1] else null
        var quoted: Position? = null
        for (b in blocks) {
            if (b.startsWith("[[")) { out.add(b); continue }
            val r = Notation.rewrite(b, Notation.Context(listOfNotNull(quoted, position, beforeLast), game))
            NOTATION_FAILURES.addAll(r.failed)
            if (r.last != null) quoted = r.last
            out.add(r.text)
        }
        from = minOf(plies, moves.size)
    }
    if (!complete) out.add("O restante da partida não pôde ser transcrito do livro com segurança e foi omitido.")
    return out.joinToString("\n\n")
}

private fun bookGame(id: String, number: String, lines: List<String>): BookGame? {
    val players = lines.firstNotNullOfOrNull { Regex("White:\\s*(.+?)\\.?\\s{1,}Black:\\s*(.+?)\\.?\\s*$").find(it) }
    if (players == null) {
        println("  partida $number: jogadores não encontrados")
        return null
    }
    val white = players.groupValues[1].trim()
    val black = players.groupValues[2].trim()
    val playersAt = lines.indexOfFirst { it.contains("White:") }
    val firstMove = lines.indexOfFirst { Regex("^\\s{5,}1\\s*\\.").containsMatchIn(it) }
    if (firstMove < 0) return null
    val header = lines.subList(0, firstMove).map { it.trim() }.filter { it.isNotEmpty() && !it.contains("White:") }
    val event = header.firstOrNull { it.startsWith("(") }?.trim('(', ')') ?: ""
    val opening = (lines.subList(playersAt + 1, firstMove).firstOrNull { it.isNotBlank() }?.trim() ?: header.firstOrNull { !it.startsWith("(") } ?: "")
        .substringBefore('(').trim().trimEnd('.')
    val body = lines.subList(firstMove, lines.size)
    val score = scoreLines(body)
    val read = readScore(score)
    if (!read.complete && read.moves.size < 30) {
        println("  partida $number ($white × $black): parou em ${read.moves.size} meios-lances em '${read.stuck}'")
        return null
    }
    if (!read.complete) println("  partida $number: transcrita até ${read.moves.size} meios-lances ('${read.stuck}')")
    val gameLine = ArrayList<Position>().apply { var q = Position.start(); add(q); for (m in read.moves) { q = q.play(m); add(q) } }
    // Commentary printed after a score line belongs to the last move of that line.
    val notes = LinkedHashMap<Int, String>()
    val marks = read.after.entries.map { score[it.key].index to it.value }.sortedBy { it.first }
    for ((k, mark) in marks.withIndex()) {
        val (at, plies) = mark
        val end = if (k + 1 < marks.size) marks[k + 1].first else body.size
        val between = body.subList(at + 1, end).filter { !(it.startsWith("     ") && !isDiagramLine(it)) }
        val raw = prose(between).filter { !it.startsWith("[[") }.joinToString("\n\n")
        val text = if (plies in 1..gameLine.lastIndex) Notation.rewrite(raw, Notation.Context(listOf(gameLine[plies], gameLine[plies - 1]), gameLine)).text else raw
        if (text.length > 60 && plies > 0) notes[plies - 1] = text
    }
    val last = lines.takeLast(40).joinToString(" ")
    val result = when {
        !read.complete -> "*"
        Regex("(?i)drawn|draw\\b").containsMatchIn(lines.takeLast(6).joinToString(" ")) -> "1/2-1/2"
        Regex("(?i)resigns|mate").containsMatchIn(last) -> if (read.moves.size % 2 == 1) "1-0" else "0-1"
        else -> "*"
    }
    val year = Regex("1[89]\\d\\d").find("$event $opening ${header.joinToString(" ")}")?.value?.toInt() ?: 0
    val segments = marks.mapIndexed { k, (at, plies) ->
        val end = if (k + 1 < marks.size) marks[k + 1].first else body.size
        plies to prose(body.subList(at + 1, end).filter { !(it.startsWith("     ") && !isDiagramLine(it)) })
    }
    val chunks = HashMap<Int, String>()
    val text = annotatedText(read.moves, segments, opening, event, read.complete, chunks)
    return BookGame(id, "$white × $black", white, black, event, year, opening, read.moves, notes, text, result, chunks)
}

private fun sansOf(moves: List<Move>): List<String> {
    var p = Position.start()
    return moves.map { m -> San.format(p, m).also { p = p.play(m) } }
}

private suspend fun toClassic(engine: Engine, g: BookGame, book: String, chapter: String, author: String, hero: Color, order: Int, concept: String, sectionId: String): ClassicGame {
    val translated = ptText(sectionId)?.let { notesByLine(it) }
    val sans = sansOf(g.moves)
    val notesAt: Map<Int, String> = if (translated == null) g.notes else HashMap<Int, String>().apply {
        val ends = g.chunks.keys.sorted()
        for ((k, end) in ends.withIndex()) {
            val note = translated[g.chunks.getValue(end)] ?: continue
            put(labelledPly(note, if (k == 0) 0 else ends[k - 1] + 1, end, sans) ?: end, note)
        }
    }
    var p = Position.start()
    val candidates = ArrayList<Pair<Int, KeyMoment>>()
    for ((ply, move) in g.moves.withIndex()) {
        val before = p
        p = p.play(move)
        val note = notesAt[ply] ?: continue
        if ((g.id to ply) in EXCLUDED) continue
        if (before.sideToMove != hero || ply < 8 || before.legalMoves().size < 3) continue
        val analysis = engine.analyse(before, SearchLimit(depth = 13), multiPv = 3)
        val best = analysis.best ?: continue
        val played = analysis.lines.firstOrNull { it.pv.firstOrNull() == move.uci }?.score ?: -engine.analyse(p, SearchLimit(depth = 12)).score
        val bestP = best.score.winProbability()
        // Only moves the engine also considers sound are asked.
        if (bestP - played.winProbability() > 0.08) continue
        val insights = MoveInsight.describe(before, move)
        val excerpt = if (note.length <= 1200) note else note.take(1200).substringBeforeLast(". ") + ". […]"
        val alternatives = analysis.lines.joinToString("\n") { "${it.score.display(hero)}: ${San.toPortuguese(San.numberedLine(before, it.pv.take(6)))}" }
        val alsoGood = analysis.lines.filter { bestP - it.score.winProbability() < 0.04 }.mapNotNull { it.pv.firstOrNull() }.filter { it != move.uci }
        candidates.add(
            note.length to KeyMoment(
                ply, "Qual é o seu plano aqui? Escolha o lance antes de ler o comentário.",
                if (translated != null) "Comentário de $author (tradução adaptada):\n\n$excerpt" else "Comentário de $author (original em inglês):\n\n$excerpt",
                (insights.map { it.concept } + concept).distinct(), alternatives, alsoGood,
            ),
        )
    }
    val chosen = ArrayList<KeyMoment>()
    for ((_, m) in candidates.sortedByDescending { it.first }) {
        if (chosen.size == 5) break
        if (chosen.none { kotlin.math.abs(it.ply - m.ply) < 4 }) chosen.add(m)
    }
    chosen.sortBy { it.ply }
    return ClassicGame(
        id = g.id, bookId = book, chapterId = chapter, white = g.white, black = g.black, event = g.event, year = g.year, result = g.result,
        pgn = Pgn.write(mapOf("Event" to g.event, "White" to g.white, "Black" to g.black, "Result" to g.result), sans, g.result),
        title = g.title,
        context = "${g.white} contra ${g.black}" + (if (g.event.isNotEmpty()) ", ${g.event}" else "") + ". " + (if (g.opening.isNotEmpty()) "${g.opening}. " else "") +
            "Os comentários dos momentos críticos são de $author" + (if (translated != null) ", em tradução adaptada" else ", em inglês") + "; as perguntas e as linhas do Stockfish são do aplicativo.",
        hero = if (hero == Color.WHITE) "w" else "b", moments = chosen, concepts = listOf(concept, "classics"),
        difficulty = 1300, order = order, opening = g.opening,
    )
}

/** The side the student plays: the winner (the side whose moves the book holds up), else the author's side. */
private fun heroOf(g: BookGame, preferred: String): Color = when {
    g.result == "1-0" -> Color.WHITE
    g.result == "0-1" -> Color.BLACK
    g.white.contains(preferred) && !g.black.contains(preferred) -> Color.WHITE
    g.black.contains(preferred) && !g.white.contains(preferred) -> Color.BLACK
    g.result == "0-1" -> Color.BLACK
    else -> Color.WHITE
}

private fun split(body: List<String>, header: Regex, from: Int): List<Pair<String, List<String>>> {
    val starts = (from until body.size).mapNotNull { i -> header.find(body[i])?.let { i to it.groupValues[1] } }
    return starts.mapIndexed { k, (i, n) -> n to body.subList(i + 1, if (k + 1 < starts.size) starts[k + 1].first else body.size) }
}

private fun gameSections(chapter: String, games: List<BookGame>, concept: String, reference: String) = games.mapIndexed { i, g ->
    localized(Section("$chapter/${g.id.substringAfterLast('/')}", chapter, g.title, i + 1, g.text, listOf(concept, "classics"), reference))
}

private const val EL_REF = "Edward Lasker, Chess Strategy, 2ª ed. (1915), trad. J. Du Mont. Project Gutenberg, eBook 5614."

suspend fun laskerPack(file: File, stockfish: String): ContentPack {
    val body = gutenbergBody(file)
    fun line(prefix: String, after: Int = 0): Int {
        val i = (after until body.size).firstOrNull { body[it].trim().startsWith(prefix) }
        return requireNotNull(i) { "marcador ausente: $prefix" }
    }
    val partOne = line("CHAPTER I", line("EDWARD LASKER."))
    val hints = line("CHAPTER II", partOne)
    val general = line("CHAPTER III", hints)
    val openingAt = line("CHAPTER IV", general)
    val pawnPlay = (openingAt until body.size).first { body[it].contains("PAWN PLAY") } - 4
    val centreGambit = line("I. CENTRE GAMBIT", pawnPlay)
    val endings = line("CHAPTER V", centreGambit)
    val pawnEndings = (endings until body.size).first { body[it].contains("PAWN ENDINGS") } - 1
    val masterEndings = line("END-GAMES FROM MASTER PLAY", pawnEndings)
    val middle = line("CHAPTER VI", masterEndings)
    val skeleton = (middle until body.size).first { body[it].startsWith("I have made the pawn skeleton") }
    val pieces = (skeleton until body.size).first { body[it].startsWith("Also with regard to man") }
    val pawnMoves = (pieces until body.size).first { body[it].startsWith("With every pawn move") }
    val lazard = (pawnMoves until body.size).first { body[it].trim().startsWith("FROM A GAME FR. LAZARD") }
    val partTwo = (lazard until body.size).first { body[it].trim() == "PART II" }

    val parts = listOf(
        BookPart("lasker-strategy", "lasker-strategy/hints", "Combinações elementares e cálculo", hints + 1, general, "tactics-basics calculation"),
        BookPart("lasker-strategy", "lasker-strategy/principles", "Princípios gerais: equilíbrio e mobilidade", general + 1, openingAt, "coordination planning"),
        BookPart("lasker-openings", "lasker-openings/development", "Desenvolvimento", openingAt + 1, pawnPlay, "opening-principles development"),
        BookPart("lasker-openings", "lasker-openings/systems", "Sistemas de abertura", centreGambit, endings, "opening-principles center"),
        BookPart("lasker-pawns", "lasker-pawns/opening", "Jogo de peões e centro na abertura", pawnPlay, centreGambit, "pawn-structure center"),
        BookPart("lasker-pawns", "lasker-pawns/skeleton", "A transformação do esqueleto de peões", skeleton, pieces, "pawn-structure planning"),
        BookPart("lasker-pawns", "lasker-pawns/weaknesses", "Fraquezas na posição de peões", pawnMoves, lazard, "pawn-structure king-attack"),
        BookPart("lasker-middlegame", "lasker-middlegame/general", "Observações gerais", middle + 1, skeleton, "planning"),
        BookPart("lasker-middlegame", "lasker-middlegame/pieces", "Manobras das peças", pieces, pawnMoves, "coordination planning"),
        BookPart("lasker-middlegame", "lasker-middlegame/files", "Colunas abertas e diagonais", lazard, partTwo, "open-files coordination"),
        BookPart("lasker-endgames", "lasker-endgames/pieces", "Finais com peças", endings + 1, pawnEndings, "basic-mates minor-endgame"),
        BookPart("lasker-endgames", "lasker-endgames/pawns", "Finais de peões e mistos", pawnEndings, masterEndings, "pawn-endgame passed-pawn"),
        BookPart("lasker-endgames", "lasker-endgames/masters", "Finais de partidas de mestres", masterEndings + 1, middle, "rook-endgame minor-endgame"),
    )
    val sections = parts.flatMap { sectionsOf(it, body, EL_REF) }.map { localized(it.copy(text = rewriteBookText(it.text))) }.toMutableList()

    val raw = split(body, Regex("^\\s*(?:GAME No\\.|GAME NO\\.)\\s*(\\d+a?)\\.?\\s*$"), partTwo)
    println("partidas no livro: ${raw.size}")
    val games = raw.mapNotNull { (n, lines) -> bookGame("lasker-games/g$n", n, lines)?.checked() }
    println("partidas transcritas: ${games.size}")
    val chapters = parts.groupBy { it.book }.flatMap { (book, list) -> list.mapIndexed { i, p -> Chapter(p.chapter, book, p.title, i + 1, level = 1100 + i * 100) } } +
        Chapter("lasker-games/moments", "lasker-games", "Estudo ativo das partidas", 1, level = 1200) +
        Chapter("lasker-games/text", "lasker-games", "Texto comentado completo", 2)
    val classics = withEngines(stockfish, games.withIndex().toList()) { engine, (i, g) ->
        toClassic(engine, g, "lasker-games", "lasker-games/moments", "Edward Lasker", heroOf(g, "Ed. Lasker"), i, "planning", "lasker-games/text/${g.id.substringAfterLast('/')}")
    }
    sections.addAll(gameSections("lasker-games/text", games, "planning", EL_REF))
    fun book(id: String, title: String, category: Category, description: String, order: Int) = Book(
        id, title, listOf("ed-lasker"), category, Provenance.PUBLIC_DOMAIN, "$description Tradução adaptada para o português, com lances em notação algébrica.", EL_REF, "Domínio público.", order,
    )
    return ContentPack(
        id = "lasker", version = 1,
        authors = listOf(Author("ed-lasker", "Edward Lasker", "Mestre e autor (1885–1981).")),
        books = listOf(
            book("lasker-strategy", "Chess Strategy — Fundamentos", Category.STRATEGY, "Cálculo elementar e os princípios que guiam qualquer lance.", 4),
            book("lasker-middlegame", "Chess Strategy — Meio-jogo", Category.MIDDLEGAME, "Como conduzir o meio-jogo: manobras, colunas e diagonais.", 5),
            book("lasker-pawns", "Chess Strategy — Estrutura de peões", Category.PAWN_STRUCTURE, "O centro, o esqueleto de peões e suas fraquezas.", 6),
            book("lasker-openings", "Chess Strategy — Aberturas", Category.OPENINGS, "Desenvolvimento e os sistemas de abertura explicados por ideias. Teoria de 1915.", 9),
            book("lasker-endgames", "Chess Strategy — Finais", Category.ENDGAMES, "Finais básicos e exemplos de partidas.", 10),
            book("lasker-games", "Chess Strategy — Partidas ilustrativas", Category.MIDDLEGAME, "Partidas de torneios comentadas, para prever os lances.", 11),
        ),
        chapters = chapters, sections = sections, games = classics,
    )
}

private const val CAP_REF = "J. R. Capablanca, Chess Fundamentals (1921), Parte II. Project Gutenberg, eBook 33870."

suspend fun capablancaGamesPack(file: File, stockfish: String): ContentPack {
    val body = gutenbergBody(file)
    val from = body.indexOfLast { it.trim() == "PART II" }
    require(from > 0)
    val raw = split(body, Regex("^GAME (\\d+\\..*)$"), from)
    println("partidas no livro: ${raw.size}")
    val games = raw.mapNotNull { (head, lines) ->
        val n = head.substringBefore('.')
        val name = head.substringAfter('.').trim().lowercase().split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        bookGame("capablanca-games/g$n", n, lines)?.let { it.withOpening(OpeningNames.pt(name)).checked() }
    }
    println("partidas transcritas: ${games.size}")
    val book = "capablanca-games"
    val classics = withEngines(stockfish, games.withIndex().toList()) { engine, (i, g) ->
        toClassic(engine, g, book, "$book/moments", "Capablanca", heroOf(g, "Capablanca"), i, "planning", "$book/text/${g.id.substringAfterLast('/')}")
    }
    return ContentPack(
        id = book, version = 1,
        books = listOf(
            Book(
                book, "Capablanca — Planos em partidas comentadas", listOf("capablanca"), Category.PLANNING, Provenance.PUBLIC_DOMAIN,
                "As partidas da segunda parte de Chess Fundamentals, com os comentários em que Capablanca explica os planos, traduzidos para o português.",
                CAP_REF, "Domínio público.", order = 12,
            ),
        ),
        chapters = listOf(Chapter("$book/moments", book, "Estudo ativo das partidas", 1, level = 1300), Chapter("$book/text", book, "Texto comentado completo", 2)),
        sections = gameSections("$book/text", games, "planning", CAP_REF), games = classics,
    )
}
