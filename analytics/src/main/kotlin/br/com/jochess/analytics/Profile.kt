package br.com.jochess.analytics

import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.Solver
import br.com.jochess.library.Exercise
import br.com.jochess.library.Library
import br.com.jochess.library.Skill
import br.com.jochess.srs.DAY_MS
import br.com.jochess.srs.Fsrs
import br.com.jochess.srs.MemoryState
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** A weakness observed in the student's own games. */
data class GameEvidence(
    val concept: String,
    val gameId: String,
    val playedAt: Long,
    /** Loss of expected score (0..1) attributed to this occurrence. */
    val severity: Double,
    val description: String,
)

enum class Confidence(val label: String) { NONE("sem evidência suficiente"), LOW("evidência inicial"), MEDIUM("evidência moderada"), HIGH("evidência consistente") }

data class SkillEstimate(
    val skill: Skill,
    val attempts: Int,
    /** Recency weighted share of exercises solved cleanly; null without evidence. */
    val accuracy: Double?,
    /** Rating-like performance against exercise difficulty; null below the minimum evidence. */
    val performance: Int?,
    val confidence: Confidence,
    /** Change in clean-solve rate between the older and newer half of the recent history. */
    val trend: Double?,
    val gameIssues: Int,
    val evidence: String,
)

data class ConceptStats(
    val concept: String,
    val attempts: Int,
    val distinctExercises: Int,
    val recentAccuracy: Double,
    /** Median of time / expected time in recent attempts. */
    val recentPace: Double,
    val previousAccuracy: Double?,
    val previousPace: Double?,
    val lastPracticed: Long,
    val hintRate: Double,
    val mastered: Boolean,
    val forgotten: Boolean,
) {
    val slowingDown: Boolean get() = previousPace != null && recentPace > previousPace * 1.3 && recentPace > 1.0
    val declining: Boolean get() = previousAccuracy != null && recentAccuracy < previousAccuracy - 0.15
}

enum class ItemStatus(val label: String) { NEW("não estudado"), LEARNING("em aprendizado"), REVIEW("a revisar"), MASTERED("dominado"), FORGOTTEN("esquecido") }

data class CategoryProgress(
    val label: String, val attempted: Int, val total: Int, val mastered: Int, val forgotten: Int,
    val accuracy: Double?, val averageTimeMs: Long, val totalTimeMs: Long,
)

data class DayActivity(val epochDay: Long, val attempts: Int, val clean: Int, val timeMs: Long)

class Analytics(private val library: Library, private val fsrs: Fsrs = Fsrs()) {

    fun itemStatus(state: MemoryState?, now: Long): ItemStatus {
        if (state == null) return ItemStatus.NEW
        val r = fsrs.retrievability(state, now)
        return when {
            state.spacedSuccesses >= MASTERY_SPACED && state.stability >= MASTERY_STABILITY ->
                if (r < FORGOTTEN_BELOW) ItemStatus.FORGOTTEN else ItemStatus.MASTERED
            state.dueAt <= now -> if (r < FORGOTTEN_BELOW && state.spacedSuccesses >= 1) ItemStatus.FORGOTTEN else ItemStatus.REVIEW
            else -> ItemStatus.LEARNING
        }
    }

    private fun known(attempts: List<Attempt>): List<Pair<Attempt, Exercise>> =
        attempts.mapNotNull { a -> library.exercises[a.exerciseId]?.let { a to it } }.sortedBy { it.first.startedAt }

    private fun weight(at: Long, now: Long): Double = exp(-ln(2.0) * ((now - at).coerceAtLeast(0).toDouble() / DAY_MS) / HALF_LIFE_DAYS)

    fun skills(attempts: List<Attempt>, evidence: List<GameEvidence>, now: Long): List<SkillEstimate> {
        val all = known(attempts)
        val bySkill = HashMap<Skill, MutableList<Pair<Attempt, Exercise>>>()
        for (pair in all) for (s in library.skillsOf(pair.second)) bySkill.getOrPut(s) { ArrayList() }.add(pair)
        val issues = evidence.mapNotNull { e -> library.conceptSkill(e.concept) }.groupingBy { it }.eachCount()
        return Skill.entries.map { skill ->
            val list = bySkill[skill].orEmpty()
            val n = list.size
            val gameIssues = issues[skill] ?: 0
            if (n == 0) {
                val text = if (gameIssues > 0) "Nenhum exercício ainda; $gameIssues ocorrência(s) em partidas analisadas." else "Nenhum dado ainda."
                return@map SkillEstimate(skill, 0, null, null, Confidence.NONE, null, gameIssues, text)
            }
            var num = 0.0
            var den = 0.0
            for ((a, _) in list) {
                val w = weight(a.startedAt, now)
                num += w * if (a.clean) 1.0 else 0.0
                den += w
            }
            val accuracy = num / den
            val confidence = when {
                n < MIN_EVIDENCE -> Confidence.NONE
                n < 25 -> Confidence.LOW
                n < 80 -> Confidence.MEDIUM
                else -> Confidence.HIGH
            }
            val recent = list.takeLast(60)
            val trend = if (recent.size >= 16) {
                val half = recent.size / 2
                recent.drop(half).count { it.first.clean }.toDouble() / (recent.size - half) -
                    recent.take(half).count { it.first.clean }.toDouble() / half
            } else {
                null
            }
            val clean = list.count { it.first.clean }
            val text = "$clean de $n exercícios resolvidos de primeira e sem dicas" +
                (if (gameIssues > 0) "; $gameIssues ocorrência(s) em partidas analisadas" else "") + "."
            SkillEstimate(
                skill, n, accuracy, if (n >= MIN_EVIDENCE) performance(list) else null, confidence, trend, gameIssues, text,
            )
        }
    }

    /** Elo-style estimate from exercise difficulties, starting at the student's declared level. */
    fun performance(pairs: List<Pair<Attempt, Exercise>>, start: Int = 1100): Int {
        var r = start.toDouble()
        pairs.forEachIndexed { i, (a, e) ->
            val expected = 1.0 / (1.0 + 10.0.pow((e.difficulty - r) / 400.0))
            val k = if (i < 30) 48.0 else 20.0
            r += k * ((if (a.clean) 1.0 else 0.0) - expected)
        }
        return (r / 10).roundToInt() * 10
    }

    /** Level used to select new material for a skill-independent difficulty target. */
    fun workingRating(attempts: List<Attempt>, declared: Int): Int {
        val tactics = known(attempts).filter { it.second.type == br.com.jochess.library.ExerciseType.TACTIC }
        if (tactics.size < MIN_EVIDENCE) return declared
        return performance(tactics.takeLast(150), declared).coerceIn(700, 2400)
    }

    fun concepts(attempts: List<Attempt>, memory: Map<String, MemoryState>, now: Long): Map<String, ConceptStats> {
        val byConcept = HashMap<String, MutableList<Pair<Attempt, Exercise>>>()
        for (pair in known(attempts)) for (c in pair.second.concepts) byConcept.getOrPut(c) { ArrayList() }.add(pair)
        return byConcept.mapValues { (concept, list) ->
            val recent = list.takeLast(WINDOW)
            val older = list.dropLast(WINDOW).takeLast(WINDOW).takeIf { it.size >= 5 }
            fun accuracy(l: List<Pair<Attempt, Exercise>>) = l.count { it.first.clean }.toDouble() / l.size
            fun pace(l: List<Pair<Attempt, Exercise>>) =
                l.map { it.first.durationMs.toDouble() / Solver.expectedTimeMs(it.second) }.sorted()[l.size / 2]
            val ids = list.map { it.second.id }.distinct()
            val spacedDays = list.filter { it.first.clean }.map { it.first.startedAt / DAY_MS }.distinct().size
            val acc = accuracy(recent)
            val mastered = ids.size >= MASTERY_DISTINCT && acc >= 0.8 && spacedDays >= 2
            val states = ids.mapNotNull { memory[it] }
            val forgotten = states.isNotEmpty() && states.map { fsrs.retrievability(it, now) }.average() < FORGOTTEN_BELOW
            ConceptStats(
                concept, list.size, ids.size, acc, pace(recent), older?.let { accuracy(it) }, older?.let { pace(it) },
                list.last().first.startedAt, recent.count { it.first.hints > 0 }.toDouble() / recent.size, mastered, forgotten,
            )
        }
    }

    fun categories(attempts: List<Attempt>, memory: Map<String, MemoryState>, now: Long): List<CategoryProgress> {
        val all = known(attempts)
        val exercisesBy = library.exercises.values.groupBy { library.books[it.bookId]?.category }
        return exercisesBy.entries.filter { it.key != null }.sortedBy { it.key!!.ordinal }.map { (category, list) ->
            val ids = list.mapTo(HashSet()) { it.id }
            val mine = all.filter { it.second.id in ids }
            val states = ids.mapNotNull { memory[it] }
            CategoryProgress(
                category!!.label, mine.map { it.second.id }.distinct().size, list.size,
                states.count { itemStatus(it, now) == ItemStatus.MASTERED },
                states.count { itemStatus(it, now) == ItemStatus.FORGOTTEN },
                if (mine.isEmpty()) null else mine.count { it.first.clean }.toDouble() / mine.size,
                if (mine.isEmpty()) 0 else mine.sumOf { it.first.durationMs } / mine.size,
                mine.sumOf { it.first.durationMs },
            )
        }
    }

    /** Activity by study day. Only days with study appear: absences are not tracked or penalised. */
    fun history(attempts: List<Attempt>, zoneOffsetMs: Long = 0): List<DayActivity> =
        attempts.groupBy { (it.startedAt + zoneOffsetMs) / DAY_MS }.toSortedMap().map { (day, list) ->
            DayActivity(day, list.size, list.count { it.clean }, list.sumOf { it.durationMs })
        }

    companion object {
        const val MIN_EVIDENCE = 8
        const val MASTERY_SPACED = 3
        const val MASTERY_STABILITY = 21.0
        const val MASTERY_DISTINCT = 5
        const val FORGOTTEN_BELOW = 0.7
        private const val HALF_LIFE_DAYS = 60.0
        private const val WINDOW = 15
    }
}
