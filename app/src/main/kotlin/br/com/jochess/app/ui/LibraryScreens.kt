package br.com.jochess.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.jochess.analytics.ItemStatus
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.Routes
import br.com.jochess.app.data.Services
import br.com.jochess.board.ChessBoard
import br.com.jochess.core.Position
import br.com.jochess.exercises.Woodpecker
import br.com.jochess.exercises.WoodpeckerStatus
import br.com.jochess.library.*
import br.com.jochess.srs.MemoryState
import br.com.jochess.training.StudentSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class LibraryData(val services: Services, val snapshot: StudentSnapshot, val attempted: Set<String>, val now: Long) {
    val library get() = services.library
    fun status(id: String) = services.analytics.itemStatus(snapshot.memory[id], now)
}

@Composable
private fun libraryData(key: String): Load<LibraryData> = loaded("library:$key") {
    val snapshot = repository.snapshot()
    LibraryData(services(), snapshot, snapshot.attempts.mapTo(HashSet()) { it.exerciseId }, System.currentTimeMillis())
}

@Composable
private fun statusColor(status: ItemStatus) = when (status) {
    ItemStatus.NEW -> MaterialTheme.colorScheme.surfaceContainerHighest
    ItemStatus.LEARNING -> MaterialTheme.colorScheme.secondary
    ItemStatus.REVIEW -> Warn
    ItemStatus.MASTERED -> Good
    ItemStatus.FORGOTTEN -> Bad
}

/** Starts an ad-hoc session and opens it. */
@Composable
fun rememberStarter(): ((suspend () -> String?) -> Unit) {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    return { action ->
        scope.launch {
            val id = action() ?: return@launch
            withContext(Dispatchers.Main.immediate) { nav.navigate(Routes.session(id)) }
        }
    }
}

@Composable
fun LibraryScreen() {
    val nav = LocalNav.current
    var query by rememberSaveable { mutableStateOf("") }
    val state = libraryData("root")
    Screen(
        stringResource(R.string.nav_library), back = false,
        actions = { IconButton({ nav.navigate(Routes.IMPORT) }) { Icon(Icons.Outlined.FileUpload, stringResource(R.string.import_content)) } },
    ) {
        Loading(state) { data ->
            val library = data.library
            List16 {
                item {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true)
                }
                if (query.length >= 3) {
                    val q = query.trim()
                    val concepts = library.concepts.values.filter { it.name.contains(q, true) }.take(10)
                    val sections = library.sections.values.filter { it.title.contains(q, true) }.take(15)
                    val games = library.games.values.filter { it.title.contains(q, true) || it.white.contains(q, true) || it.black.contains(q, true) }.take(15)
                    items(concepts, key = { "c" + it.id }) { c -> Panel(onClick = { nav.navigate(Routes.concept(c.id)) }) { Text("Conceito: ${c.name}"); Muted(c.summary) } }
                    items(sections, key = { "s" + it.id }) { s -> Panel(onClick = { nav.navigate(Routes.section(s.id)) }) { Text(s.title); Muted(library.books[library.chapters[s.chapterId]?.bookId]?.title.orEmpty()) } }
                    items(games, key = { "g" + it.id }) { g -> GameRow(g, data) }
                    if (concepts.isEmpty() && sections.isEmpty() && games.isEmpty()) item { Muted("Nada encontrado.") }
                } else {
                    library.booksSorted().groupBy { it.category }.entries.sortedBy { e -> e.value.minOf { it.order } }.forEach { (category, books) ->
                        item(key = "cat" + category.name) { Heading(category.label) }
                        items(books, key = { it.id }) { book -> BookRow(book, data) }
                    }
                    item { Heading(stringResource(R.string.concepts)) }
                    library.concepts.values.groupBy { it.skill }.toSortedMap().forEach { (skill, list) ->
                        item(key = "skill" + skill.name) {
                            Panel {
                                Text(skill.label, fontWeight = FontWeight.SemiBold)
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    list.sortedBy { it.name }.forEach { c -> SuggestionChip({ nav.navigate(Routes.concept(c.id)) }, { Text(c.name) }) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookRow(book: Book, data: LibraryData) {
    val nav = LocalNav.current
    val library = data.library
    val exercises = library.exercisesOfBook(book.id)
    val games = library.gamesOfBook(book.id)
    val sections = library.chaptersOf(book.id).flatMap { library.sectionsOf(it.id) }
    Panel(onClick = { nav.navigate(Routes.book(book.id)) }) {
        Text(book.title, style = MaterialTheme.typography.titleMedium)
        Muted(listOf(library.authorNames(book), book.provenance.label).filter { it.isNotBlank() }.joinToString(" · "))
        val done: Int
        val total: Int
        val label: String
        when {
            games.isNotEmpty() -> {
                total = games.size; done = games.count { (data.snapshot.gameProgress[it.id] ?: 0) >= it.moments.size }; label = "partidas estudadas"
            }
            exercises.isNotEmpty() -> {
                total = exercises.size; done = exercises.count { it.id in data.attempted }; label = "exercícios praticados"
            }
            else -> {
                total = sections.size; done = sections.count { it.id in data.snapshot.readSections }; label = "seções lidas"
            }
        }
        if (total > 0) {
            LinearProgressIndicator({ done.toFloat() / total }, Modifier.fillMaxWidth())
            Muted("$done de $total $label")
        } else {
            Muted("Ainda sem conteúdo.")
        }
    }
}

@Composable
private fun GameRow(g: ClassicGame, data: LibraryData) {
    val start = rememberStarter()
    val container = LocalContainer.current
    val at = data.snapshot.gameProgress[g.id] ?: 0
    Panel(onClick = { start { container.studyGame(g.id) } }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(g.title)
                Muted("${if (g.year > 0) "${g.year} · " else ""}${g.result} · ${g.moments.size} posições críticas" + if (at > 0) " · estudadas ${minOf(at, g.moments.size)}" else "")
            }
            if (g.moments.isNotEmpty() && at >= g.moments.size) Icon(Icons.Outlined.Check, "estudada", tint = Good)
        }
    }
}

@Composable
fun BookScreen(id: String) {
    val nav = LocalNav.current
    val state = libraryData("book:$id")
    val title = (state as? Load.Ready)?.value?.library?.books?.get(id)?.title.orEmpty()
    Screen(title) {
        Loading(state) { data ->
            val library = data.library
            val book = library.books[id] ?: return@Loading
            List16 {
                item {
                    Panel {
                        Muted(library.authorNames(book))
                        Text(book.description)
                        Labeled(stringResource(R.string.reference), book.reference)
                        Labeled(stringResource(R.string.license), if (book.license.startsWith(book.provenance.label)) book.license else "${book.provenance.label}. ${book.license}")
                    }
                }
                item { Heading(stringResource(R.string.chapters)) }
                items(library.chaptersOf(id), key = { it.id }) { c ->
                    val ex = library.exercisesOfChapter(c.id).filter { it.type != ExerciseType.GAME_MOVE }
                    val games = library.gamesOfBook(id).filter { it.chapterId == c.id }
                    val sec = library.sectionsOf(c.id)
                    Panel(onClick = { nav.navigate(Routes.chapter(c.id)) }) {
                        Text(c.title, style = MaterialTheme.typography.titleSmall)
                        Muted(
                            listOfNotNull(
                                if (sec.isEmpty()) null else "${sec.size} seções",
                                if (ex.isEmpty()) null else "${ex.count { it.id in data.attempted }}/${ex.size} exercícios",
                                if (games.isEmpty()) null else "${games.size} partidas",
                            ).joinToString(" · "),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WoodpeckerPanel(setId: String, status: WoodpeckerStatus) {
    val container = LocalContainer.current
    val start = rememberStarter()
    Panel(color = MaterialTheme.colorScheme.primaryContainer) {
        Heading("Método Woodpecker · ciclo ${status.currentCycle}")
        val current = status.current
        Text("${current?.done ?: 0} de ${current?.total ?: (status.remaining.size)} resolvidos neste ciclo")
        status.cycles.forEach { c ->
            Muted(
                "Ciclo ${c.cycle}: ${c.done}/${c.total} · ${(c.accuracy * 100).toInt()}% limpos · ${formatDuration(c.timeMs)}" +
                    " · média ${formatDuration(c.averageTimeMs)}" + if (c.complete) " · completo" else "",
            )
        }
        status.referenceTimeMs?.let { Muted("Referência do método para este ciclo: cerca de ${formatDuration(it)} no total. Sem prazo.") }
        Muted("Referência em dias: ${status.referenceDays}" + (current?.let { " · este ciclo começou há ${((System.currentTimeMillis() - it.startedAt) / 86_400_000L) + 1}" } ?: ""))
        if (status.restSuggested(System.currentTimeMillis())) Muted("Ciclo concluído. O método recomenda ao menos um dia de descanso antes do próximo.")
        if (status.methodComplete) Muted("Método concluído neste conjunto. Descanse ou passe a um conjunto mais difícil.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ start { container.woodpecker(setId, false) } }) { Text("Continuar ciclo") }
            if (status.difficult.isNotEmpty()) {
                OutlinedButton({ start { container.woodpecker(setId, true) } }) { Text("Repetir ${status.difficult.size} difíceis") }
            }
        }
    }
}

@Composable
fun ChapterScreen(id: String) {
    val nav = LocalNav.current
    val container = LocalContainer.current
    val start = rememberStarter()
    val state = libraryData("chapter:$id")
    val title = (state as? Load.Ready)?.value?.library?.chapters?.get(id)?.title.orEmpty()
    Screen(title) {
        Loading(state) { data ->
            val library = data.library
            val chapter = library.chapters[id] ?: return@Loading
            val exercises = library.exercisesOfChapter(id).filter { it.type != ExerciseType.GAME_MOVE }
            val sections = library.sectionsOf(id)
            val games = library.gamesOfBook(chapter.bookId).filter { it.chapterId == id }
            val isSet = id.startsWith("woodpecker-open/") || (library.books[chapter.bookId]?.provenance == Provenance.USER_IMPORT && id.contains("woodpecker"))
            List16 {
                if (chapter.description.isNotBlank()) item { Muted(chapter.description) }
                if (isSet) item { WoodpeckerPanel(id, Woodpecker.status(id, library.exercisesOfChapter(id), data.snapshot.attempts)) }
                if (sections.isNotEmpty()) {
                    item { Heading(stringResource(R.string.sections)) }
                    items(sections, key = { it.id }) { s ->
                        Panel(onClick = { nav.navigate(Routes.section(s.id)) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.title, Modifier.weight(1f))
                                if (s.id in data.snapshot.readSections) Icon(Icons.Outlined.Check, "lido", tint = Good)
                            }
                        }
                    }
                }
                if (games.isNotEmpty()) {
                    item { Heading(stringResource(R.string.games)) }
                    items(games, key = { it.id }) { GameRow(it, data) }
                }
                if (exercises.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Heading(stringResource(R.string.exercises)) }
                            if (!isSet) Button({ start { container.practiceOrdered(chapter.title, exercises.map { it.id }) } }) { Text(stringResource(R.string.practice)) }
                        }
                    }
                    items(exercises, key = { it.id }) { e ->
                        val status = data.status(e.id)
                        Panel(onClick = { start { container.practice(chapter.title, "Exercício escolhido na biblioteca.", listOf(e.id)) } }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Dot(statusColor(status))
                                Column(Modifier.weight(1f)) {
                                    Text("${exercises.indexOf(e) + 1}. " + exerciseLabel(e, library))
                                    Muted("Dificuldade ${e.difficulty} · ${status.label}")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun exerciseLabel(e: Exercise, library: Library): String = when (e.type) {
    ExerciseType.TACTIC -> if (e.blind > 0) "Visualização" else if (e.prompt.isNotBlank()) e.prompt.take(60) else "Encontre a combinação"
    ExerciseType.PLAYOUT -> library.sections[e.sectionId]?.title?.let { "Jogar: $it" } ?: "Jogar a posição"
    ExerciseType.KEY_MOVE -> library.sections[e.sectionId]?.title?.let { "Lance chave: $it" } ?: "Lance chave"
    ExerciseType.EVALUATION -> "Avaliar a posição"
    ExerciseType.GAME_MOVE -> e.source
    ExerciseType.OPENING -> e.prompt.substringAfter(": ").substringBefore(" (")
}

@Composable
fun SectionScreen(id: String) {
    val nav = LocalNav.current
    val container = LocalContainer.current
    val scope = rememberCoroutineScope()
    val start = rememberStarter()
    val style = boardStyle()
    val state = libraryData("section:$id")
    val title = (state as? Load.Ready)?.value?.library?.sections?.get(id)?.title.orEmpty()
    Screen(title) {
        Loading(state) { data ->
            val library = data.library
            val s = library.sections[id] ?: return@Loading
            val exercises = library.exercises.values.filter { it.sectionId == id && it.type != ExerciseType.GAME_MOVE }.sortedBy { it.order }
            ScrollingColumn {
                if (s.fen.isNotEmpty()) {
                    val position = remember(s.fen) { Position.fromFen(s.fen) }
                    BoardBox { ChessBoard(position, it, interactive = false, style = style) }
                    Row { TextButton({ nav.navigate(Routes.analysis(s.fen)) }) { Text(stringResource(R.string.analyze)) } }
                }
                Translatable(s.text) { RichText(it) }
                library.games["${s.id.substringBefore("/text/")}/${s.id.substringAfterLast('/')}"]?.takeIf { "/text/" in s.id }?.let { g ->
                    OutlinedButton({ nav.navigate(Routes.analysis(pgn = g.pgn)) }) { Text("Rever a partida no tabuleiro, lance a lance") }
                }
                if (s.reference.isNotBlank()) Panel { Labeled(stringResource(R.string.reference), s.reference) }
                ConceptChips(s.concepts, library)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (exercises.isNotEmpty()) Button({ start { container.practiceOrdered(s.title, exercises.map { it.id }) } }) { Text(stringResource(R.string.practice)) }
                    if (id !in data.snapshot.readSections) {
                        OutlinedButton({ scope.launch { container.repository.markRead(id, System.currentTimeMillis()); container.changed() } }) {
                            Text(stringResource(R.string.mark_read))
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Outlined.Check, null, tint = Good); Muted("Lido") }
                    }
                }
                val siblings = library.sectionsOf(s.chapterId)
                siblings.getOrNull(siblings.indexOfFirst { it.id == id } + 1)?.let { n ->
                    TextButton({ nav.navigate(Routes.section(n.id)) }) { Text("${stringResource(R.string.next)}: ${n.title}") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConceptChips(ids: List<String>, library: Library) {
    val nav = LocalNav.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ids.mapNotNull { library.concepts[it] }.forEach { c -> SuggestionChip({ nav.navigate(Routes.concept(c.id)) }, { Text(c.name) }) }
    }
}

@Composable
fun ConceptScreen(id: String) {
    val nav = LocalNav.current
    val container = LocalContainer.current
    val start = rememberStarter()
    val state = libraryData("concept:$id")
    val title = (state as? Load.Ready)?.value?.library?.concepts?.get(id)?.name.orEmpty()
    Screen(title) {
        Loading(state) { data ->
            val library = data.library
            val c = library.concepts[id] ?: return@Loading
            val stats = data.services.analytics.concepts(data.snapshot.attempts, data.snapshot.memory, data.now)[id]
            val exercises = library.exercisesFor(id)
            ScrollingColumn {
                Muted(c.skill.label)
                Text(c.summary, style = MaterialTheme.typography.titleMedium)
                Text(c.explanation)
                Panel {
                    Heading("Seu desempenho")
                    if (stats == null) {
                        Muted("Ainda não praticado.")
                    } else {
                        Text("${stats.attempts} tentativas · ${(stats.recentAccuracy * 100).toInt()}% limpas recentes" + if (stats.mastered) " · dominado" else "")
                    }
                    Muted("Critério de domínio: 5 exercícios diferentes, 80% de acerto limpo recente e acertos em dias distintos.")
                }
                if (c.prerequisites.isNotEmpty()) { Heading("Pré-requisitos"); ConceptChips(c.prerequisites, library) }
                if (c.related.isNotEmpty()) { Heading("Relacionados"); ConceptChips(c.related, library) }
                if (exercises.isNotEmpty()) {
                    Button({
                        val ordered = exercises.filter { it.type != ExerciseType.PLAYOUT }
                            .sortedWith(compareBy({ it.id in data.attempted }, { it.difficulty })).take(15).map { it.id }
                        start { container.practice(c.name, "Prática do conceito.", ordered.ifEmpty { exercises.map { it.id } }) }
                    }) { Text("${stringResource(R.string.practice)} (${exercises.size} disponíveis)") }
                }
                val sections = library.sectionsFor(id)
                if (sections.isNotEmpty()) {
                    Heading(stringResource(R.string.sections))
                    sections.take(8).forEach { s ->
                        Panel(onClick = { nav.navigate(Routes.section(s.id)) }) { Text(s.title); Muted(library.books[library.chapters[s.chapterId]?.bookId]?.title.orEmpty()) }
                    }
                }
                val games = library.gamesFor(id).sortedBy { it.order }.take(6)
                if (games.isNotEmpty()) {
                    Heading("Em partidas clássicas")
                    games.forEach { GameRow(it, data) }
                }
            }
        }
    }
}
