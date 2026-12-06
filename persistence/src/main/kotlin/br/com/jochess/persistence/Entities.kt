package br.com.jochess.persistence

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// ---- Library content. Replaceable by updates; never referenced by cascading foreign keys. ----

@Entity(tableName = "content_packs")
data class PackEntity(@PrimaryKey val id: String, val version: Int, val userImported: Boolean, val installedAt: Long)

@Entity(tableName = "authors", indices = [Index("packId")])
data class AuthorEntity(@PrimaryKey val id: String, val packId: String, val name: String, val json: String)

@Entity(tableName = "books", indices = [Index("packId")])
data class BookEntity(@PrimaryKey val id: String, val packId: String, val title: String, val category: String, val json: String)

@Entity(tableName = "chapters", indices = [Index("packId"), Index("bookId")])
data class ChapterEntity(@PrimaryKey val id: String, val packId: String, val bookId: String, val position: Int, val json: String)

@Entity(tableName = "sections", indices = [Index("packId"), Index("chapterId")])
data class SectionEntity(@PrimaryKey val id: String, val packId: String, val chapterId: String, val position: Int, val json: String)

@Entity(tableName = "concepts", indices = [Index("packId")])
data class ConceptEntity(@PrimaryKey val id: String, val packId: String, val name: String, val skill: String, val json: String)

@Entity(tableName = "exercises", indices = [Index("packId"), Index("bookId"), Index("positionKey")])
data class ExerciseEntity(
    @PrimaryKey val id: String, val packId: String, val bookId: String, val chapterId: String,
    val type: String, val difficulty: Int, val positionKey: String, val json: String,
)

/** Distinct board positions referenced by content. */
@Entity(tableName = "positions")
data class PositionEntity(@PrimaryKey val key: String, val fen: String)

@Entity(tableName = "games", indices = [Index("packId"), Index("bookId")])
data class GameEntity(@PrimaryKey val id: String, val packId: String, val bookId: String, val year: Int, val json: String)

// ---- Student history. The most valuable data: only ever added to or updated. ----

@Entity(tableName = "attempts", indices = [Index("exerciseId"), Index("startedAt")])
data class AttemptEntity(@PrimaryKey val id: String, val exerciseId: String, val startedAt: Long, val json: String)

@Entity(tableName = "reviews", indices = [Index("dueAt")])
data class ReviewEntity(@PrimaryKey val itemId: String, val dueAt: Long, val lastReviewAt: Long, val json: String)

@Entity(tableName = "sessions", indices = [Index("updatedAt")])
data class SessionEntity(@PrimaryKey val id: String, val createdAt: Long, val updatedAt: Long, val finished: Boolean, val json: String)

@Entity(tableName = "skills", indices = [Index("skill")])
data class SkillEntity(
    @PrimaryKey val id: String, val skill: String, val epochDay: Long, val attempts: Int,
    val accuracy: Double?, val performance: Int?, val updatedAt: Long,
)

@Entity(tableName = "diagnoses")
data class DiagnosisEntity(@PrimaryKey val id: String, val key: String, val firstSeenAt: Long, val updatedAt: Long, val json: String)

@Entity(tableName = "recommendations")
data class RecommendationEntity(@PrimaryKey val id: String, val key: String, val createdAt: Long, val updatedAt: Long, val json: String)

@Entity(tableName = "own_games", indices = [Index("importedAt")])
data class OwnGameEntity(
    @PrimaryKey val id: String, val pgn: String, val white: String, val black: String, val result: String,
    val date: String, val source: String, val studentIsWhite: Boolean, val importedAt: Long, val updatedAt: Long,
)

@Entity(tableName = "analyses", indices = [Index("gameId")])
data class AnalysisEntity(@PrimaryKey val id: String, val gameId: String, val analyzedAt: Long, val json: String)

@Entity(tableName = "game_progress")
data class GameProgressEntity(@PrimaryKey val gameId: String, val nextMoment: Int, val updatedAt: Long, val plans: String)

@Entity(tableName = "section_progress")
data class SectionProgressEntity(@PrimaryKey val sectionId: String, val readAt: Long)

@Entity(tableName = "settings")
data class SettingEntity(@PrimaryKey val key: String, val value: String, val updatedAt: Long)
