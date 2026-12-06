package br.com.jochess.core

object San {
    fun format(pos: Position, move: Move): String {
        val piece = pos[move.from] ?: return move.uci
        val sb = StringBuilder()
        if (piece.type == PieceType.KING && kotlin.math.abs(move.to - move.from) == 2) {
            sb.append(if (move.to > move.from) "O-O" else "O-O-O")
        } else {
            val capture = pos.isCapture(move)
            if (piece.type == PieceType.PAWN) {
                if (capture) sb.append('a' + Square.file(move.from))
            } else {
                sb.append(piece.type.letter)
                val rivals = pos.legalMoves().filter {
                    it.to == move.to && it.from != move.from && pos[it.from] == piece
                }
                if (rivals.isNotEmpty()) {
                    val sameFile = rivals.any { Square.file(it.from) == Square.file(move.from) }
                    val sameRank = rivals.any { Square.rank(it.from) == Square.rank(move.from) }
                    when {
                        !sameFile -> sb.append('a' + Square.file(move.from))
                        !sameRank -> sb.append(Square.rank(move.from) + 1)
                        else -> sb.append(Square.name(move.from))
                    }
                }
            }
            if (capture) sb.append('x')
            sb.append(Square.name(move.to))
            move.promotion?.let { sb.append('=').append(it.letter) }
        }
        val next = pos.play(move)
        if (next.isCheck()) sb.append(if (next.legalMoves().isEmpty()) '#' else '+')
        return sb.toString()
    }

    /** Parses SAN (also tolerates UCI, zeros in castling and annotation suffixes). */
    fun parse(pos: Position, text: String): Move? {
        var s = text.trim().trimEnd('+', '#', '!', '?')
        if (s.isEmpty()) return null
        s = s.replace('0', 'O')
        if (s == "O-O" || s == "O-O-O") {
            val k = pos.kingSquare(pos.sideToMove)
            val to = if (s == "O-O") k + 2 else k - 2
            return pos.legalMoves().firstOrNull { it.from == k && it.to == to }
        }
        Move.fromUci(text.trim())?.let { if (pos.isLegal(it)) return it }
        var promotion: PieceType? = null
        val eq = s.indexOf('=')
        if (eq >= 0) {
            promotion = s.getOrNull(eq + 1)?.let { PieceType.fromLetter(it) } ?: return null
            s = s.substring(0, eq)
        } else if (s.length > 2 && s.last() in "QRBN" && s[s.length - 2] in "18") {
            promotion = PieceType.fromLetter(s.last())
            s = s.dropLast(1)
        }
        val type = if (s[0] in "KQRBN") PieceType.fromLetter(s[0])!!.also { s = s.substring(1) } else PieceType.PAWN
        s = s.replace("x", "").replace("-", "")
        if (s.length < 2) return null
        val to = Square.parse(s.takeLast(2))
        if (to < 0) return null
        var fromFile = -1
        var fromRank = -1
        for (c in s.dropLast(2)) {
            when (c) {
                in 'a'..'h' -> fromFile = c - 'a'
                in '1'..'8' -> fromRank = c - '1'
                else -> return null
            }
        }
        if (type == PieceType.PAWN && fromFile < 0) fromFile = Square.file(to)
        val candidates = pos.legalMoves().filter {
            it.to == to && pos[it.from]?.type == type && it.promotion == promotion &&
                (fromFile < 0 || Square.file(it.from) == fromFile) &&
                (fromRank < 0 || Square.rank(it.from) == fromRank)
        }
        return candidates.singleOrNull()
    }

    /** Converts a UCI line starting at [start] into SAN moves, stopping at the first illegal one. */
    fun line(start: Position, uci: List<String>): List<String> {
        val out = ArrayList<String>(uci.size)
        var pos = start
        for (u in uci) {
            val m = Move.fromUci(u)?.takeIf { pos.isLegal(it) } ?: break
            out.add(format(pos, m))
            pos = pos.play(m)
        }
        return out
    }

    /** "12. Nf3 Nc6 13. d4" style rendering of a UCI line. */
    fun numberedLine(start: Position, uci: List<String>): String {
        val sans = line(start, uci)
        val sb = StringBuilder()
        var number = start.fullmoveNumber
        var white = start.sideToMove == Color.WHITE
        sans.forEachIndexed { i, san ->
            if (white) sb.append(number).append(". ") else if (i == 0) sb.append(number).append("... ")
            sb.append(san).append(' ')
            if (!white) number++
            white = !white
        }
        return sb.toString().trim()
    }

    /** Portuguese piece letters for display: R D T B C (rei, dama, torre, bispo, cavalo). */
    fun toPortuguese(san: String): String = buildString {
        for (c in san) append(
            when (c) {
                'K' -> 'R'
                'Q' -> 'D'
                'R' -> 'T'
                'N' -> 'C'
                else -> c
            },
        )
    }
}
