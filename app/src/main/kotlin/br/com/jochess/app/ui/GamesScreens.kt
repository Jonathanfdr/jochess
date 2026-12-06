package br.com.jochess.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import br.com.jochess.analysis.GameAnalyzer
import br.com.jochess.analysis.GameReport
import br.com.jochess.analysis.OnlineSources
import br.com.jochess.analysis.PlyEvaluation
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.Routes
import br.com.jochess.app.data.AnalysisWorker
import br.com.jochess.app.data.AppContainer
import br.com.jochess.board.ChessBoard
import br.com.jochess.core.Move
import br.com.jochess.core.Pgn
import br.com.jochess.core.San
import br.com.jochess.persistence.OwnGameEntity
import br.com.jochess.training.BlockKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FILE = 5 * 1024 * 1024

fun readLimited(context: android.content.Context, uri: Uri, max: Int): ByteArray =
    context.contentResolver.openInputStream(uri)!!.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            require(out.size() <= max) { "Arquivo grande demais (limite ${max / 1024 / 1024} MB)." }
        }
        out.toByteArray()
    }

/** PGN files are UTF-8 in theory and Latin-1 in many old programs. */
fun decodeText(bytes: ByteArray): String =
    runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
        .getOrElse { String(bytes, Charsets.ISO_8859_1) }

@Composable
private fun analysisWork(): WorkInfo? {
    val context = LocalContext.current
    val flow = remember { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(AnalysisWorker.NAME) }
    val infos by flow.collectAsStateWithLifecycle(emptyList())
    return infos.firstOrNull { it.state == WorkInfo.State.RUNNING } ?: infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()
}

@Composable
private fun WorkStatus(info: WorkInfo?) {
    val context = LocalContext.current
    if (info == null) return
    if (!info.state.isFinished) {
        val p = info.progress
        val percent = p.getInt(AnalysisWorker.PERCENT, 0)
        Panel {
            Text("Analisando com Stockfish… partida ${p.getInt(AnalysisWorker.INDEX, 1)} de ${p.getInt(AnalysisWorker.TOTAL, 1)}")
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
            Muted("Pode sair desta tela; a análise continua.")
            TextButton({ WorkManager.getInstance(context).cancelUniqueWork(AnalysisWorker.NAME) }) { Text("Cancelar") }
        }
    } else if (info.state == WorkInfo.State.FAILED) {
        Text("A análise falhou: ${info.outputData.getString(AnalysisWorker.ERROR) ?: "erro desconhecido"}", color = MaterialTheme.colorScheme.error)
    }
}

private data class GamesData(val games: List<OwnGameEntity>, val reports: Map<String, GameReport>, val lichess: String, val chessCom: String)

@Composable
fun GamesScreen() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paste by rememberSaveable { mutableStateOf(false) }
    var pasted by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var online by rememberSaveable { mutableStateOf<String?>(null) }
    val state = loaded("games") {
        val s = repository.settings()
        GamesData(repository.ownGames().sortedByDescending { it.importedAt }, repository.analyses(), s[AppContainer.LICHESS_USER].orEmpty(), s[AppContainer.CHESSCOM_USER].orEmpty())
    }

    fun add(source: String, user: String, produce: suspend () -> String) {
        if (busy) return
        busy = true
        message = "Importando…"
        scope.launch {
            message = try {
                val text = withContext(Dispatchers.IO) { produce() }
                val data = (state as? Load.Ready)?.value
                val name = user.ifBlank { data?.lichess.orEmpty().ifBlank { data?.chessCom.orEmpty() } }
                val before = container.repository.ownGames().map { it.id }.toSet()
                val (added, errors) = container.repository.addOwnGames(text, source, name, System.currentTimeMillis())
                container.changed()
                val new = container.repository.ownGames().map { it.id }.filter { it !in before }
                if (new.isNotEmpty()) AnalysisWorker.enqueue(context, new.take(10))
                "$added partida(s) nova(s)" + (if (errors > 0) ", $errors com erro de leitura" else "") +
                    if (new.isNotEmpty()) ". Análise iniciada (${minOf(10, new.size)})." else if (added == 0) " (já importadas ou vazias)." else "."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Não foi possível importar: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) add("arquivo", "") { decodeText(readLimited(context, uri, MAX_FILE)) }
    }
    val work = analysisWork()
    Screen(stringResource(R.string.nav_games), back = false) {
        Loading(state) { data ->
            List16 {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Muted("Importe suas partidas: o Stockfish encontra os erros, e eles viram diagnósticos e exercícios.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ file.launch(arrayOf("*/*")) }, enabled = !busy) { Text(stringResource(R.string.import_pgn_file)) }
                            OutlinedButton({ paste = true }, Modifier.testTag("paste-pgn"), enabled = !busy) { Text(stringResource(R.string.paste_pgn)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ username = data.chessCom; online = "Chess.com" }, enabled = !busy) { Text("Chess.com") }
                            OutlinedButton({ username = data.lichess; online = "Lichess" }, enabled = !busy) { Text("Lichess") }
                        }
                        if (message.isNotEmpty()) Text(message, Modifier.testTag("import-message"))
                        WorkStatus(work)
                        val pending = data.games.filter { it.id !in data.reports }
                        if (pending.isNotEmpty() && work?.state?.isFinished != false) {
                            Button({ AnalysisWorker.enqueue(context, pending.take(20).map { it.id }) }) {
                                Text("${stringResource(R.string.analyze_pending)} (${pending.size})")
                            }
                        }
                        if (data.games.isEmpty()) Muted(stringResource(R.string.no_games))
                    }
                }
                items(data.games, key = { it.id }) { g ->
                    val report = data.reports[g.id]
                    Panel(Modifier.testTag("own-game"), onClick = { nav.navigate(Routes.report(g.id)) }) {
                        Text("${g.white.ifBlank { "?" }} × ${g.black.ifBlank { "?" }}", fontWeight = FontWeight.SemiBold)
                        Muted(listOf(g.date, g.result, g.source, "você: " + if (g.studentIsWhite) "brancas" else "pretas").filter { it.isNotBlank() }.joinToString(" · "))
                        Muted(if (report == null) "Aguardando análise" else "Precisão ${report.accuracy}% · ${report.findings.size} momento(s) a rever")
                    }
                }
            }
        }
    }
    if (paste) {
        AlertDialog(
            onDismissRequest = { paste = false },
            title = { Text(stringResource(R.string.paste_pgn)) },
            text = { OutlinedTextField(pasted, { pasted = it }, Modifier.fillMaxWidth().height(220.dp).testTag("pgn-text")) },
            confirmButton = {
                TextButton({ val text = pasted; paste = false; pasted = ""; add("texto", "") { text } }, Modifier.testTag("pgn-confirm"), enabled = pasted.isNotBlank()) { Text("Importar") }
            },
            dismissButton = { TextButton({ paste = false }) { Text("Cancelar") } },
        )
    }
    online?.let { site ->
        AlertDialog(
            onDismissRequest = { online = null },
            title = { Text("Partidas do $site") },
            text = {
                Column {
                    Text("Baixa até 20 partidas recentes pela API pública oficial. Só o nome de usuário é enviado.")
                    OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), label = { Text("Nome de usuário") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton({
                    val user = username.trim()
                    online = null
                    add(site, user) {
                        val lichess = site == "Lichess"
                        val text = if (lichess) OnlineSources().lichess(user) else OnlineSources().chessCom(user)
                        container.repository.put(if (lichess) AppContainer.LICHESS_USER else AppContainer.CHESSCOM_USER, user, System.currentTimeMillis())
                        text
                    }
                }, enabled = username.isNotBlank()) { Text("Baixar") }
            },
            dismissButton = { TextButton({ online = null }) { Text("Cancelar") } },
        )
    }
}

private data class ReportData(val row: OwnGameEntity?, val report: GameReport?, val opening: String?)

@Composable
fun ReportScreen(id: String) {
    val container = LocalContainer.current
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val start = rememberStarter()
    val style = boardStyle()
    var ply by rememberSaveable { mutableIntStateOf(0) }
    val state = loaded("report:$id") {
        val row = repository.ownGame(id)
        val moves = row?.let { Pgn.parse(it.pgn).games.firstOrNull()?.mainLine()?.take(40)?.mapNotNull { n -> n.move?.uci } }.orEmpty()
        ReportData(row, repository.analyses()[id]?.takeIf { it.studentIsWhite == row?.studentIsWhite }, openingName(moves))
    }
    val work = analysisWork()
    Screen("Análise da partida") {
        Loading(state) { data ->
            val row = data.row ?: return@Loading
            val game = remember(row.pgn) { Pgn.parse(row.pgn).games.first() }
            val line = remember(game) { game.mainLine() }
            val at = ply.coerceIn(0, line.size)
            val position = if (at == 0) game.startPosition else line[at - 1].positionAfter
            val report = data.report
            // A finding is shown on the position before the move it refers to.
            val finding = report?.findings?.firstOrNull { it.ply == at }
            ScrollingColumn {
                Text("${row.white.ifBlank { "?" }} × ${row.black.ifBlank { "?" }} · ${row.result}", style = MaterialTheme.typography.titleMedium)
                data.opening?.let { Muted("Abertura: $it") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Você jogou com:")
                    listOf(true to "brancas", false to "pretas").forEach { (white, label) ->
                        FilterChip(row.studentIsWhite == white, {
                            scope.launch { container.repository.setStudentColor(id, white, System.currentTimeMillis()); container.changed() }
                        }, { Text(label) })
                    }
                }
                WorkStatus(work)
                if (report == null) {
                    Button({ AnalysisWorker.enqueue(context, listOf(id)) }, enabled = work?.state?.isFinished != false) { Text("Analisar esta partida") }
                } else {
                    Text("Precisão: ${report.accuracy}%", Modifier.testTag("accuracy"), fontWeight = FontWeight.Bold)
                    EvaluationGraph(report.evaluations, at) { ply = it }
                }
                BoardBox { m ->
                    ChessBoard(
                        position, m, flipped = !row.studentIsWhite, interactive = false, style = style,
                        lastMove = if (at == 0) null else line[at - 1].move,
                        arrows = finding?.let { Move.fromUci(it.best) }?.let { listOf(it) }.orEmpty(),
                        wrongSquares = finding?.let { Move.fromUci(it.played) }?.let { listOf(it.from, it.to) }.orEmpty(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilledTonalIconButton({ ply = at - 1 }, enabled = at > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "lance anterior") }
                    FilledTonalIconButton({ ply = at + 1 }, enabled = at < line.size) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "próximo lance") }
                    Text(
                        if (at == 0) "Posição inicial" else "${(at - 1) / 2 + 1}${if (at % 2 == 1) "." else "..."} ${San.toPortuguese(line[at - 1].san)}",
                        Modifier.weight(1f).padding(start = 8.dp),
                    )
                    TextButton({ nav.navigate(Routes.analysis(position.toFen())) }) { Text(stringResource(R.string.analyze)) }
                }
                finding?.let { f ->
                    Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text("${f.kind.label} · ${f.problem.label}", fontWeight = FontWeight.Bold)
                        Text(f.explanation)
                    }
                }
                if (report != null) {
                    val mistakes = GameAnalyzer.exercisesFrom(report, "", 1100).map { it.id }
                    if (mistakes.isNotEmpty()) {
                        Button({ start { container.practice("Erros desta partida", "Posições da sua própria partida.", mistakes, BlockKind.FOCUS) } }, Modifier.testTag("train-mistakes")) {
                            Text("${stringResource(R.string.train_mistakes)} (${mistakes.size})")
                        }
                    }
                    Heading("Momentos a rever")
                    if (report.findings.isEmpty()) Muted("Nenhum erro relevante encontrado na profundidade ${report.depth}.")
                    report.findings.forEach { f ->
                        Panel(onClick = { ply = f.ply }) {
                            val played = if (f.ply in line.indices) San.toPortuguese(line[f.ply].san) else f.played
                            Text("Lance ${f.moveNumber}: $played — ${f.kind.label}", fontWeight = FontWeight.SemiBold)
                            ConceptNames(f.concepts)
                        }
                    }
                }
                OutlinedButton({ nav.navigate(Routes.analysis(pgn = row.pgn)) }) { Text("Abrir no tabuleiro de análise") }
            }
        }
    }
}

@Composable
private fun ConceptNames(ids: List<String>) {
    val state = loaded("concept-names") { services().library.concepts.mapValues { it.value.name } }
    val names = (state as? Load.Ready)?.value.orEmpty()
    Muted(ids.mapNotNull { names[it] }.joinToString(" · "))
}

@Composable
private fun EvaluationGraph(evals: List<PlyEvaluation>, selected: Int, onSelect: (Int) -> Unit) {
    if (evals.isEmpty()) return
    val line = MaterialTheme.colorScheme.primary
    val mid = MaterialTheme.colorScheme.outline
    val back = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(
        Modifier.fillMaxWidth().height(70.dp)
            .semantics { contentDescription = "Gráfico da avaliação ao longo da partida" }
            .pointerInput(evals) { detectTapGestures { onSelect((it.x / size.width * evals.size).toInt() + 1) } },
    ) {
        drawRect(back)
        drawLine(mid, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        val path = Path()
        evals.forEachIndexed { i, e ->
            val x = size.width * (i + 1) / evals.size
            val y = size.height * (1f - e.whiteWinProbability.toFloat())
            if (i == 0) path.moveTo(0f, size.height / 2)
            path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(2.dp.toPx()))
        if (selected > 0) {
            val x = size.width * selected / evals.size
            drawLine(Warn, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        }
    }
    Muted("Acima da linha: brancas melhor.")
}
