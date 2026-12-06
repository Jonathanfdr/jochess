package br.com.jochess.persistence

import kotlinx.serialization.Serializable

@Serializable
internal data class TextRow(val name: String, val number: Long, val body: String)

@Serializable
internal data class SkillRow(val skill: String, val day: Long, val attempts: Int, val accuracy: Double?, val performance: Int?) {
    fun entity(id: String, updatedAt: Long) = SkillEntity(id, skill, day, attempts, accuracy, performance, updatedAt)

    companion object {
        fun of(e: SkillEntity) = SkillRow(e.skill, e.epochDay, e.attempts, e.accuracy, e.performance)
    }
}

@Serializable
internal data class GameRow(
    val pgn: String, val white: String, val black: String, val result: String, val date: String,
    val source: String, val studentIsWhite: Boolean, val importedAt: Long,
) {
    fun entity(id: String, updatedAt: Long) = OwnGameEntity(id, pgn, white, black, result, date, source, studentIsWhite, importedAt, updatedAt)

    companion object {
        fun of(e: OwnGameEntity) = GameRow(e.pgn, e.white, e.black, e.result, e.date, e.source, e.studentIsWhite, e.importedAt)
    }
}
