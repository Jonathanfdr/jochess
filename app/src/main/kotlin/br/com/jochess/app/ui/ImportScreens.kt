package br.com.jochess.app.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import br.com.jochess.app.data.Documents
import br.com.jochess.board.ChessBoard
import br.com.jochess.board.PieceIcon
import br.com.jochess.core.Piece
import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.core.Square
import br.com.jochess.importer.ContentImporter
import br.com.jochess.importer.DiagramRecognizer
import br.com.jochess.importer.DiagramTemplate
import br.com.jochess.importer.Epub
import br.com.jochess.importer.GrayImage
import br.com.jochess.importer.ImportRequest
import br.com.jochess.importer.ImportResult
import br.com.jochess.importer.TextChapter
import br.com.jochess.library.Category
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class ImportUi(
    val busy: Boolean = false,
    val status: String = "",
    val preview: ImportResult? = null,
    val installedBook: String = "",
)

class ImportViewModel(private val container: AppContainer) : ViewModel() {
    private val mutable = MutableStateFlow(ImportUi())
    val state = mutable.asStateFlow()

    fun read(uri: Uri, request: ImportRequest) {
        if (mutable.value.busy) return
        mutable.value = ImportUi(busy = true, status = "Lendo o arquivo…")
        viewModelScope.launch {
            mutable.value = try {
                val context = container.context
                val name = Documents.displayName(context, uri)
                val lower = name.lowercase()
                val titled = request.copy(title = request.title.ifBlank { name.substringBeforeLast('.') })
                val library = container.services().library
                val result = withContext(Dispatchers.IO) {
                    val importer = ContentImporter(library)
                    when {
                        lower.endsWith(".pdf") -> {
                            val file = Documents.copyToCache(context, uri, "import.pdf")
                            try {
                                val doc = Documents.readPdf(context, file) { page, total ->
                                    mutable.update { it.copy(status = "Lendo página $page de $total…") }
                                }
                                val r = importer.importDocument(doc.chapters, titled)
                                r.copy(warnings = doc.warnings + r.warnings)
                            } finally {
                                file.delete()
                            }
                        }
                        lower.endsWith(".epub") -> importer.importDocument(context.contentResolver.openInputStream(uri)!!.use { Epub.read(it) }, titled)
                        else -> {
                            val text = decodeText(readLimited(context, uri, 20 * 1024 * 1024))
                            if (lower.endsWith(".pgn") || text.trimStart().startsWith("[Event")) importer.importPgn(text, titled)
                            else importer.importDocument(listOf(TextChapter(titled.title, text)), titled)
                        }
                    }
                }
                ImportUi(preview = result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                ImportUi(status = "O arquivo é grande demais para a memória deste aparelho. Divida-o em partes.")
            } catch (e: Exception) {
                android.util.Log.e("Jochess", "import", e)
                ImportUi(status = "Não foi possível importar: ${e.message}")
            }
        }
    }

    fun confirm() {
        val result = mutable.value.preview ?: return
        mutable.update { it.copy(busy = true, status = "Gravando…") }
        viewModelScope.launch {
            container.installUserPack(result.pack)
            mutable.value = ImportUi(status = "Material adicionado à biblioteca.", installedBook = result.pack.books.first().id)
        }
    }

    fun cancel() {
        mutable.value = ImportUi()
    }
}

private val IMPORT_CATEGORIES = listOf(Category.TACTICS, Category.ENDGAMES, Category.CLASSICS, Category.STRATEGY, Category.OPENINGS, Category.CALCULATION)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImportScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val model = viewModel(key = "import") { ImportViewModel(container) }
    val ui by model.state.collectAsStateWithLifecycle()
    var title by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var reference by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Category.TACTICS) }
    var woodpecker by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.read(uri, ImportRequest(title, author, reference, category, woodpecker))
    }
    Screen(stringResource(R.string.import_content)) {
        ScrollingColumn {
            Text("Adicione à sua biblioteca arquivos que você possui: PGN, PDF, EPUB ou texto. O processamento é feito no aparelho.")
            Muted("São reconhecidos: partidas PGN (com comentários), posições em FEN seguidas da solução e o texto para leitura. Diagramas impressos podem ser lidos pela ferramenta abaixo.")
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Título do livro ou coleção") }, singleLine = true)
            OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth(), label = { Text("Autor") }, singleLine = true)
            OutlinedTextField(reference, { reference = it }, Modifier.fillMaxWidth(), label = { Text("Referência (edição, editora, ano)") })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IMPORT_CATEGORIES.forEach { c -> FilterChip(category == c, { category = c }, { Text(c.label) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(woodpecker, { woodpecker = it })
                Text("Tratar os exercícios como um conjunto Woodpecker (ciclos na ordem do livro)")
            }
            Button({ picker.launch(arrayOf("*/*")) }, enabled = !ui.busy) { Text("Escolher arquivo") }
            OutlinedButton({ nav.navigate(Routes.DIAGRAM) }, enabled = !ui.busy) { Text("Ler diagrama de uma página (PDF ou imagem)") }
            if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (ui.status.isNotEmpty()) Text(ui.status)
            ui.preview?.let { r ->
                Panel {
                    Heading(r.pack.books.firstOrNull()?.title.orEmpty())
                    Text("${r.exercises} exercício(s) · ${r.games} partida(s) · ${r.sections} seção(ões) de leitura")
                    if (r.duplicates > 0) Muted("${r.duplicates} item(ns) já presentes na biblioteca foram ignorados.")
                    r.warnings.take(12).forEach { Muted("• $it") }
                    if (r.warnings.size > 12) Muted("… e mais ${r.warnings.size - 12} aviso(s).")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(model::confirm, enabled = !ui.busy && r.exercises + r.games + r.sections > 0) { Text("Adicionar à biblioteca") }
                        TextButton(model::cancel) { Text("Cancelar") }
                    }
                }
            }
            if (ui.installedBook.isNotEmpty()) Button({ nav.navigate(Routes.book(ui.installedBook)) }) { Text("Abrir o material") }
        }
    }
}

// ---------------------------------------------------------------- Diagrams

private const val EMPTY_PLACEMENT = "8/8/8/8/8/8/8/8"

private fun crop(bitmap: Bitmap, left: Int, top: Int, side: Int): GrayImage {
    val pixels = IntArray(side * side)
    bitmap.getPixels(pixels, 0, side, left, top, side, side)
    for (i in pixels.indices) {
        val p = pixels[i]
        pixels[i] = (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
    }
    return GrayImage(side, side, pixels)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagramScreen() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val style = boardStyle()
    var pdf by remember { mutableStateOf<File?>(null) }
    var pages by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var from by remember { mutableStateOf<Offset?>(null) }
    var side by remember { mutableFloatStateOf(0f) }
    var viewWidth by remember { mutableFloatStateOf(1f) }
    var board by remember { mutableStateOf<GrayImage?>(null) }
    var placement by rememberSaveable { mutableStateOf(EMPTY_PLACEMENT) }
    var brush by remember { mutableStateOf<Piece?>(null) }
    var whiteToMove by rememberSaveable { mutableStateOf(true) }
    var moves by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("Diagramas") }
    var author by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var uncertain by remember { mutableStateOf(emptyList<Int>()) }

    suspend fun templates(): List<DiagramTemplate> = container.repository.setting(AppContainer.DIAGRAMS)
        ?.let { runCatching { Json.decodeFromString(ListSerializer(DiagramTemplate.serializer()), it) }.getOrNull() }.orEmpty()

    fun showPage(index: Int) {
        val file = pdf ?: return
        scope.launch {
            bitmap = withContext(Dispatchers.IO) { Documents.openRenderer(file).use { Documents.renderPage(it, index, 1600) } }
            page = index
            from = null
            board = null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                status = ""
                board = null
                from = null
                if (Documents.displayName(context, uri).lowercase().endsWith(".pdf")) {
                    val file = Documents.copyToCache(context, uri, "diagram.pdf")
                    pdf = file
                    pages = withContext(Dispatchers.IO) { Documents.openRenderer(file).use { it.pageCount } }
                    showPage(0)
                } else {
                    pdf = null
                    pages = 0
                    bitmap = Documents.readImage(context, uri)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = "Não foi possível abrir: ${e.message}"
            }
        }
    }

    Screen("Leitura de diagramas") {
        ScrollingColumn {
            Muted(
                "1. Abra a página. 2. Arraste um quadrado exatamente sobre o tabuleiro (brancas embaixo). 3. Confira ou monte a posição. " +
                    "4. Informe a solução e salve. Cada diagrama confirmado ensina o reconhecedor a ler os próximos do mesmo livro.",
            )
            Button({ picker.launch(arrayOf("application/pdf", "image/*")) }) { Text("Abrir PDF ou imagem") }
            if (status.isNotEmpty()) Text(status)
            if (pages > 1) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ showPage(page - 1) }, enabled = page > 0) { Text("‹") }
                    Text("Página ${page + 1} de $pages")
                    OutlinedButton({ showPage(page + 1) }, enabled = page < pages - 1) { Text("›") }
                    OutlinedButton({ showPage((page + 10).coerceAtMost(pages - 1)) }) { Text("+10") }
                }
            }
            bitmap?.let { image ->
                val shown = remember(image) { image.asImageBitmap() }
                // Horizontal drags select; vertical scrolling of the page still works outside the image.
                Canvas(
                    Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height)
                        .pointerInput(image) {
                            // The square is anchored where the finger went down, not where the drag was detected.
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val start = down.position
                                fun select(at: Offset) {
                                    val d = at - start
                                    side = maxOf(abs(d.x), abs(d.y))
                                    from = Offset(if (d.x < 0) start.x - side else start.x, if (d.y < 0) start.y - side else start.y)
                                }
                                val first = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
                                board = null
                                select(first.position)
                                // Follow the finger up to and including the position where it is lifted.
                                while (true) {
                                    val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                                    change.consume()
                                    select(change.position)
                                    if (!change.pressed) break
                                }
                            }
                        },
                ) {
                    viewWidth = size.width
                    drawImage(shown, IntOffset.Zero, IntSize(image.width, image.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()))
                    from?.let { o ->
                        drawRect(Color(0xFF2E7D32), o, Size(side, side), style = Stroke(3.dp.toPx()))
                        for (i in 1..7) {
                            drawLine(Color(0x662E7D32), Offset(o.x + side * i / 8, o.y), Offset(o.x + side * i / 8, o.y + side))
                            drawLine(Color(0x662E7D32), Offset(o.x, o.y + side * i / 8), Offset(o.x + side, o.y + side * i / 8))
                        }
                    }
                }
                Button(
                    {
                        val o = from ?: return@Button
                        val scale = image.width / viewWidth
                        val s = (side * scale).toInt()
                        val left = (o.x * scale).toInt().coerceIn(0, image.width - 1)
                        val top = (o.y * scale).toInt().coerceIn(0, image.height - 1)
                        val fit = minOf(s, image.width - left, image.height - top)
                        if (fit < 80) {
                            status = "Seleção pequena demais."
                            return@Button
                        }
                        scope.launch {
                            val gray = withContext(Dispatchers.Default) { crop(image, left, top, fit) }
                            board = gray
                            val result = withContext(Dispatchers.Default) { DiagramRecognizer(templates()).recognize(gray) }
                            if (result == null) {
                                placement = EMPTY_PLACEMENT
                                uncertain = emptyList()
                                status = "Primeiro diagrama deste tipo: monte a posição abaixo. Os próximos serão reconhecidos."
                            } else {
                                placement = result.placement
                                uncertain = result.uncertain
                                status = "Posição reconhecida (confiança mínima ${(result.confidence * 100).toInt()}%). Confira antes de salvar."
                            }
                        }
                    },
                    enabled = from != null && side > 40f,
                ) { Text("Usar a seleção") }
            }
            if (board != null) {
                val pieces = remember(placement) { DiagramRecognizer.parsePlacement(placement) }
                val preview = remember(placement) { Position.parseFen("$placement w - - 0 1") }
                Muted("Escolha uma peça (ou a borracha) e toque nas casas.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    "KQRBNPkqrbnp".forEach { c ->
                        val piece = Piece.fromFen(c)!!
                        Surface(onClick = { brush = piece }, color = if (brush == piece) MaterialTheme.colorScheme.primaryContainer else Color(0xFFBBA27E)) {
                            PieceIcon(piece, Modifier.padding(2.dp).size(40.dp))
                        }
                    }
                    FilterChip(brush == null, { brush = null }, { Text("Borracha") })
                }
                BoardBox { m ->
                    EditorBoard(pieces, uncertain, m) { sq ->
                        val next = pieces.copyOf()
                        next[sq] = if (next[sq] == brush) null else brush
                        placement = DiagramRecognizer.writePlacement(next)
                        uncertain = uncertain - sq
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(whiteToMove, { whiteToMove = true }, { Text("Brancas jogam") })
                    FilterChip(!whiteToMove, { whiteToMove = false }, { Text("Pretas jogam") })
                }
                OutlinedTextField(moves, { moves = it }, Modifier.fillMaxWidth(), label = { Text("Solução (ex.: 1. Dxh7+ Rxh7 2. Th3#)") })
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Livro ou coleção") }, singleLine = true)
                OutlinedTextField(author, { author = it }, Modifier.fillMaxWidth(), label = { Text("Autor") }, singleLine = true)
                if (preview == null) Muted("A posição precisa ter exatamente um rei de cada cor e ser legal.")
                Button(
                    {
                        scope.launch {
                            val fen = "$placement ${if (whiteToMove) "w" else "b"} - - 0 1"
                            val position = Position.parseFen(fen)
                            if (position == null) {
                                status = "Posição inválida: confira os reis e o lado que joga."
                                return@launch
                            }
                            val solution = ContentImporter.readMoves(position, moves)
                            if (solution.isEmpty()) {
                                status = "Não reconheci a solução. Use notação algébrica (Dxh7+, Cf3, e4…)."
                                return@launch
                            }
                            val gray = board ?: return@launch
                            val recognizer = DiagramRecognizer(templates())
                            withContext(Dispatchers.Default) { recognizer.calibrate(gray, placement) }
                            container.repository.put(
                                AppContainer.DIAGRAMS, Json.encodeToString(ListSerializer(DiagramTemplate.serializer()), recognizer.templates), System.currentTimeMillis(),
                            )
                            val request = ImportRequest(title.ifBlank { "Diagramas" }, author, "", Category.TACTICS)
                            val key = br.com.jochess.importer.stableId(position.key())
                            val result = ContentImporter(container.services().library)
                                .importDocument(listOf(TextChapter("Diagrama $key", "$fen\nSolução: ${San.line(position, solution).joinToString(" ")}")), request)
                            if (result.exercises == 0) {
                                status = if (result.duplicates > 0) "Esse exercício já está na biblioteca." else "Não foi possível criar o exercício."
                                return@launch
                            }
                            // All diagrams of a book live in one chapter, without the generated reading page.
                            val bookId = result.pack.books.first().id
                            val chapter = result.pack.chapters.first().copy(id = "$bookId/diagrams", title = "Diagramas lidos", order = 1)
                            container.installUserPack(
                                result.pack.copy(chapters = listOf(chapter), sections = emptyList(), exercises = result.pack.exercises.map { it.copy(chapterId = chapter.id, order = (System.currentTimeMillis() / 1000).toInt()) }),
                            )
                            status = "Exercício salvo em \"${request.title}\". Recorte o próximo diagrama."
                            moves = ""
                            board = null
                            from = null
                        }
                    },
                    enabled = preview != null && moves.isNotBlank(),
                ) { Text("Salvar exercício") }
                if (preview != null) {
                    TextButton({ nav.navigate(Routes.analysis("$placement ${if (whiteToMove) "w" else "b"} - - 0 1")) }) { Text(stringResource(R.string.analyze)) }
                }
            }
        }
    }
}

/** Board for arranging pieces freely, valid or not. */
@Composable
private fun EditorBoard(pieces: Array<Piece?>, marked: List<Int>, modifier: Modifier, onTap: (Int) -> Unit) {
    Column(modifier) {
        for (rank in 7 downTo 0) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                for (file in 0..7) {
                    val sq = Square.of(file, rank)
                    val base = if (Square.isLight(sq)) Color(0xFFEFDDBD) else Color(0xFFB08560)
                    Surface(
                        onClick = { onTap(sq) }, modifier = Modifier.weight(1f).fillMaxHeight(),
                        color = if (sq in marked) Color(0xFFE9A23B) else base, shape = androidx.compose.ui.graphics.RectangleShape,
                    ) { pieces[sq]?.let { PieceIcon(it, Modifier.fillMaxSize()) } }
                }
            }
        }
    }
}
