package br.com.jochess.importer

import br.com.jochess.core.Piece
import br.com.jochess.core.Square
import kotlinx.serialization.Serializable
import kotlin.math.sqrt

/** Grayscale image, values 0..255, row major from the top left. */
class GrayImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(pixels.size == width * height)
    }
}

@Serializable
data class DiagramTemplate(val piece: Char?, val light: Boolean, val features: List<Float>)

data class RecognizedDiagram(
    /** Piece placement field of a FEN. */
    val placement: String,
    /** Confidence of the least certain square, 0..1. */
    val confidence: Float,
    val uncertain: List<Int>,
)

/**
 * Recognises printed diagrams by comparison with squares the student has already labelled. Books use a
 * single diagram font, so calibrating with one or two diagrams of the same book is enough for the rest.
 */
class DiagramRecognizer(templates: List<DiagramTemplate> = emptyList()) {
    private val library = templates.toMutableList()
    val templates: List<DiagramTemplate> get() = library

    /** Learns from a cropped board whose true placement is known. White is at the bottom. */
    fun calibrate(board: GrayImage, placement: String) {
        val squares = parsePlacement(placement)
        for (sq in 0..63) {
            val light = Square.isLight(sq)
            val label = squares[sq]?.fenChar
            val features = features(board, sq)
            val same = library.filter { it.piece == label && it.light == light }
            // Keep a few variants per class.
            if (same.size < 4 && same.none { distance(it.features, features) < 0.02f }) {
                library.add(DiagramTemplate(label, light, features))
            }
        }
    }

    fun recognize(board: GrayImage): RecognizedDiagram? {
        if (library.isEmpty()) return null
        val result = arrayOfNulls<Piece>(64)
        var worst = 1f
        val uncertain = ArrayList<Int>()
        for (sq in 0..63) {
            val light = Square.isLight(sq)
            val f = features(board, sq)
            val ranked = library.filter { it.light == light }.ifEmpty { library }
                .map { it.piece to distance(it.features, f) }.sortedBy { it.second }
            val best = ranked.first()
            val other = ranked.firstOrNull { it.first != best.first }
            val confidence = if (other == null) 0f else ((other.second - best.second) / (other.second + 1e-6f)).coerceIn(0f, 1f)
            val adjusted = if (best.second < 0.01f) 1f else confidence
            if (adjusted < 0.25f) uncertain.add(sq)
            worst = minOf(worst, adjusted)
            result[sq] = best.first?.let { Piece.fromFen(it) }
        }
        return RecognizedDiagram(writePlacement(result), worst, uncertain)
    }

    private fun features(board: GrayImage, sq: Int): List<Float> {
        val cellW = board.width / 8.0
        val cellH = board.height / 8.0
        val x0 = Square.file(sq) * cellW
        val y0 = (7 - Square.rank(sq)) * cellH
        val out = FloatArray(N * N)
        // Ignore the border of the cell, where grid lines and small crop errors live.
        val margin = 0.08
        for (j in 0 until N) for (i in 0 until N) {
            val x = (x0 + cellW * (margin + (1 - 2 * margin) * (i + 0.5) / N)).toInt().coerceIn(0, board.width - 1)
            val y = (y0 + cellH * (margin + (1 - 2 * margin) * (j + 0.5) / N)).toInt().coerceIn(0, board.height - 1)
            out[j * N + i] = board.pixels[y * board.width + x] / 255f
        }
        return out.toList()
    }

    private fun distance(a: List<Float>, b: List<Float>): Float {
        var sum = 0f
        for (i in a.indices) {
            val d = a[i] - b[i]
            sum += d * d
        }
        return sqrt(sum / a.size)
    }

    companion object {
        private const val N = 20

        fun parsePlacement(placement: String): Array<Piece?> {
            val out = arrayOfNulls<Piece>(64)
            val ranks = placement.trim().substringBefore(' ').split('/')
            require(ranks.size == 8) { "Posição incompleta" }
            ranks.forEachIndexed { i, row ->
                var f = 0
                for (c in row) {
                    if (c.isDigit()) {
                        f += c - '0'
                    } else {
                        require(f < 8)
                        out[Square.of(f++, 7 - i)] = requireNotNull(Piece.fromFen(c)) { "Peça desconhecida $c" }
                    }
                }
                require(f == 8) { "Fileira incompleta: $row" }
            }
            return out
        }

        fun writePlacement(board: Array<Piece?>): String = (7 downTo 0).joinToString("/") { r ->
            val sb = StringBuilder()
            var empty = 0
            for (f in 0..7) {
                val p = board[Square.of(f, r)]
                if (p == null) {
                    empty++
                } else {
                    if (empty > 0) sb.append(empty)
                    empty = 0
                    sb.append(p.fenChar)
                }
            }
            if (empty > 0) sb.append(empty)
            sb.toString()
        }
    }
}
