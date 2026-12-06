package br.com.jochess.core

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object UciParser {
    data class Info(val multiPv: Int, val line: EngineLine)

    fun parseInfo(text: String): Info? {
        if (!text.startsWith("info ")) return null
        val t = text.split(' ')
        if ("lowerbound" in t || "upperbound" in t) return null
        fun after(key: String): String? = t.indexOf(key).let { if (it >= 0) t.getOrNull(it + 1) else null }
        val depth = after("depth")?.toIntOrNull() ?: return null
        val scoreAt = t.indexOf("score")
        if (scoreAt < 0) return null
        val value = t.getOrNull(scoreAt + 2)?.toIntOrNull() ?: return null
        val score = when (t[scoreAt + 1]) {
            "cp" -> Score(centipawns = value)
            "mate" -> Score(mateIn = value)
            else -> return null
        }
        val pvAt = t.indexOf("pv")
        val pv = if (pvAt >= 0) t.subList(pvAt + 1, t.size).filter { it.isNotBlank() } else emptyList()
        return Info(after("multipv")?.toIntOrNull() ?: 1, EngineLine(score, depth, pv))
    }
}

/** Drives a UCI engine running as a child process. Requests are serialized. */
class UciProcessEngine(
    private val command: List<String>,
    private val threads: Int = 1,
    private val hashMb: Int = 32,
) : Engine, AutoCloseable {
    private var process: Process? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null
    private val mutex = Mutex()
    private val writeLock = Any()

    private fun send(cmd: String) {
        synchronized(writeLock) {
            val w = writer ?: throw IOException("Motor não iniciado")
            w.write(cmd)
            w.newLine()
            w.flush()
        }
    }

    private fun readUntil(prefix: String): List<String> {
        val lines = ArrayList<String>()
        while (true) {
            val line = reader?.readLine() ?: throw IOException("O motor de xadrez encerrou inesperadamente")
            lines.add(line)
            if (line.startsWith(prefix)) return lines
        }
    }

    private fun ensureStarted() {
        if (process?.isAlive == true) return
        close()
        val p = ProcessBuilder(command).redirectErrorStream(true).start()
        process = p
        reader = p.inputStream.bufferedReader()
        writer = p.outputStream.bufferedWriter()
        send("uci")
        readUntil("uciok")
        send("setoption name Threads value $threads")
        send("setoption name Hash value $hashMb")
        send("isready")
        readUntil("readyok")
    }

    @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
    private suspend fun search(position: Position, limit: SearchLimit, multiPv: Int, skill: Int): Pair<Analysis, String> =
        mutex.withLock {
            withContext(Dispatchers.IO) {
                ensureStarted()
                send("setoption name MultiPV value $multiPv")
                send("setoption name Skill Level value $skill")
                send("isready")
                readUntil("readyok")
                send("position fen ${position.toFen()}")
                val go = buildString {
                    append("go")
                    limit.depth?.let { append(" depth ").append(it) }
                    limit.moveTimeMs?.let { append(" movetime ").append(it) }
                    if (limit.depth == null && limit.moveTimeMs == null) append(" depth 12")
                }
                send(go)
                // Cancellation interrupts the search so the blocking read returns promptly.
                val output = coroutineScope {
                    var finished = false
                    val watcher = launch(Dispatchers.Default, start = CoroutineStart.ATOMIC) {
                        try {
                            awaitCancellation()
                        } finally {
                            if (!finished) runCatching { send("stop") }
                        }
                    }
                    try {
                        readUntil("bestmove")
                    } finally {
                        finished = true
                        watcher.cancel()
                    }
                }
                ensureActive()
                val lines = sortedMapOf<Int, EngineLine>()
                output.mapNotNull { UciParser.parseInfo(it) }.forEach { lines[it.multiPv] = it.line }
                val best = output.last().split(' ').getOrElse(1) { "(none)" }
                Analysis(position.toFen(), lines.values.toList()) to best
            }
        }

    override suspend fun analyse(position: Position, limit: SearchLimit, multiPv: Int): Analysis {
        terminal(position)?.let { return it }
        return search(position, limit, multiPv, 20).first
    }

    override suspend fun playMove(position: Position, limit: SearchLimit, skill: Int): Move? {
        if (position.legalMoves().isEmpty()) return null
        val best = search(position, limit, 1, skill.coerceIn(0, 20)).second
        return Move.fromUci(best)?.takeIf { position.isLegal(it) }
    }

    /** Mate and stalemate are scored without asking the engine. */
    private fun terminal(p: Position): Analysis? {
        if (p.legalMoves().isNotEmpty()) return null
        val score = if (p.isCheck()) Score(mateIn = 0) else Score(centipawns = 0)
        return Analysis(p.toFen(), listOf(EngineLine(score, 0, emptyList())))
    }

    override fun close() {
        runCatching { send("quit") }
        process?.destroy()
        process = null
        reader = null
        writer = null
    }
}
