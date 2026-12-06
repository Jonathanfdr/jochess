package br.com.jochess.app.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
import br.com.jochess.core.Color
import br.com.jochess.core.Move
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.Hint
import br.com.jochess.exercises.MoveVerdict
import br.com.jochess.exercises.Solver
import br.com.jochess.exercises.SolverState
import br.com.jochess.library.Exercise
import br.com.jochess.library.ExerciseType
import br.com.jochess.srs.MemoryState
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LineUi(
    val solver: SolverState,
    /** Position shown while a move is being animated or checked. */
    val transient: Position? = null,
    val transientMove: Move? = null,
    val busy: Boolean = true,
    val message: String = "",
    val good: Boolean? = null,
    val hint: Hint? = null,
    val wrong: List<Int> = emptyList(),
    val history: List<Attempt> = emptyList(),
    val review: MemoryState? = null,
    /** Replaying the exercise after it was already recorded. */
    val practiceOnly: Boolean = false,
    val timerVisible: Boolean = false,
    /** Ply of the solution being looked at after the exercise ended. */
    val browse: Int? = null,
)

class LineViewModel(
    private val container: AppContainer,
    private val exercise: Exercise,
    private val sessionId: String,
    private val setId: String,
    private val cycle: Int,
    private val onRecorded: () -> Unit,
) : ViewModel() {
    private val mutable = MutableStateFlow(LineUi(Solver.initial(exercise)))
    val state = mutable.asStateFlow()
    var timer = ActiveTimer()
        private set
    private var startedAt = System.currentTimeMillis()
    private val draftKey = "draft:$sessionId"
    private var job: Job? = null

    init {
        viewModelScope.launch {
            restoreDraft()
            val history = container.repository.attempts().filter { it.exerciseId == exercise.id }
            val visible = container.repository.setting(AppContainer.TIMER) == "true"
            mutable.update { it.copy(history = history, timerVisible = visible) }
            animateSetup()
        }
    }

    private suspend fun animateSetup() {
        if (exercise.setupMove.isNotEmpty() && mutable.value.solver.played.size == exercise.blind) {
            mutable.update { it.copy(transient = Position.fromFen(exercise.fen), busy = true) }
            delay(650)
        }
        mutable.update { it.copy(transient = null, busy = false) }
    }

    /** An exercise interrupted halfway (app closed, call received) resumes where it was. */
    private suspend fun restoreDraft() {
        val parts = container.repository.setting(draftKey)?.split('|') ?: return
        if (parts.size != 8 || parts[0] != exercise.id) return
        fun list(s: String) = s.split(',').filter { it.isNotEmpty() }
        val restored = runCatching {
            SolverState(
                exercise, ply = parts[1].toInt(), wrongTries = parts[2].toInt(), hints = parts[3].toInt(),
                errors = list(parts[4]), played = list(parts[5]),
            ).also { it.position }
        }.getOrNull() ?: return
        timer = ActiveTimer(parts[6].toLongOrNull() ?: 0)
        timer.resume()
        startedAt = parts[7].toLongOrNull() ?: startedAt
        mutable.update { it.copy(solver = restored) }
    }

    private fun saveDraft(s: SolverState) {
        if (mutable.value.practiceOnly) return
        val text = listOf(exercise.id, s.ply, s.wrongTries, s.hints, s.errors.joinToString(","), s.played.joinToString(","), timer.elapsedMs, startedAt)
            .joinToString("|")
        container.scope.launch { container.repository.put(draftKey, text, System.currentTimeMillis()) }
    }

    fun move(move: Move) {
        val ui = mutable.value
        if (ui.busy || ui.solver.finished) return
        val before = ui.solver.position
        // Visualization input is free: complete the promotion and reject impossible moves politely.
        val legal = if (before.isLegal(move)) move else before.legalMoves().firstOrNull { it.from == move.from && it.to == move.to }
        if (legal == null) {
            mutable.update { it.copy(message = "Esse lance não é possível na posição imaginada.", good = null) }
            return
        }
        val (next, verdict) = Solver.attempt(ui.solver, legal)
        job = viewModelScope.launch {
            when (verdict) {
                MoveVerdict.ILLEGAL -> Unit
                MoveVerdict.WRONG -> {
                    val blind = exercise.blind > 0
                    mutable.update {
                        it.copy(busy = true, transient = if (blind) null else before.play(legal), transientMove = if (blind) null else legal, message = "Verificando…", good = null, hint = null)
                    }
                    val equal = exercise.type != ExerciseType.OPENING && exercise.type != ExerciseType.GAME_MOVE && container.isEquallyGood(before, legal)
                    if (equal) {
                        mutable.update { it.copy(busy = false, transient = null, transientMove = null, message = "Pelo Stockfish esse lance também é bom, mas o material pede outro. Procure-o — não conta como erro.") }
                    } else {
                        mutable.update { it.copy(solver = next, message = "Não é esse. Tente de novo.", good = false, wrong = listOf(legal.from, legal.to)) }
                        saveDraft(next)
                        delay(600)
                        mutable.update { it.copy(busy = false, transient = null, transientMove = null, wrong = emptyList()) }
                    }
                }
                MoveVerdict.CORRECT -> {
                    val reply = next.played.size - ui.solver.played.size > 1
                    mutable.update {
                        it.copy(solver = next, busy = true, transient = if (reply && exercise.blind == 0) before.play(legal) else null, transientMove = legal, message = "Correto — continue.", good = true, hint = null)
                    }
                    saveDraft(next)
                    if (reply) delay(500)
                    val announced = if (exercise.blind > 0 && reply) " O adversário responde ${San.toPortuguese(San.format(before.play(legal), Move.fromUci(next.played.last())!!))}." else ""
                    mutable.update { it.copy(busy = false, transient = null, transientMove = null, message = "Correto — continue.$announced") }
                }
                MoveVerdict.SOLVED -> {
                    mutable.update { it.copy(solver = next, hint = null, message = "Resolvido!", good = true, transient = null, transientMove = null) }
                    record(next)
                }
            }
        }
    }

    private suspend fun record(final: SolverState) {
        timer.stop()
        if (mutable.value.practiceOnly) {
            mutable.update { it.copy(busy = false) }
            return
        }
        val attempt = Solver.toAttempt(final, UUID.randomUUID().toString(), startedAt, timer.elapsedMs, sessionId, setId, cycle)
        val review = container.repository.record(attempt, exercise)
        container.repository.remove(draftKey)
        mutable.update { it.copy(busy = false, review = review, history = it.history + attempt) }
        onRecorded()
    }

    fun hint() {
        val (next, hint) = Solver.hint(mutable.value.solver)
        if (hint != null) {
            mutable.update { it.copy(solver = next, hint = hint, message = hint.text, good = null) }
            saveDraft(next)
        }
    }

    fun reveal() {
        val ui = mutable.value
        if (ui.solver.finished || ui.busy) return
        val next = Solver.reveal(ui.solver)
        mutable.update { it.copy(solver = next, message = "Veja a solução.", good = false, hint = null, busy = true) }
        viewModelScope.launch { record(next) }
    }

    fun repeat() {
        job?.cancel()
        timer.reset()
        mutable.update { LineUi(Solver.initial(exercise), history = it.history, review = it.review, practiceOnly = true, timerVisible = it.timerVisible) }
        viewModelScope.launch { animateSetup() }
    }

    fun browse(ply: Int) = mutable.update { it.copy(browse = ply.coerceIn(0, it.solver.played.size)) }
}

@Composable
fun LineItem(context: ItemContext, exercise: Exercise) {
    val container = LocalContainer.current
    val model = viewModel(key = "line:${context.key}") {
        LineViewModel(container, exercise, context.sessionId, context.item.setId, context.item.cycle, context.complete)
    }
    val ui by model.state.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val style = boardStyle()
    TrackActiveTime(model.timer)
    val s = ui.solver
    val start = remember(exercise) { s.startPosition }
    val student = if (exercise.blind % 2 == 0) start.sideToMove else start.sideToMove.opposite
    val browse = ui.browse
    val position: Position
    val last: Move?
    if (s.finished && browse != null) {
        position = s.played.take(browse).fold(start) { p, u -> p.play(Move.fromUci(u)!!) }
        last = s.played.getOrNull(browse - 1)?.let { Move.fromUci(it) }
    } else {
        position = ui.transient ?: s.displayPosition
        last = ui.transientMove
            ?: if (ui.transient != null || (exercise.blind > 0 && !s.finished)) null
            else (s.played.lastOrNull() ?: exercise.setupMove.ifEmpty { null })?.let { Move.fromUci(it) }
    }
    ScrollingColumn {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (exercise.type) {
                        ExerciseType.OPENING -> "Jogue os lances dos dois lados"
                        else -> stringResource(if (student == Color.WHITE) R.string.white_to_move else R.string.black_to_move)
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                if (exercise.prompt.isNotBlank()) Text(exercise.prompt)
                if (exercise.goal.label.isNotBlank()) Muted("Objetivo: ${exercise.goal.label}")
            }
            if (ui.timerVisible && !s.finished) Text(formatDuration(elapsedSeconds(model.timer) * 1000), style = MaterialTheme.typography.titleMedium)
        }
        if (!s.finished) {
            val lesson = context.services.library.sections[exercise.sectionId]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HowToThink(thinkingSteps(exercise)) }
                if (lesson != null) TextButton({ nav.navigate(Routes.section(lesson.id)) }) { Text("Rever a lição") }
            }
        }
        if (exercise.blind > 0 && !s.finished) {
            Panel {
                Text("Imagine, sem mover: " + San.toPortuguese(San.numberedLine(start, exercise.solution.take(exercise.blind))), fontWeight = FontWeight.SemiBold)
            }
        }
        BoardBox { m ->
            ChessBoard(
                position, m, flipped = student == Color.BLACK && exercise.type != ExerciseType.OPENING,
                interactive = !ui.busy && !s.finished,
                freeInput = exercise.blind > 0 && !s.finished,
                lastMove = last,
                hintSquares = ui.hint?.let { listOf(it.from, it.to) }.orEmpty(),
                wrongSquares = ui.wrong,
                style = style,
                onMove = model::move,
            )
        }
        if (ui.message.isNotBlank()) {
            Text(ui.message, Modifier.testTag("verdict"), color = when (ui.good) { true -> Good; false -> Bad; null -> MaterialTheme.colorScheme.onSurface }, fontWeight = FontWeight.SemiBold)
        }
        if (!s.finished) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(model::hint, enabled = !ui.busy && s.hints < 2) { Text(stringResource(R.string.hint)) }
                OutlinedButton(model::reveal, Modifier.testTag("reveal"), enabled = !ui.busy) { Text(stringResource(R.string.show_solution)) }
                TextButton(context.next) { Text(stringResource(R.string.skip)) }
            }
        } else {
            val shown = browse ?: s.played.size
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton({ model.browse(shown - 1) }, enabled = shown > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "lance anterior") }
                FilledTonalIconButton({ model.browse(shown + 1) }, enabled = shown < s.played.size) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "próximo lance") }
                Spacer(Modifier.weight(1f))
                Button(context.next, Modifier.testTag("next-item"), enabled = !ui.busy) { Text(stringResource(R.string.next)) }
            }
            Labeled(stringResource(R.string.solution_label), Solver.solutionText(exercise))
            val alternatives = exercise.alternatives.entries.mapNotNull { (ply, moves) ->
                val at = exercise.solution.take(ply).fold(start) { p, u -> p.play(Move.fromUci(u)!!) }
                val text = moves.mapNotNull { u -> Move.fromUci(u)?.takeIf { at.isLegal(it) }?.let { San.toPortuguese(San.format(at, it)) } }
                if (text.isEmpty()) null else "no ${ply / 2 + 1}º lance: ${text.joinToString(", ")}"
            }
            if (alternatives.isNotEmpty()) Muted("Também aceitos ${alternatives.joinToString("; ")}")
            if (exercise.explanation.isNotBlank()) Translatable(exercise.explanation) { Text(it) }
            val library = context.services.library
            ConceptChips(exercise.concepts, library)
            Muted("Origem: " + exercise.source.ifBlank { library.books[exercise.bookId]?.title.orEmpty() })
            ui.review?.let { Muted("Próxima revisão: " + if (it.dueAt - it.lastReviewAt < 86_400_000L) "ainda hoje" else formatDate(it.dueAt)) }
            if (ui.history.isNotEmpty()) {
                Muted("${stringResource(R.string.history)}: " + ui.history.takeLast(5).joinToString(" · ") {
                    "${formatDate(it.startedAt)} ${if (it.clean) "✓" else if (it.solved) "✓ com ajuda" else "✗"} ${formatDuration(it.durationMs)}"
                })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(model::repeat) { Text("Refazer") }
                OutlinedButton({ nav.navigate(Routes.analysis(start.toFen())) }) { Text(stringResource(R.string.analyze)) }
                library.sections[exercise.sectionId]?.let { sec -> TextButton({ nav.navigate(Routes.section(sec.id)) }) { Text("Ver o texto") } }
            }
        }
    }
}
