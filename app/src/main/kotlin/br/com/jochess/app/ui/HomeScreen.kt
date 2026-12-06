package br.com.jochess.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Biotech
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.LocalNav
import br.com.jochess.app.R
import br.com.jochess.app.Routes
import br.com.jochess.training.SessionPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class HomeData(
    val open: SessionPlan?,
    val previews: Map<Int, SessionPlan>,
    val due: Int,
    val total: Int,
    val recentCount: Int,
    val recentClean: Int,
    val lastStudy: Long?,
)

private val DURATIONS = listOf(5, 10, 15, 30, 45, 60, 0)

@Composable
fun HomeScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var minutes by rememberSaveable { mutableIntStateOf(15) }
    var starting by remember { mutableStateOf(false) }
    val state = loaded("home") {
        val s = services()
        val snapshot = repository.snapshot()
        val now = System.currentTimeMillis()
        val recent = snapshot.attempts.takeLast(50)
        HomeData(
            repository.openSession(),
            DURATIONS.associateWith { s.composer.compose(snapshot, it, now, "preview") },
            s.composer.dueReviews(snapshot, now).size,
            snapshot.attempts.size, recent.size, recent.count { it.clean }, snapshot.attempts.lastOrNull()?.startedAt,
        )
    }
    fun go(action: suspend () -> String?) {
        if (starting) return
        starting = true
        scope.launch {
            try {
                val id = action() ?: return@launch
                withContext(Dispatchers.Main.immediate) { nav.navigate(Routes.session(id)) }
            } finally {
                starting = false
            }
        }
    }
    Screen(
        stringResource(R.string.app_name), back = false,
        actions = {
            IconButton({ nav.navigate(Routes.analysis()) }) { Icon(Icons.Outlined.Biotech, stringResource(R.string.analysis_board)) }
            IconButton({ nav.navigate(Routes.SETTINGS) }) { Icon(Icons.Outlined.Settings, stringResource(R.string.settings)) }
        },
    ) {
        Loading(state) { data ->
            ScrollingColumn {
                data.open?.takeIf { it.next != null }?.let { plan ->
                    Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
                        Heading(stringResource(R.string.continue_study))
                        Text("${plan.next!!.first.title} · ${plan.doneCount}/${plan.items.size}")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ nav.navigate(Routes.session(plan.id)) }) { Text(stringResource(R.string.resume)) }
                            TextButton({ scope.launch { container.repository.closeSession(plan.id, System.currentTimeMillis()); container.changed() } }) {
                                Text(stringResource(R.string.discard))
                            }
                        }
                    }
                }
                Heading(stringResource(R.string.time_available))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DURATIONS.forEach { m ->
                        FilterChip(
                            selected = minutes == m, onClick = { minutes = m },
                            label = { Text(if (m == 0) stringResource(R.string.free_time) else stringResource(R.string.minutes, m)) },
                        )
                    }
                }
                Button(
                    { go { container.startSession(minutes) } },
                    Modifier.fillMaxWidth().height(64.dp).testTag("study-now"), enabled = !starting,
                ) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.study_now), style = MaterialTheme.typography.titleLarge)
                }
                data.previews[minutes]?.let { plan ->
                    Panel {
                        Text(stringResource(R.string.recommendation), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                        Text(plan.headline, style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(4.dp))
                        plan.blocks.forEach { b ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${b.kind.label}: ${b.title}", fontWeight = FontWeight.Medium)
                                    Muted(b.reason)
                                }
                                Muted("~${(b.items.sumOf { it.estimateSeconds } + 30) / 60} min")
                            }
                        }
                    }
                }
                Panel {
                    Heading(stringResource(R.string.reviews_due))
                    if (data.due == 0) {
                        Muted(stringResource(R.string.no_reviews))
                    } else {
                        Text(stringResource(R.string.reviews_count, data.due))
                        OutlinedButton({ go { container.reviewNow() } }) { Text(stringResource(R.string.review_now)) }
                    }
                }
                Panel(onClick = { nav.navigate(Routes.PROGRESS) }) {
                    Heading(stringResource(R.string.evolution))
                    if (data.total == 0) {
                        Muted(stringResource(R.string.first_visit))
                    } else {
                        Text(stringResource(R.string.evolution_summary, data.total, data.recentClean * 100 / maxOf(1, data.recentCount), data.recentCount))
                        data.lastStudy?.let { Muted("Último estudo: ${formatDate(it)}") }
                    }
                }
            }
        }
    }
}
