package br.com.jochess.training

import br.com.jochess.analytics.Analytics
import br.com.jochess.analytics.ConceptStats
import br.com.jochess.analytics.GameEvidence
import br.com.jochess.exercises.Attempt
import br.com.jochess.exercises.Solver
import br.com.jochess.exercises.Woodpecker
import br.com.jochess.library.*
import br.com.jochess.srs.DAY_MS
import br.com.jochess.srs.Fsrs
import br.com.jochess.srs.MemoryState
import kotlin.math.abs
import kotlin.math.max

/** Everything the composer knows about the student. */
data class StudentSnapshot(
    val attempts: List<Attempt> = emptyList(),
    val memory: Map<String, MemoryState> = emptyMap(),
    val evidence: List<GameEvidence> = emptyList(),
    /** Last reached position (index of next key moment) per classic game. */
    val gameProgress: Map<String, Int> = emptyMap(),
    val lastGameId: String = "",
    val readSections: Set<String> = emptySet(),
    val declaredRating: Int = 1100,
)

data class FocusChoice(val concept: Concept, val score: Double, val reasons: List<String>)

class SessionComposer(
    private val library: Library,
    private val analytics: Analytics,
    private val fsrs: Fsrs = Fsrs(),
    private val woodpeckerSets: List<String> = listOf("woodpecker-open/easy", "woodpecker-open/intermediate", "woodpecker-open/advanced"),
) {
    private class Context(val s: StudentSnapshot, val now: Long, val rating: Int, val stats: Map<String, ConceptStats>) {
        val used = HashSet<String>()
        val attempted: Set<String> = s.attempts.mapTo(HashSet()) { it.exerciseId }
    }

    private fun context(s: StudentSnapshot, now: Long) = Context(
        s, now, analytics.workingRating(s.attempts, s.declaredRating), analytics.concepts(s.attempts, s.memory, now),
    )

    /**
     * Due reviews, most useful first. After a long absence everything is due at once, so items still
     * partly remembered come before long-forgotten ones; nothing is lost and nothing piles up as a debt.
     */
    fun dueReviews(s: StudentSnapshot, now: Long): List<Exercise> =
        s.memory.values.filter { it.dueAt <= now }.mapNotNull { m -> library.exercises[m.itemId]?.let { it to m } }
            .sortedWith(
                compareByDescending<Pair<Exercise, MemoryState>> { (_, m) -> if (m.lapses > 0 || m.spacedSuccesses == 0) 1 else 0 }
                    .thenBy { (_, m) -> abs(fsrs.retrievability(m, now) - 0.75) }
                    .thenBy { it.first.id },
            ).map { it.first }

    private fun estimate(c: Context, e: Exercise): Int {
        val own = c.s.attempts.lastOrNull { it.exerciseId == e.id }?.durationMs
        val ms = own ?: Solver.expectedTimeMs(e)
        // Include the time spent reading the feedback.
        return (ms / 1000).toInt().coerceIn(20, 600) + 15
    }

    private fun prerequisitesMet(c: Context, concept: Concept): Boolean = concept.prerequisites.all { id ->
        val st = c.stats[id]
        // A prerequisite counts as met once practised reasonably well, or when it has no exercises of its own.
        library.exercisesFor(id).isEmpty() || (st != null && st.attempts >= 3 && st.recentAccuracy >= 0.5) ||
            (library.concepts[id]?.skill == Skill.CALCULATION)
    }

    /** Ranks concepts by how much studying them now is justified. */
    fun focusCandidates(s: StudentSnapshot, now: Long, filter: (Concept) -> Boolean = { true }): List<FocusChoice> {
        val c = context(s, now)
        return focus(c, filter)
    }

    private fun focus(c: Context, filter: (Concept) -> Boolean): List<FocusChoice> {
        val recentSkills = c.s.attempts.takeLast(60).mapNotNull { library.exercises[it.exerciseId] }
            .flatMap { library.skillsOf(it) }.groupingBy { it }.eachCount()
        val evidenceByConcept = c.s.evidence.filter { c.now - it.playedAt < 180 * DAY_MS }.groupBy { it.concept }
        return library.concepts.values.filter { filter(it) && library.exercisesFor(it.id).isNotEmpty() }.map { concept ->
            var score = 0.0
            val reasons = ArrayList<String>()
            val ev = evidenceByConcept[concept.id].orEmpty()
            if (ev.isNotEmpty()) {
                score += ev.sumOf { 0.5 + it.severity }.coerceAtMost(4.0)
                reasons.add("apareceu ${ev.size} vez(es) nas suas partidas recentes")
            }
            val st = c.stats[concept.id]
            if (st == null) {
                score += 0.6
                reasons.add("ainda não estudado")
            } else {
                if (st.attempts >= 4 && st.recentAccuracy < 0.7) {
                    score += (0.8 - st.recentAccuracy) * 4
                    reasons.add("acerto de primeira em ${(st.recentAccuracy * 100).toInt()}% nas últimas tentativas")
                }
                if (st.slowingDown) {
                    score += 0.8
                    reasons.add("o tempo de resolução aumentou")
                }
                if (st.declining) {
                    score += 0.8
                    reasons.add("a precisão caiu em relação ao período anterior")
                }
                if (st.forgotten) {
                    score += 1.0
                    reasons.add("a memória estimada está baixa")
                }
                if (st.mastered) score -= 1.5
            }
            if (!prerequisitesMet(c, concept)) score -= 1.2
            // Keep the areas balanced.
            val share = (recentSkills[concept.skill] ?: 0).toDouble() / max(1, recentSkills.values.sum())
            score -= share
            // Foundational material first for a developing player.
            val easiest = library.exercisesFor(concept.id).minOf { it.difficulty }
            score -= max(0, easiest - c.rating - 150) / 300.0
            if (library.exercisesFor(concept.id).size >= 20) score += 0.2
            if (concept.id in BASICS_FIRST) score += 0.3
            FocusChoice(concept, score, reasons)
        }.sortedWith(compareByDescending<FocusChoice> { it.score }.thenBy { it.concept.id })
    }

    private fun fill(c: Context, candidates: Sequence<Exercise>, budget: Int, max: Int = 40, setId: String = "", cycle: Int = 0): List<SessionItem> {
        val out = ArrayList<SessionItem>()
        var spent = 0
        for (e in candidates) {
            if (out.size >= max) break
            if (e.id in c.used) continue
            val cost = estimate(c, e)
            // Always allow one item; afterwards stop near the budget.
            if (out.isNotEmpty() && spent + cost > budget * 1.15) break
            c.used.add(e.id)
            out.add(SessionItem(ItemType.EXERCISE, e.id, cost, setId, cycle))
            spent += cost
            if (spent >= budget) break
        }
        return out
    }

    private fun reviewBlock(c: Context, budget: Int): SessionBlock? {
        val due = dueReviews(c.s, c.now)
        if (due.isEmpty() || budget <= 0) return null
        // Choose by usefulness, then group by theme so the session does not jump between subjects.
        val chosen = fill(c, due.asSequence(), budget)
        val grouped = chosen.sortedBy { library.exercises[it.refId]?.concepts?.firstOrNull() ?: "" }
        val missed = chosen.count { (c.s.memory[it.refId]?.spacedSuccesses ?: 1) == 0 }
        val reason = "${due.size} item(ns) no ponto de revisão" + (if (missed > 0) "; $missed erro(s) recente(s) primeiro" else "") + "."
        return SessionBlock(BlockKind.REVIEW, "Revisões", reason, grouped)
    }

    /** New exercises on one concept, near the working level and getting harder. */
    private fun newOnConcept(c: Context, concept: String): Sequence<Exercise> {
        val all = library.exercisesFor(concept).filter {
            it.type != ExerciseType.PLAYOUT && it.type != ExerciseType.GAME_MOVE && !it.bookId.startsWith("woodpecker")
        }
        val own = all.filter { it.bookId == "own-games" && it.id !in c.attempted }
        val fresh = all.filter { it.id !in c.attempted && it.bookId != "own-games" }
        val near = fresh.sortedWith(compareBy({ abs(it.difficulty - c.rating) / 100 }, { it.difficulty }, { it.id }))
        return (own + near.take(30).sortedBy { it.difficulty }).asSequence()
    }

    private fun focusBlock(c: Context, budget: Int, filter: (Concept) -> Boolean = { it.skill == Skill.TACTICS || it.skill == Skill.CALCULATION }): SessionBlock? {
        if (budget <= 0) return null
        for (choice in focus(c, filter)) {
            val items = fill(c, newOnConcept(c, choice.concept.id), budget)
            if (items.isEmpty()) continue
            val why = choice.reasons.ifEmpty { listOf("próximo na rede de conceitos") }.joinToString("; ")
            val kind = if (choice.reasons.any { "partidas" in it || "acerto" in it || "tempo" in it || "caiu" in it }) BlockKind.FOCUS else BlockKind.NEW
            return SessionBlock(kind, choice.concept.name, "Motivo: $why.", items)
        }
        return null
    }

    /** Chooses the Woodpecker set the student is working on, or the one that suits the level. */
    fun activeWoodpeckerSet(s: StudentSnapshot): String? {
        val sets = woodpeckerSets.filter { library.exercisesOfChapter(it).isNotEmpty() } +
            library.chapters.values.filter { library.books[it.bookId]?.provenance == Provenance.USER_IMPORT && it.id.contains("woodpecker") }.map { it.id }
        val last = s.attempts.filter { it.setId in sets }.maxByOrNull { it.startedAt }?.setId
        if (last != null) return last
        val rating = analytics.workingRating(s.attempts, s.declaredRating)
        return sets.minByOrNull { abs((library.chapters[it]?.level ?: 1100) - rating) }
    }

    private fun woodpeckerBlock(c: Context, budget: Int): SessionBlock? {
        if (budget <= 0) return null
        val setId = activeWoodpeckerSet(c.s) ?: return null
        val status = Woodpecker.status(setId, library.exercisesOfChapter(setId), c.s.attempts)
        val items = fill(c, status.remaining.asSequence(), budget, setId = setId, cycle = status.currentCycle)
        if (items.isEmpty()) return null
        val done = status.current?.done ?: 0
        val total = status.current?.total ?: status.remaining.size
        return SessionBlock(
            BlockKind.WOODPECKER, library.chapters[setId]?.title ?: "Woodpecker",
            "Ciclo ${status.currentCycle}: $done de $total resolvidos; continua do ponto exato onde parou.", items,
        )
    }

    /** First endgame topic, in the course order and near the student's band, that is not yet consolidated. */
    private fun nextEndgame(c: Context): Pair<Section, List<Exercise>>? {
        val sections = library.sections.values.filter { it.chapterId.startsWith("endgame-course/") }
            .sortedWith(compareBy({ library.chapters[it.chapterId]?.order }, { it.order }))
        val floor = c.rating - 200
        val ordered = sections.filter { (library.chapters[it.chapterId]?.level ?: 0) >= floor } +
            sections.filter { (library.chapters[it.chapterId]?.level ?: 0) < floor }
        val evidence = c.s.evidence.map { it.concept }.toSet()
        val byEvidence = ordered.filter { sec -> sec.concepts.any { it in evidence && it != "king-activity" } }
        for (sec in byEvidence + ordered) {
            val exercises = library.exercises.values.filter { it.sectionId == sec.id }.sortedBy { it.order }
            val pending = exercises.filter { e ->
                val m = c.s.memory[e.id]
                m == null || m.dueAt <= c.now || m.spacedSuccesses < 2 && c.now - m.lastReviewAt > DAY_MS
            }
            if (pending.isNotEmpty()) return sec to pending
        }
        return null
    }

    private fun endgameBlock(c: Context, budget: Int, withReading: Boolean): SessionBlock? {
        if (budget <= 0) return null
        val (section, pending) = nextEndgame(c) ?: return null
        val items = ArrayList<SessionItem>()
        var rest = budget
        if (withReading && section.id !in c.s.readSections) {
            items.add(SessionItem(ItemType.READING, section.id, 120)); rest -= 120
        }
        items.addAll(fill(c, pending.asSequence(), max(rest, 60)))
        if (items.isEmpty()) return null
        val evidence = c.s.evidence.count { it.concept in section.concepts }
        val reason = if (evidence > 0) {
            "Suas partidas mostraram $evidence ocorrência(s) ligadas a este tema."
        } else {
            "Próximo tema ainda não consolidado na progressão de finais."
        }
        return SessionBlock(BlockKind.ENDGAME, section.title, reason, items)
    }

    private fun nextGame(c: Context): ClassicGame? {
        fun unfinished(g: ClassicGame) = (c.s.gameProgress[g.id] ?: 0) < g.moments.size
        library.games[c.s.lastGameId]?.takeIf { unfinished(it) }?.let { return it }
        val candidates = library.games.values.filter { it.moments.isNotEmpty() && unfinished(it) }
        val evidence = c.s.evidence.map { it.concept }.toSet()
        return candidates.sortedWith(
            compareByDescending<ClassicGame> { if ((c.s.gameProgress[it.id] ?: 0) > 0) 1 else 0 }
                .thenBy { if (it.order < 0) 0 else 1 }
                .thenByDescending { g -> g.concepts.count { it in evidence } }
                .thenBy { abs(it.difficulty - c.rating) }
                .thenBy { it.order },
        ).firstOrNull()
    }

    private fun gameBlock(c: Context, budget: Int): SessionBlock? {
        if (budget < 90) return null
        val game = nextGame(c) ?: return null
        val at = c.s.gameProgress[game.id] ?: 0
        val reason = if (at > 0) "Você parou na posição ${at + 1} de ${game.moments.size}." else "Decida os lances antes de ver a partida."
        return SessionBlock(BlockKind.CLASSIC, game.title, reason, listOf(SessionItem(ItemType.GAME, game.id, budget.coerceAtMost((game.moments.size - at) * 120))))
    }

    private fun evaluationBlock(c: Context, budget: Int): SessionBlock? {
        val pool = library.exercises.values.filter { it.type == ExerciseType.EVALUATION && it.id !in c.attempted }
            .sortedBy { it.order }
        val items = fill(c, pool.asSequence(), budget, max = 6)
        if (items.isEmpty()) return null
        return SessionBlock(BlockKind.EVALUATION, "Quem está melhor?", "Treinar o julgamento da posição.", items)
    }

    /** Deep study: a chapter section with its exercises. */
    private fun studyBlocks(c: Context, budget: Int): List<SessionBlock> {
        val focus = focus(c) { library.sectionsFor(it.id).any { s -> s.id !in c.s.readSections } }.firstOrNull() ?: return emptyList()
        val section = library.sectionsFor(focus.concept.id).filter { it.id !in c.s.readSections }
            .sortedWith(compareBy({ library.chapters[it.chapterId]?.order }, { it.order })).first()
        val book = library.books[library.chapters[section.chapterId]?.bookId]
        val reading = (section.text.length / 12).coerceIn(90, budget / 2)
        val study = SessionBlock(
            BlockKind.STUDY, section.title,
            "Capítulo ligado a “${focus.concept.name}” em ${book?.title}. " + focus.reasons.joinToString("; "),
            listOf(SessionItem(ItemType.READING, section.id, reading)),
        )
        val related = fill(c, (library.exercises.values.filter { it.sectionId == section.id }.asSequence() + newOnConcept(c, focus.concept.id)), budget - reading)
        return listOfNotNull(
            study,
            related.takeIf { it.isNotEmpty() }?.let { SessionBlock(BlockKind.RELATED, "Prática: ${focus.concept.name}", "Aplicar o que foi lido.", it) },
        )
    }

    /** @param minutes 0 for free time */
    fun compose(s: StudentSnapshot, minutes: Int, now: Long, id: String): SessionPlan {
        val c = context(s, now)
        val total = (if (minutes <= 0) 25 else minutes) * 60
        val blocks = ArrayList<SessionBlock>()
        fun add(b: SessionBlock?) {
            if (b != null) blocks.add(b)
        }
        fun left() = total - blocks.sumOf { b -> b.items.sumOf { it.estimateSeconds } }

        when {
            total <= 7 * 60 -> {
                add(reviewBlock(c, total))
                if (blocks.isEmpty()) add(focusBlock(c, total) ?: woodpeckerBlock(c, total))
            }
            total <= 12 * 60 -> {
                add(reviewBlock(c, total * 5 / 10))
                add(if (hasWeakness(c)) focusBlock(c, left()) else woodpeckerBlock(c, left()))
            }
            total <= 20 * 60 -> {
                add(reviewBlock(c, total * 4 / 10))
                add(if (hasWeakness(c)) focusBlock(c, left()) else woodpeckerBlock(c, left()))
            }
            total <= 35 * 60 -> {
                add(reviewBlock(c, total * 25 / 100))
                add(if (hasWeakness(c)) focusBlock(c, total * 20 / 100) else woodpeckerBlock(c, total * 20 / 100))
                add(endgameBlock(c, total * 25 / 100, withReading = true))
                add(gameBlock(c, left()))
            }
            else -> {
                add(reviewBlock(c, total * 25 / 100))
                studyBlocks(c, total * 35 / 100).forEach { add(it) }
                add(woodpeckerBlock(c, total * 15 / 100))
                add(endgameBlock(c, total * 12 / 100, withReading = true))
                if (total >= 55 * 60) add(evaluationBlock(c, 4 * 60))
                add(gameBlock(c, left()))
            }
        }
        // Use leftover time (for example when there is little to review).
        if (left() > 120) add(woodpeckerBlock(c, left()).takeIf { w -> blocks.none { it.kind == BlockKind.WOODPECKER } && w != null })
        if (left() > 120) add(focusBlock(c, left()))
        if (blocks.isEmpty()) add(woodpeckerBlock(c, total))

        return SessionPlan(id, now, minutes, headline(c, blocks), blocks)
    }

    private fun hasWeakness(c: Context): Boolean =
        c.s.evidence.any { c.now - it.playedAt < 90 * DAY_MS } || c.stats.values.any { it.attempts >= 4 && it.recentAccuracy < 0.6 }

    private fun headline(c: Context, blocks: List<SessionBlock>): String {
        if (blocks.isEmpty()) return "Não há atividades disponíveis no momento."
        val main = blocks.firstOrNull { it.kind == BlockKind.FOCUS } ?: blocks.first()
        val last = c.s.attempts.maxOfOrNull { it.startedAt }
        val welcome = if (last != null && c.now - last > 14 * DAY_MS) {
            "As revisões foram reorganizadas a partir do seu histórico. "
        } else {
            ""
        }
        return welcome + when (main.kind) {
            BlockKind.REVIEW -> "Começar revisando o que está prestes a ser esquecido."
            BlockKind.FOCUS -> "Trabalhar ${main.title.lowercase()}. ${main.reason}"
            BlockKind.WOODPECKER -> "Avançar o ciclo Woodpecker. ${main.reason}"
            else -> "${main.kind.label}: ${main.title}. ${main.reason}"
        }
    }

    companion object {
        private val BASICS_FIRST = setOf("hanging-piece", "fork", "pin", "back-rank", "discovered-attack", "opposition", "rule-of-square")
    }
}
