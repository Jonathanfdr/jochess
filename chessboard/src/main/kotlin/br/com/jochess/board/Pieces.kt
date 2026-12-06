package br.com.jochess.board

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import br.com.jochess.core.Piece
import br.com.jochess.core.PieceType

/** Original vector piece set drawn on a 100x100 grid. */
private class Shape(body: String, detail: String = "") {
    val body: Path = PathParser().parsePathString(body).toPath()
    val detail: Path? = if (detail.isEmpty()) null else PathParser().parsePathString(detail).toPath()
}

private const val BASE = "M22 90 L22 84 Q22 79 29 78 L71 78 Q78 79 78 84 L78 90 Z "

private val SHAPES: Map<PieceType, Shape> by lazy {
    mapOf(
        PieceType.PAWN to Shape(
            BASE + "M31 78 Q32 66 42 56 Q44 52 43 48 L36 48 Q35 43 41 42 Q35 37 35 30 " +
                "C35 21 42 16 50 16 C58 16 65 21 65 30 Q65 37 59 42 Q65 43 64 48 L57 48 Q56 52 58 56 Q68 66 69 78 Z",
        ),
        PieceType.ROOK to Shape(
            BASE + "M30 78 L33 70 L36 42 L29 36 L29 17 L38 17 L38 25 L45 25 L45 17 L55 17 L55 25 L62 25 L62 17 L71 17 L71 36 L64 42 L67 70 L70 78 Z",
            "M36 42 L64 42 M33 70 L67 70",
        ),
        PieceType.KNIGHT to Shape(
            BASE + "M31 78 C30 66 36 60 44 53 Q48 49 48 45 Q42 50 35 50 Q31 56 25 55 Q19 54 18 48 Q18 44 22 40 " +
                "L34 27 Q37 23 39 20 L38 10 L47 17 L52 9 L56 19 C70 24 77 38 76 54 C75 64 72 71 70 78 Z",
            "M37 31 L40 30 M24 47 L27 45 M57 27 C66 35 68 47 65 58",
        ),
        PieceType.BISHOP to Shape(
            BASE + "M32 78 Q34 71 40 68 L38 60 Q30 52 32 42 C34 32 42 27 47 22 Q42 20 42 15 C42 11 45 8 50 8 " +
                "C55 8 58 11 58 15 Q58 20 53 22 C58 27 66 32 68 42 Q70 52 62 60 L60 68 Q66 71 68 78 Z",
            "M50 33 L50 49 M43 41 L57 41 M38 60 L62 60 M40 68 L60 68",
        ),
        PieceType.QUEEN to Shape(
            BASE + "M30 78 L33 64 L18 31 Q13 30 13 25 C13 21 15.5 19 19 19 C22.5 19 25 21 25 25 Q25 28 23 30 L36 49 " +
                "L34 22 Q30 20 30 16 C30 12.5 32.5 10 36 10 C39.5 10 42 12.5 42 16 Q42 19 40 21 L50 46 L60 21 Q58 19 58 16 " +
                "C58 12.5 60.5 10 64 10 C67.5 10 70 12.5 70 16 Q70 20 66 22 L64 49 L77 30 Q75 28 75 25 C75 21 77.5 19 81 19 " +
                "C84.5 19 87 21 87 25 Q87 30 82 31 L67 64 L70 78 Z",
            "M33 64 Q50 59 67 64 M31 72 Q50 68 69 72",
        ),
        PieceType.KING to Shape(
            BASE + "M30 78 L32 66 C18 57 14 47 17 39 C20 31 31 28 40 33 Q43 35 45 37 Q44 32 46 28 L46 22 L38 22 L38 14 " +
                "L46 14 L46 6 L54 6 L54 14 L62 14 L62 22 L54 22 L54 28 Q56 32 55 37 Q57 35 60 33 C69 28 80 31 83 39 " +
                "C86 47 82 57 68 66 L70 78 Z",
            "M50 40 L50 63 M32 66 Q50 60 68 66",
        ),
    )
}

internal fun DrawScope.drawPiece(piece: Piece, topLeft: Offset, size: Float, alpha: Float = 1f) {
    val shape = SHAPES.getValue(piece.type)
    val white = piece.color == br.com.jochess.core.Color.WHITE
    val fill = if (white) Color(0xFFFCF8EF) else Color(0xFF25221F)
    val edge = if (white) Color(0xFF2B2622) else Color(0xFF0B0A09)
    val line = if (white) Color(0xFF3A332D) else Color(0xFFD9D2C5)
    translate(topLeft.x + size * 0.04f, topLeft.y + size * 0.03f) {
        scale(size * 0.92f / 100f, pivot = Offset.Zero) {
            drawPath(shape.body, fill, alpha, Fill)
            drawPath(shape.body, edge, alpha, Stroke(3.4f, join = StrokeJoin.Round, cap = StrokeCap.Round))
            shape.detail?.let { drawPath(it, line, alpha, Stroke(2.8f, join = StrokeJoin.Round, cap = StrokeCap.Round)) }
        }
    }
}
