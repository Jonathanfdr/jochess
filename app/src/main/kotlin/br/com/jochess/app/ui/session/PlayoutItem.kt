package br.com.jochess.app.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.Routes
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.ui.*
import br.com.jochess.board.ChessBoard
import br.com.jochess.core.ChessGame
import br.com.jochess.core.Color
import br.com.jochess.core.Move
import br.com.jochess.core.San
import br.com.jochess.core.Score
import br.com.jochess.core.SearchLimit
import br.com.jochess.core.Square
import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.PlayoutJudge
import br.com.jochess.exercises.PlayoutResult
import br.com.jochess.exercises.Solver
import br.com.jochess.library.Exercise
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayoutUi(
    val game: ChessGame,
    val thinking: Boolean = false,
    val result: PlayoutResult = PlayoutResult.Ongoing,
    val message: String = "",
    val hint: Move? = null,
    val hints: Int = 0,
    val undos: Int = 0,
    val recorded: Boolean = false,
    val engineMissing: Boolean = false,
)

class PlayoutViewModel(
    private val container: AppContainer,
    private val exercise: Exercise,
    private val sessionId: String,
    private val onRecorded: () -> Unit,
) : ViewModel() {
    private val start = Solver.startPosition(exercise)
    val student: Color = start.sideToMove
    private val mutable = MutableStateFlow(PlayoutUi(ChessGame(start)))
    val state = mutable.asStateFlow()
    val timer = ActiveTimer()
    private val startedAt = System.currentTimeMillis()
    private val draftKey = "draft:$sessionId"

    init {
        viewModelScope.launch {
            val parts = container.repository.setting(draftKey)?.split('|') ?: return@launch
            if (parts.size != 4 || parts[0] != exercise.id) return@launch
            var game = ChessGame(start)
            for (u in parts[1].split(',')) game = Move.fromUci(u)?.takeIf { game.current.isLegal(it) }?.let { game.play(it) } ?: break
            mutable.update { it.copy(game = game, hints = parts[2].toIntOrNull() ?: 0, undos = parts[3].toIntOrNull() ?: 0) }
            if (game.current.sideToMove != student) reply()
        }
    }

    private fun saveDraft() {
        val ui = mutable.value
        if (ui.recorded) return
        val text = "${exercise.id}|${ui.game.moves.joinToString(",") { it.uci }}|${ui.hints}|${ui.undos}"
        container.scope.launch { container.repository.put(draftKey, text, System.currentTimeMillis()) }
    }

    fun move(move: Move) {
        val ui = mutable.value
        if (ui.thinking || ui.result != PlayoutResult.Ongoing || ui.game.current.sideToMove != student) return
        if (!ui.game.current.isLegal(move)) return
        mutable.update { it.copy(game = it.game.play(move), thinking = true, hint = null, message = "") }
        saveDraft()
        viewModelScope.launch { reply() }
    }

    private suspend fun evaluate(game: ChessGame): Score? = container.withEngine { engine ->
        val score = engine.analyse(game.current, SearchLimit(moveTimeMs = 600)).score
        if (game.current.sideToMove == student) score else -score
    }

    private suspend fun reply() {
        mutable.update { it.copy(thinking = true) }
        var game = mutable.value.game
        var result = PlayoutJudge.judge(game, exercise.goal, student, evaluate(game))
        if (result == PlayoutResult.Ongoing && game.current.sideToMove != student) {
            val skill = container.repository.setting(AppContainer.ENGINE_SKILL)?.toIntOrNull() ?: 20
            val move = container.withEngine { it.playMove(game.current, SearchLimit(moveTimeMs = 700), skill) }
            if (move == null) {
                mutable.update { it.copy(thinking = false, engineMissing = true, message = "O motor não respondeu.") }
                return
            }
            val san = San.toPortuguese(San.format(game.current, move))
            game = game.play(move)
            mutable.update { it.copy(game = game, message = "Stockfish: $san") }
            result = PlayoutJudge.judge(game, exercise.goal, student, evaluate(game))
        }
        mutable.update { it.copy(thinking = false, result = result) }
        saveDraft()
        if (result != PlayoutResult.Ongoing) record(result is PlayoutResult.Success)
    }

    private suspend fun record(success: Boolean) {
        val ui = mutable.value
        if (ui.recorded) return
        mutable.update { it.copy(recorded = true) }
        timer.stop()
        container.repository.record(
            Attempt(
                UUID.randomUUID().toString(), exercise.id, sessionId, startedAt, timer.elapsedMs,
                solved = success, wrongTries = ui.undos, hints = ui.hints,
            ),
            exercise,
        )
        container.repository.remove(draftKey)
        onRecorded()
    }

    fun undo() {
        val ui = mutable.value
        if (ui.thinking || ui.result != PlayoutResult.Ongoing || ui.game.moves.isEmpty()) return
        var game = ui.game.undo()
        if (game.current.sideToMove != student) game = game.undo()
        mutable.update { it.copy(game = game, undos = it.undos + 1, hint = null, message = "Lance retomado (conta como erro).") }
        saveDraft()
    }

    fun hint() {
        val ui = mutable.value
        if (ui.thinking || ui.result != PlayoutResult.Ongoing) return
        mutable.update { it.copy(thinking = true) }
        viewModelScope.launch {
            val best = container.withEngine { it.analyse(ui.game.current, SearchLimit(moveTimeMs = 900)).bestMove }
            mutable.update {
                it.copy(thinking = false, hint = best, hints = it.hints + if (best != null) 1 else 0, message = if (best == null) "Sem sugestão." else "Sugestão: peça em ${Square.name(best.from)} para ${Square.name(best.to)}.")
            }
            saveDraft()
        }
    }

    fun giveUp() {
        if (mutable.value.thinking) return
        mutable.update { it.copy(result = PlayoutResult.Failure("Exercício encerrado.")) }
        viewModelScope.launch { record(false) }
    }

    /** Plays again without recording, to practise the technique. */
    fun again() {
        mutable.update { PlayoutUi(ChessGame(start), recorded = it.recorded) }
    }

    fun retryEngine() {
        mutable.update { it.copy(engineMissing = false, message = "") }
        viewModelScope.launch { reply() }
    }
}

@Composable
fun PlayoutItem(context: ItemContext, exercise: Exercise) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val model = viewModel(key = "playout:${context.key}") { PlayoutViewModel(container, exercise, context.sessionId, context.complete) }
    val ui by model.state.collectAsStateWithLifecycle()
    TrackActiveTime(model.timer)
    val style = boardStyle()
    val section = context.services.library.sections[exercise.sectionId]
    ScrollingColumn {
        Text(section?.title ?: "Jogue contra o motor", style = MaterialTheme.typography.titleMedium)
        if (exercise.prompt.isNotBlank()) Text(exercise.prompt)
        Muted("Objetivo: ${exercise.goal.label}. Você joga com as ${if (model.student == Color.WHITE) "brancas" else "pretas"}.")
        BoardBox { m ->
            ChessBoard(
                ui.game.current, m, flipped = model.student == Color.BLACK,
                interactive = !ui.thinking && ui.result == PlayoutResult.Ongoing,
                lastMove = ui.game.lastMove, hintSquares = ui.hint?.let { listOf(it.from, it.to) }.orEmpty(),
                style = style, onMove = model::move,
            )
        }
        if (ui.thinking) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (ui.message.isNotBlank()) Text(ui.message)
        if (ui.engineMissing) Button(model::retryEngine) { Text("Tentar o motor novamente") }
        when (val r = ui.result) {
            is PlayoutResult.Success -> Text(r.reason, Modifier.testTag("verdict"), color = Good, fontWeight = FontWeight.Bold)
            is PlayoutResult.Failure -> Text(r.reason, Modifier.testTag("verdict"), color = Bad, fontWeight = FontWeight.Bold)
            PlayoutResult.Ongoing -> Unit
        }
        if (ui.result == PlayoutResult.Ongoing) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(model::undo, enabled = !ui.thinking && ui.game.moves.isNotEmpty()) { Text("Voltar lance") }
                OutlinedButton(model::hint, enabled = !ui.thinking) { Text(stringResource(R.string.hint)) }
                TextButton(model::giveUp, Modifier.testTag("reveal"), enabled = !ui.thinking) { Text("Encerrar") }
            }
            if (!ui.recorded) TextButton(context.next) { Text(stringResource(R.string.skip)) }
            else Button(context.next) { Text(stringResource(R.string.next)) }
        } else {
            if (exercise.explanation.isNotBlank()) Text(exercise.explanation)
            if (exercise.solution.isNotEmpty()) Labeled("Linha de referência (Stockfish)", Solver.solutionText(exercise))
            ConceptChips(exercise.concepts, context.services.library)
            Muted("Origem: ${exercise.source}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(context.next, Modifier.testTag("next-item")) { Text(stringResource(R.string.next)) }
                OutlinedButton(model::again) { Text("Jogar de novo") }
                OutlinedButton({ nav.navigate(Routes.analysis(ui.game.current.toFen())) }) { Text(stringResource(R.string.analyze)) }
            }
        }
        if (section != null) {
            var open by remember { mutableStateOf(false) }
            TextButton({ open = !open }) { Text(if (open) "Ocultar explicação" else "Ler a explicação da posição") }
            if (open) RichText(section.text)
        }
    }
}
