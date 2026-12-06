package br.com.jochess.app.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import br.com.jochess.analysis.GameAnalyzer
import br.com.jochess.app.JochessApp
import br.com.jochess.backup.BackupCodec
import br.com.jochess.core.Color
import br.com.jochess.core.Pgn
import br.com.jochess.engine.Stockfish
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object Backups {
    private const val SYNC_NAME = "jochess-sync.zip"
    private const val KEEP = 7

    suspend fun export(container: AppContainer, uri: Uri): Int = withContext(Dispatchers.IO) {
        val data = container.repository.export(System.currentTimeMillis())
        container.context.contentResolver.openOutputStream(uri, "wt")!!.use { BackupCodec.write(data, it) }
        data.size
    }

    suspend fun import(container: AppContainer, uri: Uri): Int = withContext(Dispatchers.IO) {
        container.services()
        val data = container.context.contentResolver.openInputStream(uri)!!.use { BackupCodec.read(it) }
        container.repository.restore(data, System.currentTimeMillis()).also { container.changed() }
    }

    /** Rotating local copy, written atomically, used to recover from a damaged history. */
    suspend fun local(container: AppContainer) = withContext(Dispatchers.IO) {
        val data = container.repository.export(System.currentTimeMillis())
        val dir = File(container.context.filesDir, "backups").apply { mkdirs() }
        val day = System.currentTimeMillis() / 86_400_000L
        val temp = File(dir, "tmp")
        temp.outputStream().use { BackupCodec.write(data, it) }
        temp.renameTo(File(dir, "auto-$day.zip"))
        dir.listFiles { f -> f.name.startsWith("auto-") }.orEmpty().sortedByDescending { it.name }.drop(KEEP).forEach { it.delete() }
    }

    fun localCopies(context: Context): List<File> =
        File(context.filesDir, "backups").listFiles { f -> f.name.startsWith("auto-") }.orEmpty().sortedByDescending { it.name }

    suspend fun restoreLocal(container: AppContainer, file: File): Int = import(container, Uri.fromFile(file))

    /**
     * Two-way sync through a folder chosen by the student (any cloud provider that exposes a folder):
     * merge what is there into this device, then write the merged history back.
     */
    suspend fun sync(container: AppContainer): String = withContext(Dispatchers.IO) {
        val folder = container.repository.setting(AppContainer.SYNC_FOLDER)
            ?: return@withContext "Nenhuma pasta de sincronização escolhida."
        val dir = DocumentFile.fromTreeUri(container.context, Uri.parse(folder))
        require(dir != null && dir.canWrite()) { "Sem acesso à pasta de sincronização." }
        val remote = dir.findFile(SYNC_NAME)
        var received = 0
        if (remote != null && remote.length() > 0) received = import(container, remote.uri)
        val target = remote ?: requireNotNull(dir.createFile("application/zip", SYNC_NAME)) { "Não foi possível criar o arquivo." }
        export(container, target.uri)
        "Sincronizado. $received tentativa(s) recebida(s) de outro aparelho."
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as JochessApp).container
        return try {
            container.services()
            if (container.repository.setting(AppContainer.SYNC_FOLDER) != null) Backups.sync(container)
            Backups.local(container)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "backup", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }
}

/** Analyses imported games with its own engine process, continuing even if the screen is closed. */
class AnalysisWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as JochessApp).container
        val ids = inputData.getStringArray(IDS).orEmpty()
        return try {
            val services = container.services()
            Stockfish.create(applicationContext, hashMb = 64).use { engine ->
                ids.forEachIndexed { index, id ->
                    val row = container.repository.ownGame(id) ?: return@forEachIndexed
                    val game = Pgn.parse(row.pgn).games.firstOrNull() ?: return@forEachIndexed
                    var last = -1
                    val report = GameAnalyzer(engine).analyse(
                        id, game, if (row.studentIsWhite) Color.WHITE else Color.BLACK, System.currentTimeMillis(),
                    ) { ply, total ->
                        val percent = if (total == 0) 100 else ply * 100 / total
                        if (percent != last) {
                            last = percent
                            setProgressAsync(workDataOf(CURRENT to id, PERCENT to percent, INDEX to index + 1, TOTAL to ids.size))
                        }
                    }
                    val rating = services.analytics.workingRating(container.repository.attempts(), 1100)
                    val label = "${row.white} × ${row.black}" + if (row.date.isNotBlank()) " (${row.date})" else ""
                    container.repository.saveAnalysis(report, GameAnalyzer.exercisesFrom(report, label, rating), System.currentTimeMillis())
                    container.changed()
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(workDataOf(ERROR to (e.message ?: "Falha na análise")))
        }
    }

    companion object {
        const val NAME = "analysis"
        const val IDS = "ids"
        const val CURRENT = "current"
        const val PERCENT = "percent"
        const val INDEX = "index"
        const val TOTAL = "total"
        const val ERROR = "error"

        fun enqueue(context: Context, ids: List<String>) {
            // Worker input is limited in size; very large batches are done in later runs.
            val data = Data.Builder().putStringArray(IDS, ids.take(100).toTypedArray()).build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<AnalysisWorker>().setInputData(data).build(),
            )
        }
    }
}
