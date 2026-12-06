package br.com.jochess.board

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.jochess.core.Move
import br.com.jochess.core.Piece
import br.com.jochess.core.PieceType
import br.com.jochess.core.Position
import br.com.jochess.core.Square

enum class BoardTheme(val label: String, val light: Color, val dark: Color) {
    WOOD("Madeira", Color(0xFFEFDDBD), Color(0xFFB08560)),
    GREEN("Torneio", Color(0xFFECEED4), Color(0xFF73935A)),
    BLUE("Ardósia", Color(0xFFDEE5EC), Color(0xFF7592AC)),
    GREY("Papel", Color(0xFFEDEBE6), Color(0xFFA6A29A)),
}

data class BoardStyle(val theme: BoardTheme = BoardTheme.WOOD, val coordinates: Boolean = true)

private val LAST_MOVE = Color(0x73F2D23C)
private val SELECTED = Color(0x8C3C8DD9)
private val TARGET = Color(0x663B3B3B)
private val HINT = Color(0xCC2E9E5B)
private val WRONG = Color(0x99D64541)

/**
 * Interactive board supporting tap-tap and drag. Only legal moves of [position] are reported unless
 * [freeInput] is set (visualization), where any two squares may be chosen.
 */
@Composable
fun ChessBoard(
    position: Position,
    modifier: Modifier = Modifier,
    flipped: Boolean = false,
    interactive: Boolean = true,
    freeInput: Boolean = false,
    lastMove: Move? = null,
    hintSquares: List<Int> = emptyList(),
    wrongSquares: List<Int> = emptyList(),
    arrows: List<Move> = emptyList(),
    style: BoardStyle = BoardStyle(),
    onMove: (Move) -> Unit = {},
) {
    var selected by remember(position) { mutableStateOf(Square.NONE) }
    var dragFrom by remember(position) { mutableStateOf(Square.NONE) }
    var dragAt by remember(position) { mutableStateOf(Offset.Zero) }
    var promotion by remember(position) { mutableStateOf<Pair<Int, Int>?>(null) }
    val measurer = rememberTextMeasurer()
    val move by rememberUpdatedState(onMove)

    fun targets(from: Int): List<Int> = position.legalMovesFrom(from).map { it.to }

    fun selectable(sq: Int): Boolean =
        if (freeInput) true else position[sq]?.color == position.sideToMove && position.legalMovesFrom(sq).isNotEmpty()

    fun tryMove(from: Int, to: Int): Boolean {
        if (freeInput) {
            val piece = position[from]
            val promo = if (piece?.type == PieceType.PAWN && Square.rank(to) % 7 == 0) PieceType.QUEEN else null
            selected = Square.NONE
            move(Move(from, to, promo))
            return true
        }
        val matches = position.legalMovesFrom(from).filter { it.to == to }
        if (matches.isEmpty()) return false
        selected = Square.NONE
        if (matches.size > 1) promotion = from to to else move(matches.single())
        return true
    }

    Canvas(
        modifier
            .aspectRatio(1f)
            .testTag("chessboard")
            .semantics {
                contentDescription = "Tabuleiro. " + position.pieces().joinToString(", ") { (sq, p) -> "${p.fenChar} ${Square.name(sq)}" }
            }
            .pointerInput(position, flipped, interactive, freeInput) {
                if (!interactive) return@pointerInput
                fun squareAt(o: Offset): Int {
                    val cell = size.width / 8f
                    val x = (o.x / cell).toInt()
                    val y = (o.y / cell).toInt()
                    if (x !in 0..7 || y !in 0..7 || o.x < 0 || o.y < 0) return Square.NONE
                    return if (flipped) Square.of(7 - x, y) else Square.of(x, 7 - y)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val start = squareAt(down.position)
                    if (start == Square.NONE) return@awaitEachGesture
                    val previous = selected
                    if (previous != Square.NONE && previous != start && tryMove(previous, start)) return@awaitEachGesture
                    val canDrag = selectable(start)
                    selected = if (canDrag) start else Square.NONE
                    var travelled = 0f
                    var last = down.position
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        travelled += change.positionChange().getDistance()
                        last = change.position
                        if (canDrag && travelled > viewConfiguration.touchSlop) {
                            dragFrom = start
                            dragAt = change.position
                        }
                        change.consume()
                        if (!change.pressed) break
                    }
                    if (dragFrom != Square.NONE) {
                        val end = squareAt(last)
                        dragFrom = Square.NONE
                        if (end != Square.NONE && end != start) tryMove(start, end)
                    } else if (previous == start) {
                        selected = Square.NONE
                    }
                }
            },
    ) {
        val cell = size.width / 8f
        fun origin(sq: Int): Offset {
            val x = if (flipped) 7 - Square.file(sq) else Square.file(sq)
            val y = if (flipped) Square.rank(sq) else 7 - Square.rank(sq)
            return Offset(x * cell, y * cell)
        }
        fun fill(sq: Int, color: Color) = drawRect(color, origin(sq), Size(cell, cell))
        for (sq in 0..63) fill(sq, if (Square.isLight(sq)) style.theme.light else style.theme.dark)
        lastMove?.let { fill(it.from, LAST_MOVE); fill(it.to, LAST_MOVE) }
        if (selected != Square.NONE) fill(selected, SELECTED)
        wrongSquares.filter { it >= 0 }.forEach { fill(it, WRONG) }
        if (position.isCheck()) {
            val k = position.kingSquare(position.sideToMove)
            drawCircle(Color(0x99E03131), cell * 0.48f, origin(k) + Offset(cell / 2, cell / 2))
        }
        if (style.coordinates) {
            for (i in 0..7) {
                val file = if (flipped) 7 - i else i
                val rank = if (flipped) i else 7 - i
                val bottomSquare = Square.of(file, if (flipped) 7 else 0)
                val leftSquare = Square.of(if (flipped) 7 else 0, rank)
                fun ink(sq: Int) = if (Square.isLight(sq)) style.theme.dark else style.theme.light
                val fontSize = (cell * 0.2f / density / fontScale).sp
                drawText(
                    measurer, "${'a' + file}", Offset(i * cell + cell * 0.80f, 8 * cell - cell * 0.28f),
                    TextStyle(color = ink(bottomSquare), fontSize = fontSize, fontWeight = FontWeight.Bold),
                )
                drawText(
                    measurer, "${rank + 1}", Offset(cell * 0.05f, i * cell + cell * 0.02f),
                    TextStyle(color = ink(leftSquare), fontSize = fontSize, fontWeight = FontWeight.Bold),
                )
            }
        }
        for ((sq, piece) in position.pieces()) if (sq != dragFrom) drawPiece(piece, origin(sq), cell)
        if (selected != Square.NONE && !freeInput) {
            for (to in targets(selected)) {
                val center = origin(to) + Offset(cell / 2, cell / 2)
                if (position[to] != null) drawCircle(TARGET, cell * 0.46f, center, style = Stroke(cell * 0.07f))
                else drawCircle(TARGET, cell * 0.14f, center)
            }
        }
        hintSquares.filter { it >= 0 }.forEach {
            drawRoundRect(HINT, origin(it) + Offset(cell * 0.05f, cell * 0.05f), Size(cell * 0.9f, cell * 0.9f), CornerRadius(cell * 0.12f), Stroke(cell * 0.09f))
        }
        arrows.forEach { drawArrow(origin(it.from) + Offset(cell / 2, cell / 2), origin(it.to) + Offset(cell / 2, cell / 2), cell) }
        if (dragFrom != Square.NONE) {
            position[dragFrom]?.let { drawPiece(it, dragAt - Offset(cell * 0.7f, cell * 1.1f), cell * 1.4f, 0.95f) }
        }
    }

    promotion?.let { (from, to) ->
        AlertDialog(
            onDismissRequest = { promotion = null },
            confirmButton = {},
            dismissButton = { TextButton({ promotion = null }) { Text("Cancelar") } },
            title = { Text("Promover para") },
            text = {
                Row {
                    for (type in listOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)) {
                        PieceIcon(
                            Piece.of(position.sideToMove, type),
                            Modifier.padding(4.dp).size(56.dp).testTag("promote-${type.name}").clickable {
                                promotion = null
                                onMove(Move(from, to, type))
                            },
                        )
                    }
                }
            },
        )
    }
}

private fun DrawScope.drawArrow(a: Offset, b: Offset, cell: Float) {
    val d = b - a
    val length = d.getDistance()
    if (length < 1f) return
    val u = d / length
    val n = Offset(-u.y, u.x)
    val head = b - u * (cell * 0.38f)
    val color = Color(0xB32E7D32)
    drawLine(color, a, head, cell * 0.16f)
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(b.x, b.y)
        lineTo(head.x + n.x * cell * 0.24f, head.y + n.y * cell * 0.24f)
        lineTo(head.x - n.x * cell * 0.24f, head.y - n.y * cell * 0.24f)
        close()
    }
    drawPath(path, color)
}

@Composable
fun PieceIcon(piece: Piece, modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = piece.fenChar.toString() }) { drawPiece(piece, Offset.Zero, size.minDimension) }
}
