package br.com.jochess.persistence

import androidx.room.withTransaction
import br.com.jochess.analysis.GameReport
import br.com.jochess.analytics.GameEvidence
import br.com.jochess.analytics.SkillEstimate
import br.com.jochess.backup.BackupData
import br.com.jochess.backup.Merge
import br.com.jochess.backup.Record
import br.com.jochess.core.Pgn
import br.com.jochess.core.Position
import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.Solver
import br.com.jochess.library.*
import br.com.jochess.srs.DAY_MS
import br.com.jochess.srs.Fsrs
import br.com.jochess.srs.MemoryState
import br.com.jochess.training.SessionPlan
import br.com.jochess.training.StudentSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

/** Single entry point to persistent data. All multi-row writes are transactional. */
class StudyRepository(private val db: JochessDatabase, private val fsrs: Fsrs = Fsrs()) {
    private val content = db.content()
    private val history = db.history()
    private val libraryLock = Mutex()
    @Volatile private var cached: Library? = null

    private fun <T> encode(s: KSerializer<T>, v: T) = json.encodeToString(s, v)
    private fun <T> decode(s: KSerializer<T>, v: String) = json.decodeFromString(s, v)

    // ---------------- Content ----------------

    suspend fun installedVersions(): Map<String, Int> = content.packs().associate { it.id to it.version }

    /**
     * Installs or replaces a content pack. Only content tables are touched: attempts, reviews and every
     * other piece of history are keyed by stable ids and survive any update.
     */
    suspend fun installPack(pack: ContentPack, userImported: Boolean, now: Long) {
        db.withTransaction { writePack(pack, userImported, now) }
        cached = null
    }

    private suspend fun writePack(pack: ContentPack, userImported: Boolean, now: Long) {
        val p = pack.id
        content.clearAuthors(p); content.clearBooks(p); content.clearChapters(p); content.clearSections(p)
        content.clearConcepts(p); content.clearExercises(p); content.clearGames(p)
        content.putPack(PackEntity(p, pack.version, userImported, now))
        content.putAuthors(pack.authors.map { AuthorEntity(it.id, p, it.name, encode(Author.serializer(), it)) })
        content.putBooks(pack.books.map { BookEntity(it.id, p, it.title, it.category.name, encode(Book.serializer(), it)) })
        content.putChapters(pack.chapters.map { ChapterEntity(it.id, p, it.bookId, it.order, encode(Chapter.serializer(), it)) })
        content.putSections(pack.sections.map { SectionEntity(it.id, p, it.chapterId, it.order, encode(Section.serializer(), it)) })
        content.putConcepts(pack.concepts.map { ConceptEntity(it.id, p, it.name, it.skill.name, encode(Concept.serializer(), it)) })
        val positions = HashMap<String, PositionEntity>()
        content.putExercises(
            pack.exercises.map { e ->
                val key = Position.parseFen(e.fen)?.key() ?: e.fen
                positions[key] = PositionEntity(key, e.fen)
                ExerciseEntity(e.id, p, e.bookId, e.chapterId, e.type.name, e.difficulty, key, encode(Exercise.serializer(), e))
            },
        )
        content.putPositions(positions.values.toList())
        content.putGames(pack.games.map { GameEntity(it.id, p, it.bookId, it.year, encode(ClassicGame.serializer(), it)) })
    }

    private suspend fun readPack(p: PackEntity) = ContentPack(
        p.id, p.version,
        content.authors(p.id).map { decode(Author.serializer(), it) },
        content.books(p.id).map { decode(Book.serializer(), it) },
        content.chapters(p.id).map { decode(Chapter.serializer(), it) },
        content.sections(p.id).map { decode(Section.serializer(), it) },
        content.concepts(p.id).map { decode(Concept.serializer(), it) },
        content.exercises(p.id).map { decode(Exercise.serializer(), it) },
        content.games(p.id).map { decode(ClassicGame.serializer(), it) },
    )

    suspend fun library(): Library = cached ?: libraryLock.withLock {
        cached ?: Library(content.packs().sortedWith(compareBy({ it.userImported }, { it.installedAt }, { it.id })).map { readPack(it) })
            .also { cached = it }
    }

    suspend fun userPacks(): List<ContentPack> = content.packs().filter { it.userImported }.map { readPack(it) }

    // ---------------- Attempts and reviews ----------------

    /** Stores an attempt and reschedules the exercise. Recording the same attempt twice has no effect. */
    suspend fun record(attempt: Attempt, exercise: Exercise): MemoryState? = db.withTransaction {
        val row = history.addAttempt(AttemptEntity(attempt.id, attempt.exerciseId, attempt.startedAt, encode(Attempt.serializer(), attempt)))
        val previous = history.review(exercise.id)?.let { decode(MemoryState.serializer(), it.json) }
        if (row < 0) return@withTransaction previous
        val next = fsrs.review(previous, exercise.id, Solver.grade(attempt, exercise), attempt.startedAt + attempt.durationMs)
        history.putReview(entity(next))
        next
    }

    private fun entity(m: MemoryState) = ReviewEntity(m.itemId, m.dueAt, m.lastReviewAt, encode(MemoryState.serializer(), m))

    suspend fun attempts(): List<Attempt> = history.attempts().map { decode(Attempt.serializer(), it.json) }
    fun attemptCount(): Flow<Int> = history.attemptCount()
    suspend fun memory(): Map<String, MemoryState> = history.reviews().associate { it.itemId to decode(MemoryState.serializer(), it.json) }

    /** Recomputes all schedules from the attempt log; used after merging histories from two devices. */
    private suspend fun rebuildReviews() {
        val library = library()
        val states = HashMap<String, MemoryState>()
        for (a in attempts()) {
            val e = library.exercises[a.exerciseId] ?: continue
            states[e.id] = fsrs.review(states[e.id], e.id, Solver.grade(a, e), a.startedAt + a.durationMs)
        }
        history.putReviews(states.values.map { entity(it) })
    }

    // ---------------- Sessions and reading ----------------

    suspend fun saveSession(plan: SessionPlan, now: Long) =
        history.putSession(SessionEntity(plan.id, plan.createdAt, now, plan.finished, encode(SessionPlan.serializer(), plan)))

    suspend fun session(id: String): SessionPlan? = history.session(id)?.let { decode(SessionPlan.serializer(), it.json) }
    suspend fun openSession(): SessionPlan? = history.openSession()?.let { decode(SessionPlan.serializer(), it.json) }
    suspend fun sessions(): List<SessionPlan> = history.sessions().map { decode(SessionPlan.serializer(), it.json) }

    /** Ends a session without discarding anything done in it. */
    suspend fun closeSession(id: String, now: Long) {
        session(id)?.let { saveSession(it.copy(finished = true), now) }
    }

    suspend fun markRead(sectionId: String, now: Long) = history.putSectionProgress(SectionProgressEntity(sectionId, now))
    suspend fun readSections(): Set<String> = history.sectionProgress().mapTo(HashSet()) { it.sectionId }

    suspend fun saveGameProgress(gameId: String, nextMoment: Int, plans: String, now: Long) =
        history.putGameProgress(GameProgressEntity(gameId, nextMoment, now, plans))

    suspend fun gameProgress(): Map<String, GameProgressEntity> = history.gameProgress().associateBy { it.gameId }

    // ---------------- Own games ----------------

    /** @return number of games added; repeated imports of the same game are ignored. */
    suspend fun addOwnGames(pgn: String, source: String, username: String, now: Long): Pair<Int, Int> {
        val parsed = Pgn.parse(pgn)
        var added = 0
        db.withTransaction {
            for (g in parsed.games) {
                val sans = g.mainLine().map { it.san }
                if (sans.size < 2) continue
                val white = g.header("White")
                val black = g.header("Black")
                val id = "game/" + br.com.jochess.importer.stableId(g.startPosition.key(), sans.joinToString(" "), g.header("Date"), g.header("UTCTime"), white, black)
                val studentIsWhite = !(username.isNotBlank() && black.equals(username.trim(), ignoreCase = true))
                val text = Pgn.write(g.headers.filterKeys { it != "FEN" && it != "SetUp" }, sans, g.result, g.startPosition)
                val row = history.addOwnGame(
                    OwnGameEntity(id, text, white, black, g.result, g.header("UTCDate").ifEmpty { g.header("Date") }, source, studentIsWhite, now, now),
                )
                if (row >= 0) added++
            }
        }
        return added to parsed.errors.size
    }

    fun watchOwnGames(): Flow<List<OwnGameEntity>> = history.watchOwnGames()
    suspend fun ownGames(): List<OwnGameEntity> = history.ownGames()
    suspend fun ownGame(id: String): OwnGameEntity? = history.ownGame(id)
    suspend fun setStudentColor(id: String, white: Boolean, now: Long) {
        history.ownGame(id)?.let { history.putOwnGame(it.copy(studentIsWhite = white, updatedAt = now)) }
    }

    /** Stores a report and the exercises generated from it. */
    suspend fun saveAnalysis(report: GameReport, exercises: List<Exercise>, now: Long) {
        db.withTransaction {
            history.putAnalysis(AnalysisEntity("${report.gameId}:${report.studentIsWhite}", report.gameId, report.analyzedAt, encode(GameReport.serializer(), report)))
            val existing = content.packs().firstOrNull { it.id == OWN_PACK }?.let { readPack(it) }
            val all = LinkedHashMap<String, Exercise>()
            existing?.exercises?.forEach { all[it.id] = it }
            exercises.forEach { all[it.id] = it }
            writePack(ownPack(all.values.toList()), userImported = true, now = now)
        }
        cached = null
    }

    private fun ownPack(exercises: List<Exercise>) = ContentPack(
        OWN_PACK, 1,
        books = listOf(
            Book(
                br.com.jochess.analysis.GameAnalyzer.OWN_BOOK, "Seus erros em posições de treino", emptyList(), Category.OWN_GAMES,
                Provenance.OWN_GAMES, "Exercícios criados automaticamente a partir das suas partidas analisadas.",
                "Suas partidas; lances verificados com Stockfish.", "Dados pessoais.", order = 20,
            ),
        ),
        chapters = listOf(Chapter(br.com.jochess.analysis.GameAnalyzer.OWN_CHAPTER, br.com.jochess.analysis.GameAnalyzer.OWN_BOOK, "Momentos a corrigir", 1)),
        exercises = exercises,
    )

    private fun reports(rows: List<AnalysisEntity>) = rows.map { decode(GameReport.serializer(), it.json) }.associateBy { it.gameId }
    suspend fun analyses(): Map<String, GameReport> = reports(history.analyses())
    fun watchAnalyses(): Flow<Map<String, GameReport>> = history.watchAnalyses().map { reports(it) }

    suspend fun evidence(): List<GameEvidence> {
        val games = history.ownGames().associateBy { it.id }
        return analyses().values.flatMap { r ->
            val game = games[r.gameId] ?: return@flatMap emptyList()
            val played = parseDate(game.date) ?: game.importedAt
            r.findings.flatMap { f -> f.concepts.map { GameEvidence(it, r.gameId, played, f.loss, f.explanation) } }
        }.sortedBy { it.playedAt }
    }

    private fun parseDate(d: String): Long? = runCatching {
        java.time.LocalDate.parse(d.replace('.', '-')).toEpochDay() * DAY_MS
    }.getOrNull()

    suspend fun snapshot(): StudentSnapshot {
        val progress = history.gameProgress()
        return StudentSnapshot(
            attempts = attempts(), memory = memory(), evidence = evidence(),
            gameProgress = progress.associate { it.gameId to it.nextMoment },
            lastGameId = progress.maxByOrNull { it.updatedAt }?.gameId.orEmpty(),
            readSections = readSections(),
            declaredRating = setting(RATING)?.toIntOrNull() ?: 1100,
        )
    }

    // ---------------- Coach history ----------------

    /** One row per skill per day, so the evolution can be reviewed years later. */
    suspend fun saveSkills(estimates: List<SkillEstimate>, now: Long) {
        val day = now / DAY_MS
        history.putSkills(
            estimates.filter { it.attempts > 0 }.map {
                SkillEntity("${it.skill.name}:$day", it.skill.name, day, it.attempts, it.accuracy, it.performance, now)
            },
        )
    }

    suspend fun skillHistory(): List<SkillEntity> = history.skills()

    /** A finding keeps one row per month: evolution stays visible without daily repetition. */
    suspend fun saveFindings(diagnoses: List<Pair<String, String>>, recommendations: List<Pair<String, String>>, now: Long) {
        val month = now / (30 * DAY_MS)
        db.withTransaction {
            val known = history.diagnoses().associateBy { it.id }
            history.putDiagnoses(
                diagnoses.map { (key, body) -> DiagnosisEntity("$key:$month", key, known["$key:$month"]?.firstSeenAt ?: now, now, body) },
            )
            val old = history.recommendations().associateBy { it.id }
            history.putRecommendations(
                recommendations.map { (key, body) -> RecommendationEntity("$key:$month", key, old["$key:$month"]?.createdAt ?: now, now, body) },
            )
        }
    }

    suspend fun diagnosisHistory(): List<DiagnosisEntity> = history.diagnoses()

    // ---------------- Settings ----------------

    suspend fun setting(key: String): String? = history.setting(key)
    suspend fun settings(): Map<String, String> = history.settings().associate { it.key to it.value }
    suspend fun put(key: String, value: String, now: Long) = history.putSetting(SettingEntity(key, value, now))
    suspend fun remove(key: String) = history.deleteSetting(key)

    // ---------------- Backup ----------------

    suspend fun export(now: Long): BackupData = db.withTransaction {
        fun <T> rows(list: List<T>, key: (T) -> String, at: (T) -> Long, body: (T) -> String) = list.map { Record(key(it), at(it), body(it)) }
        BackupData(
            createdAt = now,
            tables = mapOf(
                "attempts" to rows(history.attempts(), { it.id }, { it.startedAt }, { it.json }),
                "reviews" to rows(history.reviews(), { it.itemId }, { it.lastReviewAt }, { it.json }),
                "sessions" to rows(history.sessions(), { it.id }, { it.updatedAt }, { it.json }),
                "skills" to rows(history.skills(), { it.id }, { it.updatedAt }, { encode(SkillRow.serializer(), SkillRow.of(it)) }),
                "diagnoses" to rows(history.diagnoses(), { it.id }, { it.updatedAt }, { encode(TextRow.serializer(), TextRow(it.key, it.firstSeenAt, it.json)) }),
                "recommendations" to rows(history.recommendations(), { it.id }, { it.updatedAt }, { encode(TextRow.serializer(), TextRow(it.key, it.createdAt, it.json)) }),
                "ownGames" to rows(history.ownGames(), { it.id }, { it.updatedAt }, { encode(GameRow.serializer(), GameRow.of(it)) }),
                "analyses" to rows(history.analyses(), { it.id }, { it.analyzedAt }, { it.json }),
                "gameProgress" to rows(history.gameProgress(), { it.gameId }, { it.updatedAt }, { encode(TextRow.serializer(), TextRow(it.plans, it.nextMoment.toLong(), "")) }),
                "sections" to rows(history.sectionProgress(), { it.sectionId }, { it.readAt }, { "" }),
                "settings" to rows(history.settings().filter { it.key in PORTABLE_SETTINGS }, { it.key }, { it.updatedAt }, { it.value }),
                "userPacks" to userPacks().map { Record(it.id, content.packs().first { p -> p.id == it.id }.installedAt, encode(ContentPack.serializer(), it)) },
            ),
        )
    }

    /**
     * Merges a backup into the current history (never erases) and rebuilds review schedules.
     * @return number of attempts that were new to this device
     */
    suspend fun restore(backup: BackupData, now: Long): Int {
        val before = attempts().size
        val merged = Merge.merge(export(now), backup)
        db.withTransaction {
            fun table(n: String) = merged.tables[n].orEmpty()
            // Content first: attempts may refer to imported or generated exercises.
            for (r in table("userPacks")) {
                val incoming = decode(ContentPack.serializer(), r.body)
                val local = content.packs().firstOrNull { it.id == incoming.id }?.let { readPack(it) }
                val pack = if (local == null) incoming else incoming.copy(
                    exercises = (local.exercises + incoming.exercises).distinctBy { it.id },
                    games = (local.games + incoming.games).distinctBy { it.id },
                    sections = (local.sections + incoming.sections).distinctBy { it.id },
                    chapters = (local.chapters + incoming.chapters).distinctBy { it.id },
                )
                writePack(pack, userImported = true, now = r.updatedAt)
            }
            for (r in table("attempts")) {
                val a = decode(Attempt.serializer(), r.body)
                history.addAttempt(AttemptEntity(a.id, a.exerciseId, a.startedAt, r.body))
            }
            history.putReviews(table("reviews").map { entity(decode(MemoryState.serializer(), it.body)) })
            for (r in table("sessions")) {
                val plan = decode(SessionPlan.serializer(), r.body)
                history.putSession(SessionEntity(plan.id, plan.createdAt, r.updatedAt, plan.finished, r.body))
            }
            history.putSkills(table("skills").map { decode(SkillRow.serializer(), it.body).entity(it.key, it.updatedAt) })
            history.putDiagnoses(table("diagnoses").map { val t = decode(TextRow.serializer(), it.body); DiagnosisEntity(it.key, t.name, t.number, it.updatedAt, t.body) })
            history.putRecommendations(table("recommendations").map { val t = decode(TextRow.serializer(), it.body); RecommendationEntity(it.key, t.name, t.number, it.updatedAt, t.body) })
            for (r in table("ownGames")) history.putOwnGame(decode(GameRow.serializer(), r.body).entity(r.key, r.updatedAt))
            for (r in table("analyses")) {
                val report = decode(GameReport.serializer(), r.body)
                history.putAnalysis(AnalysisEntity(r.key, report.gameId, report.analyzedAt, r.body))
            }
            for (r in table("gameProgress")) {
                val t = decode(TextRow.serializer(), r.body)
                history.putGameProgress(GameProgressEntity(r.key, t.number.toInt(), r.updatedAt, t.name))
            }
            for (r in table("sections")) history.putSectionProgress(SectionProgressEntity(r.key, r.updatedAt))
            for (r in table("settings")) history.putSetting(SettingEntity(r.key, r.body, r.updatedAt))
        }
        cached = null
        db.withTransaction { rebuildReviews() }
        return attempts().size - before
    }

    companion object {
        const val OWN_PACK = "own-games"
        const val RATING = "rating"
        val PORTABLE_SETTINGS = setOf(RATING, "username.lichess", "username.chesscom", "board.theme", "board.coordinates", "engine.skill", "diagram.templates")
    }
}
