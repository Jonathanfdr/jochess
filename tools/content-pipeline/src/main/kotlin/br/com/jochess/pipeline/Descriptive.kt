package br.com.jochess.pipeline

import br.com.jochess.core.*

/** Resolves the English descriptive notation used by the older books ("P-K4", "KtxBPch", "Castles"). */
private val FILES = listOf("QR", "QKt", "QB", "Q", "K", "KB", "KKt", "KR")

private fun letter(t: PieceType) = when (t) {
    PieceType.KNIGHT -> "Kt"
    PieceType.BISHOP -> "B"
    PieceType.ROOK -> "R"
    PieceType.QUEEN -> "Q"
    PieceType.KING -> "K"
    PieceType.PAWN -> "P"
}

private val SUFFIX = Regex("^(?:disc?\\.?ch|dis\\.?|dbl\\.?ch|double\\.?ch|ch|\\+|mate|e\\.?p\\.?|!|\\?|\\.|,)*")

/** "R(R2)-K2": the bracket names the square the unit comes from. */
private val ORIGIN = Regex("^([KQ]?(?:Kt|B|R|Q|K)?P?)\\((QR|QKt|QB|Q|KB|KKt|KR|K|R|Kt|B)([1-8])\\)")

/** Names of the unit standing on [square], with a weight favouring the side it started on. */
private fun names(type: PieceType, square: Int, origin: Int): List<Pair<String, Int>> {
    val file = square % 8
    if (type == PieceType.PAWN) {
        val full = FILES[file] + "P"
        val out = mutableListOf("P" to 0, full to 2)
        if (file != 3 && file != 4) out.add(full.drop(1) to 1)
        return out
    }
    val l = letter(type)
    if (type == PieceType.KING || type == PieceType.QUEEN) return listOf(l to 0)
    val home = if (origin % 8 >= 4) "K" else "Q"
    val here = if (file >= 4) "K" else "Q"
    return listOf(l to 0, (home + l) to 2) + if (here != home) listOf((here + l) to 1) else emptyList()
}

data class Parsed(val move: Move, val length: Int, val weight: Int)

/** Every legal move that can be read at the start of [text] (spaces already removed). */
fun readDescriptive(position: Position, origins: IntArray, raw: String): List<Parsed> {
    val bracket = ORIGIN.find(raw)
    val text = if (bracket == null) raw else bracket.groupValues[1] + raw.substring(bracket.value.length)
    val removed = raw.length - text.length
    val out = ArrayList<Parsed>()
    for (move in position.legalMoves()) {
        val piece = position[move.from] ?: continue
        if (bracket != null) {
            val (_, named, number) = bracket.destructured
            val from = move.from % 8
            val rank = if (piece.color == Color.WHITE) move.from / 8 + 1 else 8 - move.from / 8
            if (rank != number.toInt() || (FILES[from] != named && FILES[from].drop(1) != named)) continue
        }
        val file = move.to % 8
        val castle = piece.type == PieceType.KING && kotlin.math.abs(move.to % 8 - move.from % 8) == 2
        val bases = ArrayList<Pair<String, Int>>()
        if (castle) {
            val king = move.to % 8 == 6
            val words = if (king) listOf("Castles(KR)", "CastlesKR", "Castles", "O-O", "0-0") else listOf("Castles(QR)", "CastlesQR", "Castles", "O-O-O", "0-0-0")
            words.forEach { bases.add(it to 0) }
        } else {
            val movers = names(piece.type, move.from, origins[move.from])
            if (position.isCapture(move)) {
                val victimSquare = if (position[move.to] != null) move.to else move.from / 8 * 8 + file
                val victim = position[victimSquare] ?: continue
                for ((a, wa) in movers) for ((b, wb) in names(victim.type, victimSquare, origins[victimSquare])) bases.add("${a}x$b" to wa + wb)
            }
            val rank = if (piece.color == Color.WHITE) move.to / 8 + 1 else 8 - move.to / 8
            val squares = mutableListOf(FILES[file] to 1)
            if (file != 3 && file != 4) squares.add(FILES[file].drop(1) to 0)
            if (!position.isCapture(move)) for ((a, wa) in movers) for ((s, ws) in squares) {
                bases.add("$a-$s$rank" to wa + ws)
                if (rank == 1) bases.add("$a-${s}sq" to wa + ws)
                if (piece.type == PieceType.PAWN) bases.add("$a$s$rank" to 0)
            }
        }
        var best: Parsed? = null
        for ((base, weight) in bases) {
            if (!text.startsWith(base)) continue
            var length = base.length
            move.promotion?.let { p ->
                val l = letter(p)
                val mark = listOf("(=$l)", "($l)", "=$l", "queens", l).firstOrNull { text.startsWith(it, length) }
                    ?: if (p == PieceType.QUEEN) "" else null
                length = if (mark == null) -1 else length + mark.length
            }
            if (length < 0) continue
            val suffix = SUFFIX.find(text.substring(length))!!.value
            length += suffix.length
            // "O-O" must not be read out of "O-O-O".
            if (castle && text.startsWith("-", length)) continue
            val after = position.play(move)
            val check = "ch" in suffix || "+" in suffix || "mate" in suffix
            val total = weight + if (check == after.isCheck()) 8 else 0
            val candidate = Parsed(move, length, total)
            val current = best
            if (current == null || length > current.length || (length == current.length && total > current.weight)) best = candidate
        }
        best?.let { out.add(it.copy(length = it.length + removed)) }
    }
    return out.sortedWith(compareByDescending<Parsed> { it.length }.thenByDescending { it.weight })
}

/** One line of a printed score: move number (0 for a bare continuation), whose move, and the text. */
data class ScoreLine(val number: Int, val black: Boolean, val text: String, val index: Int)

data class ReadScore(val moves: List<Move>, /** line index -> plies completed after it */ val after: Map<Int, Int>, val complete: Boolean, val stuck: String)

private val ENDING = Regex("^(?i)(resigns|drawn|draw|and|wins|mate|1-0|0-1)")

fun readScore(lines: List<ScoreLine>): ReadScore {
    var best = ReadScore(emptyList(), emptyMap(), false, "")
    var budget = 300_000
    val moves = ArrayList<Move>()
    val after = LinkedHashMap<Int, Int>()
    val lastNumbered = lines.indexOfLast { it.number > 0 }

    fun remember(complete: Boolean, stuck: String) {
        if (complete || moves.size > best.moves.size) best = ReadScore(moves.toList(), after.toMap(), complete, stuck)
    }

    fun walk(i: Int, position: Position, origins: IntArray): Boolean {
        if (--budget < 0) return false
        if (i >= lines.size) {
            remember(true, "")
            return true
        }
        val line = lines[i]
        val black = position.sideToMove == Color.BLACK
        if (line.number > 0 && (line.number != position.fullmoveNumber || line.black != black)) {
            // A variation quoted inside the notes, not the game itself.
            return walk(i + 1, position, origins)
        }
        fun step(pos: Position, org: IntArray, rest: String, plies: Int): Boolean {
            val tail = rest.trimStart('.', ',', ';')
            val done = plies > 0 && (tail.isEmpty() || ENDING.containsMatchIn(tail) || (pos.sideToMove == Color.WHITE) || line.black)
            if (done) {
                after[i] = moves.size
                if (walk(i + 1, pos, org)) return true
                after.remove(i)
                return false
            }
            for (p in readDescriptive(pos, org, tail).take(4)) {
                val next = org.copyOf()
                next[p.move.to] = org[p.move.from]
                if (pos[p.move.from]?.type == PieceType.KING && kotlin.math.abs(p.move.to - p.move.from) == 2) {
                    val rank = p.move.from / 8 * 8
                    if (p.move.to % 8 == 6) next[rank + 5] = org[rank + 7] else next[rank + 3] = org[rank]
                }
                moves.add(p.move)
                val ok = step(pos.play(p.move), next, tail.substring(p.length), plies + 1)
                moves.removeAt(moves.lastIndex)
                if (ok) return true
            }
            if (plies == 0 && line.number == 0) return walk(i + 1, pos, org)
            remember(i > lastNumbered, line.text)
            return false
        }
        return step(position, origins, line.text, 0)
    }
    walk(0, Position.start(), IntArray(64) { it })
    return best
}
