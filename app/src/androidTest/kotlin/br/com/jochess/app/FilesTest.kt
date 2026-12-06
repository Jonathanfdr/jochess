package br.com.jochess.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.jochess.app.data.Backups
import br.com.jochess.app.data.Documents
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FilesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as JochessApp).container

    /** A page made only of pixels, like a scanned book, goes through on-device OCR. */
    @Test
    fun scannedPdfPagesAreRead() = runBlocking {
        val picture = Bitmap.createBitmap(1200, 600, Bitmap.Config.ARGB_8888)
        Canvas(picture).apply {
            drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 70f }
            drawText("The opposition decides", 60f, 200f, paint)
            drawText("many pawn endings", 60f, 330f, paint)
        }
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(600, 300, 1).create())
        page.canvas.drawBitmap(picture, null, android.graphics.Rect(0, 0, 600, 300), null)
        document.finishPage(page)
        val file = File(context.cacheDir, "scan-test.pdf")
        file.outputStream().use { document.writeTo(it) }
        document.close()
        val read = Documents.readPdf(context, file) { _, _ -> }
        file.delete()
        val text = read.chapters.joinToString { it.text }.lowercase()
        assertTrue(text, "opposition" in text && "endings" in text)
        assertTrue(read.warnings.isNotEmpty())
    }

    @Test
    fun backupFileCanBeWrittenAndReadBack() = runBlocking {
        container.services()
        val file = File(context.cacheDir, "backup-test.zip")
        assertTrue(Backups.export(container, Uri.fromFile(file)) >= 0)
        assertTrue(file.length() > 0)
        assertEquals(0, Backups.import(container, Uri.fromFile(file)))
        Backups.local(container)
        assertTrue(Backups.localCopies(context).isNotEmpty())
        file.delete()
        Unit
    }
}
