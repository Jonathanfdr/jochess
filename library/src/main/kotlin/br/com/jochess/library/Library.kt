package br.com.jochess.library

import br.com.jochess.core.Move
import br.com.jochess.core.Pgn
import br.com.jochess.core.Position
import kotlinx.serialization.json.Json

val ContentJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
}

/** In-memory view of all installed content, indexed for the curriculum graph. */
class Library(installed: List<ContentPack>) {
    private val packs: List<ContentPack> = installed + Derived.packs(installed)
    // Later packs override earlier entries with the same stable id; ids are never duplicated.
    val authors: Map<String, Author> = packs.flatMap { it.authors }.associateBy { it.id }
    val books: Map<String, Book> = packs.flatMap { it.books }.associateBy { it.id }
    val chapters: Map<String, Chapter> = packs.flatMap { it.chapters }.associateBy { it.id }
    val sections: Map<String, Section> = packs.flatMap { it.sections }.associateBy { it.id }
    val concepts: Map<String, Concept> = packs.flatMap { it.concepts }.associateBy { it.id }
    val exercises: Map<String, Exercise> = packs.flatMap { it.exercises }.associateBy { it.id }
    val games: Map<String, ClassicGame> = packs.flatMap { it.games }.associateBy { it.id }

    private val exercisesByConcept: Map<String, List<Exercise>> by lazy { index(exercises.values) { it.concepts } }
    private val sectionsByConcept: Map<String, List<Section>> by lazy { index(sections.values) { it.concepts } }
    private val gamesByConcept: Map<String, List<ClassicGame>> by lazy { index(games.values) { it.concepts } }
    private val exercisesByChapter by lazy { exercises.values.groupBy { it.chapterId }.mapValues { (_, v) -> v.sortedBy { it.order } } }
    private val exercisesByBook by lazy { exercises.values.groupBy { it.bookId }.mapValues { (_, v) -> v.sortedWith(compareBy({ chapters[it.chapterId]?.order ?: 0 }, { it.order })) } }

    private fun <T> index(items: Collection<T>, keys: (T) -> List<String>): Map<String, List<T>> {
        val out = HashMap<String, MutableList<T>>()
        for (item in items) for (k in keys(item)) out.getOrPut(k) { ArrayList() }.add(item)
        return out
    }

    fun booksSorted(): List<Book> = books.values.sortedWith(compareBy({ it.order }, { it.title }))
    fun chaptersOf(bookId: String): List<Chapter> = chapters.values.filter { it.bookId == bookId }.sortedBy { it.order }
    fun sectionsOf(chapterId: String): List<Section> = sections.values.filter { it.chapterId == chapterId }.sortedBy { it.order }
    fun exercisesOfChapter(chapterId: String): List<Exercise> = exercisesByChapter[chapterId].orEmpty()
    fun exercisesOfBook(bookId: String): List<Exercise> = exercisesByBook[bookId].orEmpty()
    fun gamesOfBook(bookId: String): List<ClassicGame> = games.values.filter { it.bookId == bookId }.sortedBy { it.order }
    fun exercisesFor(conceptId: String): List<Exercise> = exercisesByConcept[conceptId].orEmpty()
    fun sectionsFor(conceptId: String): List<Section> = sectionsByConcept[conceptId].orEmpty()
    fun gamesFor(conceptId: String): List<ClassicGame> = gamesByConcept[conceptId].orEmpty()
    fun authorNames(book: Book): String = book.authorIds.mapNotNull { authors[it]?.name }.joinToString(", ")

    /** Human readable bibliographic reference of an exercise. */
    fun referenceFor(exercise: Exercise): String {
        val book = books[exercise.bookId]
        val chapter = chapters[exercise.chapterId]
        return listOfNotNull(book?.title, chapter?.title, exercise.source.ifBlank { null }).joinToString(" · ")
    }

    /** All prerequisite concepts, nearest first. Tolerates cycles. */
    fun prerequisiteChain(conceptId: String): List<Concept> {
        val seen = linkedSetOf<String>()
        val queue = ArrayDeque(concepts[conceptId]?.prerequisites.orEmpty())
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id != conceptId && seen.add(id)) queue.addAll(concepts[id]?.prerequisites.orEmpty())
        }
        return seen.mapNotNull { concepts[it] }
    }

    fun conceptSkill(conceptId: String): Skill? = concepts[conceptId]?.skill

    /** Skills an exercise gives evidence about. */
    fun skillsOf(exercise: Exercise): Set<Skill> {
        val out = linkedSetOf<Skill>()
        when (exercise.type) {
            ExerciseType.TACTIC -> {
                out.add(Skill.TACTICS)
                if (exercise.solution.size >= 5) out.add(Skill.CALCULATION)
            }
            ExerciseType.PLAYOUT, ExerciseType.KEY_MOVE -> Unit
            ExerciseType.EVALUATION -> out.add(Skill.EVALUATION)
            ExerciseType.GAME_MOVE -> out.add(Skill.CLASSICS)
            ExerciseType.OPENING -> out.add(Skill.OPENINGS)
        }
        exercise.concepts.mapNotNull { conceptSkill(it) }.forEach { out.add(it) }
        return out
    }
}

data class ValidationIssue(val itemId: String, val message: String)

/** Structural and chess-legality validation of content before it is installed. */
object ContentValidator {
    fun validateExercise(e: Exercise): List<ValidationIssue> {
        val issues = ArrayList<ValidationIssue>()
        fun bad(m: String) = issues.add(ValidationIssue(e.id, m))
        var pos = Position.parseFen(e.fen) ?: return listOf(ValidationIssue(e.id, "FEN inválida"))
        if (e.setupMove.isNotEmpty()) {
            val m = Move.fromUci(e.setupMove)
            if (m == null || !pos.isLegal(m)) return listOf(ValidationIssue(e.id, "Lance preparatório ilegal"))
            pos = pos.play(m)
        }
        val needsSolution = e.type == ExerciseType.TACTIC || e.type == ExerciseType.KEY_MOVE ||
            e.type == ExerciseType.GAME_MOVE || e.type == ExerciseType.OPENING
        if (needsSolution && e.solution.isEmpty()) bad("Exercício sem solução")
        if (e.type == ExerciseType.PLAYOUT && e.goal == Goal.NONE) bad("Treino prático sem objetivo")
        if (e.type == ExerciseType.EVALUATION && e.answerIndex !in 0..4) bad("Avaliação sem resposta")
        for ((ply, uci) in e.solution.withIndex()) {
            for (alt in e.alternatives[ply].orEmpty()) {
                val a = Move.fromUci(alt)
                if (a == null || !pos.isLegal(a)) bad("Alternativa ilegal $alt")
            }
            val m = Move.fromUci(uci)
            if (m == null || !pos.isLegal(m)) {
                bad("Lance ilegal na solução: $uci")
                break
            }
            pos = pos.play(m)
        }
        return issues
    }

    fun validate(pack: ContentPack, known: Library? = null): List<ValidationIssue> {
        val issues = ArrayList<ValidationIssue>()
        val chapterIds = pack.chapters.map { it.id }.toSet() + known?.chapters?.keys.orEmpty()
        val bookIds = pack.books.map { it.id }.toSet() + known?.books?.keys.orEmpty()
        val conceptIds = pack.concepts.map { it.id }.toSet() + known?.concepts?.keys.orEmpty()
        pack.exercises.groupBy { it.id }.filter { it.value.size > 1 }.keys.forEach {
            issues.add(ValidationIssue(it, "Identificador duplicado"))
        }
        for (e in pack.exercises) {
            issues.addAll(validateExercise(e))
            if (e.bookId !in bookIds) issues.add(ValidationIssue(e.id, "Livro inexistente ${e.bookId}"))
            if (e.chapterId !in chapterIds) issues.add(ValidationIssue(e.id, "Capítulo inexistente ${e.chapterId}"))
            e.concepts.filter { it !in conceptIds }.forEach { issues.add(ValidationIssue(e.id, "Conceito inexistente $it")) }
        }
        for (g in pack.games) {
            val parsed = Pgn.parse(g.pgn)
            val game = parsed.games.singleOrNull()
            if (game == null) {
                issues.add(ValidationIssue(g.id, "PGN inválido: ${parsed.errors.firstOrNull()?.message}"))
                continue
            }
            val length = game.mainLine().size
            g.moments.filter { it.ply !in 0 until length }.forEach { issues.add(ValidationIssue(g.id, "Momento fora da partida")) }
        }
        for (c in pack.concepts) {
            (c.prerequisites + c.related).filter { it !in conceptIds }
                .forEach { issues.add(ValidationIssue(c.id, "Relação com conceito inexistente $it")) }
        }
        pack.sections.filter { it.fen.isNotEmpty() && Position.parseFen(it.fen) == null }
            .forEach { issues.add(ValidationIssue(it.id, "FEN ilustrativa inválida")) }
        return issues
    }
}
