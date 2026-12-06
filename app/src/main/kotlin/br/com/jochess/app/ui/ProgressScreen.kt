package br.com.jochess.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.jochess.analytics.CategoryProgress
import br.com.jochess.analytics.Confidence
import br.com.jochess.analytics.DayActivity
import br.com.jochess.analytics.ItemStatus
import br.com.jochess.analytics.SkillEstimate
import br.com.jochess.app.R
import br.com.jochess.persistence.SkillEntity

private data class ProgressData(
    val skills: List<SkillEstimate>,
    val categories: List<CategoryProgress>,
    val days: List<DayActivity>,
    val statuses: Map<ItemStatus, Int>,
    val past: List<SkillEntity>,
    val attempts: Int,
    val timeMs: Long,
    val recent: List<String>,
)

@Composable
fun ProgressScreen() {
    val state = loaded("progress") {
        val s = services()
        val snapshot = repository.snapshot()
        val now = System.currentTimeMillis()
        val offset = java.util.TimeZone.getDefault().getOffset(now).toLong()
        ProgressData(
            s.analytics.skills(snapshot.attempts, snapshot.evidence, now),
            s.analytics.categories(snapshot.attempts, snapshot.memory, now),
            s.analytics.history(snapshot.attempts, offset),
            snapshot.memory.values.groupingBy { s.analytics.itemStatus(it, now) }.eachCount(),
            repository.skillHistory(),
            snapshot.attempts.size,
            snapshot.attempts.sumOf { it.durationMs },
            snapshot.attempts.takeLast(30).reversed().mapNotNull { a ->
                val e = s.library.exercises[a.exerciseId] ?: return@mapNotNull null
                val mark = if (a.clean) "✓" else if (a.solved) "✓ com ajuda" else "✗"
                "${formatDate(a.startedAt)}  $mark  ${s.library.books[e.bookId]?.title.orEmpty()} · ${formatDuration(a.durationMs)}"
            },
        )
    }
    Screen(stringResource(R.string.nav_progress), back = false) {
        Loading(state) { data ->
            ScrollingColumn {
                if (data.attempts == 0) Text(stringResource(R.string.first_visit))
                Panel {
                    Heading("Seu histórico")
                    Text("${data.attempts} tentativas em ${data.days.size} dia(s) de estudo · ${formatDuration(data.timeMs)} de tempo ativo")
                    Muted(
                        "${data.statuses[ItemStatus.MASTERED] ?: 0} dominados · ${data.statuses[ItemStatus.LEARNING] ?: 0} em aprendizado · " +
                            "${data.statuses[ItemStatus.REVIEW] ?: 0} a revisar · ${data.statuses[ItemStatus.FORGOTTEN] ?: 0} esquecidos",
                    )
                }
                if (data.days.isNotEmpty()) {
                    Panel {
                        Heading("Dias de estudo recentes")
                        ActivityChart(data.days.takeLast(30))
                        Muted("Exercícios por dia estudado (verde: de primeira). Dias sem estudo não aparecem.")
                    }
                }
                Heading("Habilidades")
                Muted("Estimativas separadas, calculadas só a partir do que você já resolveu e das suas partidas.")
                data.skills.forEach { SkillPanel(it, data.past.filter { p -> p.skill == it.skill.name }) }
                Heading("Por área da biblioteca")
                data.categories.forEach { c ->
                    Panel {
                        Text(c.label, fontWeight = FontWeight.SemiBold)
                        LinearProgressIndicator({ c.attempted.toFloat() / maxOf(1, c.total) }, Modifier.fillMaxWidth())
                        Muted("${c.attempted} de ${c.total} posições vistas · ${c.mastered} dominadas · ${c.forgotten} esquecidas")
                        c.accuracy?.let { Muted("${(it * 100).toInt()}% limpas · média ${formatDuration(c.averageTimeMs)} · total ${formatDuration(c.totalTimeMs)}") }
                    }
                }
                if (data.recent.isNotEmpty()) {
                    Heading(stringResource(R.string.history))
                    Panel { data.recent.forEach { Muted(it) } }
                }
            }
        }
    }
}

@Composable
private fun SkillPanel(s: SkillEstimate, past: List<SkillEntity>) {
    Panel {
        Row {
            Text(s.skill.label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            s.performance?.let { Text("≈ $it", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
        }
        s.accuracy?.takeIf { s.confidence != Confidence.NONE }?.let { LinearProgressIndicator({ it.toFloat() }, Modifier.fillMaxWidth()) }
        Muted(s.evidence)
        Muted(
            "Confiança: ${s.confidence.label}" + (s.trend?.let { t ->
                " · tendência: " + if (t > 0.08) "melhorando" else if (t < -0.08) "caindo" else "estável"
            } ?: ""),
        )
        val first = past.filter { it.performance != null }.minByOrNull { it.epochDay }
        if (first != null && s.performance != null && first.epochDay < System.currentTimeMillis() / 86_400_000L - 7) {
            Muted("Em ${formatDate(first.epochDay * 86_400_000L)}: ≈ ${first.performance} (${first.attempts} tentativas)")
        }
    }
}

@Composable
private fun ActivityChart(days: List<DayActivity>) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val max = days.maxOf { it.attempts }
    Canvas(
        Modifier.fillMaxWidth().height(90.dp).semantics {
            contentDescription = days.joinToString { "${formatDate(it.epochDay * 86_400_000L + 43_200_000L)}: ${it.attempts}" }
        },
    ) {
        val slot = size.width / maxOf(days.size, 14)
        days.forEachIndexed { i, d ->
            val h = size.height * d.attempts / max
            val clean = size.height * d.clean / max
            drawRect(base, Offset(i * slot, size.height - h), Size(slot * 0.75f, h))
            drawRect(Good, Offset(i * slot, size.height - clean), Size(slot * 0.75f, clean))
        }
    }
    Muted("Máximo no período: $max exercícios em um dia.")
}
