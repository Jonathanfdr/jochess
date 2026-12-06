package br.com.jochess.library

import br.com.jochess.core.Color
import br.com.jochess.core.Move
import br.com.jochess.core.PieceType
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.core.Square

/** One verifiable observation about a move, linked to a curriculum concept. */
data class Insight(val concept: String, val text: String)

/**
 * Rule-based reading of a move in human terms. Every sentence is derived from board facts,
 * so it can be shown without an engine or a language model.
 */
object MoveInsight {
    private val CENTER = setOf(27, 28, 35, 36)

    private fun name(t: PieceType): String = when (t) {
        PieceType.PAWN -> "o peão"
        PieceType.KNIGHT -> "o cavalo"
        PieceType.BISHOP -> "o bispo"
        PieceType.ROOK -> "a torre"
        PieceType.QUEEN -> "a dama"
        PieceType.KING -> "o rei"
    }

    private fun at(p: Position, sq: Int): String = "${name(p[sq]!!.type)} de ${Square.name(sq)}"

    /** Net material the side to move can win by starting an exchange on [sq] (static exchange evaluation). */
    fun exchangeGain(p: Position, sq: Int, depth: Int = 0): Int {
        val target = p[sq] ?: return 0
        if (depth > 10 || target.color == p.sideToMove) return 0
        val capture = p.legalMoves().filter { it.to == sq }.minByOrNull { value(p[it.from]!!.type) } ?: return 0
        val gain = value(target.type) - exchangeGain(p.play(capture), sq, depth + 1)
        return maxOf(0, gain)
    }

    private fun value(t: PieceType): Int = if (t == PieceType.KING) 100 else t.value

    /** Pieces of [color] that the opponent can win by capturing. */
    fun hanging(p: Position, color: Color): List<Int> {
        val probe = if (p.sideToMove == color) p.nullMove() ?: return emptyList() else p
        return probe.pieces().filter { it.second.color == color && it.second.type != PieceType.KING }
            .map { it.first }.filter { exchangeGain(probe, it) > 0 }
    }

    /** Pieces attacked by [from] that are worth winning: king, undefended pieces or more valuable ones. */
    fun forkTargets(after: Position, from: Int): List<Int> {
        val mover = after[from] ?: return emptyList()
        return after.attacksFrom(from).filter { sq ->
            val t = after[sq] ?: return@filter false
            t.color != mover.color && t.type != PieceType.PAWN &&
                (t.type == PieceType.KING || value(t.type) > value(mover.type) || !after.isAttacked(sq, t.color))
        }
    }

    private data class LinePair(val front: Int, val back: Int)

    /** Enemy pieces aligned behind one another on a line of the sliding piece at [from]. */
    private fun alignments(p: Position, from: Int): List<LinePair> {
        val slider = p[from] ?: return emptyList()
        val diagonal = slider.type == PieceType.BISHOP || slider.type == PieceType.QUEEN
        val straight = slider.type == PieceType.ROOK || slider.type == PieceType.QUEEN
        if (!diagonal && !straight) return emptyList()
        val out = ArrayList<LinePair>()
        for (df in -1..1) for (dr in -1..1) {
            if (df == 0 && dr == 0) continue
            val isDiagonal = df != 0 && dr != 0
            if (isDiagonal && !diagonal || !isDiagonal && !straight) continue
            var f = Square.file(from) + df
            var r = Square.rank(from) + dr
            var front = -1
            while (f in 0..7 && r in 0..7) {
                val sq = Square.of(f, r)
                val piece = p[sq]
                if (piece != null) {
                    if (piece.color == slider.color) break
                    if (front < 0) {
                        front = sq
                    } else {
                        out.add(LinePair(front, sq)); break
                    }
                }
                f += df; r += dr
            }
        }
        return out
    }

    fun pins(after: Position, from: Int): List<Pair<Int, Int>> = alignments(after, from).filter {
        val front = after[it.front]!!.type
        val back = after[it.back]!!.type
        front != PieceType.PAWN && (back == PieceType.KING || value(back) > value(front))
    }.map { it.front to it.back }

    fun skewers(after: Position, from: Int): List<Pair<Int, Int>> = alignments(after, from).filter {
        val front = after[it.front]!!.type
        val back = after[it.back]!!.type
        back != PieceType.PAWN && value(front) > value(back) && value(front) > value(after[from]!!.type)
    }.map { it.front to it.back }

    /** Pieces other than the mover that newly attack a valuable enemy piece. */
    fun discoveredAttacks(before: Position, move: Move, after: Position): List<Pair<Int, Int>> {
        val color = before[move.from]!!.color
        val out = ArrayList<Pair<Int, Int>>()
        for ((sq, piece) in after.pieces()) {
            if (piece.color != color || sq == move.to) continue
            if (piece.type !in setOf(PieceType.BISHOP, PieceType.ROOK, PieceType.QUEEN)) continue
            if (before[sq] != piece) continue
            val old = before.attacksFrom(sq).toSet()
            for (t in after.attacksFrom(sq)) {
                val target = after[t] ?: continue
                if (t !in old && target.color != color &&
                    (target.type == PieceType.KING || value(target.type) > value(piece.type) || !after.isAttacked(t, target.color))
                ) {
                    out.add(sq to t)
                }
            }
        }
        return out
    }

    fun describe(before: Position, move: Move): List<Insight> {
        if (!before.isLegal(move)) return emptyList()
        val after = before.play(move)
        val piece = before[move.from]!!
        val us = piece.color
        val them = us.opposite
        val out = ArrayList<Insight>()
        fun add(concept: String, text: String) = out.add(Insight(concept, text))

        if (after.isCheckmate()) {
            val rank = Square.rank(after.kingSquare(them))
            if ((rank == 0 || rank == 7) && Square.rank(move.to) == rank) {
                add("back-rank", "Xeque-mate explorando a fraqueza da última fileira.")
            } else {
                add("mate-patterns", "Xeque-mate.")
            }
            return out
        }
        val captured = before[move.to]
        if (captured != null) {
            if (!before.isAttacked(move.to, them)) {
                add("hanging-piece", "Captura ${name(captured.type)} que estava sem defesa.")
            } else if (captured.type.value > piece.type.value) {
                add("tactics-basics", "Ganha material: troca ${name(piece.type)} por ${name(captured.type)}.")
            }
        }
        val risk = exchangeGain(after, move.to)
        val gained = captured?.type?.value ?: 0
        if (risk - gained >= 1 && piece.type != PieceType.PAWN) {
            add("sacrifice", "Sacrifício: entrega material (cerca de ${risk - gained} ponto(s)) em troca de iniciativa ou ataque.")
        }
        val forks = forkTargets(after, move.to)
        if (forks.size >= 2 && risk == 0) {
            add("fork", "Garfo: ${at(after, move.to)} ataca ao mesmo tempo ${forks.joinToString(" e ") { at(after, it) }}.")
        }
        pins(after, move.to).firstOrNull()?.let { (f, b) -> add("pin", "Cravada: ${at(after, f)} fica presa à frente de ${at(after, b)}.") }
        skewers(after, move.to).firstOrNull()?.let { (f, b) -> add("skewer", "Espeto: ao sair ${at(after, f)}, ${at(after, b)} fica exposta.") }
        val discovered = discoveredAttacks(before, move, after)
        if (discovered.isNotEmpty()) {
            val (s, t) = discovered.first()
            add("discovered-attack", "Ataque descoberto: o lance abre a linha de ${at(after, s)} contra ${at(after, t)}.")
        }
        if (after.isCheck()) add("initiative", "Dá xeque e mantém a iniciativa.")

        val homeRank = if (us == Color.WHITE) 0 else 7
        val opening = PositionFeatures.phase(before) != Phase.ENDGAME && before.fullmoveNumber <= 20
        if (piece.type == PieceType.KING && kotlin.math.abs(move.to - move.from) == 2) {
            add("king-safety", "Roque: coloca o rei em segurança e ativa a torre.")
        } else if (opening && (piece.type == PieceType.KNIGHT || piece.type == PieceType.BISHOP) &&
            Square.rank(move.from) == homeRank
        ) {
            val tempo = after.attacksFrom(move.to).any { t ->
                after[t]?.let { it.color == them && it.type.value > piece.type.value } == true
            }
            add("development", if (tempo) "Desenvolve com ganho de tempo, atacando uma peça mais valiosa." else "Desenvolve uma peça menor.")
        }
        if (opening && piece.type == PieceType.PAWN && move.to in CENTER) add("center", "Ocupa o centro com um peão.")
        if (piece.type == PieceType.PAWN && captured != null && Square.file(move.from) in 2..5 && opening) {
            add("center", "Altera a estrutura central e pode abrir linhas.")
        }
        if (piece.type == PieceType.ROOK) {
            val file = Square.file(move.to)
            if (Square.file(move.from) != file && after.pieces(us, PieceType.PAWN).none { Square.file(it) == file }) {
                add("open-files", "Coloca a torre em uma coluna sem peões próprios (${'a' + file}).")
            }
        }
        val enemyKing = after.kingSquare(them)
        if (PositionFeatures.phase(before) != Phase.ENDGAME && piece.type != PieceType.PAWN && piece.type != PieceType.KING &&
            after.attacksFrom(move.to).any { Square.distance(it, enemyKing) == 1 } &&
            PositionFeatures.kingPressure(after, them) > PositionFeatures.kingPressure(before, them)
        ) {
            add("king-attack", "Aumenta a pressão sobre as casas ao redor do rei adversário.")
        }
        if (PositionFeatures.phase(before) == Phase.ENDGAME) {
            if (piece.type == PieceType.KING) {
                add("king-activity", "No final o rei é peça ativa: o lance melhora sua posição.")
                if (PositionFeatures.kingsInDirectOpposition(after)) add("opposition", "Toma a oposição: o rei adversário é quem precisa ceder terreno.")
            }
            if (piece.type == PieceType.PAWN && PositionFeatures.isPassed(after, move.to)) {
                add("passed-pawn", "Avança um peão passado.")
            }
        }
        if (move.promotion != null) add("promotion", "Promove o peão.")
        val threatened = hanging(after, them).filter { it != move.to }
        if (out.none { it.concept in setOf("fork", "discovered-attack", "pin", "skewer") } && !after.isCheck()) {
            val newThreats = threatened - hanging(before, them).toSet()
            newThreats.firstOrNull()?.let { add("initiative", "Cria uma ameaça direta contra ${at(after, it)}.") }
        }
        return out.distinctBy { it.text }
    }

    fun summary(before: Position, move: Move): String {
        val insights = describe(before, move)
        val san = San.toPortuguese(San.format(before, move))
        return if (insights.isEmpty()) {
            "$san é um lance de manobra: não cria ameaça imediata detectável pelas regras do aplicativo."
        } else {
            "$san — " + insights.joinToString(" ") { it.text }
        }
    }
}
