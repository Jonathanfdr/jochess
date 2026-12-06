package br.com.jochess.importer

import br.com.jochess.core.Position
import br.com.jochess.core.Square
import br.com.jochess.library.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImporterTest {
    private val base = Library(
        listOf(
            ContentPack(
                "base", 1,
                concepts = listOf("tactics-basics", "back-rank", "mate-patterns", "classics", "opposition", "calculation")
                    .map { Concept(it, it, Skill.TACTICS, "", "") },
            ),
        ),
    )
    private val request = ImportRequest("Meu livro", "Autor", "Ref", Category.TACTICS)
    private val mate = "6k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1"

    @Test fun pgnWithFenBecomesExerciseAndReimportIsStable() {
        val pgn = "[Event \"Ex 1\"]\n[FEN \"$mate\"]\n\n1. Rd8# *\n\n[White \"A\"]\n[Black \"B\"]\n\n1. e4 e5 2. Nf3 Nc6 *\n"
        val first = ContentImporter(base).importPgn(pgn, request)
        assertEquals(1, first.exercises)
        assertEquals(1, first.games)
        assertTrue(ContentValidator.validate(first.pack, base).isEmpty())
        val again = ContentImporter(Library(listOf(first.pack) + ContentPack("base", 1, concepts = base.concepts.values.toList())))
            .importPgn(pgn, request)
        assertEquals(first.pack.exercises.map { it.id }, again.pack.exercises.map { it.id })
    }

    @Test fun duplicatesAcrossBooksAreSkipped() {
        val pgn = "[Event \"Ex\"]\n[FEN \"$mate\"]\n\n1. Rd8# *\n"
        val first = ContentImporter(base).importPgn(pgn, request)
        val merged = Library(listOf(ContentPack("base", 1, concepts = base.concepts.values.toList()), first.pack))
        val other = ContentImporter(merged).importPgn(pgn, request.copy(title = "Outro"))
        assertEquals(0, other.exercises)
        assertEquals(1, other.duplicates)
    }

    @Test fun documentTextYieldsExercisesFromFenAndSolutionInBothNotations() {
        val text = "Exercise 1\n$mate\nSolution: 1. Rd8#\n\nExercício 2\n$mate\nSolução: 1. Td8#\n\n7k/8/8/8/8/8/8/K7 w - - 0 1\nsem resposta"
        val r = ContentImporter(base).importDocument(listOf(TextChapter("Mates", text)), request)
        assertEquals(1, r.exercises)
        assertEquals(1, r.duplicates)
        assertEquals(listOf("d1d8"), r.pack.exercises.single().solution)
        assertEquals(1, r.sections)
        assertTrue(r.warnings.any { "sem solução" in it })
    }

    @Test fun readsEpubInSpineOrder() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            fun add(n: String, c: String) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
            add("OPS/b.xhtml", "<html><body><h1>Segundo</h1><p>${"texto ".repeat(20)}</p></body></html>")
            add("OPS/a.xhtml", "<html><body><h1>Primeiro</h1><p>${"texto ".repeat(20)}</p><img alt=\"$mate\" src=\"x\"/></body></html>")
            add("OPS/c.opf", "<package><manifest><item id=\"a\" href=\"a.xhtml\"/><item id=\"b\" href=\"b.xhtml\"/></manifest><spine><itemref idref=\"a\"/><itemref idref=\"b\"/></spine></package>")
        }
        val chapters = Epub.read(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(listOf("Primeiro", "Segundo"), chapters.map { it.title })
        assertEquals(1, ContentImporter.extractPositions(chapters[0].text).size)
    }

    /** Renders synthetic diagrams: each piece is a distinct pattern over the square colour. */
    private fun render(placement: String): GrayImage {
        val board = DiagramRecognizer.parsePlacement(placement)
        val cell = 40
        val pixels = IntArray(320 * 320)
        for (sq in 0..63) {
            val bg = if (Square.isLight(sq)) 230 else 150
            for (y in 0 until cell) for (x in 0 until cell) {
                var v = bg
                board[sq]?.let { p ->
                    val k = p.ordinal
                    if (x in 8..31 && y in 8..31 && (x / (2 + k % 6) + y / (2 + k / 2)) % 2 == 0) v = if (k < 6) 255 else 0
                }
                pixels[((7 - Square.rank(sq)) * cell + y) * 320 + Square.file(sq) * cell + x] = v
            }
        }
        return GrayImage(320, 320, pixels)
    }

    @Test fun diagramRecognitionAfterCalibration() {
        val recognizer = DiagramRecognizer()
        recognizer.calibrate(render(Position.START_FEN.substringBefore(' ')), Position.START_FEN)
        // A second diagram teaches each piece on the other square colour.
        val swapped = "nrbnkqrb/pppppppp/8/8/8/8/PPPPPPPP/NRBNKQRB"
        recognizer.calibrate(render(swapped), swapped)
        val target = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/2N2N2/PPPP1PPP/R1BQK2R"
        assertEquals(target, recognizer.recognize(render(target))!!.placement)
    }
}
