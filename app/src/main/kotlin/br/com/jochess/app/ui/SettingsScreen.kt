package br.com.jochess.app.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import br.com.jochess.app.BuildConfig
import br.com.jochess.app.LocalContainer
import br.com.jochess.app.R
import br.com.jochess.app.data.AppContainer
import br.com.jochess.app.data.Backups
import br.com.jochess.board.BoardTheme
import br.com.jochess.board.ChessBoard
import br.com.jochess.board.BoardStyle
import br.com.jochess.core.Position
import br.com.jochess.persistence.StudyRepository
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class SettingsData(val values: Map<String, String>, val hasKey: Boolean, val copies: List<File>)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val container = LocalContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by rememberSaveable { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var restore by remember { mutableStateOf<File?>(null) }
    var licence by remember { mutableStateOf<String?>(null) }
    val state = loaded("settings") { SettingsData(repository.settings(), !secrets.apiKey.isNullOrBlank(), Backups.localCopies(context)) }

    fun perform(action: suspend () -> String) {
        scope.launch {
            message = "Aguarde…"
            message = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("Jochess", "settings", e)
                "Não foi possível concluir: ${e.message}"
            }
        }
    }

    fun save(name: String, value: String) {
        scope.launch {
            container.repository.put(name, value, System.currentTimeMillis())
            container.changed()
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) perform { "Backup salvo (${Backups.export(container, uri)} registros)." }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) perform { "Backup restaurado: ${Backups.import(container, uri)} tentativa(s) nova(s). Nada foi apagado." }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            perform {
                container.repository.put(AppContainer.SYNC_FOLDER, uri.toString(), System.currentTimeMillis())
                Backups.sync(container).also { container.changed() }
            }
        }
    }

    Screen(stringResource(R.string.settings)) {
        Loading(state) { data ->
            val values = data.values
            ScrollingColumn {
                if (message.isNotEmpty()) Panel(color = MaterialTheme.colorScheme.secondaryContainer) { Text(message) }

                Heading("Nível")
                var rating by rememberSaveable { mutableStateOf(values[StudyRepository.RATING] ?: "1100") }
                OutlinedTextField(
                    rating, { rating = it.filter(Char::isDigit).take(4) }, label = { Text("Seu rating Rapid (ponto de partida)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
                )
                Muted("Serve apenas para a escolha inicial; depois pesam os seus resultados.")
                OutlinedButton({ rating.toIntOrNull()?.takeIf { it in 100..3000 }?.let { save(StudyRepository.RATING, it.toString()); message = "Rating salvo." } ?: kotlin.run { message = "Informe um valor entre 100 e 3000." } }) { Text("Salvar rating") }

                Heading("Tabuleiro")
                val theme = BoardTheme.entries.firstOrNull { it.name == values[AppContainer.BOARD_THEME] } ?: BoardTheme.WOOD
                val coordinates = values[AppContainer.BOARD_COORDINATES] != "false"
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BoardTheme.entries.forEach { t -> FilterChip(theme == t, { save(AppContainer.BOARD_THEME, t.name) }, { Text(t.label) }) }
                }
                BoardBox { ChessBoard(Position.start(), it.fillMaxWidth(0.6f), interactive = false, style = BoardStyle(theme, coordinates)) }
                Toggle("Coordenadas", coordinates) { save(AppContainer.BOARD_COORDINATES, it.toString()) }
                Toggle("Mostrar cronômetro nos exercícios (sem limite de tempo)", values[AppContainer.TIMER] == "true") { save(AppContainer.TIMER, it.toString()) }

                Heading("Força do motor ao jogar")
                var skill by remember(values[AppContainer.ENGINE_SKILL]) { mutableFloatStateOf(values[AppContainer.ENGINE_SKILL]?.toFloatOrNull() ?: 20f) }
                Slider(skill, { skill = it }, valueRange = 0f..20f, steps = 19, onValueChangeFinished = { save(AppContainer.ENGINE_SKILL, skill.toInt().toString()) })
                Muted("Nível ${skill.toInt()} de 20 (Stockfish Skill Level). A análise sempre usa força total.")

                Heading("Treinador com IA (opcional)")
                Muted("O aplicativo funciona sem isso. Com uma chave de API da Anthropic (cobrada na sua conta), o Treinador pode explicar e responder usando a biblioteca. A chave fica cifrada no aparelho e não entra em backups.")
                if (data.hasKey) {
                    Text("Chave configurada.")
                    OutlinedButton({ container.secrets.apiKey = ""; container.changed() }) { Text("Remover chave") }
                } else {
                    OutlinedTextField(key, { key = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Chave de API") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedButton({ container.secrets.apiKey = key; key = ""; container.changed() }, enabled = key.length > 10) { Text("Salvar chave") }
                }

                Heading("Backup")
                Muted("O histórico é salvo no aparelho. Restaurar mescla os dados: nada é apagado nem duplicado.")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ exporter.launch("jochess-backup.zip") }) { Text(stringResource(R.string.export_backup)) }
                    OutlinedButton({ importer.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_backup)) }
                }
                if (data.copies.isNotEmpty()) {
                    Muted("Cópias automáticas diárias (as 7 mais recentes):")
                    data.copies.forEach { f -> TextButton({ restore = f }) { Text("Restaurar cópia de ${formatDate(f.lastModified())}") } }
                }
                OutlinedButton({ perform { Backups.local(container); container.changed(); "Cópia local criada." } }) { Text("Criar cópia local agora") }

                Heading("Sincronização (opcional)")
                if (values[AppContainer.SYNC_FOLDER] == null) {
                    Muted("Nenhuma pasta escolhida. Escolha uma (por exemplo, de um serviço de nuvem) para mesclar o histórico entre aparelhos.")
                    OutlinedButton({ folder.launch(null) }) { Text(stringResource(R.string.sync_folder)) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ perform { Backups.sync(container) } }) { Text(stringResource(R.string.sync_now)) }
                        TextButton({ scope.launch { container.repository.remove(AppContainer.SYNC_FOLDER); container.changed() } }) { Text(stringResource(R.string.sync_off)) }
                    }
                }

                Heading("Sobre")
                Muted("Jochess ${BuildConfig.VERSION_NAME} — software livre sob GPL-3.0. Motor: Stockfish 19 (GPL-3.0). A origem e a licença de cada material aparecem na página do livro.")
                TextButton({ licence = context.assets.open("licenses.txt").bufferedReader().use { it.readText() } }) { Text("Licenças e créditos") }
            }
        }
    }
    restore?.let { f ->
        AlertDialog(
            onDismissRequest = { restore = null },
            title = { Text("Restaurar cópia") },
            text = { Text("Mesclar a cópia de ${formatDate(f.lastModified())} com o histórico atual? Nada será apagado.") },
            confirmButton = { TextButton({ restore = null; perform { "Cópia restaurada: ${Backups.restoreLocal(container, f)} tentativa(s) recuperada(s)." } }) { Text("Restaurar") } },
            dismissButton = { TextButton({ restore = null }) { Text("Cancelar") } },
        )
    }
    licence?.let { text ->
        AlertDialog(
            onDismissRequest = { licence = null },
            title = { Text("Licenças e créditos") },
            text = { ScrollingColumn(Modifier.heightIn(max = 400.dp)) { Muted(text) } },
            confirmButton = { TextButton({ licence = null }) { Text("Fechar") } },
        )
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(value, onChange)
        Text(label, Modifier.weight(1f))
    }
}
