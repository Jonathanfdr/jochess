package br.com.jochess.backup

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A row of student data: stable key, time of the last change and an opaque JSON body. */
@Serializable
data class Record(val key: String, val updatedAt: Long, val body: String)

/**
 * Complete export of the student's history. Content shipped with the app is not included: it is
 * restored by installation, and progress refers to it by stable ids.
 */
@Serializable
data class BackupData(
    val format: Int = FORMAT,
    val createdAt: Long,
    /** table name -> records */
    val tables: Map<String, List<Record>>,
) {
    val size: Int get() = tables.values.sumOf { it.size }

    companion object {
        const val FORMAT = 1
    }
}

class BackupException(message: String) : Exception(message)

object BackupCodec {
    private const val ENTRY = "jochess-backup.json"
    private const val MAX_BYTES = 200 * 1024 * 1024
    private val json = Json { ignoreUnknownKeys = true }

    fun write(data: BackupData, out: OutputStream) {
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(ENTRY))
        zip.write(json.encodeToString(BackupData.serializer(), data).toByteArray())
        zip.closeEntry()
        zip.finish()
        zip.flush()
    }

    fun read(input: InputStream): BackupData {
        val text = try {
            ZipInputStream(input).use { zip ->
                var found: String? = null
                while (found == null) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name != ENTRY) continue
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_BYTES) throw BackupException("Backup grande demais.")
                    }
                    found = out.toString("UTF-8")
                }
                found
            }
        } catch (e: java.io.IOException) {
            throw BackupException("O arquivo está corrompido ou incompleto.")
        } ?: throw BackupException("Este arquivo não é um backup do Jochess.")
        val data = try {
            json.decodeFromString(BackupData.serializer(), text)
        } catch (e: IllegalArgumentException) {
            throw BackupException("Conteúdo do backup ilegível.")
        }
        if (data.format > BackupData.FORMAT) throw BackupException("Backup criado por uma versão mais nova. Atualize o aplicativo.")
        return data
    }
}

object Merge {
    /**
     * Union of two histories by record key. When both sides have a key, the newer change wins.
     * Merging is idempotent and commutative, so repeated syncs never duplicate anything.
     */
    fun merge(a: BackupData, b: BackupData): BackupData {
        val tables = (a.tables.keys + b.tables.keys).sorted().associateWith { name ->
            val rows = HashMap<String, Record>()
            for (r in a.tables[name].orEmpty() + b.tables[name].orEmpty()) {
                val old = rows[r.key]
                if (old == null || r.updatedAt > old.updatedAt || r.updatedAt == old.updatedAt && r.body > old.body) rows[r.key] = r
            }
            rows.values.sortedBy { it.key }
        }
        return BackupData(createdAt = maxOf(a.createdAt, b.createdAt), tables = tables)
    }
}
