package br.com.jochess.core

class PgnNode(
    val move: Move?,
    val san: String,
    val positionAfter: Position,
    val parent: PgnNode?,
) {
    var comment: String = ""
    val nags: MutableList<Int> = mutableListOf()
    val children: MutableList<PgnNode> = mutableListOf()
}

class PgnGame(
    val headers: Map<String, String>,
    val root: PgnNode,
    val result: String,
) {
    /** Main line nodes, excluding the root. */
    fun mainLine(): List<PgnNode> {
        val out = ArrayList<PgnNode>()
        var n = root.children.firstOrNull()
        while (n != null) {
            out.add(n); n = n.children.firstOrNull()
        }
        return out
    }

    val startPosition: Position get() = root.positionAfter

    fun header(name: String): String = headers[name]?.trim().orEmpty()
}

data class PgnError(val gameIndex: Int, val message: String)

data class PgnParseResult(val games: List<PgnGame>, val errors: List<PgnError>)

object Pgn {
    private val HEADER = Regex("""^\s*\[\s*([A-Za-z0-9_]+)\s+"((?:\\.|[^"\\])*)"\s*]\s*$""")
    private val RESULTS = setOf("1-0", "0-1", "1/2-1/2", "*")
    private val MOVE_NUMBER = Regex("""^\d+\.(\.\.)?""")

    fun parse(text: String): PgnParseResult {
        val games = ArrayList<PgnGame>()
        val errors = ArrayList<PgnError>()
        var headers = LinkedHashMap<String, String>()
        val body = StringBuilder()
        var braceDepth = 0
        var index = 0

        fun flush() {
            if (headers.isEmpty() && body.isBlank()) return
            try {
                games.add(parseGame(headers, body.toString()))
            } catch (e: IllegalArgumentException) {
                errors.add(PgnError(index, e.message ?: "PGN inválido"))
            }
            index++
            headers = LinkedHashMap()
            body.setLength(0)
            braceDepth = 0
        }

        for (rawLine in text.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trimEnd('\r')
            if (line.startsWith("%")) continue
            val header = if (braceDepth == 0) HEADER.find(line) else null
            if (header != null) {
                if (body.isNotBlank()) flush()
                headers[header.groupValues[1]] = header.groupValues[2].replace("\\\"", "\"").replace("\\\\", "\\")
            } else {
                body.append(line).append('\n')
                for (c in line) if (c == '{') braceDepth = 1 else if (c == '}') braceDepth = 0
            }
        }
        flush()
        return PgnParseResult(games, errors)
    }

    private fun parseGame(headers: Map<String, String>, body: String): PgnGame {
        val start = headers["FEN"]?.let { Position.fromFen(it) } ?: Position.start()
        val root = PgnNode(null, "", start, null)
        var current = root
        val stack = ArrayDeque<PgnNode>()
        var result = headers["Result"] ?: "*"
        var i = 0
        var moves = 0
        while (i < body.length) {
            val c = body[i]
            when {
                c.isWhitespace() -> i++
                c == '{' -> {
                    val end = body.indexOf('}', i + 1).let { if (it < 0) body.length else it }
                    val comment = body.substring(i + 1, end)
                        .replace(Regex("""\[%[^]]*]"""), "")
                        .replace(Regex("""\s+"""), " ").trim()
                    if (comment.isNotEmpty()) {
                        current.comment = listOf(current.comment, comment).filter { it.isNotEmpty() }.joinToString(" ")
                    }
                    i = end + 1
                }
                c == ';' -> i = body.indexOf('\n', i).let { if (it < 0) body.length else it + 1 }
                c == '(' -> {
                    // A variation replaces the previous move.
                    val parent = current.parent ?: throw IllegalArgumentException("Variante sem lance anterior")
                    stack.addLast(current); current = parent; i++
                }
                c == ')' -> {
                    current = stack.removeLastOrNull() ?: throw IllegalArgumentException("Parênteses desbalanceados")
                    i++
                }
                else -> {
                    var j = i
                    while (j < body.length && !body[j].isWhitespace() && body[j] !in "{}();") j++
                    if (j == i) {
                        i++; continue
                    }
                    var token = body.substring(i, j)
                    i = j
                    if (token in RESULTS) {
                        if (stack.isEmpty()) result = token
                        continue
                    }
                    token = token.replaceFirst(MOVE_NUMBER, "").trimStart('.')
                    if (token.isEmpty() || token.all { it.isDigit() }) continue
                    if (token.startsWith("$")) {
                        token.drop(1).toIntOrNull()?.let { current.nags.add(it) }
                        continue
                    }
                    if (token.all { it in "!?+-=/" } || token == "e.p.") continue
                    val move = San.parse(current.positionAfter, token)
                        ?: throw IllegalArgumentException(
                            "Lance ilegal ou não reconhecido '$token' no lance ${current.positionAfter.fullmoveNumber}",
                        )
                    val node = PgnNode(move, San.format(current.positionAfter, move), current.positionAfter.play(move), current)
                    val suffix = token.takeLastWhile { it == '!' || it == '?' }
                    mapOf("!" to 1, "?" to 2, "!!" to 3, "??" to 4, "!?" to 5, "?!" to 6)[suffix]?.let { node.nags.add(it) }
                    val existing = current.children.firstOrNull { it.move == move }
                    if (existing == null) {
                        current.children.add(node); current = node
                    } else {
                        current = existing
                    }
                    moves++
                }
            }
        }
        require(moves > 0 || headers.containsKey("FEN")) { "Partida sem lances" }
        return PgnGame(headers, root, result)
    }

    fun write(headers: Map<String, String>, movesSan: List<String>, result: String, start: Position = Position.start()): String {
        val sb = StringBuilder()
        for ((k, v) in headers) sb.append('[').append(k).append(" \"").append(v.replace("\"", "'")).append("\"]\n")
        if (start.toFen() != Position.START_FEN && "FEN" !in headers) {
            sb.append("[SetUp \"1\"]\n[FEN \"").append(start.toFen()).append("\"]\n")
        }
        sb.append('\n')
        var number = start.fullmoveNumber
        var white = start.sideToMove == Color.WHITE
        movesSan.forEachIndexed { i, san ->
            if (white) sb.append(number).append(". ") else if (i == 0) sb.append(number).append("... ")
            sb.append(san).append(' ')
            if (!white) number++
            white = !white
        }
        sb.append(result).append('\n')
        return sb.toString()
    }
}
