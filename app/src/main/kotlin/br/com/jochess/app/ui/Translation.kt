package br.com.jochess.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.data.AppContainer
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
}

/** English to Portuguese translation that runs on the device; the language model is downloaded once. */
object Translations {
    private val translator: Translator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(TranslateLanguage.PORTUGUESE).build(),
        )
    }
    private val cache = HashMap<String, String>()

    /** The student asked for translations; later English texts are translated without asking again. */
    var auto by mutableStateOf(false)
    var loadedPreference = false
    private val ENGLISH = Regex("\\b(the|of|and|to|is|that|which|with|his|has|this|been|would|should)\\b", RegexOption.IGNORE_CASE)
    private val PORTUGUESE = Regex("\\b(que|não|uma|para|com|dos|das|você|mais|como|pela|pelo)\\b", RegexOption.IGNORE_CASE)

    fun looksEnglish(text: String): Boolean {
        if (text.length < 60) return false
        val en = ENGLISH.findAll(text).count()
        val pt = PORTUGUESE.findAll(text).count()
        return en >= 4 && en > pt * 2
    }

    suspend fun prepare() = translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()

    private fun translatable(paragraph: String) =
        !paragraph.startsWith("[[") && !paragraph.startsWith("▶ ") && !paragraph.startsWith("Comentário") && paragraph.any { it.isLetter() } && looksEnglishOrShort(paragraph)

    private fun looksEnglishOrShort(p: String) = !PORTUGUESE.containsMatchIn(p) || looksEnglish(p)

    /** Translates the prose of a book text and leaves diagrams, move lists and Portuguese passages alone. */
    suspend fun translate(text: String): String {
        val out = ArrayList<String>()
        for (paragraph in text.split("\n\n")) {
            if (!translatable(paragraph)) {
                out.add(paragraph)
                continue
            }
            out.add(cache.getOrPut(paragraph) { translator.translate(paragraph).await() })
        }
        return out.joinToString("\n\n")
    }
}

/**
 * Shows [text]; when it is English, offers the translation. Once the student accepts it, later texts
 * are translated on their own (the choice is kept in the settings).
 */
@Composable
fun Translatable(text: String, content: @Composable (String) -> Unit) {
    if (!Translations.looksEnglish(text)) {
        content(text)
        return
    }
    val container = LocalContainer.current
    var shown by rememberSaveable(text) { mutableStateOf<String?>(null) }
    var status by rememberSaveable(text) { mutableStateOf("") }
    var wanted by rememberSaveable(text) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        if (!Translations.loadedPreference) {
            Translations.loadedPreference = true
            Translations.auto = container.repository.setting(AppContainer.AUTO_TRANSLATE) == "true"
        }
    }
    fun keepAuto(value: Boolean) {
        Translations.auto = value
        scope.launch { container.repository.put(AppContainer.AUTO_TRANSLATE, value.toString(), System.currentTimeMillis()) }
    }
    val automatic = Translations.auto
    LaunchedEffect(text, wanted, automatic) {
        if ((wanted || automatic) && shown == null) {
            status = "Traduzindo… na primeira vez o aplicativo baixa o modelo de tradução (cerca de 30 MB)."
            runCatching {
                Translations.prepare()
                Translations.translate(text)
            }.onSuccess {
                shown = it
                status = ""
            }.onFailure {
                status = "Não foi possível traduzir agora (é preciso estar conectado na primeira vez). O original em inglês continua abaixo."
                wanted = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shown != null) {
            Muted("Tradução automática no aparelho; pode conter imprecisões. Os lances e diagramas não são traduzidos.")
            TextButton({ shown = null; wanted = false; status = "original"; keepAuto(false) }) { Text("Ver o original em inglês") }
        } else if (status.isEmpty() || status == "original") {
            Button({ wanted = true; status = ""; keepAuto(true) }) { Text("Traduzir para o português") }
        } else {
            Muted(status)
        }
        content(shown ?: text)
    }
}
