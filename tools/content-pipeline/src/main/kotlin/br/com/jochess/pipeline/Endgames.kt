package br.com.jochess.pipeline

import br.com.jochess.library.ExerciseType
import br.com.jochess.library.Goal

data class Drill(
    val key: String,
    val type: ExerciseType,
    val fen: String,
    val goal: Goal,
    val prompt: String,
    val explanation: String,
    val solution: String = "",
    val difficulty: Int,
    /** Result known from endgame theory that the engine cannot prove in a short search. */
    val theoretical: Boolean = false,
)

data class Topic(
    val key: String,
    val part: Int,
    val title: String,
    val concepts: List<String>,
    val text: String,
    val drills: List<Drill>,
)

/** Rating bands that organise Silman's course; each band is a chapter of this module. */
data class Part(val number: Int, val title: String, val level: Int)

val PARTS = listOf(
    Part(1, "Parte 1 · Iniciantes (até 999)", 900),
    Part(2, "Parte 2 · Classe E (1000–1199)", 1100),
    Part(3, "Parte 3 · Classe D (1200–1399)", 1300),
    Part(4, "Parte 4 · Classe C (1400–1599)", 1500),
    Part(5, "Parte 5 · Classe B (1600–1799)", 1700),
    Part(6, "Parte 6 · Classe A (1800–1999)", 1900),
    Part(7, "Parte 7 · Expert (2000–2199)", 2100),
    Part(8, "Parte 8 · Mestre (2200+)", 2300),
    Part(9, "Complementos (fora do percurso)", 2300),
)

private fun play(key: String, fen: String, goal: Goal, difficulty: Int, prompt: String, explanation: String) =
    Drill(key, ExerciseType.PLAYOUT, fen, goal, prompt, explanation, "", difficulty)

private fun key(key: String, fen: String, move: String, goal: Goal, difficulty: Int, prompt: String, explanation: String) =
    Drill(key, ExerciseType.KEY_MOVE, fen, goal, prompt, explanation, move, difficulty)

val TOPICS: List<Topic> = listOf(
    Topic("ladder", 1, "Mate com duas torres", listOf("basic-mates"),
        "Duas torres dão mate sem ajuda do rei: uma corta uma fileira, a outra dá xeque na fileira seguinte, alternando até a borda. Se o rei inimigo se aproximar de uma torre, leve-a para o outro lado do tabuleiro mantendo a mesma fileira.",
        listOf(play("ladder-1", "8/8/8/4k3/8/8/8/R3K2R w - - 0 1", Goal.MATE, 700, "Dê mate com as duas torres.", "Use as torres em degraus, afastando-as do rei inimigo quando necessário."))),
    Topic("kq", 1, "Mate com dama e rei", listOf("basic-mates"),
        "A dama restringe o rei a uma caixa cada vez menor (mantendo a distância de um salto de cavalo é um método seguro). Com o rei inimigo na borda, aproxime seu rei. Antes de cada lance, confirme que ele ainda tem uma casa — ou que está em xeque-mate.",
        listOf(play("kq-1", "8/8/8/4k3/8/8/8/3QK3 w - - 0 1", Goal.MATE, 750, "Dê mate com dama e rei sem afogar.", "Encaixote o rei, depois traga o seu."))),
    Topic("kr", 1, "Mate com torre e rei", listOf("basic-mates", "king-activity", "opposition"),
        "A torre corta o rei; seu rei se aproxima até ficar em oposição, e então o xeque da torre o empurra uma fileira. Quando precisar passar a vez, faça um lance de espera com a torre mantendo o corte.",
        listOf(play("kr-1", "8/8/8/4k3/8/8/8/R3K3 w - - 0 1", Goal.MATE, 900, "Dê mate com torre e rei.", "Corte, aproxime o rei, use lances de espera e dê o xeque quando os reis estiverem em oposição."))),
    Topic("stalemate", 1, "Alerta de afogamento", listOf("basic-mates", "defense"),
        "Com muito material a mais, o maior risco é tirar todas as casas do rei sem dar xeque. Antes de cada lance silencioso, pergunte qual lance o adversário ainda tem. Do lado fraco, procure ficar sem lances de peão e leve o rei ao canto.",
        listOf(
            key("stalemate-key", "k7/8/1K6/8/8/8/8/2Q5 w - - 0 1", "c1c8", Goal.MATE, 700, "Dê mate em um, sem afogar.", "O mate exige xeque; tirar casas sem xeque pode afogar."),
        )),
    Topic("what-mates", 2, "O que consegue (e o que não consegue) dar mate", listOf("basic-mates", "evaluation"),
        "Rei com um único bispo ou um único cavalo não força mate contra rei sozinho: não adianta jogar por vitória, e do outro lado basta saber que trocar o último peão salva. Dama, torre, ou um peão que possa promover bastam. Contra uma peça menor, a dama vence, cuidando de garfos e cravadas.",
        emptyList()),
    Topic("use-king", 2, "Use o rei", listOf("king-activity", "pawn-endgame"),
        "No final o rei deixa de ser alvo e vira a peça de trabalho. Antes de empurrar peões, centralize o rei e coloque-o entre o seu peão e o rei adversário.",
        listOf(
            play("use-king-1", "k7/8/8/8/8/8/4P3/4K3 w - - 0 1", Goal.PROMOTE, 1000, "Escolte o peão com o rei e promova.", "O rei vai à frente e abre caminho."),
        )),
    Topic("rook-pawn", 2, "O peão de torre", listOf("pawn-endgame", "defense"),
        "Com peão nas colunas a ou h, basta ao defensor alcançar o canto de promoção: o atacante não consegue expulsá-lo sem afogar.",
        listOf(play("rook-pawn-draw", "k7/8/1K6/P7/8/8/8/8 b - - 0 1", Goal.DRAW, 1000, "Defenda o canto.", "Permaneça no canto (a8/b8); o afogamento é seu aliado."))),
    Topic("front", 3, "Rei à frente do peão e oposição", listOf("opposition", "king-activity", "pawn-endgame"),
        "Em finais de rei e peão contra rei, o rei deve ir à frente do peão. Com o rei duas fileiras à frente, vence-se sempre; com uma fileira à frente, vence-se tendo a oposição. Rei na sexta fileira à frente do peão (que não seja de torre) vence com qualquer lado a jogar.",
        listOf(
            play("front-6th", "4k3/8/4K3/4P3/8/8/8/8 w - - 0 1", Goal.PROMOTE, 1050, "Converta: rei na sexta fileira à frente do peão.", "Passe para um lado com o rei e só então avance o peão, evitando o afogamento."),
            play("front-opp", "8/4k3/8/4K3/4P3/8/8/8 b - - 0 1", Goal.DRAW, 1150, "Você tem as pretas e a vez. A posição está perdida? Defenda o melhor possível.", "Com as pretas a jogar, o branco tem a oposição e vence; esta posição serve de contraste com a seguinte."),
        )),
    Topic("defend-opp", 3, "Defender com a oposição", listOf("opposition", "defense", "pawn-endgame"),
        "O defensor recua em linha reta diante do rei e, quando o rei atacante avança, retoma a oposição. É essa resposta que transforma um final com peão a menos em empate.",
        listOf(
            key("defend-opp-key", "3k4/8/8/4K3/4P3/8/8/8 b - - 0 1", "d8e7", Goal.DRAW, 1100, "Encontre o único lance que empata.", "Tomar a oposição obriga o rei branco a ceder."),
            play("defend-opp-play", "3k4/8/8/4K3/4P3/8/8/8 b - - 0 1", Goal.DRAW, 1150, "Segure o empate até o fim.", "Oposição quando o rei avança; recuo em linha reta quando o peão obriga."),
        )),
    Topic("minor-vs-pawn", 3, "Peça menor contra peão", listOf("minor-endgame", "defense"),
        "Uma peça menor sozinha não vence, mas costuma parar um peão. O bispo precisa apenas controlar uma casa do caminho; o cavalo precisa chegar a tempo e sofre mais com peões de torre.",
        listOf(
            play("bishop-stops", "7k/8/8/8/7p/8/8/1K1B4 w - - 0 1", Goal.DRAW, 1250, "Detenha o peão com o bispo.", "Mantenha o bispo numa diagonal que cruze o caminho do peão."),
        )),
    Topic("rook-vs-pawn", 3, "Torre contra peão", listOf("rook-endgame", "conversion"),
        "Quem tem a torre vence quando o rei consegue se colocar no caminho do peão ou chegar a tempo de ajudar. A torre trabalha melhor por trás ou cortando o rei que acompanha o peão.",
        listOf(
            play("rook-vs-pawn-1", "8/8/8/3p4/3k4/8/8/R3K3 w - - 0 1", Goal.WIN, 1350, "Vença com a torre.", "Coloque o rei diante do peão e use a torre para afastar o rei adversário."),
        )),
    Topic("square", 4, "Regra do quadrado", listOf("rule-of-square", "passed-pawn", "pawn-endgame"),
        "O quadrado tem como lado a distância do peão até a promoção. Se o rei defensor consegue entrar nele na sua vez, alcança o peão. Se o peão está na casa inicial, conte como se já estivesse na terceira fileira.",
        listOf(
            key("square-defend", "8/8/8/5k2/P7/8/8/7K b - - 0 1", "f5e5", Goal.DRAW, 950, "Entre no quadrado do peão.", "O quadrado do peão a4 vai até e8: qualquer casa que entre nele alcança o peão."),
            play("square-run", "8/8/8/7k/P7/8/8/7K w - - 0 1", Goal.PROMOTE, 900, "O rei preto está fora do quadrado. Promova.", "Avance sem demora: o rei não alcança."),
        )),
    Topic("gain-opp", 4, "Conquistar a oposição", listOf("opposition", "key-squares", "pawn-endgame"),
        "Quando o rei está à frente do peão com um tempo de peão disponível ou pode tomar a oposição, a vitória está garantida: o rei defensor precisa ceder e o seu rei avança pelo outro lado.",
        listOf(
            key("gain-opp-key", "8/8/4k3/8/8/4K3/4P3/8 w - - 0 1", "e3e4", Goal.WIN, 1250, "Qual lance vence?", "Tome a oposição com o rei antes de mexer no peão."),
            play("gain-opp-play", "8/8/4k3/8/8/4K3/4P3/8 w - - 0 1", Goal.PROMOTE, 1300, "Converta até promover.", "Rei primeiro, peão depois."),
        )),
    Topic("doubled", 4, "Peões dobrados com o rei", listOf("pawn-endgame", "key-squares"),
        "Um peão dobrado oferece algo valioso: um lance de reserva. Com o rei bem colocado, o peão de trás serve para passar a vez e ganhar a oposição.",
        listOf(
            play("doubled-1", "4k3/8/4K3/4P3/4P3/8/8/8 w - - 0 1", Goal.PROMOTE, 1450, "Converta os peões dobrados.", "Guarde o lance de reserva e evite o afogamento."),
        )),
    Topic("outside", 4, "Peão passado distante", listOf("passed-pawn", "pawn-endgame", "king-activity"),
        "Um passado longe da luta principal funciona como isca: o rei adversário vai buscá-lo e o seu devora o outro flanco.",
        listOf(play("outside-1", "8/5pp1/4k3/8/P7/4K3/5PP1/8 w - - 0 1", Goal.WIN, 1350, "Use o peão passado distante.", "Obrigue o rei preto a correr à coluna a e infiltre-se na ala do rei."))),
    Topic("wrong-bishop", 4, "Bispo da cor errada", listOf("wrong-bishop", "minor-endgame", "defense"),
        "Com peão de torre e um bispo que não controla a casa de promoção, o rei defensor no canto não pode ser expulso.",
        listOf(play("wrong-bishop-1", "7k/8/8/6KP/8/5B2/8/8 b - - 0 1", Goal.DRAW, 1400, "Empate com um bispo e um peão a menos.", "Nunca saia do canto.").copy(theoretical = true))),
    Topic("opposite", 4, "Bispos de cores opostas", listOf("minor-endgame", "defense"),
        "O defensor domina casas que o bispo atacante nunca toca. Rei e bispo nessa cor, diante do peão, costumam empatar mesmo com material a menos.",
        listOf(
            play("opposite-1", "3k4/8/8/3PK3/8/1b6/8/5B2 b - - 0 1", Goal.DRAW, 1500, "Mantenha o bloqueio.", "O bispo vigia o peão; o rei fica no caminho.").copy(theoretical = true),
        )),
    Topic("lucena", 4, "Posição de Lucena (a ponte)", listOf("lucena", "rook-endgame", "conversion"),
        "O atacante tem o rei na casa de promoção e o peão na sétima. Plano: afastar o rei defensor mais uma coluna, levar a torre à quarta fileira, sair com o rei e interpor a torre contra o último xeque.",
        listOf(play("lucena-1", "1K1k4/1P6/8/8/8/8/r7/2R5 w - - 0 1", Goal.WIN, 1550, "Construa a ponte.", "A torre na quarta fileira é a peça que bloqueia os xeques."))),
    Topic("philidor", 4, "Posição de Philidor", listOf("philidor", "rook-endgame", "defense"),
        "Rei defensor na casa de promoção, torre na terceira fileira (a sexta, para as pretas). O rei atacante não passa. Quando o peão avança a essa fileira, a torre vai à primeira fileira do adversário e dá xeques por trás.",
        listOf(play("philidor-1", "4k3/1R6/7r/3KP3/8/8/8/8 b - - 0 1", Goal.DRAW, 1500, "Segure o empate com o método de Philidor.", "Mantenha a torre na sexta; após e6, vá para h1 e dê xeques."))),
    Topic("q-vs-pawn", 4, "Dama contra peão na sétima", listOf("queen-endgame", "conversion"),
        "Contra peão central ou de cavalo, a dama se aproxima com xeques até obrigar o rei a ocupar a casa de promoção; nesse tempo o seu rei dá um passo. Contra peões de torre ou bispo o afogamento salva o defensor quando o rei atacante está longe.",
        listOf(
            play("q-vs-d", "1Q6/8/8/8/8/6K1/3pk3/8 w - - 0 1", Goal.WIN, 1600, "Vença contra o peão central.", "Xeque, cravada, obrigue o rei à frente do peão, aproxime o seu."),
            play("q-vs-h", "8/8/8/8/1K6/8/6kp/4Q3 b - - 0 1", Goal.DRAW, 1650, "Defenda com o peão de torre.", "O canto e o afogamento são os recursos."),
        )),
    Topic("connected", 5, "Dois peões ligados contra rei", listOf("pawn-endgame", "passed-pawn"),
        "Peões ligados se defendem sozinhos: quando o rei inimigo captura o de trás, o da frente corre. Avance-os com o apoio do rei, sem permitir um bloqueio.",
        listOf(
            play("connected-1", "8/4k3/8/3PP3/4K3/8/8/8 w - - 0 1", Goal.PROMOTE, 1650, "Avance os peões ligados até promover.", "Rei ao lado, um peão protege a casa de avanço do outro."),
        )),
    Topic("breakthrough", 5, "Ruptura de peões", listOf("pawn-endgame", "passed-pawn", "sacrifice"),
        "Maiorias de peões frente a frente às vezes permitem criar um passado sacrificando um ou dois peões.",
        listOf(
            key("breakthrough-key", "7k/ppp5/8/PPP5/8/8/8/7K w - - 0 1", "b5b6", Goal.WIN, 1300, "Crie um peão passado imparável.", "O peão central rompe; conforme a captura, o lance seguinte é no flanco oposto."),
            play("breakthrough-play", "7k/ppp5/8/PPP5/8/8/8/7K w - - 0 1", Goal.PROMOTE, 1350, "Execute a ruptura e promova.", "b6!, depois c6 ou a6 conforme a resposta."),
        )),
    Topic("triangulation", 5, "Triangulação e flanqueio", listOf("opposition", "key-squares", "pawn-endgame"),
        "Quando a mesma posição seria vencedora com o adversário a jogar, procure gastar um tempo: o rei percorre um triângulo que o defensor não consegue imitar. O flanqueio é a continuação natural: se o rei defensor cede para um lado, entre pelo outro.",
        emptyList()),
    Topic("seventh", 5, "A sétima fileira", listOf("rook-endgame", "initiative"),
        "Uma torre na sétima ataca os peões ainda em casa e prende o rei na borda. Muitas vezes vale um peão. Do lado defensor, prefira uma torre ativa a uma torre presa defendendo.",
        emptyList()),
    Topic("two-bishops", 5, "Mate com dois bispos", listOf("basic-mates", "minor-endgame"),
        "Os bispos juntos formam uma parede de diagonais; o rei empurra o adversário para um canto.",
        listOf(play("bb-1", "4k3/8/8/8/8/8/8/2B1KB2 w - - 0 1", Goal.MATE, 1850, "Dê mate com o par de bispos.", "Bispos lado a lado, rei ativo, qualquer canto serve."))),
    Topic("reti", 6, "A manobra de Réti", listOf("rule-of-square", "king-activity", "pawn-endgame"),
        "Um lance de rei pode perseguir dois objetivos ao mesmo tempo: aproximar-se do peão inimigo e apoiar o próprio. A diagonal não é mais longa que a linha reta.",
        listOf(
            key("reti-key", "7K/8/k1P5/7p/8/8/8/8 w - - 0 1", "h8g7", Goal.DRAW, 1700, "Parece perdido. Empate.", "O rei caminha pela diagonal, ameaçando tanto alcançar o peão h quanto apoiar o peão c."),
            play("reti-play", "7K/8/k1P5/7p/8/8/8/8 w - - 0 1", Goal.DRAW, 1700, "Jogue o estudo de Réti até o empate.", "Cada lance deve manter as duas ameaças."),
        )),
    Topic("seventh-rook-pawn", 6, "Torre à frente do peão na sétima", listOf("rook-endgame", "defense"),
        "Quando a própria torre está na casa de promoção, à frente do peão, ela só sai se houver um xeque ou um abrigo. O defensor mantém a torre atrás do peão e o rei onde não receba xeques decisivos.",
        listOf(
            play("rook-front-draw", "R7/P5k1/8/8/8/2K5/r7/8 b - - 0 1", Goal.DRAW, 1850, "Empate: não deixe a torre branca sair com ganho de tempo.", "Torre atrás do peão; rei em g7 ou h7.").copy(theoretical = true),
        )),
    Topic("vancura", 6, "Defesa de Vančura", listOf("rook-endgame", "defense"),
        "Contra peão de torre na sexta com a torre atacante na frente dele, a torre defensora ataca o peão pelo lado, e dá xeques laterais quando o rei atacante tenta protegê-lo. O rei fica em g7 (ou h7).",
        listOf(play("vancura-1", "R7/6k1/P4r2/8/2K5/8/8/8 b - - 0 1", Goal.DRAW, 1900, "Segure com o método de Vančura.", "A torre mira o peão lateralmente; afaste-se para dar xeques e volte."))),
    Topic("fortress", 6, "Fortalezas", listOf("defense", "minor-endgame"),
        "Uma fortaleza é uma formação que o lado forte não consegue romper, apesar do material. Procure-a quando perder material for inevitável: casas inacessíveis ao bispo adversário, rei no canto certo e nenhum lance obrigatório que enfraqueça.",
        emptyList()),
    Topic("saavedra", 7, "Posição de Saavedra", listOf("promotion", "rook-endgame"),
        "O estudo mais famoso sobre subpromoção: o peão vence a torre porque o branco escolhe com precisão o caminho do rei e a peça em que promove.",
        listOf(
            key("saavedra-key", "8/8/1KP5/3r4/8/8/8/k7 w - - 0 1", "c6c7", Goal.WIN, 2000, "Brancas jogam e ganham.", "c7 inicia a sequência; após os xeques, o rei desce até a coluna c e a subpromoção em torre decide."),
            play("saavedra-play", "8/8/1KP5/3r4/8/8/8/k7 w - - 0 1", Goal.WIN, 2100, "Vença o estudo completo.", "Atenção ao recurso de afogamento: promova em torre."),
        )),
    Topic("rook-majority", 7, "Torres com peões em um só lado", listOf("rook-endgame", "evaluation"),
        "Com todos os peões na mesma ala, um peão a mais é difícil de converter, sobretudo dois contra um ou três contra dois. Quem defende busca torre ativa, troca de peões e um rei sem confinamento. Quatro contra três dá mais chances ao atacante e exige paciência.",
        emptyList()),
    Topic("queen-block", 7, "Bloqueios em finais de dama", listOf("queen-endgame", "defense"),
        "Com material desigual, uma dama pode não ter por onde entrar se o lado fraco mantiver peças que se protegem. Antes de simplificar para uma posição assim, verifique se o rei ativo ainda tem um ponto de entrada.",
        emptyList()),
    Topic("two-weaknesses", 8, "Princípio das duas fraquezas", listOf("planning", "conversion"),
        "Uma fraqueza só costuma ser defensável. Crie uma segunda, distante da primeira, e alterne a pressão: o defensor, menos móvel, chega atrasado a um dos lados. Sem pressa: melhore todas as peças antes de romper.",
        emptyList()),
    Topic("cat-mouse", 8, "Paciência: manobrar sem arriscar", listOf("planning", "conversion"),
        "Quando o adversário não tem contrajogo, repetir manobras tem valor: cada mudança de frente convida a um erro. Evite lances irreversíveis de peão até saber o que eles conquistam.",
        emptyList()),
    Topic("knight-king", 8, "Cavalo e rei no final", listOf("minor-endgame", "king-activity"),
        "O cavalo precisa de apoios centrais e é lento para mudar de ala. O rei, ao contrário, decide muitos finais: calcule se ele pode atravessar antes de trocar a última peça.",
        emptyList()),
    Topic("queen-passer", 8, "Finais de dama", listOf("queen-endgame", "passed-pawn"),
        "Em finais de dama o peão passado pesa mais que o número de peões. Centralize a dama para apoiar o avanço e, ao mesmo tempo, cobrir os xeques perpétuos.",
        emptyList()),
    Topic("bn", 9, "Mate com bispo e cavalo", listOf("basic-mates", "minor-endgame"),
        "O mate só pode ser forçado no canto da cor do bispo. Conduz-se o rei primeiro a qualquer borda e depois, com a manobra em W do cavalo, ao canto correto.",
        listOf(play("bn-1", "8/8/8/4k3/8/8/8/1N2KB2 w - - 0 1", Goal.MATE, 2250, "Dê mate com bispo e cavalo.", "Leve o rei ao canto da cor do bispo; atenção à regra dos 50 lances.").copy(theoretical = true))),
)
