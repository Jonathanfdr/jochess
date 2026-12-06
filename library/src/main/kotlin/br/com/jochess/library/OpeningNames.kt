package br.com.jochess.library

/** Portuguese names for the English opening names of the public ECO list. */
object OpeningNames {
    private val FULL = mapOf(
        "Italian Game" to "Jogo Italiano", "Giuoco Piano" to "Giuoco Piano", "Two Knights Defense" to "Defesa dos Dois Cavalos",
        "Ruy Lopez" to "Ruy Lopez", "Scotch Game" to "Jogo Escocês", "Four Knights Game" to "Jogo dos Quatro Cavalos",
        "King's Gambit" to "Gambito do Rei", "King's Gambit Accepted" to "Gambito do Rei Aceito",
        "King's Gambit Declined" to "Gambito do Rei Recusado", "Vienna Game" to "Jogo Vienense",
        "Petrov's Defense" to "Defesa Petrov", "Russian Game" to "Jogo Russo", "Philidor Defense" to "Defesa Philidor",
        "Sicilian Defense" to "Defesa Siciliana", "French Defense" to "Defesa Francesa", "Caro-Kann Defense" to "Defesa Caro-Kann",
        "Scandinavian Defense" to "Defesa Escandinava", "Queen's Gambit" to "Gambito da Dama",
        "Queen's Gambit Declined" to "Gambito da Dama Recusado", "Queen's Gambit Accepted" to "Gambito da Dama Aceito",
        "Slav Defense" to "Defesa Eslava", "London System" to "Sistema de Londres", "King's Indian Defense" to "Defesa Índia do Rei",
        "Queen's Indian Defense" to "Defesa Índia da Dama", "Nimzo-Indian Defense" to "Defesa Nimzo-Índia",
        "English Opening" to "Abertura Inglesa", "Dutch Defense" to "Defesa Holandesa", "Pirc Defense" to "Defesa Pirc",
        "Modern Defense" to "Defesa Moderna", "Alekhine's Defense" to "Defesa Alekhine", "Grünfeld Defense" to "Defesa Grünfeld",
        "Catalan Opening" to "Abertura Catalã", "Bishop's Opening" to "Abertura do Bispo", "Center Game" to "Jogo do Centro",
        "Danish Gambit" to "Gambito Dinamarquês", "Evans Gambit" to "Gambito Evans", "Benoni Defense" to "Defesa Benoni",
        "Réti Opening" to "Abertura Réti", "Trompowsky Attack" to "Ataque Trompowsky", "Colle System" to "Sistema Colle",
        "Sicilian Defense: Open" to "Defesa Siciliana: Variante Aberta",
        "Sicilian Defense: Najdorf Variation" to "Defesa Siciliana: Variante Najdorf",
        "French Defense: Advance Variation" to "Defesa Francesa: Variante do Avanço",
        "Caro-Kann Defense: Advance Variation" to "Defesa Caro-Kann: Variante do Avanço",
        "King's Indian Defense: Normal Variation" to "Defesa Índia do Rei: Variante Normal",
        "English Opening: King's English Variation" to "Abertura Inglesa: Variante Inglesa do Rei",
        "Ruy Lopez: Berlin Defense" to "Ruy Lopez: Defesa de Berlim", "Ruy Lopez: Morphy Defense" to "Ruy Lopez: Defesa Morphy",
        "Italian Game: Giuoco Piano" to "Jogo Italiano: Giuoco Piano",
        "Italian Game: Two Knights Defense" to "Jogo Italiano: Defesa dos Dois Cavalos",
    )
    private val WORDS = listOf(
        "Variation" to "Variante", "Defense" to "Defesa", "Defence" to "Defesa", "Opening" to "Abertura", "Gambit" to "Gambito",
        "Accepted" to "Aceito", "Declined" to "Recusado", "Attack" to "Ataque", "System" to "Sistema", "Game" to "Jogo",
        "Countergambit" to "Contragambito", "Counterattack" to "Contra-ataque", "Line" to "Linha", "Main" to "Principal",
        "Classical" to "Clássica", "Modern" to "Moderna", "Normal" to "Normal", "Advance" to "do Avanço", "Exchange" to "da Troca",
        "Open" to "Aberta", "Closed" to "Fechada", "Knights" to "Cavalos", "Knight" to "Cavalo", "Bishop" to "Bispo",
        "King's" to "do Rei", "Queen's" to "da Dama", "Pawn" to "Peão", "Indian" to "Índia", "Italian" to "Italiano",
        "Sicilian" to "Siciliana", "French" to "Francesa", "English" to "Inglesa", "Scottish" to "Escocesa", "Dutch" to "Holandesa",
        "Russian" to "Russa", "Spanish" to "Espanhola", "Vienna" to "Vienense", "Danish" to "Dinamarquês", "Center" to "Centro",
        "Reversed" to "Invertida", "Symmetrical" to "Simétrica", "Hedgehog" to "Ouriço", "Fianchetto" to "Fianqueto",
        "with" to "com", "without" to "sem", "and" to "e", "Rook" to "Torre", "Queen" to "Dama", "King" to "Rei",
    )

    fun pt(name: String): String {
        FULL[name]?.let { return it }
        // Known families keep their translated head: "Sicilian Defense: Dragon Variation".
        val parts = name.split(": ")
        return parts.joinToString(": ") { part ->
            FULL[part] ?: part.split(' ').joinToString(" ") { word ->
                val bare = word.trimEnd(',', ')')
                (WORDS.firstOrNull { it.first == bare }?.second ?: bare) + word.substring(bare.length)
            }
        }
    }
}
