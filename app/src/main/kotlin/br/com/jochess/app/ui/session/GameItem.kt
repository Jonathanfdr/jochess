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
import br.com.jochess.core.Pgn
import br.com.jochess.core.PgnNode
import br.com.jochess.core.San
import br.com.jochess.exercises.Attempt
import br.com.jochess.library.ClassicGame
import br.com.jochess.library.Derived
import br.com.jochess.library.KeyMoment
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GameUi(
    val loading: Boolean = true,
    val started: Boolean = false,
    /** Number of half-moves played on the board. */
    val ply: Int = 0,
    /** Index of the next key moment still to be answered. */
    val moment: Int = 0,
    val plan: String = "",
    val guess: Move? = null,
    val answered: Boolean = false,
    val wrongTries: Int = 0,
    val hints: Int = 0,
    val message: String = "",
    val good: Boolean? = null,
    val notes: String = "",
    val closed: Boolean = false,
)

class GameViewModel(
    private val container: AppContainer,
    val game: ClassicGame,
    private val sessionId: String,
    private val onDone: () -> Unit,
) : ViewModel() {
    val parsed = Pgn.parse(game.pgn).games.first()
    val line: List<PgnNode> = parsed.mainLine()
    val moments: List<KeyMoment> = game.moments.filter { it.ply in line.indices }.sortedBy { it.ply }
    private val mutable = MutableStateFlow(GameUi())
    val state = mutable.asStateFlow()
    val timer = ActiveTimer()
    private var startedAt = System.currentTimeMillis()

    init {
        viewModelScope.launch {
            val saved = container.repository.gameProgress()[game.id]
            val resume = saved?.nextMoment?.takeIf { it in 1 until moments.size } ?: 0
            mutable.update {
                it.copy(
                    loading = false, moment = resume, notes = saved?.plans.orEmpty(),
                    ply = if (resume > 0) moments[resume - 1].ply + 1 else 0,
                )
            }
        }
    }

    val current: KeyMoment? get() = moments.getOrNull(mutable.value.moment)

    fun begin() = mutable.update { it.copy(started = true) }

    fun step(delta: Int) = mutable.update {
        // Moves beyond the pending key position stay hidden until it is answered.
        val limit = if (it.moment < moments.size && !it.closed) moments[it.moment].ply + if (it.answered) 1 else 0 else line.size
        it.copy(ply = (it.ply + delta).coerceIn(0, limit))
    }

    fun toCritical() {
        val target = current?.ply ?: return
        viewModelScope.launch {
            while (mutable.value.ply < target) {
                mutable.update { it.copy(ply = it.ply + 1) }
                delay(if (target - mutable.value.ply > 12) 90 else 320)
            }
            mutable.update { it.copy(ply = target) }
            startedAt = System.currentTimeMillis()
            timer.reset()
        }
    }

    fun plan(text: String) = mutable.update { it.copy(plan = text) }

    fun guess(move: Move) {
        val m = current ?: return
        val ui = mutable.value
        if (ui.answered || ui.ply != m.ply) return
        val played = line[m.ply].move!!
        val position = line[m.ply].parent!!.positionAfter
        val gameSan = San.toPortuguese(line[m.ply].san)
        if (move == played) {
            finishMoment(m, move, solved = true, message = "É o lance da partida: $gameSan.", good = true)
        } else if (move.uci in m.alsoGood) {
            finishMoment(m, move, solved = true, message = "Também é um bom lance segundo o Stockfish. Na partida foi $gameSan.", good = true)
        } else if (ui.wrongTries == 0) {
            val mine = San.toPortuguese(San.format(position, move))
            mutable.update { it.copy(wrongTries = 1, message = "$mine não foi o lance da partida. Compare os candidatos e tente mais uma vez.", good = false) }
        } else {
            val mine = San.toPortuguese(San.format(position, move))
            finishMoment(m, move, solved = false, message = "Você propôs $mine; na partida foi $gameSan.", good = false)
        }
    }

    fun hint() {
        val m = current ?: return
        val from = line[m.ply].move!!.from
        mutable.update { it.copy(hints = 1, message = "A peça jogada está em ${br.com.jochess.core.Square.name(from)}.", good = null) }
    }

    fun reveal() {
        val m = current ?: return
        if (mutable.value.answered) return
        finishMoment(m, null, solved = false, message = "Na partida: ${San.toPortuguese(line[m.ply].san)}.", good = false)
    }

    private fun finishMoment(m: KeyMoment, guess: Move?, solved: Boolean, message: String, good: Boolean) {
        val ui = mutable.value
        timer.stop()
        val number = m.ply / 2 + 1
        val note = if (ui.plan.isBlank()) ui.notes else (ui.notes + "\nLance $number: ${ui.plan.trim()}").trim()
        mutable.update { it.copy(guess = guess, answered = true, message = message, good = good, ply = m.ply + 1, notes = note) }
        val attempt = Attempt(
            UUID.randomUUID().toString(), Derived.momentId(game.id, m.ply), sessionId, startedAt, timer.elapsedMs,
            solved = solved, wrongTries = ui.wrongTries + if (solved) 0 else 1, hints = ui.hints,
            errors = if (solved || guess == null) emptyList() else listOf("0:${guess.uci}"),
        )
        viewModelScope.launch {
            val services = container.services()
            services.library.exercises[attempt.exerciseId]?.let { container.repository.record(attempt, it) }
            container.repository.saveGameProgress(game.id, ui.moment + 1, note, System.currentTimeMillis())
            container.changed()
        }
    }

    fun continueGame() {
        mutable.update { it.copy(moment = it.moment + 1, answered = false, guess = null, plan = "", wrongTries = 0, hints = 0, message = "", good = null) }
        if (mutable.value.moment >= moments.size) close()
    }

    /** Ends the study for now; the next visit resumes from the next key position. */
    fun close() {
        val ui = mutable.value
        mutable.update { it.copy(closed = true) }
        viewModelScope.launch {
            val reached = if (ui.answered) ui.moment + 1 else ui.moment
            container.repository.saveGameProgress(game.id, reached, ui.notes, System.currentTimeMillis())
            onDone()
        }
    }
}

@Composable
fun GameItem(context: ItemContext, game: ClassicGame) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val model = viewModel(key = "game:${context.key}") { GameViewModel(container, game, context.sessionId, context.complete) }
    val ui by model.state.collectAsStateWithLifecycle()
    TrackActiveTime(model.timer)
    val style = boardStyle()
    if (ui.loading) return
    val library = context.services.library
    val moment = model.moments.getOrNull(ui.moment).takeUnless { ui.closed }
    val position = if (ui.ply == 0) model.parsed.startPosition else model.line[ui.ply - 1].positionAfter
    val atMoment = ui.started && moment != null && !ui.answered && ui.ply == moment.ply
    val flipped = game.hero == "b"
    ScrollingColumn {
        Text(game.title, style = MaterialTheme.typography.titleMedium)
        Muted(listOf(game.event, game.opening, game.result).filter { it.isNotBlank() }.joinToString(" · "))
        if (!ui.started) {
            Text(game.context)
            if (game.plans.isNotBlank()) Labeled("Ideias a observar", game.plans)
            Muted("Você vai prever os lances das ${if (flipped) "pretas" else "brancas"} em ${model.moments.size} posições." + if (ui.moment > 0) " Retomando da ${ui.moment + 1}ª." else "")
        }
        BoardBox { m ->
            ChessBoard(
                position, m, flipped = flipped, interactive = atMoment, style = style,
                lastMove = if (ui.ply == 0) null else model.line[ui.ply - 1].move,
                arrows = ui.guess?.takeIf { ui.answered && ui.ply == (moment?.ply ?: -2) + 1 && it != model.line[ui.ply - 1].move }?.let { listOf(it) }.orEmpty(),
                onMove = model::guess,
            )
        }
        if (!ui.started) {
            Button(model::begin, Modifier.fillMaxWidth().testTag("game-start")) { Text("Começar o estudo") }
            TextButton(context.next) { Text(stringResource(R.string.skip)) }
            return@ScrollingColumn
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalIconButton({ model.step(-1) }, enabled = ui.ply > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "lance anterior") }
            FilledTonalIconButton({ model.step(1) }, enabled = ui.ply < model.line.size) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "próximo lance") }
            Text(
                if (ui.ply == 0) "Posição inicial" else "${(ui.ply - 1) / 2 + 1}${if (ui.ply % 2 == 1) "." else "..."} ${San.toPortuguese(model.line[ui.ply - 1].san)}",
                Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.SemiBold,
            )
            TextButton({ nav.navigate(Routes.analysis(position.toFen())) }) { Text(stringResource(R.string.analyze)) }
        }
        // Annotations present in the imported PGN belong to its author and are shown as written.
        if (ui.ply > 0 && model.line[ui.ply - 1].comment.isNotBlank()) Panel { Labeled("Comentário do PGN", model.line[ui.ply - 1].comment) }
        if (moment != null) {
            if (ui.ply < moment.ply) {
                Button(model::toCritical, Modifier.fillMaxWidth().testTag("to-critical")) { Text("Avançar até a próxima posição crítica") }
            }
            if (atMoment) {
                Panel(color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("Posição crítica ${ui.moment + 1} de ${model.moments.size}", fontWeight = FontWeight.Bold)
                    val side = if (position.sideToMove == Color.WHITE) "brancas" else "pretas"
                    Text(moment.question.ifBlank { "Que lance você jogaria com as $side?" })
                }
                HowToThink(
                    listOf(
                        "Que ameaças o adversário tem agora? (xeques, capturas, peças sem defesa)",
                        "Qual é a sua peça mais mal colocada, e para onde ela poderia ir?",
                        "Qual fraqueza do adversário (peão, casa, rei) você pode atacar?",
                        "Escolha o lance que serve ao plano e confira a resposta mais forte dele.",
                    ),
                )
                OutlinedTextField(ui.plan, model::plan, Modifier.fillMaxWidth(), label = { Text("Seu plano (opcional)") })
                Muted("Depois jogue o lance no tabuleiro.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(model::hint, enabled = ui.hints == 0) { Text(stringResource(R.string.hint)) }
                    OutlinedButton(model::reveal, Modifier.testTag("reveal")) { Text("Mostrar o lance") }
                }
            }
            if (ui.message.isNotBlank()) Text(ui.message, color = when (ui.good) { true -> Good; false -> Bad; null -> MaterialTheme.colorScheme.onSurface }, fontWeight = FontWeight.SemiBold)
            if (ui.answered) {
                if (ui.plan.isNotBlank()) Panel { Labeled("Seu plano", ui.plan) }
                Translatable(moment.explanation) { Text(it) }
                if (moment.alternatives.isNotBlank()) Labeled("Alternativas (Stockfish)", moment.alternatives)
                ConceptChips(moment.concepts, library)
                Button(model::continueGame, Modifier.fillMaxWidth().testTag("continue-game")) { Text("Continuar a partida") }
            }
            TextButton(model::close, Modifier.testTag("close-game")) { Text("Encerrar por hoje") }
        } else {
            Panel {
                Text(if (ui.moment >= model.moments.size) "Todas as posições críticas estudadas." else "Estudo salvo. Você continua depois.", fontWeight = FontWeight.SemiBold)
                if (ui.notes.isNotBlank()) Labeled("Seus planos anotados", ui.notes)
                if (game.plans.isNotBlank()) Labeled("Ideias da partida", game.plans)
                Muted("As posições respondidas voltam nas revisões.")
            }
            ConceptChips(game.concepts, library)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(context.next, Modifier.testTag("next-item")) { Text(stringResource(R.string.next)) }
                OutlinedButton({ nav.navigate(Routes.analysis(pgn = game.pgn)) }) { Text("Estudar a partida inteira") }
            }
        }
    }
}
