# Jochess — treinador pessoal de xadrez (Android)

Aplicativo offline para estudo ativo: biblioteca, táticas, finais, partidas clássicas, repetição
espaçada, análise das suas partidas com Stockfish e recomendações explicadas. Sem conta, metas,
sequências ou cobranças.

## Instalar

Baixe o APK na aba **Releases** do repositório no GitHub:

| Arquivo | Para |
|---|---|
| `jochess-X.Y.Z-arm64-v8a.apk` | celulares e tablets Android atuais (é este, na dúvida) |
| `jochess-X.Y.Z-x86_64.apk` | emuladores e computadores x86 |

Requer Android 8.0 (API 26) ou superior.

- **Pelo celular:** copie o APK, toque nele no gerenciador de arquivos e permita a instalação por essa
  origem quando o Android pedir.
- **Por cabo (depuração USB):** `adb install -r jochess-X.Y.Z-arm64-v8a.apk`

Na primeira abertura a biblioteca é gravada no banco local (aguarde a tela de carregamento).

Todo o conteúdo de estudo já vem no app. Importar material é opcional.

## Publicar uma versão nova

```bash
git add -A
git commit -m "descrição da mudança"
git push
git tag v1.4.1
git push origin v1.4.1
```

Pronto. O GitHub Actions ([release.yml](.github/workflows/release.yml)) compila, assina e anexa os APKs
em **Releases**. O Stockfish é compilado no próprio build e guardado em cache quando possível; se o cache não valer para a nova tag, o build apenas demora mais (cerca de 15 min).

- Use sempre `vX.Y.Z` com número maior que o anterior (Y e Z de 0 a 99). O `versionCode` do Android é
  calculado da tag.
- Acompanhe pela aba **Actions**. Se falhar, corrija e publique a próxima tag.
- Rodar o workflow manualmente (**Actions → Release APK → Run workflow**) gera o APK só como artefato
  da execução, sem criar Release.

### Configuração única: secrets

Em **Settings → Secrets and variables → Actions → New repository secret**:

| Secret | Formato | Como obter |
|---|---|---|
| `KEYSTORE_BASE64` | texto base64 em **uma única linha** (o arquivo `jochess-release.keystore` codificado) | `base64 -w0 jochess-release.keystore` |
| `KEYSTORE_PASSWORD` | texto simples: a senha do keystore (32 caracteres hexadecimais), sem aspas | valor de `storePassword` em `keystore.properties` |

O alias da chave é `jochess` e a senha da chave é a mesma do keystore; não precisam de secret.

Com a CLI do GitHub, a partir da pasta do projeto (não mostra os valores na tela):

```bash
base64 -w0 jochess-release.keystore | gh secret set KEYSTORE_BASE64
```

```bash
sed -n 's/^storePassword=//p' keystore.properties | tr -d '\n' | gh secret set KEYSTORE_PASSWORD
```

## Usar

- **Início:** escolha o tempo (sugestão) e toque em **Estudar agora**. A sessão pode ser interrompida e
  retomada. Nada é cobrado após ausências.
- **Biblioteca:** livros, capítulos, conceitos, ciclos Woodpecker. O botão no topo importa arquivos
  seus (PGN, PDF, EPUB, texto) e abre a leitura de diagramas.
- **Partidas:** importe PGN (arquivo ou colado) ou baixe do Chess.com/Lichess. O Stockfish analisa, e os
  erros viram diagnósticos e exercícios.
- **Progresso:** habilidades separadas, com a evidência de cada estimativa.
- **Treinador:** diagnósticos e recomendações (o quê, por quê, material, deficiência, evidência de
  melhora) e perguntas respondidas com trechos da biblioteca.
- **Ajustes:** rating inicial, tabuleiro, cronômetro, força do motor, chave de IA opcional, backup,
  restauração e sincronização por pasta.

### Importação de material próprio

- PGN: partidas viram estudo ativo; posições com `[FEN]` viram exercícios.
- Texto/EPUB/PDF: o texto vira leitura; uma FEN seguida da solução vira exercício.
- PDF digitalizado: OCR no aparelho (confira o resultado).
- Diagramas impressos: recorte o tabuleiro; o primeiro de cada tipo de fonte é montado à mão e ensina o
  reconhecedor. Sempre confira a posição antes de salvar. Reconhecimento automático de livros inteiros
  não é feito.

### Backup

O histórico fica no aparelho, com cópia local diária (7 mais recentes). Para trocar de aparelho, use
**Ajustes → Exportar backup**. Restaurar mescla; não apaga. Cópias locais somem se o app for
desinstalado. A chave de IA nunca entra no backup.

### IA (opcional)

Com uma chave de API da Anthropic (cobrada na sua conta), o Treinador envia a pergunta, trechos da
biblioteca e um resumo do desempenho para a API. Sem chave, tudo funciona localmente.

## Conteúdo incluído e procedência

| Material | Conteúdo | Origem / licença |
|---|---|---|
| Partidas de Paul Morphy | 210 partidas, 1.039 posições críticas | lances: pgnmentor.com; explicações **geradas pelo app** (regras + Stockfish) |
| Táticas e ciclos Woodpecker | 2.888 exercícios | base aberta de puzzles do Lichess (CC0) |
| Finais na progressão de Silman | 37 textos, 35 exercícios | **material original do app**, verificado com Stockfish (posições teóricas marcadas) |
| Avaliação de posições | 250 exercícios | posições de Morphy julgadas pelo Stockfish |
| Aberturas | 22 treinos e 3.865 nomes | lichess-org/chess-openings (CC0) |
| Guia do método Woodpecker | 5 textos curtos | resumo do método com palavras do app |
| Capablanca, *Chess Fundamentals* | 33 seções com diagramas e 14 partidas comentadas (planejamento) | domínio público (Project Gutenberg 33870); lances em notação algébrica com tabuleiro; comentários em inglês, com tradução no aparelho |
| Edward Lasker, *Chess Strategy* | estratégia, meio-jogo, estrutura de peões, aberturas e finais: 90 seções (incluindo o texto das partidas) e 43 partidas comentadas | domínio público (Project Gutenberg 5614); idem |
| Visualização e posições de partidas | gerados do conteúdo acima | — |

### As ideias de Silman e Woodpecker no app

**Finais (Silman):** o estudo é organizado por faixa de rating; domine a sua e as anteriores antes de
subir.

| Parte | Rating | Temas |
|---|---|---|
| 1 | até 999 | mates com material pesado, afogamento |
| 2 | 1000–1199 | o que dá mate, uso do rei, peão de torre |
| 3 | 1200–1399 | rei à frente do peão, oposição, peça menor e torre contra peão |
| 4 | 1400–1599 | quadrado, peões dobrados e distantes, bispos, Lucena, Philidor, dama contra peão |
| 5 | 1600–1799 | peões ligados, ruptura, triangulação, sétima fileira, dois bispos |
| 6 | 1800–1999 | manobra de Réti, torre e peão, Vančura, fortalezas |
| 7 | 2000–2199 | Saavedra, torres com peões numa só ala, bloqueios |
| 8 | 2200+ | duas fraquezas, paciência, cavalo e rei, finais de dama |
| Complementos | — | mate com bispo e cavalo |

Parte dos temas tem só texto, sem exercício.

**Táticas (Woodpecker):** em **Biblioteca → Ciclos Woodpecker** há o guia do método e três conjuntos.
O mesmo conjunto é resolvido em ordem, em ciclos: cerca de quatro semanas no primeiro, descanso, e
metade dos dias em cada ciclo seguinte, até caber em um dia ou chegar ao sétimo. O app mostra essas
referências (dias, tempo, descanso, difíceis) sem cobrar nada.

O texto, os diagramas e os exercícios de *Silman's Complete Endgame Course* e de *The Woodpecker Method*
**não estão no app nem no repositório**: são obras protegidas. As explicações e posições dos finais são
próprias e os exercícios táticos vêm da base aberta do Lichess.

Os dois livros antigos usam notação descritiva inglesa (`P-K4`). No app, todos os textos deles são
adaptações condensadas em português, com lances em notação algébrica portuguesa (R, D, T, B, C). Das 48 partidas
numeradas do livro de Lasker, 43 entram no app. Quando a transcrição do lance a lance para antes do fim, o
restante vem em texto, com os lances escritos.


### Momentos-chave revisados (1.4.1)

- No estudo ativo das partidas, você joga com o **vencedor**. Antes, nas derrotas de Capablanca, o app pedia o
  lance dele, e o próprio comentário dizia que era um erro. Os resultados que o livro de Lasker só dá em texto
  foram corrigidos.
- Cada momento de Capablanca e de Lasker foi revisto. Saem os momentos em que o autor critica o lance jogado
  (lista com o motivo em `tools/content-pipeline/moments-excluded.txt`). Quando o comentário começa pelo lance
  de que fala (“22... Txc3!!”), a pergunta é feita nesse lance.
- Morphy: não há mais momentos em que o Stockfish considera o lance da partida inferior. Os sacrifícios só
  entram quando o motor também os aprova.

### Textos revisados em português (1.4.0)

- Todos os textos de *Fundamentos do Xadrez* (Capablanca) e de *Estratégia no Xadrez* (Ed. Lasker) foram
  traduzidos para o português como adaptação condensada: as seções teóricas, as partidas comentadas e os
  comentários dos momentos-chave.
- Nenhuma notação descritiva (`P x P`, `R5`, `Kt-B3`) aparece mais. Lances e variantes estão em notação
  algébrica com as iniciais em português (R rei, D dama, T torre, B bispo, C cavalo), e cada variante citada
  foi conferida lance a lance a partir da posição.
- A tradução automática no aparelho (ML Kit Translate) saiu do app: não é mais necessária e deixava o
  app maior.

### Estudo com tabuleiro e tradução (1.3.0)

- Os textos comentados das partidas de Capablanca e de Lasker mostram os lances em notação algébrica, com um
  tabuleiro após cada trecho (último lance destacado) e o botão **Rever a partida no tabuleiro, lance a lance**.
- Textos em inglês tinham o botão **Traduzir para o português** (ML Kit). Removido na 1.4.0.
- Exercícios: roteiro “Como pensar neste exercício” antes de responder, botão **Rever a lição** nos finais,
  explicação depois (tema, por que cada lance funciona, o que olhar na próxima vez) nos puzzles, e as avaliações
  seguem a ordem material → rei → atividade → estrutura.
- Nomes de aberturas aparecem em português.


## Compilar

Requisitos: JDK 17, Android SDK 36, NDK 27.3.13750724 e `local.properties` com `sdk.dir`.

```bash
tools/build-stockfish.sh      # baixa o Stockfish 19 e compila os binários
./gradlew assembleRelease     # APKs em app/build/outputs/apk/release/
```

A versão local padrão é a de `app/build.gradle.kts`; para outra, use `-PversionName=X.Y.Z`.

Assinatura: `keystore.properties` na raiz (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).
**Guarde `jochess-release.keystore` e `keystore.properties` em local seguro.** Sem eles não é possível
instalar atualizações por cima do app; seria preciso desinstalar (exporte o backup antes). Ambos estão
fora do Git.

O conteúdo em `app/src/main/assets/content/` já vem gerado. O gerador está em `tools/content-pipeline`.

## Testes

```bash
./gradlew :core:test :library:test :spaced-repetition:test :exercises:test :analytics:test \
  :game-analysis:test :training:test :personal-coach:test :content-importer:test :backup-sync:test
./gradlew :persistence:connectedDebugAndroidTest :app:connectedDebugAndroidTest   # aparelho ou emulador
```

Os testes de análise usam um Stockfish compilado para o computador em `third_party/host/stockfish`;
sem ele são pulados.

## Arquitetura

| Módulo | Responsabilidade |
|---|---|
| `core` | regras, FEN, SAN, PGN, protocolo UCI |
| `chess-engine`, `chessboard` | Stockfish no aparelho; tabuleiro Compose |
| `library`, `exercises` | modelo de conteúdo, solução, Woodpecker, finais práticos |
| `spaced-repetition` | agendamento no modelo FSRS-5 |
| `training`, `analytics`, `personal-coach` | composição de sessões, habilidades, diagnósticos, tutor |
| `game-analysis`, `content-importer` | análise de partidas; PGN/EPUB/texto/diagramas |
| `persistence`, `backup-sync` | Room (esquema v1, sem migração destrutiva); backup e mesclagem |
| `app` | interface Compose, ViewModels, WorkManager |

O conteúdo usa identificadores estáveis e fica em tabelas separadas do histórico: atualizar a
biblioteca não apaga progresso.

## Limitações conhecidas

- Interface em pt-BR. Só parte dos textos está em `strings.xml`; traduzir exige extrair os demais.
- Testado em emulador Android 15 x86_64. O APK arm64 foi compilado, mas não executado em aparelho físico.
- Os livros incluídos são do início do século XX e estão em inglês; a teoria de aberturas é datada. Variantes citadas dentro dos comentários mantêm a notação descritiva original (P-R4 = peão para a casa 4 da torre); os lances principais sempre aparecem em notação algébrica com o tabuleiro.
- Download do Chess.com/Lichess e IA não foram testados contra os serviços reais.
- Sincronização por pasta não foi testada em aparelho.
- "Copiar PGN" na análise copia a linha atual, sem as variantes.
- As estimativas de habilidade precisam de volume de exercícios; no começo aparecem como sem evidência.

## Licença

GPL-3.0 (ver `LICENSE` e `THIRD_PARTY_NOTICES.txt`). Stockfish 19 é GPL-3.0; código-fonte em
<https://github.com/official-stockfish/Stockfish/tree/sf_19>.
