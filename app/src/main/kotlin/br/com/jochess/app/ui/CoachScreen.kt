package br.com.jochess.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import br.com.jochess.coach.Answer
import br.com.jochess.coach.ChatTurn
import br.com.jochess.coach.ClaudeTutor
import br.com.jochess.coach.Diagnosis
import br.com.jochess.coach.Recommendation
import br.com.jochess.coach.Report
import br.com.jochess.coach.TutorException
import br.com.jochess.training.BlockKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private data class CoachData(val report: Report, val older: List<Pair<Long, Diagnosis>>, val hasKey: Boolean, val library: br.com.jochess.library.Library)

data class Exchange(val question: String, val answer: Answer?, val error: String = "")

/** Keeps the conversation while moving between screens. */
class ChatViewModel(private val container: AppContainer) : ViewModel() {
    private val mutable = MutableStateFlow<List<Exchange>>(emptyList())
    val state = mutable.asStateFlow()

    fun ask(question: String, useAi: Boolean) {
        val q = question.trim()
        if (q.isEmpty() || mutable.value.lastOrNull()?.let { it.answer == null && it.error.isEmpty() } == true) return
        val history = mutable.value.filter { it.answer != null }.flatMap { listOf(ChatTurn(true, it.question), ChatTurn(false, it.answer!!.text)) }
        mutable.update { it + Exchange(q, null) }
        viewModelScope.launch {
            val done = try {
                val services = container.services()
                val key = container.secrets.apiKey
                if (useAi && !key.isNullOrBlank()) {
                    val snapshot = container.repository.snapshot()
                    val report = services.coach.report(snapshot, System.currentTimeMillis())
                    val facts = "Rating declarado: ${snapshot.declaredRating}. ${report.summary}\n" +
                        report.diagnoses.joinToString("\n") { "- ${it.title}: ${it.evidence}" }
                    Exchange(q, ClaudeTutor(key, services.tutor).answer(q, history, facts))
                } else {
                    Exchange(q, services.tutor.answer(q))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TutorException) {
                Exchange(q, container.services().tutor.answer(q), "${e.message} Abaixo, a resposta da biblioteca.")
            } catch (e: Exception) {
                android.util.Log.e("Jochess", "tutor", e)
                Exchange(q, null, "Não foi possível responder: ${e.message}")
            }
            mutable.update { it.dropLast(1) + done }
        }
    }
}

@Composable
fun CoachScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val start = rememberStarter()
    val chat = viewModel(key = "chat") { ChatViewModel(container) }
    val exchanges by chat.state.collectAsStateWithLifecycle()
    var question by rememberSaveable { mutableStateOf("") }
    var useAi by rememberSaveable { mutableStateOf(true) }
    var showOlder by rememberSaveable { mutableStateOf(false) }
    val state = loaded("coach") {
        val s = services()
        val now = System.currentTimeMillis()
        val snapshot = repository.snapshot()
        val report = s.coach.report(snapshot, now)
        repository.saveSkills(s.analytics.skills(snapshot.attempts, snapshot.evidence, now), now)
        repository.saveFindings(
            report.diagnoses.map { it.key to Json.encodeToString(Diagnosis.serializer(), it) },
            report.recommendations.map { it.key to Json.encodeToString(Recommendation.serializer(), it) },
            now,
        )
        val current = report.diagnoses.map { it.key }.toSet()
        val older = repository.diagnosisHistory().filter { it.key !in current }.sortedByDescending { it.updatedAt }.distinctBy { it.key }.take(20)
            .mapNotNull { row -> runCatching { row.updatedAt to Json.decodeFromString(Diagnosis.serializer(), row.json) }.getOrNull() }
        CoachData(report, older, !secrets.apiKey.isNullOrBlank(), s.library)
    }
    Screen(stringResource(R.string.nav_coach), back = false) {
        Loading(state) { data ->
            ScrollingColumn {
                Panel(color = MaterialTheme.colorScheme.primaryContainer) { Text(data.report.summary) }
                if (data.report.recommendations.isNotEmpty()) Heading(stringResource(R.string.recommendations))
                data.report.recommendations.forEach { r ->
                    Panel {
                        Labeled(stringResource(R.string.what), r.what)
                        Labeled(stringResource(R.string.why), r.why)
                        Labeled(stringResource(R.string.material), r.material.joinToString("\n").ifEmpty { "—" })
                        Labeled(stringResource(R.string.deficiency), r.deficiency)
                        Labeled(stringResource(R.string.evidence_of_improvement), r.success)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (r.exerciseIds.isNotEmpty()) {
                                Button({ start { container.practice(r.what, r.why, r.exerciseIds, BlockKind.FOCUS) } }) { Text(stringResource(R.string.practice)) }
                            }
                            if (r.sectionId.isNotEmpty()) OutlinedButton({ nav.navigate(Routes.section(r.sectionId)) }) { Text(stringResource(R.string.read)) }
                            TextButton({ nav.navigate(Routes.concept(r.concept)) }) { Text("Conceito") }
                        }
                    }
                }
                if (data.report.diagnoses.isNotEmpty()) Heading(stringResource(R.string.diagnoses))
                data.report.diagnoses.forEach { d ->
                    Panel(onClick = if (d.concept in data.library.concepts) ({ nav.navigate(Routes.concept(d.concept)) }) else null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Dot(if (d.positive) Good else Warn)
                            Text(d.title, fontWeight = FontWeight.SemiBold)
                        }
                        Text(d.text)
                        Muted(d.evidence)
                    }
                }
                if (data.older.isNotEmpty()) {
                    TextButton({ showOlder = !showOlder }) { Text("Diagnósticos anteriores (${data.older.size})") }
                    if (showOlder) data.older.forEach { (at, d) -> Panel { Text(d.title); Muted("Visto pela última vez em ${formatDate(at)}. ${d.evidence}") } }
                }
                Heading(stringResource(R.string.ask_coach))
                Muted(
                    if (data.hasKey && useAi) "Com IA: sua pergunta, trechos da biblioteca e um resumo do seu desempenho são enviados à API da Anthropic usando a sua chave."
                    else "Sem rede: a resposta cita trechos da biblioteca instalada.",
                )
                if (data.hasKey) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(useAi, { useAi = it })
                        Text(stringResource(R.string.use_ai))
                    }
                }
                exchanges.forEach { x ->
                    Panel(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(x.question, fontWeight = FontWeight.SemiBold)
                        if (x.error.isNotEmpty()) Text(x.error, color = MaterialTheme.colorScheme.error)
                        val a = x.answer
                        if (a == null && x.error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (a != null) {
                            if (a.fromAi) Muted("Explicação gerada por IA — não é texto de nenhum autor.")
                            androidx.compose.foundation.text.selection.SelectionContainer { Text(a.text) }
                            if (a.references.isNotEmpty()) Muted("Referências da biblioteca:")
                            a.references.forEach { ref ->
                                TextButton({
                                    if (ref.sectionId.isNotEmpty()) nav.navigate(Routes.section(ref.sectionId))
                                    else if (ref.conceptId.isNotEmpty()) nav.navigate(Routes.concept(ref.conceptId))
                                }) { Text(ref.label) }
                            }
                        }
                    }
                }
                OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth().testTag("question"), label = { Text(stringResource(R.string.ask)) })
                Button({ chat.ask(question, useAi); question = "" }, Modifier.testTag("ask"), enabled = question.isNotBlank()) { Text(stringResource(R.string.ask)) }
            }
        }
    }
}
