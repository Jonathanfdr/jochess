package br.com.jochess.engine

import android.content.Context
import br.com.jochess.core.UciProcessEngine
import java.io.File

/**
 * Native Stockfish packaged with the app. The binary ships as a "library" so that Android extracts it
 * into the only directory from which an app may execute code, and runs isolated in its own process.
 */
object Stockfish {
    fun binary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")

    fun create(context: Context, threads: Int = defaultThreads(), hashMb: Int = 32): UciProcessEngine {
        val file = binary(context)
        check(file.exists()) { "Motor Stockfish não disponível para a arquitetura deste aparelho." }
        return UciProcessEngine(listOf(file.absolutePath), threads, hashMb)
    }

    fun defaultThreads(): Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
}
