package br.com.jochess.pipeline

import br.com.jochess.core.Position
import br.com.jochess.core.San
import br.com.jochess.library.*
import java.io.File

private const val BOOK = "capablanca-fundamentals"

private fun entities(s: String) = s
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
    .replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }
    .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toInt(16).toChar().toString() }
    .replace("&mdash;", "—").replace("&ndash;", "–")

private val CHAPTER_TITLES = listOf(
    "Primeiros princípios: finais, meio-jogo e aberturas", "Outros princípios de finais", "Vencendo no meio-jogo",
    "Teoria geral: iniciativa e ataque", "Ataques e finais de torres", "Peões, aberturas e estrutura",
)

private val SECTION_CONCEPTS = mapOf(
    1 to "basic-mates", 2 to "promotion pawn-endgame", 3 to "pawn-endgame passed-pawn", 4 to "mate-patterns king-attack",
    5 to "evaluation", 6 to "opening-principles development", 7 to "center", 8 to "opening-principles",
    9 to "pawn-endgame passed-pawn", 10 to "pawn-endgame", 11 to "passed-pawn", 12 to "rule-of-square calculation",
    13 to "opposition", 14 to "minor-endgame evaluation", 15 to "basic-mates", 16 to "queen-endgame",
    17 to "king-attack", 18 to "king-attack", 19 to "king-attack planning", 20 to "initiative", 21 to "king-attack initiative",
    22 to "initiative", 23 to "initiative", 24 to "coordination", 25 to "planning", 26 to "king-attack planning",
    27 to "king-safety", 28 to "rook-endgame", 29 to "rook-endgame", 30 to "minor-endgame rook-endgame",
    31 to "pawn-structure", 32 to "opening-principles pawn-structure", 33 to "pawn-structure planning",
)

/** Converts the Project Gutenberg HTML of Capablanca's public domain book into library sections. */
fun capablancaPack(dir: File): ContentPack {
    val html = dir.listFiles()!!.first { it.name.endsWith(".html") }.readText()
    // Only the author's text: the Project Gutenberg header and licence are removed.
    val start = html.indexOf("*** START OF THE PROJECT GUTENBERG").let { html.indexOf("</", it) }
    val end = html.indexOf("*** END OF THE PROJECT GUTENBERG")
    require(start > 0 && end > start)
    var body = html.substring(start, end)
    body = body.substring(body.indexOf("<h3>PART I</h3>").also { require(it >= 0) })
    body = body.replace(Regex("(?s)<p class=\"cenhead\">(\\d{1,2}\\. (?=[^<]*[A-Z]{3})[A-Z].*?)</p>"), "<h4>$1</h4>")
    body = body.replace(Regex("(?s)<span[^>]*class=\"[^\"]*pagenum[^\"]*\"[^>]*>.*?</span>"), "")
    body = body.replace(Regex("<img[^>]*src=\"images/(Fig\\d+\\.jpg)\"[^>]*>"), "\n\n[[img:$1]]\n\n")
    body = body.replace(Regex("(?s)<h([1-4])[^>]*>(.*?)</h\\1>")) { "\n\n@@H${it.groupValues[1]}@@" + it.groupValues[2].replace(Regex("\\s+"), " ") + "\n\n" }
    body = body.replace(Regex("(?s)<pre[^>]*>(.*?)</pre>")) { "\n\n" + it.groupValues[1] + "\n\n" }
    body = body.replace(Regex("</t[dh]>"), "   ").replace(Regex("</tr>"), "\u0001")
    body = body.replace(Regex("(?s)<table.*?</table>")) { t -> "\n\n" + t.value.replace(Regex("\\s+"), " ").replace("\u0001", "\u0002") + "\n\n" }
    body = body.replace(Regex("</p>|</div>|<br\\s*/?>|</h\\d>"), "\n\n")
    body = entities(body.replace(Regex("(?s)<[^>]+>"), ""))
    val blocks = body.split(Regex("\n\\s*\n")).map { raw ->
        raw.replace(Regex("[ \t\r\n]+"), " ").replace("\u0002", "\n").replace("\u0001", "\n").trim()
    }.filter { it.isNotEmpty() && !it.startsWith("{") }

    val chapters = ArrayList<Chapter>()
    val sections = ArrayList<Section>()
    var currentChapter: Chapter? = null
    var title: String? = null
    var number = 0
    val text = StringBuilder()
    fun flush() {
        val chapter = currentChapter
        val t = title
        if (chapter != null && t != null && text.isNotBlank()) {
            sections.add(
                Section(
                    "$BOOK/s$number", chapter.id, t, number, text.toString().trim(),
                    SECTION_CONCEPTS[number]?.split(' ').orEmpty(),
                    "J. R. Capablanca, Chess Fundamentals (1921), seção $number.",
                ),
            )
        }
        text.setLength(0)
    }
    val sectionHead = Regex("^(?:@@H\\d@@)?\\s*(\\d{1,2})\\. ([A-Z].*)$")
    val chapterHead = Regex("^@@H\\d@@\\s*CHAPTER ([IVX]+)\\s*$")
    for (b in blocks) {
        val ch = chapterHead.find(b)
        val isHeading = b.startsWith("@@H")
        val sec = if (isHeading) sectionHead.find(b) else null
        when {
            ch != null && chapters.size < 6 -> {
                flush(); title = null
                currentChapter = Chapter("$BOOK/c${chapters.size + 1}", BOOK, "Capítulo ${ch.groupValues[1]} — ${CHAPTER_TITLES[chapters.size]}", chapters.size + 1, level = 1100 + chapters.size * 100)
                chapters.add(currentChapter!!)
            }
            sec != null && sec.groupValues[1].toInt() == number + 1 -> {
                flush()
                number = sec.groupValues[1].toInt()
                title = "$number. " + sec.groupValues[2].replace("_", "").lowercase().replaceFirstChar { it.uppercase() }
            }
            isHeading && b.contains("PART II") -> {
                flush(); title = null; currentChapter = null
            }
            else -> if (title != null) text.append(b.replace(Regex("@@H\\d@@"), "")).append("\n\n")
        }
    }
    flush()
    println("capítulos ${chapters.size}, seções ${sections.size}")
    require(chapters.size == 6 && sections.size == 33) { "estrutura inesperada" }
    // Diagrams are copied next to the pack.
    val target = File(OUT, "img/capablanca").apply { mkdirs() }
    val used = sections.flatMap { s -> Regex("\\[\\[img:([^]]+)]]").findAll(s.text).map { it.groupValues[1] }.toList() }.distinct()
    for (name in used) {
        val src = File(dir, "images/$name")
        val image = javax.imageio.ImageIO.read(src)
        val width = minOf(420, image.width)
        val height = image.height * width / image.width
        val scaled = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        scaled.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            drawImage(image, 0, 0, width, height, null); dispose()
        }
        javax.imageio.ImageIO.write(scaled, "jpg", File(target, name))
    }
    println("diagramas ${used.size}")
    return ContentPack(
        id = "capablanca", version = 1,
        authors = listOf(Author("capablanca", "José Raúl Capablanca", "Campeão mundial de 1921 a 1927.")),
        books = listOf(
            Book(
                BOOK, "Chess Fundamentals", listOf("capablanca"), Category.STRATEGY, Provenance.PUBLIC_DOMAIN,
                "Tradução adaptada para o português, com tabuleiros: finais elementares, meio-jogo, iniciativa, planos e princípios gerais. Lances em notação algébrica.",
                "J. R. Capablanca, Chess Fundamentals, 1921. Transcrição a partir do Project Gutenberg, eBook 33870.",
                "Domínio público.", order = 3,
            ),
        ),
        chapters = chapters, sections = sections.map { localized(it.copy(text = rewriteBookText(it.text, capablancaFigures()))) },
    )
}

private val DRILL_LINES = listOf(
    "Italian Game: Giuoco Piano", "Italian Game: Two Knights Defense", "Ruy Lopez: Morphy Defense",
    "Scotch Game", "Four Knights Game", "King's Gambit Accepted", "Vienna Game", "Petrov's Defense",
    "Philidor Defense", "Sicilian Defense: Open", "French Defense: Advance Variation", "Caro-Kann Defense: Advance Variation",
    "Scandinavian Defense", "Queen's Gambit Declined", "Queen's Gambit Accepted",
    "Slav Defense", "London System", "King's Indian Defense: Normal Variation", "Nimzo-Indian Defense", "English Opening: King's English Variation",
    "Ruy Lopez: Berlin Defense", "Sicilian Defense: Najdorf Variation",
)

/** Opening names (CC0) plus memorisation drills for a core repertoire. */
fun openings(dir: File, base: Library) {
    val names = listOf("a", "b", "c", "d", "e").flatMap { File(dir, "$it.tsv").readLines().drop(1) }.mapNotNull { line ->
        val (eco, name, pgn) = line.split('\t')
        var pos = Position.start()
        val moves = pgn.split(' ').filter { !it.endsWith('.') }.map { san ->
            val m = requireNotNull(San.parse(pos, san)) { "$name $san" }
            pos = pos.play(m)
            m.uci
        }
        OpeningName(eco, name, moves)
    }
    OUT.mkdirs()
    File(OUT, "openings-eco.json").writeText(
        ContentJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(OpeningName.serializer()), names),
    )
    println("nomes de aberturas: ${names.size}")
    val book = "openings"
    val chapters = listOf(Chapter("$book/core", book, "Linhas fundamentais", 1, "Reproduza as linhas entendendo o objetivo de cada lance.", 1100))
    val exercises = ArrayList<Exercise>()
    for ((i, wanted) in DRILL_LINES.withIndex()) {
        val candidates = names.filter { it.name == wanted }.ifEmpty { names.filter { it.name.startsWith(wanted) } }
        val line = candidates.minByOrNull { it.moves.size }
        if (line == null) {
            println("sem linha para $wanted"); continue
        }
        var pos = Position.start()
        val ptName = OpeningNames.pt(line.name)
        val explanation = StringBuilder("${line.eco} $ptName\n")
        for (u in line.moves) {
            val m = br.com.jochess.core.Move.fromUci(u)!!
            explanation.append('\n').append(pos.fullmoveNumber).append(if (pos.sideToMove == br.com.jochess.core.Color.WHITE) ". " else "... ").append(MoveInsight.summary(pos, m))
            pos = pos.play(m)
        }
        exercises.add(
            Exercise(
                id = "$book/${line.eco}-${wanted.lowercase().replace(Regex("[^a-z]+"), "-")}", bookId = book, chapterId = "$book/core",
                type = ExerciseType.OPENING, fen = Position.START_FEN, solution = line.moves,
                prompt = "Jogue a linha: $ptName (os dois lados).", explanation = explanation.toString(),
                difficulty = 1000 + line.moves.size * 40, concepts = listOf("opening-principles"), order = i,
                source = "lichess-org/chess-openings, ${line.eco} (CC0)",
            ),
        )
    }
    writePack(
        "openings",
        ContentPack(
            id = "openings", version = 1,
            books = listOf(Book(book, "Aberturas essenciais", listOf("lichess"), Category.OPENINGS, Provenance.CC0, "Linhas principais para memorizar com compreensão.", "github.com/lichess-org/chess-openings", "CC0 1.0", order = 8)),
            chapters = chapters, exercises = exercises,
        ),
        base,
    )
}
