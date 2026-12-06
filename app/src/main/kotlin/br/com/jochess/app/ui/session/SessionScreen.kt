package br.com.jochess.app.ui.session

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.data.Services
import br.com.jochess.app.ui.*
import br.com.jochess.exercises.Attempt
import br.com.jochess.library.ExerciseType
import br.com.jochess.training.ItemType
import br.com.jochess.training.SessionBlock
import br.com.jochess.training.SessionItem
import br.com.jochess.training.SessionPlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SessionUi(
    val plan: SessionPlan,
    val services: Services,
    /** Item being shown; stays on screen after it is completed until the student moves on. */
    val index: Int,
    val attempts: List<Attempt> = emptyList(),
)

class SessionViewModel(private val container: AppContainer, private val sessionId: String) : ViewModel() {
    private val mutable = MutableStateFlow<Load<SessionUi>>(Load.Loading)
    val state = mutable.asStateFlow()
    private val writes = Mutex()

    init {
        viewModelScope.launch {
            val plan = container.repository.session(sessionId)
            mutable.value = if (plan == null) {
                Load.Failed("Sessão não encontrada.")
            } else {
                val ui = SessionUi(plan, container.services(), firstOpen(plan, 0))
                Load.Ready(ui.copy(attempts = sessionAttempts()))
            }
        }
    }

    private fun firstOpen(plan: SessionPlan, from: Int): Int {
        val items = plan.items
        return (from until items.size).firstOrNull { !items[it].done } ?: items.indices.firstOrNull { !items[it].done } ?: items.size
    }

    private suspend fun sessionAttempts() = container.repository.attempts().filter { it.sessionId == sessionId }

    private fun markAt(plan: SessionPlan, index: Int): SessionPlan {
        var n = 0
        val blocks = plan.blocks.map { b -> b.copy(items = b.items.map { if (n++ == index) it.copy(done = true) else it }) }
        val updated = plan.copy(blocks = blocks)
        return updated.copy(finished = updated.next == null)
    }

    /** Persists the current item as done without leaving it. */
    fun complete(index: Int) {
        val ready = mutable.value as? Load.Ready ?: return
        if (ready.value.plan.items.getOrNull(index)?.done != false) return
        val plan = markAt(ready.value.plan, index)
        mutable.value = Load.Ready(ready.value.copy(plan = plan))
        viewModelScope.launch {
            writes.withLock {
                container.repository.saveSession(plan, System.currentTimeMillis())
                container.changed()
            }
            val attempts = sessionAttempts()
            mutable.update { s -> if (s is Load.Ready) Load.Ready(s.value.copy(attempts = attempts)) else s }
        }
    }

    fun advance() {
        val ready = mutable.value as? Load.Ready ?: return
        complete(ready.value.index)
        mutable.update { s -> if (s is Load.Ready) Load.Ready(s.value.copy(index = firstOpen(s.value.plan, s.value.index + 1))) else s }
    }
}

/** What an item screen needs from its session. */
class ItemContext(
    val sessionId: String,
    val index: Int,
    val item: SessionItem,
    val block: SessionBlock,
    val services: Services,
    val complete: () -> Unit,
    val next: () -> Unit,
) {
    val key: String get() = "$sessionId:$index"
}

@Composable
fun SessionScreen(id: String) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val model = viewModel(key = "session:$id") { SessionViewModel(container, id) }
    val state by model.state.collectAsStateWithLifecycle()
    val ui = (state as? Load.Ready)?.value
    val total = ui?.plan?.items?.size ?: 0
    val title = if (ui != null && ui.index < total) "${ui.index + 1} de $total" else ""
    Screen(title) {
        Loading(state) { s ->
            LinearProgressIndicator({ s.plan.doneCount.toFloat() / maxOf(1, s.plan.items.size) }, Modifier.fillMaxWidth())
            val item = s.plan.items.getOrNull(s.index)
            if (item == null) {
                SessionDone(s) { nav.popBackStack() }
                return@Loading
            }
            val block = remember(s.index) {
                var n = 0
                s.plan.blocks.first { b -> n += b.items.size; s.index < n }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("${block.kind.label} · ${block.title}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary, maxLines = 2)
                Muted(block.reason)
            }
            key(s.index) {
                val context = ItemContext(id, s.index, item, block, s.services, { model.complete(s.index) }, { model.advance() })
                val library = s.services.library
                when (item.type) {
                    ItemType.EXERCISE -> {
                        val e = library.exercises[item.refId]
                        when (e?.type) {
                            null -> Missing(context)
                            ExerciseType.EVALUATION -> EvaluationItem(context, e)
                            ExerciseType.PLAYOUT -> PlayoutItem(context, e)
                            else -> LineItem(context, e)
                        }
                    }
                    ItemType.GAME -> library.games[item.refId]?.let { GameItem(context, it) } ?: Missing(context)
                    ItemType.READING -> library.sections[item.refId]?.let { ReadingItem(context, it) } ?: Missing(context)
                }
            }
        }
    }
}

@Composable
private fun Missing(context: ItemContext) {
    ScrollingColumn {
        Text("Este item não está mais na biblioteca.")
        Button(context.next) { Text(stringResource(R.string.next)) }
    }
}

@Composable
private fun SessionDone(ui: SessionUi, leave: () -> Unit) {
    ScrollingColumn {
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.session_done), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.session_done_text))
        if (ui.attempts.isNotEmpty()) {
            Panel {
                val clean = ui.attempts.count { it.clean }
                Text("${ui.attempts.size} exercício(s) respondido(s), $clean sem erro nem dica.")
                Muted("Tempo ativo: ${formatDuration(ui.attempts.sumOf { it.durationMs })}")
                val weak = ui.attempts.filter { !it.clean }.mapNotNull { ui.services.library.exercises[it.exerciseId] }
                    .flatMap { it.concepts }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3)
                    .mapNotNull { ui.services.library.concepts[it.key]?.name }
                if (weak.isNotEmpty()) Muted("O que errou voltará nas revisões: ${weak.joinToString(", ")}.")
            }
        }
        Button(leave, Modifier.fillMaxWidth().testTag("session-finish")) { Text(stringResource(R.string.finish)) }
    }
}
