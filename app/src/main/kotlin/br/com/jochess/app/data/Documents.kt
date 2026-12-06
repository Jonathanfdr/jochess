package br.com.jochess.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import br.com.jochess.importer.TextChapter
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class ExtractedDocument(val chapters: List<TextChapter>, val warnings: List<String>)

/** Reading of the student's own files. Everything happens on the device. */
object Documents {
    private const val MAX_BYTES = 200L * 1024 * 1024
    private const val PAGES_PER_CHAPTER = 10
    private const val MAX_OCR_PAGES = 150

    fun displayName(context: Context, uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "arquivo"

    /** Random-access readers need a real file. */
    suspend fun copyToCache(context: Context, uri: Uri, name: String): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, name)
        context.contentResolver.openInputStream(uri)!!.use { input ->
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_BYTES) { "Arquivo grande demais (limite 200 MB)." }
                    out.write(buffer, 0, n)
                }
            }
        }
        file
    }

    /** Text of a PDF; pages without a text layer (scans) go through on-device OCR. */
    suspend fun readPdf(context: Context, file: File, progress: (Int, Int) -> Unit): ExtractedDocument = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context)
        val pages = ArrayList<String>()
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { document ->
            val stripper = PDFTextStripper()
            for (i in 1..document.numberOfPages) {
                ensureActive()
                progress(i, document.numberOfPages)
                stripper.startPage = i
                stripper.endPage = i
                pages.add(stripper.getText(document).trim())
            }
        }
        val warnings = ArrayList<String>()
        val scanned = pages.indices.filter { pages[it].length < 20 }
        if (scanned.isNotEmpty()) {
            openRenderer(file).use { renderer ->
                scanned.take(MAX_OCR_PAGES).forEachIndexed { n, i ->
                    ensureActive()
                    progress(n + 1, minOf(scanned.size, MAX_OCR_PAGES))
                    val bitmap = renderPage(renderer, i, 1600)
                    pages[i] = recognize(bitmap)
                    bitmap.recycle()
                }
            }
            warnings.add("${minOf(scanned.size, MAX_OCR_PAGES)} página(s) sem texto foram lidas por OCR; confira o resultado.")
            if (scanned.size > MAX_OCR_PAGES) warnings.add("${scanned.size - MAX_OCR_PAGES} página(s) digitalizadas ficaram sem leitura (limite por importação).")
        }
        val chapters = pages.chunked(PAGES_PER_CHAPTER).mapIndexed { i, group ->
            val first = i * PAGES_PER_CHAPTER + 1
            TextChapter("Páginas $first–${first + group.size - 1}", group.joinToString("\n\n"))
        }
        ExtractedDocument(chapters, warnings)
    }

    fun openRenderer(file: File): PdfRenderer {
        val descriptor = android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
        return PdfRenderer(descriptor)
    }

    fun renderPage(renderer: PdfRenderer, index: Int, width: Int): Bitmap = renderer.openPage(index).use { page ->
        val height = (width.toLong() * page.height / page.width).toInt().coerceIn(1, width * 4)
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.eraseColor(Color.WHITE)
            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    suspend fun readImage(context: Context, uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2400) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        requireNotNull(context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }) {
            "Imagem não reconhecida."
        }
    }

    suspend fun recognize(bitmap: Bitmap): String {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            suspendCancellableCoroutine { c ->
                client.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { c.resume(it.text) }
                    .addOnFailureListener { c.resumeWithException(it) }
            }
        } finally {
            client.close()
        }
    }
}
