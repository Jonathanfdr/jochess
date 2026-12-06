package br.com.jochess.coach

import br.com.jochess.library.Concept
import br.com.jochess.library.Library
import br.com.jochess.library.Section
import java.text.Normalizer

data class Reference(val label: String, val sectionId: String = "", val conceptId: String = "")

data class Answer(val text: String, val references: List<Reference>, val fromAi: Boolean = false)

/**
 * Answers questions without any network service by retrieving installed material.
 * It only quotes what is in the library, so it cannot invent references.
 */
class LocalTutor(private val library: Library) {
    data class Retrieval(val concepts: List<Concept>, val sections: List<Section>)

    private fun normalize(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun tokens(s: String) = normalize(s).split(Regex("[^a-z0-9]+")).filter { it.length > 2 && it !in STOP }
        .map { if (it.length > 5) it.take(6) else it }.toSet()

    fun retrieve(question: String, maxSections: Int = 3): Retrieval {
        val q = tokens(question).flatMap { listOf(it) + SYNONYMS[it].orEmpty() }.toSet()
        if (q.isEmpty()) return Retrieval(emptyList(), emptyList())
        val concepts = library.concepts.values.map { c -> c to (3 * (tokens(c.name) intersect q).size + (tokens(c.summary) intersect q).size) }
            .filter { it.second >= 2 }.sortedByDescending { it.second }.take(3).map { it.first }
        val ids = concepts.map { it.id }.toSet()
        val sections = library.sections.values.map { s ->
            s to (4 * (tokens(s.title) intersect q).size + 3 * s.concepts.count { it in ids } + (tokens(s.text.take(1500)) intersect q).size)
        }.filter { it.second >= 3 }.sortedWith(compareByDescending<Pair<Section, Int>> { it.second }.thenBy { it.first.id })
            .take(maxSections).map { it.first }
        return Retrieval(concepts, sections)
    }

    fun reference(s: Section): Reference {
        val book = library.books[library.chapters[s.chapterId]?.bookId]
        return Reference("${book?.title} — ${s.title}" + if (s.reference.isNotEmpty()) " · ${s.reference}" else "", sectionId = s.id)
    }

    fun answer(question: String): Answer {
        val r = retrieve(question)
        if (r.concepts.isEmpty() && r.sections.isEmpty()) {
            return Answer(
                "Não encontrei na biblioteca instalada um conteúdo que responda a isso. Tente citar um tema " +
                    "(por exemplo: oposição, cravada, Lucena, iniciativa).",
                emptyList(),
            )
        }
        val sb = StringBuilder()
        r.concepts.forEach { c -> sb.append(c.name).append(": ").append(c.explanation).append("\n\n") }
        val refs = ArrayList<Reference>()
        r.sections.forEach { refs.add(reference(it)) }
        r.concepts.forEach { refs.add(Reference("Conceito: ${it.name} (${library.exercisesFor(it.id).size} exercícios)", conceptId = it.id)) }
        r.sections.firstOrNull()?.let { s ->
            val excerpt = s.text.replace(Regex("\\[\\[img:[^]]+]]"), "").trim().take(600)
            sb.append("Da biblioteca — ").append(s.title).append(":\n").append(excerpt).append(if (s.text.length > 600) "…" else "")
        }
        return Answer(sb.toString().trim(), refs)
    }

    companion object {
        private val STOP = setOf(
            "como", "que", "qual", "quais", "uma", "para", "por", "com", "sobre", "jogar", "xadrez", "porque", "quando",
            "onde", "devo", "posso", "fazer", "meu", "minha", "dos", "das", "the", "explique", "explica",
        )
        private val SYNONYMS = mapOf(
            "garfo" to listOf("ataque", "duplo"), "defle" to listOf("desvio"), "torres" to listOf("torre"),
            "peoes" to listOf("peao"), "mate" to listOf("mates"), "opposi" to listOf("oposic"),
        )
    }
}
