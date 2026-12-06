package br.com.jochess.core

enum class GameStatus { ONGOING, CHECKMATE, STALEMATE, INSUFFICIENT_MATERIAL, FIFTY_MOVES, REPETITION }

/** Linear game history, used for playing and for repetition detection. */
data class ChessGame(val start: Position, val moves: List<Move> = emptyList()) {
    val positions: List<Position> by lazy { moves.runningFold(start) { p, m -> p.play(m) } }
    val current: Position get() = positions.last()
    val lastMove: Move? get() = moves.lastOrNull()

    fun play(move: Move): ChessGame {
        require(current.isLegal(move))
        return copy(moves = moves + move)
    }

    fun undo(): ChessGame = if (moves.isEmpty()) this else copy(moves = moves.dropLast(1))

    fun sanMoves(): List<String> = moves.mapIndexed { i, m -> San.format(positions[i], m) }

    fun status(): GameStatus {
        val p = current
        return when {
            p.isCheckmate() -> GameStatus.CHECKMATE
            p.isStalemate() -> GameStatus.STALEMATE
            p.isInsufficientMaterial() -> GameStatus.INSUFFICIENT_MATERIAL
            p.halfmoveClock >= 100 -> GameStatus.FIFTY_MOVES
            positions.count { it.key() == p.key() } >= 3 -> GameStatus.REPETITION
            else -> GameStatus.ONGOING
        }
    }
}
