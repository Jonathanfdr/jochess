package br.com.jochess.pipeline

import br.com.jochess.core.*
import br.com.jochess.library.*
import java.io.File

/** Texts that teach: what the exercise was about, why the answer works, and what to look for next time. */

val EVALUATION_BANDS = listOf("Pretas estão ganhando", "Pretas estão melhor", "Posição equilibrada", "Brancas estão melhor", "Brancas estão ganhando")

private val THEME_PT = mapOf(
    "fork" to "garfo", "pin" to "cravada", "skewer" to "espeto", "discoveredAttack" to "ataque descoberto",
    "discoveredCheck" to "xeque descoberto", "doubleCheck" to "xeque duplo", "deflection" to "desvio",
    "attraction" to "atração", "capturingDefender" to "eliminar o defensor", "intermezzo" to "lance intermediário",
    "hangingPiece" to "peça sem defesa", "trappedPiece" to "peça encurralada", "clearance" to "abrir caminho",
    "interference" to "interferência", "xRayAttack" to "raio-X", "backRankMate" to "mate na última fileira",
    "smotheredMate" to "mate sufocado", "sacrifice" to "sacrifício", "quietMove" to "lance tranquilo",
    "defensiveMove" to "defesa precisa", "zugzwang" to "zugzwang", "promotion" to "promoção",
    "advancedPawn" to "peão avançado", "kingsideAttack" to "ataque no flanco do rei", "queensideAttack" to "ataque no flanco da dama",
    "exposedKing" to "rei exposto", "mateIn1" to "mate em 1", "mateIn2" to "mate em 2", "mateIn3" to "mate em 3",
    "mateIn4" to "mate em 4", "mateIn5" to "mate em 5", "mate" to "mate", "endgame" to "final", "middlegame" to "meio-jogo",
    "opening" to "abertura", "pawnEndgame" to "final de peões", "rookEndgame" to "final de torres",
    "bishopEndgame" to "final de bispos", "knightEndgame" to "final de cavalos", "queenEndgame" to "final de damas",
    "underPromotion" to "subpromoção", "enPassant" to "en passant", "attackingF2F7" to "ataque em f2/f7",
    "hookMate" to "mate de gancho", "arabianMate" to "mate árabe", "anastasiaMate" to "mate de Anastácia",
    "bodenMate" to "mate de Boden", "doubleBishopMate" to "mate dos dois bispos", "dovetailMate" to "mate cauda de andorinha",
    "equality" to "igualar a posição", "advantage" to "obter vantagem", "crushing" to "ganho decisivo",
)

/** What the player should have noticed, in the order a coach would ask. */
fun tacticExplanation(fen: String, moves: List<String>, themes: List<String>, concepts: List<String>): String {
    var pos = Position.parseFen(fen) ?: return ""
    pos = pos.play(Move.fromUci(moves.first()) ?: return "")
    val names = themes.mapNotNull { THEME_PT[it] }.distinct().take(4)
    val student = pos.sideToMove
    val steps = ArrayList<String>()
    var number = pos.fullmoveNumber
    for ((i, uci) in moves.drop(1).withIndex()) {
        val m = Move.fromUci(uci) ?: break
        if (i % 2 == 0) {
            val san = San.toPortuguese(San.format(pos, m))
            val why = MoveInsight.describe(pos, m).take(2).joinToString(" ") { it.text }
            val label = if (student == Color.WHITE) "$number. $san" else "$number... $san"
            steps.add(if (why.isNotEmpty()) "$label — $why" else "$label — mantém a sequência e a pressão.")
        }
        if (pos.sideToMove == Color.BLACK) number++
        pos = pos.play(m)
    }
    return buildString {
        if (names.isNotEmpty()) append("Tema: ").append(names.joinToString(", ")).append(".")
        val summary = CONCEPTS.firstOrNull { it.id in concepts && it.skill == Skill.TACTICS }?.summary
        if (summary != null) append(' ').append(summary)
        if (steps.isNotEmpty()) append("\n\nPor que funciona:\n").append(steps.take(5).joinToString("\n"))
        append("\n\nNa próxima vez: liste xeques, capturas e ameaças do adversário antes de escolher; confira cada resposta dele depois do seu lance.")
    }.trim()
}

/** Explanation of a "who is better?" position, following the order the student should think in. */
fun evaluationExplanation(pos: Position, index: Int, pawns: Double, line: String): String {
    val facts = PositionFeatures.describe(pos)
    fun pick(vararg prefix: String) = facts.filter { f -> prefix.any { f.startsWith(it) } }
    val material = pick("Material").ifEmpty { listOf("Sem diferença de material.") }
    val king = facts.filter { it.contains(" rei ") || it.contains("reis") }.ifEmpty { listOf("Nenhum dos reis está claramente mais exposto.") }
    val activity = pick("Desenvolvimento").ifEmpty { listOf("O desenvolvimento das peças menores está equivalente.") }
    val structure = (pick("Peão", "Estrutura") + facts.filter { it.contains("par de bispos") })
        .ifEmpty { listOf("Sem peões passados nem fraquezas marcantes na estrutura.") }
    val score = if (kotlin.math.abs(pawns) < 0.05) "0,0" else String.format(java.util.Locale.forLanguageTag("pt-BR"), "%+.1f", pawns)
    return buildString {
        append("Resposta: ").append(EVALUATION_BANDS[index]).append(".\n\n")
        append("Como chegar lá — olhe sempre nesta ordem:\n")
        append("1. Material: ").append(material.joinToString(" ")).append('\n')
        append("2. Segurança do rei: ").append(king.joinToString(" ")).append('\n')
        append("3. Atividade das peças: ").append(activity.joinToString(" ")).append('\n')
        append("4. Estrutura de peões e bispos: ").append(structure.joinToString(" ")).append("\n\n")
        append("O Stockfish 19 mede $score (em peões; positivo favorece as brancas). ")
        append("Como referência: de −0,35 a +0,35 é equilíbrio; de ±0,8 a ±1,8, vantagem clara; acima de ±2,5, posição ganha.")
        if (line.isNotBlank()) append("\n\nContinuação sugerida: ").append(line).append('.')
        append("\n\nO que levar: ").append(
            when (index) {
                0, 4 -> "uma diferença grande quase sempre vem de material ou de um rei sem proteção; confira esses dois pontos primeiro."
                1, 3 -> "vantagens pequenas costumam vir de estrutura e atividade; o lado melhor deve trocar o que for ruim e manter a pressão."
                else -> "quando os fatores se compensam, o plano certo é melhorar a pior peça sem criar fraquezas."
            },
        )
    }
}

/** Rewrites the explanation of the shipped evaluation exercises without calling the engine again. */
fun retextEvaluation(file: File): ContentPack {
    val pack = ContentJson.decodeFromString(ContentPack.serializer(), file.readText())
    val fixed = pack.exercises.map { e ->
        val pos = Position.parseFen(e.fen) ?: return@map e
        val old = e.explanation
        val raw = Regex("Stockfish 19: ([+-]?[\\d.]+)").find(old)?.groupValues?.get(1)
            ?: Regex("mede ([+-]?[\\d,]+)").find(old.replace('−', '-'))?.groupValues?.get(1)?.replace(',', '.')
        val line = Regex("(?:Continuação principal|Continuação sugerida): ([^\\n]+?)\\.?(?:\\n|$)").find(old)?.groupValues?.get(1).orEmpty()
        e.copy(explanation = evaluationExplanation(pos, e.answerIndex, raw?.toDoubleOrNull() ?: 0.0, line))
    }
    return pack.copy(exercises = fixed)
}
