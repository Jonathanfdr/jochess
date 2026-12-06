package br.com.jochess.core

private const val CASTLE_WK = 1
private const val CASTLE_WQ = 2
private const val CASTLE_BK = 4
private const val CASTLE_BQ = 8

private val KNIGHT_STEPS = arrayOf(1 to 2, 2 to 1, 2 to -1, 1 to -2, -1 to -2, -2 to -1, -2 to 1, -1 to 2)
private val KING_STEPS = arrayOf(1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1, 0 to -1, 1 to -1)
private val BISHOP_DIRS = arrayOf(1 to 1, -1 to 1, -1 to -1, 1 to -1)
private val ROOK_DIRS = arrayOf(1 to 0, 0 to 1, -1 to 0, 0 to -1)

private fun targets(steps: Array<Pair<Int, Int>>): Array<IntArray> = Array(64) { sq ->
    steps.mapNotNull { (df, dr) ->
        val f = Square.file(sq) + df
        val r = Square.rank(sq) + dr
        if (f in 0..7 && r in 0..7) Square.of(f, r) else null
    }.toIntArray()
}

private fun rays(dirs: Array<Pair<Int, Int>>): Array<Array<IntArray>> = Array(64) { sq ->
    Array(dirs.size) { d ->
        val (df, dr) = dirs[d]
        val out = ArrayList<Int>(7)
        var f = Square.file(sq) + df
        var r = Square.rank(sq) + dr
        while (f in 0..7 && r in 0..7) {
            out.add(Square.of(f, r)); f += df; r += dr
        }
        out.toIntArray()
    }
}

private val KNIGHT_TARGETS = targets(KNIGHT_STEPS)
private val KING_TARGETS = targets(KING_STEPS)
private val BISHOP_RAYS = rays(BISHOP_DIRS)
private val ROOK_RAYS = rays(ROOK_DIRS)

/** Immutable chess position with full legal move generation. */
class Position private constructor(
    private val board: Array<Piece?>,
    val sideToMove: Color,
    private val castling: Int,
    val epSquare: Int,
    val halfmoveClock: Int,
    val fullmoveNumber: Int,
) {
    operator fun get(sq: Int): Piece? = board[sq]

    fun pieces(): List<Pair<Int, Piece>> = (0..63).mapNotNull { sq -> board[sq]?.let { sq to it } }

    fun pieces(color: Color, type: PieceType): List<Int> {
        val p = Piece.of(color, type)
        return (0..63).filter { board[it] == p }
    }

    fun kingSquare(color: Color): Int {
        val k = Piece.of(color, PieceType.KING)
        for (i in 0..63) if (board[i] == k) return i
        return Square.NONE
    }

    /** Squares of pieces of [by] that attack [sq]. */
    fun attackers(sq: Int, by: Color): List<Int> {
        val out = ArrayList<Int>(4)
        val pawnRankDelta = if (by == Color.WHITE) -1 else 1
        val r = Square.rank(sq) + pawnRankDelta
        if (r in 0..7) {
            for (df in intArrayOf(-1, 1)) {
                val f = Square.file(sq) + df
                if (f in 0..7 && board[Square.of(f, r)] == Piece.of(by, PieceType.PAWN)) out.add(Square.of(f, r))
            }
        }
        for (t in KNIGHT_TARGETS[sq]) if (board[t] == Piece.of(by, PieceType.KNIGHT)) out.add(t)
        for (t in KING_TARGETS[sq]) if (board[t] == Piece.of(by, PieceType.KING)) out.add(t)
        for (ray in BISHOP_RAYS[sq]) for (t in ray) {
            val p = board[t] ?: continue
            if (p.color == by && (p.type == PieceType.BISHOP || p.type == PieceType.QUEEN)) out.add(t)
            break
        }
        for (ray in ROOK_RAYS[sq]) for (t in ray) {
            val p = board[t] ?: continue
            if (p.color == by && (p.type == PieceType.ROOK || p.type == PieceType.QUEEN)) out.add(t)
            break
        }
        return out
    }

    fun isAttacked(sq: Int, by: Color): Boolean = attackers(sq, by).isNotEmpty()

    fun isCheck(): Boolean {
        val k = kingSquare(sideToMove)
        return k >= 0 && isAttacked(k, sideToMove.opposite)
    }

    /** Squares attacked by the piece standing on [from] (ignores pins). */
    fun attacksFrom(from: Int): List<Int> {
        val p = board[from] ?: return emptyList()
        val out = ArrayList<Int>()
        when (p.type) {
            PieceType.PAWN -> {
                val r = Square.rank(from) + if (p.color == Color.WHITE) 1 else -1
                if (r in 0..7) for (df in intArrayOf(-1, 1)) {
                    val f = Square.file(from) + df
                    if (f in 0..7) out.add(Square.of(f, r))
                }
            }
            PieceType.KNIGHT -> KNIGHT_TARGETS[from].forEach { out.add(it) }
            PieceType.KING -> KING_TARGETS[from].forEach { out.add(it) }
            else -> {
                if (p.type != PieceType.ROOK) for (ray in BISHOP_RAYS[from]) for (t in ray) {
                    out.add(t); if (board[t] != null) break
                }
                if (p.type != PieceType.BISHOP) for (ray in ROOK_RAYS[from]) for (t in ray) {
                    out.add(t); if (board[t] != null) break
                }
            }
        }
        return out
    }

    private fun pseudoMoves(): List<Move> {
        val moves = ArrayList<Move>(48)
        val us = sideToMove
        for (from in 0..63) {
            val p = board[from] ?: continue
            if (p.color != us) continue
            if (p.type == PieceType.PAWN) {
                pawnMoves(from, moves)
            } else {
                for (to in attacksFrom(from)) if (board[to]?.color != us) moves.add(Move(from, to))
                if (p.type == PieceType.KING) castleMoves(from, moves)
            }
        }
        return moves
    }

    private fun pawnMoves(from: Int, moves: MutableList<Move>) {
        val us = sideToMove
        val dir = if (us == Color.WHITE) 8 else -8
        val startRank = if (us == Color.WHITE) 1 else 6
        val lastRank = if (us == Color.WHITE) 7 else 0
        fun add(to: Int) {
            if (Square.rank(to) == lastRank) {
                for (t in listOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)) {
                    moves.add(Move(from, to, t))
                }
            } else {
                moves.add(Move(from, to))
            }
        }
        val one = from + dir
        if (one in 0..63 && board[one] == null) {
            add(one)
            val two = one + dir
            if (Square.rank(from) == startRank && board[two] == null) moves.add(Move(from, two))
        }
        for (to in attacksFrom(from)) {
            val target = board[to]
            if ((target != null && target.color != us) || to == epSquare) add(to)
        }
    }

    private fun castleMoves(from: Int, moves: MutableList<Move>) {
        val us = sideToMove
        val base = if (us == Color.WHITE) 0 else 56
        if (from != base + 4) return
        val them = us.opposite
        val kingSide = if (us == Color.WHITE) CASTLE_WK else CASTLE_BK
        val queenSide = if (us == Color.WHITE) CASTLE_WQ else CASTLE_BQ
        val rook = Piece.of(us, PieceType.ROOK)
        if (castling and kingSide != 0 && board[base + 7] == rook && board[base + 5] == null && board[base + 6] == null &&
            !isAttacked(base + 4, them) && !isAttacked(base + 5, them) && !isAttacked(base + 6, them)
        ) {
            moves.add(Move(from, base + 6))
        }
        if (castling and queenSide != 0 && board[base] == rook && board[base + 1] == null && board[base + 2] == null &&
            board[base + 3] == null && !isAttacked(base + 4, them) && !isAttacked(base + 3, them) &&
            !isAttacked(base + 2, them)
        ) {
            moves.add(Move(from, base + 2))
        }
    }

    private val cachedLegalMoves: List<Move> by lazy {
        pseudoMoves().filter { m ->
            val next = apply(m)
            val k = next.kingSquare(sideToMove)
            k < 0 || !next.isAttacked(k, next.sideToMove)
        }
    }

    fun legalMoves(): List<Move> = cachedLegalMoves

    fun legalMovesFrom(sq: Int): List<Move> = cachedLegalMoves.filter { it.from == sq }

    fun isLegal(move: Move): Boolean = move in cachedLegalMoves

    /** Plays a legal move; throws if the move is illegal. */
    fun play(move: Move): Position {
        require(isLegal(move)) { "Illegal move ${move.uci} in ${toFen()}" }
        return apply(move)
    }

    private fun apply(m: Move): Position {
        val b = board.copyOf()
        val piece = b[m.from]!!
        val captured = b[m.to]
        var ep = Square.NONE
        b[m.from] = null
        b[m.to] = if (m.promotion != null) Piece.of(piece.color, m.promotion) else piece
        if (piece.type == PieceType.PAWN) {
            if (m.to == epSquare && captured == null && Square.file(m.from) != Square.file(m.to)) {
                b[Square.of(Square.file(m.to), Square.rank(m.from))] = null
            }
            if (kotlin.math.abs(m.to - m.from) == 16) {
                val mid = (m.to + m.from) / 2
                val enemyPawn = Piece.of(piece.color.opposite, PieceType.PAWN)
                val f = Square.file(m.to)
                if ((f > 0 && b[m.to - 1] == enemyPawn) || (f < 7 && b[m.to + 1] == enemyPawn)) ep = mid
            }
        }
        if (piece.type == PieceType.KING && kotlin.math.abs(m.to - m.from) == 2) {
            val rank = Square.rank(m.from)
            if (m.to > m.from) {
                b[Square.of(5, rank)] = b[Square.of(7, rank)]; b[Square.of(7, rank)] = null
            } else {
                b[Square.of(3, rank)] = b[Square.of(0, rank)]; b[Square.of(0, rank)] = null
            }
        }
        var c = castling
        for (sq in intArrayOf(m.from, m.to)) {
            c = c and when (sq) {
                4 -> (CASTLE_WK or CASTLE_WQ).inv()
                0 -> CASTLE_WQ.inv()
                7 -> CASTLE_WK.inv()
                60 -> (CASTLE_BK or CASTLE_BQ).inv()
                56 -> CASTLE_BQ.inv()
                63 -> CASTLE_BK.inv()
                else -> -1
            }
        }
        val reset = piece.type == PieceType.PAWN || captured != null
        return Position(
            b, sideToMove.opposite, c, ep,
            if (reset) 0 else halfmoveClock + 1,
            if (sideToMove == Color.BLACK) fullmoveNumber + 1 else fullmoveNumber,
        )
    }

    /** Position with the turn passed to the opponent (used for threat detection). Null when in check. */
    fun nullMove(): Position? =
        if (isCheck()) null else Position(board, sideToMove.opposite, castling, Square.NONE, halfmoveClock, fullmoveNumber)

    fun isCapture(m: Move): Boolean =
        board[m.to] != null || (board[m.from]?.type == PieceType.PAWN && m.to == epSquare)

    fun isCheckmate(): Boolean = isCheck() && legalMoves().isEmpty()

    fun isStalemate(): Boolean = !isCheck() && legalMoves().isEmpty()

    fun isInsufficientMaterial(): Boolean {
        val rest = pieces().filter { it.second.type != PieceType.KING }
        if (rest.isEmpty()) return true
        if (rest.size == 1) return rest[0].second.type == PieceType.KNIGHT || rest[0].second.type == PieceType.BISHOP
        return rest.all { it.second.type == PieceType.BISHOP } &&
            rest.map { Square.isLight(it.first) }.distinct().size == 1
    }

    fun material(color: Color): Int = board.sumOf { if (it != null && it.color == color) it.type.value else 0 }

    /** FEN without the move counters; identifies a position for repetition and deduplication. */
    fun key(): String = toFen().split(' ').take(4).joinToString(" ")

    fun toFen(): String {
        val sb = StringBuilder()
        for (r in 7 downTo 0) {
            var empty = 0
            for (f in 0..7) {
                val p = board[Square.of(f, r)]
                if (p == null) {
                    empty++
                } else {
                    if (empty > 0) sb.append(empty)
                    empty = 0
                    sb.append(p.fenChar)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r > 0) sb.append('/')
        }
        sb.append(if (sideToMove == Color.WHITE) " w " else " b ")
        if (castling == 0) {
            sb.append('-')
        } else {
            if (castling and CASTLE_WK != 0) sb.append('K')
            if (castling and CASTLE_WQ != 0) sb.append('Q')
            if (castling and CASTLE_BK != 0) sb.append('k')
            if (castling and CASTLE_BQ != 0) sb.append('q')
        }
        sb.append(' ').append(if (epSquare < 0) "-" else Square.name(epSquare))
        sb.append(' ').append(halfmoveClock).append(' ').append(fullmoveNumber)
        return sb.toString()
    }

    override fun equals(other: Any?): Boolean = other is Position && other.toFen() == toFen()
    override fun hashCode(): Int = toFen().hashCode()
    override fun toString(): String = toFen()

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

        fun start(): Position = fromFen(START_FEN)

        fun fromFen(fen: String): Position =
            parseFen(fen) ?: throw IllegalArgumentException("Invalid FEN: $fen")

        /** Returns null for syntactically or structurally impossible positions. */
        fun parseFen(fen: String): Position? {
            val parts = fen.trim().split(Regex("\\s+"))
            if (parts.isEmpty()) return null
            val ranks = parts[0].split('/')
            if (ranks.size != 8) return null
            val board = arrayOfNulls<Piece>(64)
            for ((i, row) in ranks.withIndex()) {
                var f = 0
                for (c in row) {
                    if (c in '1'..'8') {
                        f += c - '0'
                    } else {
                        val p = Piece.fromFen(c) ?: return null
                        if (f > 7) return null
                        board[Square.of(f, 7 - i)] = p
                        f++
                    }
                }
                if (f != 8) return null
            }
            val side = when (parts.getOrElse(1) { "w" }) {
                "w" -> Color.WHITE
                "b" -> Color.BLACK
                else -> return null
            }
            var castling = 0
            for (c in parts.getOrElse(2) { "-" }) {
                castling = castling or when (c) {
                    'K' -> CASTLE_WK
                    'Q' -> CASTLE_WQ
                    'k' -> CASTLE_BK
                    'q' -> CASTLE_BQ
                    '-' -> 0
                    else -> return null
                }
            }
            val ep = parts.getOrElse(3) { "-" }.let { if (it == "-") Square.NONE else Square.parse(it) }
            val half = parts.getOrElse(4) { "0" }.toIntOrNull() ?: 0
            val full = parts.getOrElse(5) { "1" }.toIntOrNull() ?: 1
            if (board.count { it == Piece.WK } != 1 || board.count { it == Piece.BK } != 1) return null
            for (sq in 0..63) {
                if (board[sq]?.type == PieceType.PAWN && (Square.rank(sq) == 0 || Square.rank(sq) == 7)) return null
            }
            // Drop castling rights that the placement cannot support.
            if (board[4] != Piece.WK) castling = castling and (CASTLE_WK or CASTLE_WQ).inv()
            if (board[7] != Piece.WR) castling = castling and CASTLE_WK.inv()
            if (board[0] != Piece.WR) castling = castling and CASTLE_WQ.inv()
            if (board[60] != Piece.BK) castling = castling and (CASTLE_BK or CASTLE_BQ).inv()
            if (board[63] != Piece.BR) castling = castling and CASTLE_BK.inv()
            if (board[56] != Piece.BR) castling = castling and CASTLE_BQ.inv()
            val pos = Position(board, side, castling, ep, half, full)
            // The side not to move may not be in check.
            if (pos.isAttacked(pos.kingSquare(side.opposite), side)) return null
            return pos
        }
    }
}
