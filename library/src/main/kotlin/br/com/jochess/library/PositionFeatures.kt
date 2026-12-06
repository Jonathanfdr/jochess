package br.com.jochess.library

import br.com.jochess.core.Color
import br.com.jochess.core.PieceType
import br.com.jochess.core.Position
import br.com.jochess.core.Square

enum class Phase(val label: String) { OPENING("abertura"), MIDDLEGAME("meio-jogo"), ENDGAME("final") }

/** Objective, rule-based description of a position, used to justify explanations. */
object PositionFeatures {
    fun phase(p: Position): Phase {
        val pieces = Color.entries.sumOf { c ->
            p.pieces().filter { it.second.color == c && it.second.type != PieceType.PAWN }.sumOf { it.second.type.value }
        }
        return when {
            pieces <= 26 -> Phase.ENDGAME
            p.fullmoveNumber <= 10 -> Phase.OPENING
            else -> Phase.MIDDLEGAME
        }
    }

    fun undevelopedMinors(p: Position, c: Color): Int {
        val rank = if (c == Color.WHITE) 0 else 7
        return (p.pieces(c, PieceType.KNIGHT) + p.pieces(c, PieceType.BISHOP)).count { Square.rank(it) == rank }
    }

    fun isPassed(p: Position, sq: Int): Boolean {
        val pawn = p[sq] ?: return false
        if (pawn.type != PieceType.PAWN) return false
        val dir = if (pawn.color == Color.WHITE) 1 else -1
        return p.pieces(pawn.color.opposite, PieceType.PAWN).none {
            kotlin.math.abs(Square.file(it) - Square.file(sq)) <= 1 && (Square.rank(it) - Square.rank(sq)) * dir > 0
        }
    }

    fun passedPawns(p: Position, c: Color): List<Int> = p.pieces(c, PieceType.PAWN).filter { isPassed(p, it) }

    fun doubledPawns(p: Position, c: Color): Int =
        p.pieces(c, PieceType.PAWN).groupBy { Square.file(it) }.values.sumOf { it.size - 1 }

    fun isolatedPawns(p: Position, c: Color): Int {
        val files = p.pieces(c, PieceType.PAWN).map { Square.file(it) }
        return files.count { f -> (f - 1) !in files && (f + 1) !in files }
    }

    /** Enemy attacks on the squares around the king. */
    fun kingPressure(p: Position, defender: Color): Int {
        val k = p.kingSquare(defender)
        return p.attacksFrom(k).sumOf { p.attackers(it, defender.opposite).size }
    }

    /** True when the kings face each other with one square between them (direct opposition). */
    fun kingsInDirectOpposition(p: Position): Boolean {
        val w = p.kingSquare(Color.WHITE)
        val b = p.kingSquare(Color.BLACK)
        val df = kotlin.math.abs(Square.file(w) - Square.file(b))
        val dr = kotlin.math.abs(Square.rank(w) - Square.rank(b))
        return (df == 0 && dr == 2) || (dr == 0 && df == 2)
    }

    /** Short factual sentences comparing both sides. */
    fun describe(p: Position): List<String> {
        val out = ArrayList<String>()
        val diff = p.material(Color.WHITE) - p.material(Color.BLACK)
        out.add(
            when {
                diff > 0 -> "Material: brancas com +$diff ponto(s)."
                diff < 0 -> "Material: pretas com +${-diff} ponto(s)."
                else -> "Material equilibrado."
            },
        )
        val phase = phase(p)
        if (phase != Phase.ENDGAME) {
            val w = undevelopedMinors(p, Color.WHITE)
            val b = undevelopedMinors(p, Color.BLACK)
            if (w != b) out.add("Desenvolvimento: peças menores ainda na casa inicial — brancas $w, pretas $b.")
            val pw = kingPressure(p, Color.WHITE)
            val pb = kingPressure(p, Color.BLACK)
            if (kotlin.math.abs(pw - pb) >= 2) {
                out.add("O rei ${if (pw > pb) "branco" else "preto"} sofre mais pressão nas casas ao redor.")
            }
        } else if (kingsInDirectOpposition(p)) {
            out.add("Os reis estão em oposição direta.")
        }
        for (c in Color.entries) {
            val side = if (c == Color.WHITE) "brancas" else "pretas"
            val passed = passedPawns(p, c)
            if (passed.isNotEmpty()) out.add("Peão(ões) passado(s) das $side: ${passed.joinToString { Square.name(it) }}.")
            val weak = doubledPawns(p, c) + isolatedPawns(p, c)
            if (weak >= 2) out.add("Estrutura das $side com $weak fraqueza(s) (peões dobrados ou isolados).")
            if (p.pieces(c, PieceType.BISHOP).size >= 2 && p.pieces(c.opposite, PieceType.BISHOP).size < 2) {
                out.add("As $side têm o par de bispos.")
            }
        }
        return out
    }
}
