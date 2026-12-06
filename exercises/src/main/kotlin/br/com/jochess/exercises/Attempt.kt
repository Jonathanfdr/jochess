package br.com.jochess.exercises

import kotlinx.serialization.Serializable

/** Permanent record of one try at an exercise. Never overwritten or deleted by content updates. */
@Serializable
data class Attempt(
    /** Random unique id; makes backup merges free of duplicates. */
    val id: String,
    val exerciseId: String,
    val sessionId: String = "",
    val startedAt: Long,
    val durationMs: Long,
    val solved: Boolean,
    val wrongTries: Int,
    val hints: Int,
    /** Wrong moves in UCI, prefixed with the ply where they happened ("2:e2e4"). */
    val errors: List<String> = emptyList(),
    /** Woodpecker set (book/chapter id) and cycle this attempt belongs to, if any. */
    val setId: String = "",
    val cycle: Int = 0,
) {
    val clean: Boolean get() = solved && wrongTries == 0 && hints == 0
}
