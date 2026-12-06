package br.com.jochess.app.data

import android.content.Context
import br.com.jochess.analytics.Analytics
import br.com.jochess.coach.Coach
import br.com.jochess.coach.LocalTutor
import br.com.jochess.core.UciProcessEngine
import br.com.jochess.engine.Stockfish
import br.com.jochess.exercises.Woodpecker
import br.com.jochess.library.ContentJson
import br.com.jochess.library.ContentPack
import br.com.jochess.library.ExerciseType
import br.com.jochess.library.Library
import br.com.jochess.library.OpeningName
import br.com.jochess.persistence.JochessDatabase
import br.com.jochess.persistence.StudyRepository
import br.com.jochess.training.BlockKind
import br.com.jochess.training.ItemType
import br.com.jochess.training.SessionBlock
import br.com.jochess.training.SessionComposer
import br.com.jochess.training.SessionItem
import br.com.jochess.training.SessionPlan
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** Services built from the current library; rebuilt whenever content changes. */
class Services(val library: Library) {
    val analytics = Analytics(library)
    val composer = SessionComposer(library, analytics)
    val coach = Coach(library, analytics, composer)
    val tutor = LocalTutor(library)
}

class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database = JochessDatabase.open(context)
    val repository = StudyRepository(database)
    val secrets = Secrets(context)

    private val engineLazy = lazy { Stockfish.create(context) }
    val engine: UciProcessEngine get() = engineLazy.value

    private val revisionState = MutableStateFlow(0)

    /** Increments whenever stored data changes in a way screens should reload. */
    val revision = revisionState.asStateFlow()
    fun changed() = revisionState.update { it + 1 }

    private var cachedServices: Services? = null

    private val seeding: Deferred<Unit> = scope.async(Dispatchers.IO) { installBundledContent() }

    suspend fun services(): Services {
        seeding.await()
        val library = repository.library()
        return cachedServices?.takeIf { it.library === library } ?: Services(library).also { cachedServices = it }
    }

    /**
     * Installs the content shipped in the APK. Runs again after every app update; only content tables
     * are replaced, so progress is preserved.
     */
    private suspend fun installBundledContent() {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val stamp = "${info.versionName}:${info.lastUpdateTime}"
        if (repository.setting(CONTENT_STAMP) == stamp) return
        val files = context.assets.list("content").orEmpty().filter { it.endsWith(".json") && it != OPENINGS_FILE }.sorted()
        for (file in files) {
            val text = context.assets.open("content/$file").bufferedReader().use { it.readText() }
            repository.installPack(ContentJson.decodeFromString(ContentPack.serializer(), text), false, System.currentTimeMillis())
        }
        repository.put(CONTENT_STAMP, stamp, System.currentTimeMillis())
    }

    private var openingCache: List<OpeningName>? = null

    suspend fun openingName(moves: List<String>): String? = withContext(Dispatchers.IO) {
        val all = openingCache ?: context.assets.open("content/$OPENINGS_FILE").bufferedReader().use {
            ContentJson.decodeFromString(ListSerializer(OpeningName.serializer()), it.readText())
        }.also { openingCache = it }
        all.filter { it.moves.size <= moves.size && moves.subList(0, it.moves.size) == it.moves }
            .maxByOrNull { it.moves.size }?.let { "${it.eco} ${br.com.jochess.library.OpeningNames.pt(it.name)}" }
    }

    /** Adds imported material to the student's library, merging with an earlier import of the same book. */
    suspend fun installUserPack(pack: ContentPack) {
        val old = repository.userPacks().firstOrNull { it.id == pack.id }
        fun <T> merge(a: List<T>?, b: List<T>, id: (T) -> String): List<T> =
            LinkedHashMap<String, T>().apply { a.orEmpty().forEach { put(id(it), it) }; b.forEach { put(id(it), it) } }.values.toList()
        val merged = pack.copy(
            authors = merge(old?.authors, pack.authors) { it.id },
            books = merge(old?.books, pack.books) { it.id },
            chapters = merge(old?.chapters, pack.chapters) { it.id },
            sections = merge(old?.sections, pack.sections) { it.id },
            exercises = merge(old?.exercises, pack.exercises) { it.id },
            games = merge(old?.games, pack.games) { it.id },
        )
        repository.installPack(merged, true, System.currentTimeMillis())
        changed()
    }

    // ---- Sessions ----

    private suspend fun store(plan: SessionPlan): String {
        val now = System.currentTimeMillis()
        // Only one session stays open; finishing the previous one keeps everything done in it.
        repository.openSession()?.let { repository.closeSession(it.id, now - 1) }
        repository.saveSession(plan, now)
        changed()
        return plan.id
    }

    suspend fun startSession(minutes: Int): String {
        val s = services()
        val now = System.currentTimeMillis()
        return store(s.composer.compose(repository.snapshot(), minutes, now, UUID.randomUUID().toString()))
    }

    private suspend fun startSingle(kind: BlockKind, title: String, reason: String, items: List<SessionItem>): String {
        val now = System.currentTimeMillis()
        return store(SessionPlan(UUID.randomUUID().toString(), now, 0, title, listOf(SessionBlock(kind, title, reason, items))))
    }

    suspend fun practice(title: String, reason: String, exerciseIds: List<String>, kind: BlockKind = BlockKind.RELATED): String? {
        val library = services().library
        val items = exerciseIds.filter { it in library.exercises }.take(30).map { SessionItem(ItemType.EXERCISE, it, 90) }
        return if (items.isEmpty()) null else startSingle(kind, title, reason, items)
    }

    suspend fun reviewNow(): String? {
        val due = services().composer.dueReviews(repository.snapshot(), System.currentTimeMillis()).map { it.id }
        return practice("Revisões", "Posições no ponto de revisão.", due, BlockKind.REVIEW)
    }

    /** Practises a chapter or section: unseen and due exercises first, in the original order. */
    suspend fun practiceOrdered(title: String, exerciseIds: List<String>): String? {
        val memory = repository.memory()
        val now = System.currentTimeMillis()
        val pending = exerciseIds.filter { memory[it]?.let { m -> m.dueAt <= now } ?: true }
        return practice(title, "Na ordem do material.", pending.ifEmpty { exerciseIds })
    }

    suspend fun woodpecker(setId: String, difficultOnly: Boolean): String? {
        val library = services().library
        val status = Woodpecker.status(setId, library.exercisesOfChapter(setId), repository.attempts())
        val title = library.chapters[setId]?.title ?: "Woodpecker"
        return if (difficultOnly) {
            practice("$title · difíceis", "Exercícios errados ou lentos no último ciclo.", status.difficult.map { it.id }, BlockKind.REVIEW)
        } else {
            val items = status.remaining.take(30).map { SessionItem(ItemType.EXERCISE, it.id, 90, setId, status.currentCycle) }
            if (items.isEmpty()) null
            else startSingle(BlockKind.WOODPECKER, title, "Ciclo ${status.currentCycle}, continuando da posição seguinte.", items)
        }
    }

    suspend fun studyGame(gameId: String): String? {
        val g = services().library.games[gameId] ?: return null
        return startSingle(BlockKind.CLASSIC, g.title, "Estudo ativo da partida.", listOf(SessionItem(ItemType.GAME, g.id, 600)))
    }

    suspend fun readSection(sectionId: String): String? {
        val library = services().library
        val s = library.sections[sectionId] ?: return null
        val items = listOf(SessionItem(ItemType.READING, s.id, 180)) +
            library.exercises.values.filter { it.sectionId == s.id && it.type != ExerciseType.GAME_MOVE }.sortedBy { it.order }
                .map { SessionItem(ItemType.EXERCISE, it.id, 120) }
        return startSingle(BlockKind.STUDY, s.title, "Leitura e prática da seção.", items)
    }

    companion object {
        private const val CONTENT_STAMP = "content.stamp"
        private const val OPENINGS_FILE = "openings-eco.json"
        const val ENGINE_SKILL = "engine.skill"
        const val BOARD_THEME = "board.theme"
        const val BOARD_COORDINATES = "board.coordinates"
        const val TIMER = "timer.visible"
        const val AUTO_TRANSLATE = "translate.auto"
        const val SYNC_FOLDER = "sync.folder"
        const val LICHESS_USER = "username.lichess"
        const val CHESSCOM_USER = "username.chesscom"
        const val DIAGRAMS = "diagram.templates"
    }
}
