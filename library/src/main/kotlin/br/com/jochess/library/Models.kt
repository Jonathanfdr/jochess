package br.com.jochess.library

import kotlinx.serialization.Serializable

/** The eight independently tracked abilities. */
@Serializable
enum class Skill(val label: String) {
    TACTICS("Reconhecimento tático"),
    CALCULATION("Cálculo"),
    VISUALIZATION("Visualização"),
    EVALUATION("Avaliação de posições"),
    STRATEGY("Estratégia"),
    ENDGAMES("Finais"),
    CLASSICS("Partidas clássicas"),
    OPENINGS("Aberturas"),
}

/** Library areas shown to the student. */
@Serializable
enum class Category(val label: String) {
    TACTICS("Tática"),
    CALCULATION("Cálculo"),
    STRATEGY("Estratégia"),
    MIDDLEGAME("Meio-jogo"),
    EVALUATION("Avaliação de posições"),
    PAWN_STRUCTURE("Estrutura de peões"),
    PLANNING("Planejamento"),
    OPENINGS("Aberturas"),
    ENDGAMES("Finais"),
    CLASSICS("Partidas clássicas"),
    OWN_GAMES("Minhas partidas"),
}

/** Where the material of a source comes from; shown to the student so nothing is misattributed. */
@Serializable
enum class Provenance(val label: String) {
    APP_ORIGINAL("Material original do aplicativo"),
    PUBLIC_DOMAIN("Domínio público"),
    CC0("Base aberta (CC0)"),
    USER_IMPORT("Importado por você"),
    OWN_GAMES("Gerado das suas partidas"),
}

@Serializable
data class Author(val id: String, val name: String, val bio: String = "")

@Serializable
data class Book(
    val id: String,
    val title: String,
    val authorIds: List<String>,
    val category: Category,
    val provenance: Provenance,
    val description: String,
    val reference: String,
    val license: String,
    val order: Int = 100,
)

@Serializable
data class Chapter(
    val id: String,
    val bookId: String,
    val title: String,
    val order: Int,
    val description: String = "",
    /** Approximate rating at which the chapter is meant to be studied; 0 when not applicable. */
    val level: Int = 0,
)

@Serializable
data class Section(
    val id: String,
    val chapterId: String,
    val title: String,
    val order: Int,
    val text: String = "",
    val concepts: List<String> = emptyList(),
    val reference: String = "",
    /** Optional illustrative position. */
    val fen: String = "",
)

@Serializable
data class Concept(
    val id: String,
    val name: String,
    val skill: Skill,
    val summary: String,
    val explanation: String,
    val prerequisites: List<String> = emptyList(),
    val related: List<String> = emptyList(),
)

@Serializable
enum class ExerciseType {
    /** Find the forcing line. */
    TACTIC,
    /** Play the position out against the engine until the technical goal is reached. */
    PLAYOUT,
    /** Choose the single key move of a theoretical position. */
    KEY_MOVE,
    /** Judge who stands better. */
    EVALUATION,
    /** Predict the move of a classic game. */
    GAME_MOVE,
    /** Reproduce an opening line. */
    OPENING,
}

@Serializable
enum class Goal(val label: String) {
    NONE(""),
    WIN("Vença a partida (xeque-mate ou vantagem decisiva)"),
    DRAW("Segure o empate"),
    PROMOTE("Promova um peão mantendo a vantagem"),
    MATE("Dê xeque-mate"),
}

@Serializable
data class Exercise(
    val id: String,
    val bookId: String,
    val chapterId: String,
    val sectionId: String = "",
    val type: ExerciseType,
    val fen: String,
    /** Opponent move (UCI) that is animated before the student answers. */
    val setupMove: String = "",
    /** UCI moves alternating student / opponent, starting with the student. */
    val solution: List<String> = emptyList(),
    /** Other moves accepted at a given ply of the solution (key = ply index). */
    val alternatives: Map<Int, List<String>> = emptyMap(),
    val goal: Goal = Goal.NONE,
    val prompt: String = "",
    val explanation: String = "",
    /** Difficulty on a rating-like scale. */
    val difficulty: Int = 1200,
    val concepts: List<String> = emptyList(),
    val order: Int = 0,
    /** Bibliographic / data origin of this particular exercise. */
    val source: String = "",
    /** For EVALUATION: index of the correct verdict, -2..+2 shifted to 0..4. */
    val answerIndex: Int = -1,
    /** Visualization: number of solution plies announced in text while the board stays still. */
    val blind: Int = 0,
)

@Serializable
data class KeyMoment(
    /** Index of the move in the main line (0 = White's first move) that the student predicts. */
    val ply: Int,
    val question: String,
    val explanation: String,
    val concepts: List<String> = emptyList(),
    /** Engine alternatives, as text. */
    val alternatives: String = "",
    /** Moves (UCI) judged as good as the game move. */
    val alsoGood: List<String> = emptyList(),
)

@Serializable
data class ClassicGame(
    val id: String,
    val bookId: String,
    val chapterId: String,
    val white: String,
    val black: String,
    val event: String,
    val year: Int,
    val result: String,
    val pgn: String,
    val title: String,
    val context: String,
    /** Colour whose decisions the student predicts: "w" or "b". */
    val hero: String = "w",
    val moments: List<KeyMoment> = emptyList(),
    val concepts: List<String> = emptyList(),
    val plans: String = "",
    val difficulty: Int = 1200,
    val order: Int = 0,
    val opening: String = "",
)

@Serializable
data class OpeningName(val eco: String, val name: String, val moves: List<String>)

@Serializable
data class ContentPack(
    val id: String,
    val version: Int,
    val authors: List<Author> = emptyList(),
    val books: List<Book> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val sections: List<Section> = emptyList(),
    val concepts: List<Concept> = emptyList(),
    val exercises: List<Exercise> = emptyList(),
    val games: List<ClassicGame> = emptyList(),
)
