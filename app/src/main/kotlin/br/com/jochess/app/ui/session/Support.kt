package br.com.jochess.app.ui.session

import androidx.compose.runtime.*
import androidx.lifecycle.compose.LifecycleResumeEffect
import br.com.jochess.app.data.AppContainer
import br.com.jochess.core.Engine
import br.com.jochess.core.Move
import br.com.jochess.core.Position
import br.com.jochess.core.SearchLimit
import br.com.jochess.core.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Counts only the time the screen is actually in front of the student. */
class ActiveTimer(initialMs: Long = 0) {
    private var accumulated = initialMs
    private var since: Long? = null
    private var stopped = false

    fun resume() {
        if (!stopped && since == null) since = android.os.SystemClock.elapsedRealtime()
    }

    fun pause() {
        since?.let { accumulated += android.os.SystemClock.elapsedRealtime() - it }
        since = null
    }

    fun stop() {
        pause()
        stopped = true
    }

    fun reset() {
        accumulated = 0
        since = null
        stopped = false
        resume()
    }

    val elapsedMs: Long get() = accumulated + (since?.let { android.os.SystemClock.elapsedRealtime() - it } ?: 0)
}

@Composable
fun TrackActiveTime(timer: ActiveTimer) {
    LifecycleResumeEffect(timer) {
        timer.resume()
        onPauseOrDispose { timer.pause() }
    }
}

@Composable
fun elapsedSeconds(timer: ActiveTimer): Long {
    var value by remember { mutableLongStateOf(timer.elapsedMs / 1000) }
    LaunchedEffect(timer) {
        while (true) {
            value = timer.elapsedMs / 1000
            delay(500)
        }
    }
    return value
}

/** Runs an engine request, returning null if the engine cannot be used. */
suspend fun <T> AppContainer.withEngine(block: suspend (Engine) -> T): T? = try {
    block(engine)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    android.util.Log.e("Jochess", "engine", e)
    null
}

/** True when [move] is practically as strong as the engine's best, so it should not count as a mistake. */
suspend fun AppContainer.isEquallyGood(position: Position, move: Move): Boolean = withEngine { engine ->
    val best = engine.analyse(position, SearchLimit(moveTimeMs = 900)).score
    val after = position.play(move)
    val mine: Score = -engine.analyse(after, SearchLimit(moveTimeMs = 900)).score
    if (best.mateIn != null && best.mateIn!! > 0) {
        after.isCheckmate() || (mine.mateIn != null && mine.mateIn!! > 0 && mine.mateIn!! < best.mateIn!!)
    } else {
        mine.value >= best.value - 40
    }
} ?: false
