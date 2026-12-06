package br.com.jochess.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.ui.session.withEngine
import br.com.jochess.board.ChessBoard
import br.com.jochess.core.ChessGame
import br.com.jochess.core.Color
import br.com.jochess.core.EngineLine
import br.com.jochess.core.GameStatus
import br.com.jochess.core.Move
import br.com.jochess.core.Pgn
import br.com.jochess.core.PgnNode
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.core.SearchLimit
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AnalysisUi(
    val node: PgnNode,
    val flipped: Boolean = false,
    val engineOn: Boolean = false,
    /** Colour played by the engine, if playing against it. */
    val opponent: Color? = null,
    val lines: List<EngineLine> = emptyList(),
    /** Position the lines belong to. */
    val linesFor: String = "",
    val message: String = "",
    /** Bumped when variations are added to the tree, which is mutable. */
    val version: Int = 0,
)

/** Free analysis on a tree of variations. */
class AnalysisViewModel(private val container: AppContainer, fen: String, pgn: String) : ViewModel() {
    private val mutable: MutableStateFlow<AnalysisUi>
    val state get() = mutable.asStateFlow()
    private var job: Job? = null

    init {
        val parsed = pgn.takeIf { it.isNotBlank() }?.let { Pgn.parse(it).games.firstOrNull() }
        val root = parsed?.root ?: PgnNode(null, "", Position.parseFen(fen) ?: Position.start(), null)
        mutable = MutableStateFlow(AnalysisUi(root))
    }

    private fun path(node: PgnNode) = generateSequence(node) { it.parent }.toList().asReversed()

    fun game(node: PgnNode): ChessGame {
        val nodes = path(node)
        return ChessGame(nodes.first().positionAfter, nodes.drop(1).map { it.move!! })
    }

    private fun child(node: PgnNode, move: Move): PgnNode =
        node.children.firstOrNull { it.move == move } ?: PgnNode(move, San.format(node.positionAfter, move), node.positionAfter.play(move), node)
            .also { node.children.add(it) }

    fun play(move: Move) {
        val node = mutable.value.node
        if (!node.positionAfter.isLegal(move)) return
        mutable.update { it.copy(node = child(node, move), version = it.version + 1, message = "") }
        refresh()
    }

    fun go(node: PgnNode) {
        mutable.update { it.copy(node = node, message = "") }
        refresh()
    }

    fun back() {
        val node = mutable.value.node
        var target = node.parent ?: return
        // Against the engine, take back the reply as well.
        if (mutable.value.opponent != null && target.positionAfter.sideToMove == mutable.value.opponent) target = target.parent ?: target
        go(target)
    }

    fun flip() = mutable.update { it.copy(flipped = !it.flipped) }

    fun toggleEngine() {
        mutable.update { it.copy(engineOn = !it.engineOn, lines = emptyList()) }
        refresh()
    }

    fun playAgainstEngine() {
        val ui = mutable.value
        val opponent = if (ui.opponent == null) ui.node.positionAfter.sideToMove.opposite else null
        mutable.update { it.copy(opponent = opponent, engineOn = if (opponent != null) false else it.engineOn, lines = emptyList(), message = if (opponent != null) "Sua vez." else "") }
        refresh()
    }

    fun load(text: String) {
        val trimmed = text.trim()
        val position = Position.parseFen(trimmed)
        val root = position?.let { PgnNode(null, "", it, null) }
            ?: Pgn.parse(trimmed).games.firstOrNull()?.takeIf { it.root.children.isNotEmpty() || it.headers.containsKey("FEN") }?.root
        if (root == null) {
            mutable.update { it.copy(message = "Não reconheci uma FEN ou PGN válida.") }
        } else {
            mutable.update { it.copy(node = root, lines = emptyList(), opponent = null, message = "", version = it.version + 1) }
            refresh()
        }
    }

    fun pgn(): String {
        val g = game(mutable.value.node)
        return Pgn.write(emptyMap(), g.sanMoves(), "*", g.start)
    }

    private fun refresh() {
        job?.cancel()
        val ui = mutable.value
        val node = ui.node
        val game = game(node)
        job = viewModelScope.launch {
            val status = game.status()
            if (status != GameStatus.ONGOING) {
                mutable.update {
                    it.copy(
                        lines = emptyList(),
                        message = when (status) {
                            GameStatus.CHECKMATE -> "Xeque-mate."
                            GameStatus.STALEMATE -> "Empate por afogamento."
                            GameStatus.INSUFFICIENT_MATERIAL -> "Empate: material insuficiente."
                            GameStatus.REPETITION -> "Empate por repetição."
                            else -> "Empate pela regra dos 50 lances."
                        },
                    )
                }
                return@launch
            }
            if (ui.opponent == game.current.sideToMove) {
                delay(250)
                val skill = container.repository.setting(AppContainer.ENGINE_SKILL)?.toIntOrNull() ?: 20
                val move = container.withEngine { it.playMove(game.current, SearchLimit(moveTimeMs = 800), skill) }
                if (move == null) mutable.update { it.copy(message = "O motor não respondeu.") }
                else mutable.update { it.copy(node = child(node, move), version = it.version + 1, message = "Sua vez.") }
            } else if (ui.engineOn) {
                // Successively longer searches refine the lines while the position stays on screen.
                for (time in longArrayOf(500, 1500, 4000)) {
                    val analysis = container.withEngine { it.analyse(game.current, SearchLimit(moveTimeMs = time), 3) }
                    if (analysis == null) {
                        mutable.update { it.copy(message = "O motor não pôde ser iniciado neste aparelho.") }
                        break
                    }
                    mutable.update { it.copy(lines = analysis.lines, linesFor = game.current.toFen()) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalysisScreen(fen: String, pgn: String) {
    val container = LocalContainer.current
    val clipboard = LocalClipboardManager.current
    val model = viewModel(key = "analysis:${fen.hashCode()}:${pgn.hashCode()}") { AnalysisViewModel(container, fen, pgn) }
    val ui by model.state.collectAsStateWithLifecycle()
    val style = boardStyle()
    var loading by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val position = ui.node.positionAfter
    Screen("Análise", actions = { IconButton(model::flip) { Icon(Icons.Outlined.SwapVert, "virar tabuleiro") } }) {
        ScrollingColumn {
            BoardBox { m ->
                ChessBoard(
                    position, m, flipped = ui.flipped, style = style, lastMove = ui.node.move,
                    interactive = ui.opponent != position.sideToMove,
                    arrows = ui.lines.firstOrNull()?.takeIf { ui.engineOn && ui.linesFor == position.toFen() }?.pv?.firstOrNull()?.let { Move.fromUci(it) }?.let { listOf(it) }.orEmpty(),
                    onMove = model::play,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalIconButton({ var n = ui.node; while (n.parent != null) n = n.parent!!; model.go(n) }, enabled = ui.node.parent != null) { Icon(Icons.Filled.SkipPrevious, "início") }
                FilledTonalIconButton(model::back, enabled = ui.node.parent != null) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "lance anterior") }
                FilledTonalIconButton({ ui.node.children.firstOrNull()?.let(model::go) }, enabled = ui.node.children.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "próximo lance") }
                Spacer(Modifier.weight(1f))
                Muted(if (position.sideToMove == Color.WHITE) "Brancas jogam" else "Pretas jogam")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(ui.engineOn, model::toggleEngine, { Text("Stockfish") }, Modifier.testTag("engine-toggle"), enabled = ui.opponent == null)
                FilterChip(ui.opponent != null, model::playAgainstEngine, { Text("Jogar contra o motor") })
            }
            if (ui.message.isNotBlank()) Text(ui.message)
            if (ui.engineOn && ui.linesFor == position.toFen()) {
                ui.lines.forEach { l ->
                    Panel(Modifier.testTag("engine-line"), onClick = { l.pv.firstOrNull()?.let { Move.fromUci(it) }?.let(model::play) }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(l.score.display(position.sideToMove), fontWeight = FontWeight.Bold)
                            Text(San.toPortuguese(San.numberedLine(position, l.pv.take(10))), Modifier.weight(1f))
                        }
                        Muted("profundidade ${l.depth}")
                    }
                }
            } else if (ui.engineOn) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (ui.node.children.size > 1) {
                Muted("Variantes a partir daqui:")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ui.node.children.forEach { c -> SuggestionChip({ model.go(c) }, { Text(San.toPortuguese(c.san)) }) }
                }
            }
            val path = generateSequence(ui.node) { it.parent }.toList().asReversed().drop(1)
            if (path.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    path.forEach { n ->
                        val before = n.parent!!.positionAfter
                        val number = if (before.sideToMove == Color.WHITE) "${before.fullmoveNumber}. " else ""
                        TextButton({ model.go(n) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(number + San.toPortuguese(n.san), fontWeight = if (n === ui.node) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
            if (ui.node.comment.isNotBlank()) Panel { Labeled("Comentário do PGN", ui.node.comment) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ loading = true }) { Text("Carregar FEN/PGN") }
                TextButton({ clipboard.setText(AnnotatedString(position.toFen())) }) { Text("Copiar FEN") }
                TextButton({ clipboard.setText(AnnotatedString(model.pgn())) }) { Text("Copiar PGN") }
            }
        }
    }
    if (loading) {
        AlertDialog(
            onDismissRequest = { loading = false },
            title = { Text("Carregar posição ou partida") },
            text = { OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().height(160.dp)) },
            confirmButton = { TextButton({ model.load(input); loading = false; input = "" }) { Text("Carregar") } },
            dismissButton = { TextButton({ loading = false }) { Text("Cancelar") } },
        )
    }
}
