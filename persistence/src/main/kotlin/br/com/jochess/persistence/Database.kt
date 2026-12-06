package br.com.jochess.persistence

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import kotlinx.coroutines.flow.Flow

@Dao
interface ContentDao {
    @Query("SELECT * FROM content_packs") suspend fun packs(): List<PackEntity>
    @Upsert suspend fun putPack(p: PackEntity)
    @Query("DELETE FROM content_packs WHERE id = :id") suspend fun deletePack(id: String)

    @Upsert suspend fun putAuthors(i: List<AuthorEntity>)
    @Upsert suspend fun putBooks(i: List<BookEntity>)
    @Upsert suspend fun putChapters(i: List<ChapterEntity>)
    @Upsert suspend fun putSections(i: List<SectionEntity>)
    @Upsert suspend fun putConcepts(i: List<ConceptEntity>)
    @Upsert suspend fun putExercises(i: List<ExerciseEntity>)
    @Upsert suspend fun putPositions(i: List<PositionEntity>)
    @Upsert suspend fun putGames(i: List<GameEntity>)

    @Query("DELETE FROM authors WHERE packId = :p") suspend fun clearAuthors(p: String)
    @Query("DELETE FROM books WHERE packId = :p") suspend fun clearBooks(p: String)
    @Query("DELETE FROM chapters WHERE packId = :p") suspend fun clearChapters(p: String)
    @Query("DELETE FROM sections WHERE packId = :p") suspend fun clearSections(p: String)
    @Query("DELETE FROM concepts WHERE packId = :p") suspend fun clearConcepts(p: String)
    @Query("DELETE FROM exercises WHERE packId = :p") suspend fun clearExercises(p: String)
    @Query("DELETE FROM games WHERE packId = :p") suspend fun clearGames(p: String)

    @Query("SELECT json FROM authors WHERE packId = :p") suspend fun authors(p: String): List<String>
    @Query("SELECT json FROM books WHERE packId = :p") suspend fun books(p: String): List<String>
    @Query("SELECT json FROM chapters WHERE packId = :p") suspend fun chapters(p: String): List<String>
    @Query("SELECT json FROM sections WHERE packId = :p") suspend fun sections(p: String): List<String>
    @Query("SELECT json FROM concepts WHERE packId = :p") suspend fun concepts(p: String): List<String>
    @Query("SELECT json FROM exercises WHERE packId = :p") suspend fun exercises(p: String): List<String>
    @Query("SELECT json FROM games WHERE packId = :p") suspend fun games(p: String): List<String>

    @Query("SELECT COUNT(*) FROM exercises") suspend fun exerciseCount(): Int
    @Query("SELECT COUNT(*) FROM positions") suspend fun positionCount(): Int
}

@Dao
interface HistoryDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addAttempt(a: AttemptEntity): Long
    @Query("SELECT * FROM attempts ORDER BY startedAt, id") suspend fun attempts(): List<AttemptEntity>
    @Query("SELECT COUNT(*) FROM attempts") fun attemptCount(): Flow<Int>

    @Upsert suspend fun putReview(r: ReviewEntity)
    @Upsert suspend fun putReviews(r: List<ReviewEntity>)
    @Query("SELECT * FROM reviews WHERE itemId = :id") suspend fun review(id: String): ReviewEntity?
    @Query("SELECT * FROM reviews") suspend fun reviews(): List<ReviewEntity>

    @Upsert suspend fun putSession(s: SessionEntity)
    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC") suspend fun sessions(): List<SessionEntity>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun session(id: String): SessionEntity?
    @Query("SELECT * FROM sessions WHERE finished = 0 ORDER BY updatedAt DESC LIMIT 1") suspend fun openSession(): SessionEntity?

    @Upsert suspend fun putSkills(s: List<SkillEntity>)
    @Query("SELECT * FROM skills ORDER BY epochDay") suspend fun skills(): List<SkillEntity>

    @Upsert suspend fun putDiagnoses(d: List<DiagnosisEntity>)
    @Query("SELECT * FROM diagnoses ORDER BY updatedAt DESC") suspend fun diagnoses(): List<DiagnosisEntity>

    @Upsert suspend fun putRecommendations(r: List<RecommendationEntity>)
    @Query("SELECT * FROM recommendations ORDER BY updatedAt DESC") suspend fun recommendations(): List<RecommendationEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addOwnGame(g: OwnGameEntity): Long
    @Upsert suspend fun putOwnGame(g: OwnGameEntity)
    @Query("SELECT * FROM own_games ORDER BY date DESC, importedAt DESC") suspend fun ownGames(): List<OwnGameEntity>
    @Query("SELECT * FROM own_games ORDER BY date DESC, importedAt DESC") fun watchOwnGames(): Flow<List<OwnGameEntity>>
    @Query("SELECT * FROM own_games WHERE id = :id") suspend fun ownGame(id: String): OwnGameEntity?

    @Upsert suspend fun putAnalysis(a: AnalysisEntity)
    @Query("SELECT * FROM analyses ORDER BY analyzedAt") suspend fun analyses(): List<AnalysisEntity>
    @Query("SELECT * FROM analyses ORDER BY analyzedAt") fun watchAnalyses(): Flow<List<AnalysisEntity>>

    @Upsert suspend fun putGameProgress(p: GameProgressEntity)
    @Query("SELECT * FROM game_progress") suspend fun gameProgress(): List<GameProgressEntity>

    @Upsert suspend fun putSectionProgress(p: SectionProgressEntity)
    @Query("SELECT * FROM section_progress") suspend fun sectionProgress(): List<SectionProgressEntity>

    @Upsert suspend fun putSetting(s: SettingEntity)
    @Query("SELECT * FROM settings") suspend fun settings(): List<SettingEntity>
    @Query("SELECT value FROM settings WHERE `key` = :key") suspend fun setting(key: String): String?
    @Query("DELETE FROM settings WHERE `key` = :key") suspend fun deleteSetting(key: String)
}

@Database(
    entities = [
        PackEntity::class, AuthorEntity::class, BookEntity::class, ChapterEntity::class, SectionEntity::class,
        ConceptEntity::class, ExerciseEntity::class, PositionEntity::class, GameEntity::class, AttemptEntity::class,
        ReviewEntity::class, SessionEntity::class, SkillEntity::class, DiagnosisEntity::class, RecommendationEntity::class,
        OwnGameEntity::class, AnalysisEntity::class, GameProgressEntity::class, SectionProgressEntity::class, SettingEntity::class,
    ],
    version = JochessDatabase.VERSION,
    exportSchema = true,
)
abstract class JochessDatabase : RoomDatabase() {
    abstract fun content(): ContentDao
    abstract fun history(): HistoryDao

    companion object {
        const val VERSION = 1
        const val NAME = "jochess.db"

        /**
         * Every schema change must add a migration here (schemas are exported to persistence/schemas).
         * Destructive fallback is deliberately never enabled: history must survive updates.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun open(context: Context, name: String = NAME): JochessDatabase =
            Room.databaseBuilder(context.applicationContext, JochessDatabase::class.java, name)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
