package br.com.jochess.app.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.Routes
import br.com.jochess.app.ui.*
import br.com.jochess.board.ChessBoard
import br.com.jochess.core.Color
import br.com.jochess.core.Position
import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.Solver
import br.com.jochess.library.Exercise
import br.com.jochess.library.Section
import java.util.UUID
import kotlinx.coroutines.launch

private val VERDICTS = listOf("Pretas estão ganhando", "Pretas estão melhor", "Posição equilibrada", "Brancas estão melhor", "Brancas estão ganhando")

@Composable
fun EvaluationItem(context: ItemContext, exercise: Exercise) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var choice by rememberSaveable { mutableIntStateOf(-1) }
    val startedAt = rememberSaveable { System.currentTimeMillis() }
    val timer = remember { ActiveTimer() }
    TrackActiveTime(timer)
    val position = remember(exercise) { Solver.startPosition(exercise) }
    val style = boardStyle()
    ScrollingColumn {
        Text(stringResource(if (position.sideToMove == Color.WHITE) R.string.white_to_move else R.string.black_to_move), style = MaterialTheme.typography.titleMedium)
        Text(exercise.prompt)
        if (choice < 0) HowToThink(thinkingSteps(exercise))
        BoardBox { ChessBoard(position, it, interactive = false, style = style) }
        VERDICTS.forEachIndexed { i, label ->
            val color = when {
                choice < 0 -> MaterialTheme.colorScheme.surfaceContainer
                i == exercise.answerIndex -> Good.copy(alpha = 0.35f)
                i == choice -> Bad.copy(alpha = 0.35f)
                else -> MaterialTheme.colorScheme.surfaceContainer
            }
            Panel(
                Modifier.testTag("verdict-$i"), color = color,
                onClick = if (choice >= 0) null else ({
                    choice = i
                    timer.stop()
                    val right = i == exercise.answerIndex
                    val attempt = Attempt(
                        UUID.randomUUID().toString(), exercise.id, context.sessionId, startedAt, timer.elapsedMs,
                        solved = right, wrongTries = if (right) 0 else 1, hints = 0,
                    )
                    scope.launch {
                        container.repository.record(attempt, exercise)
                        context.complete()
                    }
                }),
            ) { Text(label) }
        }
        if (choice >= 0) {
            Text(
                stringResource(if (choice == exercise.answerIndex) R.string.correct else R.string.try_again),
                color = if (choice == exercise.answerIndex) Good else Bad, fontWeight = FontWeight.SemiBold,
            )
            Text(exercise.explanation)
            Muted("Origem: ${exercise.source}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(context.next, Modifier.testTag("next-item")) { Text(stringResource(R.string.next)) }
                OutlinedButton({ nav.navigate(Routes.analysis(position.toFen())) }) { Text(stringResource(R.string.analyze)) }
            }
        } else {
            TextButton(context.next) { Text(stringResource(R.string.skip)) }
        }
    }
}

@Composable
fun ReadingItem(context: ItemContext, section: Section) {
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val style = boardStyle()
    ScrollingColumn {
        Text(section.title, style = MaterialTheme.typography.titleLarge)
        if (section.fen.isNotEmpty()) {
            val position = remember(section) { Position.fromFen(section.fen) }
            BoardBox { ChessBoard(position, it, interactive = false, style = style) }
        }
        Translatable(section.text) { RichText(it) }
        if (section.reference.isNotBlank()) Muted("${stringResource(R.string.reference)}: ${section.reference}")
        ConceptChips(section.concepts, context.services.library)
        Button(
            {
                scope.launch {
                    container.repository.markRead(section.id, System.currentTimeMillis())
                    context.next()
                }
            },
            Modifier.fillMaxWidth().testTag("next-item"),
        ) { Text("${stringResource(R.string.mark_read)} e continuar") }
        TextButton(context.next) { Text(stringResource(R.string.skip)) }
    }
}
