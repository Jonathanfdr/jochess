package br.com.jochess.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.data.AppContainer
import br.com.jochess.board.BoardStyle
import br.com.jochess.board.BoardTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

/** Loads screen data and reloads it whenever the stored data changes. */
class LoaderViewModel<T>(private val container: AppContainer, private val loader: suspend AppContainer.() -> T) : ViewModel() {
    private val mutable = MutableStateFlow<Load<T>>(Load.Loading)
    val state = mutable.asStateFlow()

    init {
        viewModelScope.launch {
            container.revision.collectLatest {
                mutable.value = try {
                    Load.Ready(container.loader())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("Jochess", "load", e)
                    Load.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }
}

@Composable
fun <T> loaded(key: String, loader: suspend AppContainer.() -> T): Load<T> {
    val container = LocalContainer.current
    val model = viewModel(key = key) { LoaderViewModel(container, loader) }
    val state by model.state.collectAsStateWithLifecycle()
    return state
}

@Composable
fun <T> Loading(state: Load<T>, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Ready -> content(state.value)
        is Load.Failed -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) { Text(state.message, color = MaterialTheme.colorScheme.error) }
        Load.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.loading_library))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(
    title: String,
    back: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                if (back) IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            },
            actions = actions,
            windowInsets = WindowInsets(0),
        )
        content()
    }
}

@Composable
fun ScrollingColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun List16(content: LazyListScope.() -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = Color.Unspecified, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).let { if (onClick != null) it.clickable(onClick = onClick) else it },
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.surfaceContainer else color,
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

@Composable
fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Labeled(label: String, text: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Dot(color: Color) {
    Box(Modifier.size(10.dp).background(color, RoundedCornerShape(50)))
}

@Composable
fun boardStyle(): BoardStyle {
    val state = loaded("board-style") {
        val s = repository.settings()
        BoardStyle(
            BoardTheme.entries.firstOrNull { it.name == s[AppContainer.BOARD_THEME] } ?: BoardTheme.WOOD,
            s[AppContainer.BOARD_COORDINATES] != "false",
        )
    }
    return (state as? Load.Ready)?.value ?: BoardStyle()
}

/** Keeps the board square and leaves room for text on short or landscape screens. */
@Composable
fun BoardBox(modifier: Modifier = Modifier, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
        val limit = (configuration.screenHeightDp * 0.62f).dp
        content(Modifier.size(minOf(maxWidth, limit, 640.dp)))
    }
}

@Composable
private fun BookDiagram(spec: String) {
    val placement = spec.substringBefore('@')
    val position = remember(placement) { br.com.jochess.core.Position.parseFen("$placement w - - 0 1") } ?: return
    val last = remember(spec) { spec.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { br.com.jochess.core.Move.fromUci(it) } }
    val style = boardStyle()
    BoardBox { br.com.jochess.board.ChessBoard(position, it.fillMaxWidth(0.9f), interactive = false, lastMove = last, style = style) }
}

/** Book text with inline diagrams marked as [[img:file]] or [[fen:placement]]. */
@Composable
fun RichText(text: String, imageDir: String = "content/img/capablanca") {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val parts = remember(text) { text.split(Regex("(?=\\[\\[(?:img|fen):)|(?<=]])")) }
        for (part in parts) {
            val image = Regex("^\\[\\[img:([^]]+)]]$").find(part.trim())?.groupValues?.get(1)
            val diagram = Regex("^\\[\\[fen:([^]]+)]]$").find(part.trim())?.groupValues?.get(1)
            if (diagram != null) {
                BookDiagram(diagram)
            } else if (image != null) {
                val bitmap = remember(image) {
                    runCatching { context.assets.open("$imageDir/$image").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }.getOrNull()
                }
                if (bitmap != null) {
                    Box(Modifier.fillMaxWidth(), Alignment.Center) {
                        Image(bitmap, "Diagrama do livro", Modifier.widthIn(max = 340.dp).fillMaxWidth(0.9f).background(Color.White), contentScale = ContentScale.FillWidth)
                    }
                }
            } else if (part.isNotBlank()) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (paragraph in part.trim().split("\n\n")) {
                            if (paragraph.startsWith("▶ ")) {
                                Text(paragraph.removePrefix("▶ "), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            } else {
                                Text(paragraph, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "${s}s" else if (s < 3600) "${s / 60}min ${s % 60}s" else "${s / 3600}h ${(s % 3600) / 60}min"
}

fun formatDate(ms: Long): String =
    java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault()).format(java.util.Date(ms))

/** A short checklist the student can open before answering; closed by default so it never gets in the way. */
@Composable
fun HowToThink(steps: List<String>) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    TextButton({ open = !open }) { Text(if (open) "Esconder o roteiro" else "Como pensar neste exercício") }
    if (open) {
        Panel {
            steps.forEachIndexed { i, s -> Text("${i + 1}. $s") }
        }
    }
}

fun thinkingSteps(e: br.com.jochess.library.Exercise): List<String> = when (e.type) {
    br.com.jochess.library.ExerciseType.TACTIC -> listOf(
        "Veja quem está em perigo: peças suas sem defesa e peças do adversário sem defesa.",
        "Liste os lances forçados: xeques, depois capturas, depois ameaças.",
        "Para cada candidato, procure a melhor resposta do adversário antes de decidir.",
        "Só jogue quando a sequência inteira fizer sentido; se não achar, procure um motivo (garfo, cravada, desvio…).",
    )
    br.com.jochess.library.ExerciseType.EVALUATION -> listOf(
        "Material: conte o que cada lado tem. Uma peça a mais costuma decidir.",
        "Segurança do rei: algum rei está exposto, sem peões à frente ou sem roque?",
        "Atividade: de que lado as peças estão mais bem colocadas e quais ainda estão paradas?",
        "Estrutura de peões: procure peões passados, isolados ou dobrados.",
        "Com tudo isso, escolha uma das cinco faixas. Equilíbrio exige fatores que se compensam.",
    )
    br.com.jochess.library.ExerciseType.OPENING -> listOf(
        "A cada lance, pergunte: ele ocupa o centro, desenvolve uma peça ou prepara o roque?",
        "Entenda a resposta do adversário em vez de decorar: o que ele quer com ela?",
        "Se errar, olhe a explicação do lance e repita a linha em voz alta.",
    )
    br.com.jochess.library.ExerciseType.PLAYOUT, br.com.jochess.library.ExerciseType.KEY_MOVE -> listOf(
        "Leia o objetivo: dar mate, ganhar o peão, empatar ou promover.",
        "Localize os reis e os peões. No final, o rei é uma peça ativa.",
        "Antes de mover, imagine a resposta do adversário e se existe afogamento ou perpétuo.",
        "Se travar, use Dica ou volte à lição com o botão “Rever a lição”.",
    )
    br.com.jochess.library.ExerciseType.GAME_MOVE -> listOf(
        "Que ameaças o adversário tem?",
        "Qual é o seu plano e qual peça ainda não participa dele?",
        "Que lance serve ao plano sem criar fraquezas?",
    )
}
