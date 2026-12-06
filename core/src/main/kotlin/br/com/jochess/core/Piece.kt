package br.com.jochess.core

enum class Color {
    WHITE, BLACK;

    val opposite: Color get() = if (this == WHITE) BLACK else WHITE
}

enum class PieceType(val letter: Char, val value: Int) {
    PAWN('P', 1), KNIGHT('N', 3), BISHOP('B', 3), ROOK('R', 5), QUEEN('Q', 9), KING('K', 0);

    companion object {
        fun fromLetter(c: Char): PieceType? = entries.firstOrNull { it.letter == c.uppercaseChar() }
    }
}

enum class Piece(val color: Color, val type: PieceType) {
    WP(Color.WHITE, PieceType.PAWN), WN(Color.WHITE, PieceType.KNIGHT), WB(Color.WHITE, PieceType.BISHOP),
    WR(Color.WHITE, PieceType.ROOK), WQ(Color.WHITE, PieceType.QUEEN), WK(Color.WHITE, PieceType.KING),
    BP(Color.BLACK, PieceType.PAWN), BN(Color.BLACK, PieceType.KNIGHT), BB(Color.BLACK, PieceType.BISHOP),
    BR(Color.BLACK, PieceType.ROOK), BQ(Color.BLACK, PieceType.QUEEN), BK(Color.BLACK, PieceType.KING);

    val fenChar: Char get() = if (color == Color.WHITE) type.letter else type.letter.lowercaseChar()

    companion object {
        fun of(color: Color, type: PieceType): Piece = entries[color.ordinal * 6 + type.ordinal]
        fun fromFen(c: Char): Piece? {
            val type = PieceType.fromLetter(c) ?: return null
            return of(if (c.isUpperCase()) Color.WHITE else Color.BLACK, type)
        }
    }
}

/** Squares are 0..63 with a1 = 0, h1 = 7, a8 = 56. */
object Square {
    const val NONE = -1
    fun of(file: Int, rank: Int): Int = rank * 8 + file
    fun file(sq: Int): Int = sq and 7
    fun rank(sq: Int): Int = sq shr 3
    fun name(sq: Int): String = "${'a' + file(sq)}${rank(sq) + 1}"
    fun parse(s: String): Int {
        if (s.length != 2) return NONE
        val f = s[0] - 'a'
        val r = s[1] - '1'
        return if (f in 0..7 && r in 0..7) of(f, r) else NONE
    }
    fun isLight(sq: Int): Boolean = (file(sq) + rank(sq)) % 2 == 1
    fun distance(a: Int, b: Int): Int = maxOf(kotlin.math.abs(file(a) - file(b)), kotlin.math.abs(rank(a) - rank(b)))
}

data class Move(val from: Int, val to: Int, val promotion: PieceType? = null) {
    val uci: String
        get() = Square.name(from) + Square.name(to) + (promotion?.letter?.lowercaseChar()?.toString() ?: "")

    override fun toString(): String = uci

    companion object {
        fun fromUci(s: String): Move? {
            if (s.length !in 4..5) return null
            val from = Square.parse(s.substring(0, 2))
            val to = Square.parse(s.substring(2, 4))
            if (from < 0 || to < 0) return null
            val promo = if (s.length == 5) PieceType.fromLetter(s[4]) ?: return null else null
            return Move(from, to, promo)
        }
    }
}
