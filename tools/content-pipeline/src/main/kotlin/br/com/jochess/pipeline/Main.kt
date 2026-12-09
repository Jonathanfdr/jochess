package br.com.jochess.pipeline

import br.com.jochess.core.UciProcessEngine
import br.com.jochess.core.Position
import br.com.jochess.library.ContentJson
import br.com.jochess.library.ContentPack
import br.com.jochess.library.ContentValidator
import br.com.jochess.library.Library
import java.io.File
import kotlinx.coroutines.runBlocking

val OUT = File("app/src/main/assets/content")

fun writePack(name: String, pack: ContentPack, base: Library?) {
    val issues = ContentValidator.validate(pack, base)
    require(issues.isEmpty()) { "Pacote $name inválido: ${issues.take(10)}" }
    OUT.mkdirs()
    File(OUT, "$name.json").writeText(ContentJson.encodeToString(ContentPack.serializer(), pack))
    println("$name: ${pack.exercises.size} exercícios, ${pack.games.size} partidas, ${pack.sections.size} seções")
}

fun main(args: Array<String>) = runBlocking {
    require(args.size >= 2) { "uso: <diretório de dados baixados> <stockfish> [etapas]" }
    val data = File(args[0])
    val steps = args.drop(2).ifEmpty { listOf("base", "endgames", "tactics", "morphy", "capablanca", "openings", "evaluation", "lasker", "capablanca-games", "woodpecker-guide") }
    val engine = UciProcessEngine(listOf(args[1]), threads = 1, hashMb = 128)
    val base = baseLibrary()
    try {
        for (step in steps) {
            println("== $step")
            when (step) {
                "base" -> writePack("base", basePack(), null)
                "endgames" -> writePack("endgames", endgamePack(engine), base)
                "tactics" -> writePack("tactics", tacticsPack(File(data, "puzzles/lichess_db_puzzle.csv.zst")), base)
                "morphy" -> writePack("morphy", morphyPack(File(data, "morphy/Morphy.pgn"), args[1]), base)
                "capablanca" -> writePack("capablanca", capablancaPack(File(data, "gutenberg/html")), base)
                "openings" -> openings(File(data, "openings"), base)
                "evaluation" -> writePack("evaluation", evaluationPack(File(data, "morphy/Morphy.pgn"), args[1]), base)
                "lasker" -> writePack("lasker", laskerPack(File(data, "pg/5614/book.txt"), args[1]), base)
                "capablanca-games" -> writePack("capablanca-games", capablancaGamesPack(File(data, "gutenberg/capablanca.txt"), args[1]), Library(listOf(basePack())))
                "evaluation-text" -> writePack("evaluation", retextEvaluation(File(OUT, "evaluation.json")), base)
                "notation-test" -> {
                    val r = Notation.rewrite("the first move, R - R 7, which; 1 R - R 7, K - Kt 1; 2 K - Kt 2.", Notation.Context(listOf(Position.parseFen("7k/8/8/8/8/8/8/R6K w - - 0 1")!!)))
                    println(r)
                }
                "woodpecker-guide" -> writePack("woodpecker-guide", woodpeckerGuide(), base)
                else -> error("etapa desconhecida $step")
            }
        }
        File("build/notation-failures.txt").apply { parentFile.mkdirs() }.writeText(NOTATION_FAILURES.joinToString("\n"))
        println("notação: ${NOTATION_FAILURES.size} trechos não convertidos")
        println("textos sem tradução: ${MISSING_TEXTS.size}")
    } finally {
        engine.close()
    }
}

private fun basePack() = ContentPack(id = "base", version = 1, concepts = CONCEPTS)

private fun baseLibrary() = Library(listOf(basePack()))
