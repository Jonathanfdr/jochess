package br.com.jochess.pipeline

import br.com.jochess.library.*

private const val CHAPTER = "woodpecker-guide/method"

/** The training method explained in the app's own words; no text or exercise of the book is reproduced. */
fun woodpeckerGuide(): ContentPack {
    val texts = listOf(
        "A ideia" to "Resolver o mesmo conjunto de combinações várias vezes, cada vez mais rápido, transforma cálculo trabalhoso em reconhecimento imediato. O objetivo não é decorar respostas: é ver o motivo cedo e ainda assim conferir a variante.",
        "Os ciclos" to "1. Ciclo 1: resolva em ordem por cerca de quatro semanas. O que couber nesse período é um bom tamanho de conjunto.\n\n2. Descanse do xadrez ao menos um dia; até uma semana, se precisar.\n\n3. Ciclo 2: o mesmo conjunto em cerca de metade dos dias.\n\n4. Repita descanso e metade do prazo (arredondando para cima).\n\n5. O método termina quando o conjunto inteiro couber em um dia, ou depois do sétimo ciclo.\n\nNo app os prazos são só referência: nada expira e nada é cobrado.",
        "Como resolver cada posição" to "Trate como partida: confira se a combinação funciona antes de jogar o primeiro lance e procure a melhor defesa. Se travar, escolha um lance mesmo assim, como no relógio. Não presuma que o lance chamativo funciona.\n\nSiga a ordem do conjunto. Nos ciclos seguintes, não se contente em lembrar o primeiro lance: refaça a continuação. Nos dois últimos, priorize enxergar ideias com rapidez. Treine descansado e sem distrações.",
        "Quanto treinar" to "Defina um ritmo que caiba na sua vida; entre cinco e dez horas por semana é uma ambição realista para um amador, e cerca de 250 posições é um primeiro conjunto razoável. Ajuste se a primeira volta mostrar que ficou grande demais. Depois de terminar, descanse e escolha um conjunto novo, mais difícil, ou revise o antigo de tempos em tempos e antes de competições.",
        "O que procurar" to "Ameaças: peça sem saída, atração, abertura de linhas, eliminação do defensor, ganho de tempo, ataque descoberto, garfo e cravada.\n\nDefesa: contra-ameaça e o recurso que mantém protegida uma peça que parecia perdida.\n\nSobretudo em finais: afogamento, promoção e zugzwang.\n\nAntes de olhar o motivo, examine xeques, capturas e ameaças dos dois lados.",
    )
    return ContentPack(
        id = "woodpecker-guide", version = 1,
        chapters = listOf(Chapter(CHAPTER, "woodpecker-open", "O método, passo a passo", 0, "Leia antes do primeiro ciclo.")),
        sections = texts.mapIndexed { i, (title, text) ->
            Section(
                "woodpecker-guide/s${i + 1}", CHAPTER, title, i + 1, text, listOf("calculation", "tactics-basics"),
                "Método de A. Smith e H. Tikkanen, The Woodpecker Method (Quality Chess, 2018), resumido com palavras do aplicativo.",
            )
        },
    )
}
