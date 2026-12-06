package br.com.jochess.importer

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipInputStream

/** Reads the reading order and text of an EPUB without external libraries. */
object Epub {
    private const val MAX_ENTRY = 8 * 1024 * 1024
    private const val MAX_TOTAL = 64 * 1024 * 1024

    fun read(input: InputStream): List<TextChapter> {
        val files = HashMap<String, String>()
        var total = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                if (entry.isDirectory || !name.lowercase().let { it.endsWith("html") || it.endsWith(".htm") || it.endsWith(".opf") || it.endsWith(".xml") }) continue
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    total += n
                    require(out.size() <= MAX_ENTRY && total <= MAX_TOTAL) { "EPUB grande demais para importar." }
                }
                files[name] = out.toString("UTF-8")
            }
        }
        val opfName = files.keys.firstOrNull { it.endsWith(".opf") } ?: throw IllegalArgumentException("Arquivo EPUB inválido.")
        val opf = files.getValue(opfName)
        val base = opfName.substringBeforeLast('/', "")
        fun attr(tag: String, name: String) = Regex("\\b$name\\s*=\\s*[\"']([^\"']*)[\"']").find(tag)?.groupValues?.get(1)
        val manifest = Regex("<item\\b[^>]*>").findAll(opf).mapNotNull { m ->
            val id = attr(m.value, "id") ?: return@mapNotNull null
            val href = attr(m.value, "href") ?: return@mapNotNull null
            id to URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
        }.toMap()
        val spine = Regex("<itemref\\b[^>]*>").findAll(opf).mapNotNull { attr(it.value, "idref") }.toList()
        return spine.mapIndexedNotNull { i, ref ->
            val href = manifest[ref] ?: return@mapIndexedNotNull null
            val path = if (base.isEmpty()) href else "$base/$href"
            val html = files[path] ?: return@mapIndexedNotNull null
            val title = Regex("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>").find(html)?.groupValues?.get(1)?.let { text(it) }
                ?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            val body = text(html)
            if (body.length < 40) null else TextChapter(title.ifEmpty { "Parte ${i + 1}" }.take(120), body)
        }
    }

    fun text(html: String): String {
        var s = html.replace(Regex("(?is)<(script|style|head)\\b.*?</\\1>"), " ")
        // Diagrams are often published with the FEN in the alternative text.
        s = s.replace(Regex("(?is)<img\\b[^>]*\\balt\\s*=\\s*\"([^\"]*/[^\"]*/[^\"]*)\"[^>]*>"), " $1 ")
        s = s.replace(Regex("(?i)</(p|div|h\\d|li|tr)>|<br\\s*/?>"), "\n\n")
        s = s.replace(Regex("(?s)<[^>]+>"), "")
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
        s = s.replace(Regex("&#(x?)([0-9a-fA-F]+);")) {
            val code = it.groupValues[2].toIntOrNull(if (it.groupValues[1].isEmpty()) 10 else 16)
            if (code == null || !Character.isValidCodePoint(code)) "" else String(Character.toChars(code))
        }
        s = s.replace("&amp;", "&")
        return s.lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
