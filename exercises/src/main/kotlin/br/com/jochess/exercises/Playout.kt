package br.com.jochess.exercises

import br.com.jochess.core.ChessGame
import br.com.jochess.core.Color
import br.com.jochess.core.GameStatus
import br.com.jochess.core.PieceType
import br.com.jochess.core.Score
import br.com.jochess.library.Goal

sealed interface PlayoutResult {
    data object Ongoing : PlayoutResult
    data class Success(val reason: String) : PlayoutResult
    data class Failure(val reason: String) : PlayoutResult
}

/**
 * Judges whether the technical objective of a position played against the engine was reached,
 * rather than grading single moves.
 */
object PlayoutJudge {
    private const val DRAW_SURVIVAL_MOVES = 20

    /**
     * @param student colour that moves first in the starting position
     * @param evaluation engine score of the current position from the student's point of view, if available
     */
    fun judge(game: ChessGame, goal: Goal, student: Color, evaluation: Score?): PlayoutResult {
        val status = game.status()
        val studentToMove = game.current.sideToMove == student
        val studentMoves = game.moves.indices.count { game.positions[it].sideToMove == student }
        val winning = goal == Goal.WIN || goal == Goal.MATE || goal == Goal.PROMOTE
        if (status == GameStatus.CHECKMATE) {
            return if (studentToMove) PlayoutResult.Failure("Você levou xeque-mate.") else PlayoutResult.Success("Xeque-mate!")
        }
        if (status != GameStatus.ONGOING) {
            val how = when (status) {
                GameStatus.STALEMATE -> "afogamento"
                GameStatus.INSUFFICIENT_MATERIAL -> "material insuficiente"
                GameStatus.REPETITION -> "repetição"
                else -> "regra dos 50 lances"
            }
            return if (winning) PlayoutResult.Failure("Empate por $how: a vantagem não foi convertida.")
            else PlayoutResult.Success("Empate assegurado por $how.")
        }
        val value = evaluation?.value ?: return PlayoutResult.Ongoing
        if (winning) {
            if (studentMoves > 0 && value < 150 && !studentToMove) {
                return PlayoutResult.Failure("A vitória escapou: o motor já avalia a posição como defensável.")
            }
            if (studentMoves > 0 && value < 150 && studentToMove) {
                return PlayoutResult.Failure("A vantagem se perdeu.")
            }
            if (goal != Goal.MATE) {
                // Promotion counts once the opponent has had the chance to answer it.
                val promoted = game.moves.indices.any {
                    game.positions[it].sideToMove == student && game.moves[it].promotion != null
                }
                val survives = game.current.pieces().any {
                    it.second.color == student && (it.second.type == PieceType.QUEEN || it.second.type == PieceType.ROOK)
                }
                if (promoted && survives && studentToMove && value >= 400) {
                    return PlayoutResult.Success("Peão promovido com posição vencedora.")
                }
                if (goal == Goal.WIN && studentMoves >= 8 && value >= 900) {
                    return PlayoutResult.Success("Vantagem convertida em posição decisiva.")
                }
            }
            if (studentMoves >= 60) return PlayoutResult.Failure("O objetivo não foi alcançado em 60 lances.")
        } else {
            if (value <= -300) return PlayoutResult.Failure("A defesa quebrou: a posição agora está perdida.")
            if (studentMoves >= DRAW_SURVIVAL_MOVES && value > -150 && studentToMove) {
                return PlayoutResult.Success("Você manteve o empate por $DRAW_SURVIVAL_MOVES lances.")
            }
        }
        return PlayoutResult.Ongoing
    }
}
