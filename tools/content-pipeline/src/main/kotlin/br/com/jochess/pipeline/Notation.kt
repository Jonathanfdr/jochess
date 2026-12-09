package br.com.jochess.pipeline

import br.com.jochess.core.*

/**
 * Rewrites the English descriptive notation inside book prose ("8...P x P; 9 B x B P, P - Q Kt 3")
 * as Portuguese algebraic notation ("8... dxc4 9. Bxc4 b6"). A run of moves is replayed on the
 * positions the text can refer to (the game, the last diagram, the last line quoted); only runs
 * that are legal from one of them are rewritten.
 */
object Notation {
    private const val W = "(?<![A-Za-z])"
    private const val PIECE = "(?:[KQ]\\s?(?:R|Kt|KT|B|N)?\\s?P|(?:[KQ]\\s?)?(?:Kt|KT|N|B|R)|P|Q|K)"
    private const val ORIGIN = "(?:\\s?\\((?:[KQ]?\\s?(?:R|Kt|B|N)?\\s?[1-8]|[KQ]\\s?(?:R|Kt|B)?)\\))?"
    private const val SQUARE = "(?:[KQ]\\s?(?:R|Kt|KT|B|N)?\\s?(?:[1-8]|sq)|(?:R|Kt|KT|B|N)\\s?[1-8])"
    private const val SUFFIX = "(?:\\s?(?:dis\\.?\\s?ch|dbl\\.?\\s?ch|ch\\b|mate\\b|e\\.\\s?p\\.|\\+|[!?]{1,2}))*"
    private const val MOVE =
        "(?:$PIECE$ORIGIN\\s?(?:-\\s?$SQUARE|[x×X]\\s?$PIECE$ORIGIN)(?:\\s?\\(?=?\\s?(?:Q|R|B|Kt|N)\\)?)?$SUFFIX" +
            "|Castles(?:\\s?\\([KQ]R?\\))?$SUFFIX|O\\s?-\\s?O(?:\\s?-\\s?O)?$SUFFIX)(?![A-Za-z0-9])"
    private const val NUMBER = "(?:(\\d{1,3})\\s?(?:\\.\\s?)?(\\.\\s?\\.\\s?\\.|…|\\.\\.|\\.{3})?\\s?)"
    private val TOKEN = Regex("$W$NUMBER?($MOVE)")
    private val RUN = Regex("$W$NUMBER?$MOVE(?:\\s*(?:,|;|:|\\band\\b|\\bthen\\b)?\\s*$NUMBER?$MOVE)*")

    data class Context(
        /** Positions the text may be talking about, most likely first. */
        val candidates: List<Position>,
        /** The game, when the text comments a game: move numbers point into it. */
        val game: List<Position> = emptyList(),
        /** End of the last numbered line: a numbered run normally continues it. */
        val mainline: Position? = null,
        /** Positions already reached by the lines quoted earlier in the same text. */
        val history: List<Position> = emptyList(),
    )

    private fun normalize(t: String) = t.replace(Regex("\\s+"), "").replace("KT", "Kt").replace('×', 'x').replace('X', 'x')
        .replace("(=", "(").replace(Regex("e\\.p\\."), "e.p.")

    private class Item(val number: Int?, val black: Boolean, val raw: String)

    private fun items(run: String): List<Item> = TOKEN.findAll(run).map {
        Item(it.groupValues[1].toIntOrNull(), it.groupValues[2].isNotEmpty(), normalize(it.groupValues[3]))
    }.toList()

    /** Moves read from [start], or null when the whole run is not legal there. */
    private fun replay(start: Position, list: List<Item>): List<Move>? {
        var p = start
        val origins = IntArray(64) { it }
        val out = ArrayList<Move>()
        for (item in list) {
            val parsed = readDescriptive(p, origins, item.raw).firstOrNull { it.length >= item.raw.length - 1 } ?: return null
            out.add(parsed.move)
            origins[parsed.move.to] = origins[parsed.move.from]
            p = p.play(parsed.move)
        }
        return out
    }

    private fun withSide(p: Position, black: Boolean, number: Int?): Position? {
        val placement = p.toFen().substringBefore(' ')
        val castling = p.toFen().split(' ').getOrNull(2) ?: "-"
        return Position.parseFen("$placement ${if (black) "b" else "w"} $castling - 0 ${number ?: p.fullmoveNumber}")
    }

    private fun starts(first: Item, context: Context): List<Position> {
        val out = ArrayList<Position>()
        val n = first.number
        if (n != null && context.game.isNotEmpty()) {
            val ply = (n - 1) * 2 + if (first.black) 1 else 0
            context.game.getOrNull(ply)?.let { out.add(it) }
            // "9 BxBP" may be either side's ninth move.
            if (!first.black) context.game.getOrNull(ply + 1)?.let { out.add(it) }
        }
        if (n != null) {
            // A numbered line continues the position whose move number and side match.
            for (c in context.history.asReversed()) if (c.fullmoveNumber == n && (c.sideToMove == Color.BLACK) == first.black) out.add(c)
            for (c in context.candidates) if (c.fullmoveNumber == n && (c.sideToMove == Color.BLACK) == first.black) out.add(c)
        }
        for (c in context.candidates) {
            if (first.black) withSide(c, true, n)?.let { out.add(it) }
            else if (n != null) {
                withSide(c, false, n)?.let { out.add(it) }
                withSide(c, true, n)?.let { out.add(it) }
            } else {
                out.add(c)
                withSide(c, c.sideToMove == Color.WHITE, null)?.let { out.add(it) }
            }
        }
        if (n == null) out.addAll(context.history.asReversed().take(12))
        return out
    }

    private fun written(start: Position, moves: List<Move>, numbered: Boolean): String {
        if (numbered) return San.toPortuguese(San.numberedLine(start, moves.map { it.uci }))
        var p = start
        return moves.joinToString(", ") { m -> San.toPortuguese(San.format(p, m)).also { p = p.play(m) } }
    }

    data class Result(val text: String, val last: Position?, val converted: Int, val failed: List<String>, val mainline: Position?, val visited: List<Position> = emptyList())

    /** Rewrites every run in [text]; [Result.last] is the position after the last rewritten run. */
    fun rewrite(input: String, context: Context): Result {
        val text = input.replace('\u00a0', ' ').replace('\u2009', ' ')
        var last: Position? = null
        var before: Position? = null
        var main = context.mainline
        val visited = ArrayList<Position>()
        var converted = 0
        val failed = ArrayList<String>()
        val out = RUN.replace(text) { match ->
            val run = match.value
            val list = items(run)
            if (list.isEmpty()) return@replace run
            val numbered = list.first().number != null
            val extra = (if (numbered) listOfNotNull(main, last, before) else listOfNotNull(last, before, main)).distinct()
            val ctx = context.copy(candidates = extra + context.candidates, history = context.history + visited)
            for (start in starts(list.first(), ctx)) {
                val moves = replay(start, list) ?: continue
                converted++
                before = moves.dropLast(1).fold(start) { p, m -> p.play(m) }
                last = moves.fold(start) { p, m -> p.play(m) }
                if (numbered) {
                    main = last
                    moves.fold(start) { p, m -> visited.add(p); p.play(m) }.also { visited.add(it) }
                }
                return@replace written(start, moves, numbered)
            }
            // A run that mixes lines ("P-K4, Kt-KB3 or B-B4") is tried move by move.
            if (list.size > 1) {
                val pieces = list.map { single ->
                    starts(single, ctx).firstNotNullOfOrNull { s -> replay(s, listOf(single))?.let { s to it } }
                }
                if (pieces.all { it != null }) {
                    converted++
                    return@replace pieces.filterNotNull().joinToString(", ") { (s, m) -> written(s, m, false) }
                }
            }
            failed.add(run)
            "⟪$run⟫"
        }
        return Result(out, last, converted, failed, main, visited)
    }

    private val PIECE_WORD = mapOf("P" to "peão", "Kt" to "cavalo", "N" to "cavalo", "B" to "bispo", "R" to "torre", "Q" to "dama", "K" to "rei")

    /**
     * Last resort for a run that is not legal in any known position: the move is described in words,
     * which the reader can follow without knowing the old notation.
     */
    fun words(run: String): String = items(run).joinToString(", ") { item ->
        val t = item.raw
        val number = item.number?.let { "$it${if (item.black) "..." else "."} " }.orEmpty()
        val text = when {
            t.startsWith("Castles") || t.startsWith("O-O") -> if (t.contains("QR") || t.startsWith("O-O-O")) "roque grande" else "roque"
            "x" in t -> {
                val (a, b) = t.split('x', limit = 2)
                "${pieceWord(a)} captura ${pieceWord(b)}"
            }
            "-" in t -> "${pieceWord(t.substringBefore('-'))} avança"
            else -> t
        }
        number + text + if (t.contains("ch") || t.contains("+")) " com xeque" else ""
    }

    private fun pieceWord(s: String): String {
        val clean = s.replace(Regex("\\(.*?\\)"), "").replace(Regex("ch|e\\.p\\.|[+!?]"), "")
        val wing = when {
            clean.startsWith("KR") || clean.startsWith("KKt") || clean.startsWith("KB") -> " do lado do rei"
            clean.startsWith("QR") || clean.startsWith("QKt") || clean.startsWith("QB") -> " do lado da dama"
            else -> ""
        }
        val last = Regex("(Kt|N|B|R|Q|K|P)$").find(clean)?.value ?: return "a peça"
        val name = PIECE_WORD.getValue(last)
        return if (last == "P") {
            val file = Regex("^(QR|QKt|QB|Q|K|KB|KKt|KR)P$").find(clean)?.groupValues?.get(1)
            val fileName = mapOf("QR" to "da torre da dama", "QKt" to "do cavalo da dama", "QB" to "do bispo da dama", "Q" to "da dama", "K" to "do rei", "KB" to "do bispo do rei", "KKt" to "do cavalo do rei", "KR" to "da torre do rei")[file]
            if (fileName != null) "o peão $fileName" else "o peão"
        } else {
            (if (name == "torre" || name == "dama") "a $name" else "o $name") + wing
        }
    }
}

/** Every run that could not be rewritten, for review. */
val NOTATION_FAILURES = ArrayList<String>()

fun capablancaFigures(): Map<String, String> = java.io.File("tools/content-pipeline/capablanca-diagrams.txt").readLines()
    .map { it.trim().split(' ') }.filter { it.size == 2 && it[1] != "-" }.associate { "${it[0]}.jpg" to it[1] }

/**
 * Book prose: diagrams become boards and quoted moves are rewritten against the last diagram, the line
 * quoted just before, or the initial position.
 */
fun rewriteBookText(text: String, figures: Map<String, String> = emptyMap()): String {
    var diagram: Position? = null
    var last: Position? = null
    var main: Position? = null
    val history = ArrayList<Position>()
    val out = ArrayList<String>()
    for (paragraph in text.split("\n\n")) {
        val image = Regex("^\\[\\[img:([^]]+)]]$").find(paragraph.trim())?.groupValues?.get(1)
        val fen = Regex("^\\[\\[fen:([^]@]+)").find(paragraph.trim())?.groupValues?.get(1)
        val placement = fen ?: image?.let { figures[it] }
        if (placement != null) {
            diagram = Position.parseFen("$placement w - - 0 1")
            last = null
            main = null
            history.clear()
            out.add(if (fen != null) paragraph else "[[fen:$placement]]")
            continue
        }
        if (paragraph.startsWith("[[") || paragraph.startsWith("▶ ")) {
            out.add(paragraph)
            continue
        }
        val result = Notation.rewrite(paragraph, Notation.Context(listOfNotNull(last, diagram, Position.start()), mainline = main ?: diagram, history = history.toList()))
        history.addAll(result.visited)
        NOTATION_FAILURES.addAll(result.failed)
        if (result.last != null) last = result.last
        main = result.mainline
        out.add(result.text)
    }
    return out.joinToString("\n\n")
}

private fun textFile(id: String) = java.io.File("tools/content-pipeline/texts/${id.replace('/', '_')}.txt")

/** The Portuguese text of a section, written for the app; null while it does not exist. */
fun ptText(id: String): String? = textFile(id).takeIf { it.exists() }?.readText()?.trim()

/** Applies the Portuguese text (and title, given as a first "# " line) and keeps the source for review. */
fun localized(s: br.com.jochess.library.Section): br.com.jochess.library.Section {
    java.io.File("build/texts-en/${s.id.replace('/', '_')}.txt").apply { parentFile.mkdirs() }.writeText("# ${s.title}\n\n${s.text}")
    val pt = ptText(s.id) ?: return s.also { MISSING_TEXTS.add(s.id) }
    val title = pt.lines().first().takeIf { it.startsWith("# ") }?.removePrefix("# ")?.trim()
    val body = if (title != null) pt.substringAfter('\n').trim() else pt
    return s.copy(title = title ?: s.title, text = body)
}

val MISSING_TEXTS = ArrayList<String>()

/** "▶ line" -> the commentary paragraphs that follow it, in a Portuguese game text. */
fun notesByLine(text: String): Map<String, String> {
    val out = HashMap<String, String>()
    var key: String? = null
    val body = ArrayList<String>()
    fun flush() { key?.let { k -> if (body.isNotEmpty()) out[k] = body.joinToString("\n\n") }; body.clear() }
    for (p in text.split("\n\n")) {
        when {
            p.startsWith("▶ ") -> { flush(); key = p.trim() }
            p.startsWith("[[") -> Unit
            else -> body.add(p.trim())
        }
    }
    flush()
    return out
}
