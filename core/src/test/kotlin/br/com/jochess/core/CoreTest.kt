package br.com.jochess.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun perft(p: Position, depth: Int): Long {
        if (depth == 0) return 1
        if (depth == 1) return p.legalMoves().size.toLong()
        return p.legalMoves().sumOf { perft(p.play(it), depth - 1) }
    }

    // Reference node counts from the Chess Programming Wiki "Perft Results".
    @Test fun perftStart() {
        assertEquals(20L, perft(Position.start(), 1))
        assertEquals(8902L, perft(Position.start(), 3))
        assertEquals(197281L, perft(Position.start(), 4))
    }

    @Test fun perftKiwipete() {
        val p = Position.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1")
        assertEquals(48L, perft(p, 1))
        assertEquals(97862L, perft(p, 3))
    }

    @Test fun perftEnPassantAndPromotion() {
        assertEquals(43238L, perft(Position.fromFen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1"), 4))
        assertEquals(62379L, perft(Position.fromFen("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8"), 3))
    }

    @Test fun fenRoundTrip() {
        val fen = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 3 7"
        assertEquals(fen, Position.fromFen(fen).toFen())
    }

    @Test fun rejectsImpossiblePositions() {
        assertNull(Position.parseFen("8/8/8/8/8/8/8/8 w - - 0 1"))
        assertNull(Position.parseFen("4k3/8/8/8/8/8/8/P3K3 w - - 0 1"))
        assertNull(Position.parseFen("4k3/4R3/8/8/8/8/8/4K3 w - - 0 1"))
        assertNull(Position.parseFen("nonsense"))
    }

    @Test fun sanRoundTripOnAllMoves() {
        val p = Position.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1")
        for (m in p.legalMoves()) assertEquals(m, San.parse(p, San.format(p, m)))
    }

    @Test fun sanDisambiguationAndMate() {
        val p = Position.fromFen("4k3/8/8/8/8/8/8/R4RK1 w - - 0 1")
        assertEquals("Rad1", San.format(p, Move.fromUci("a1d1")!!))
        val mate = Position.fromFen("6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1")
        assertEquals("Ra8#", San.format(mate, Move.fromUci("a1a8")!!))
    }

    @Test fun illegalSanReturnsNull() {
        assertNull(San.parse(Position.start(), "Ke2"))
        assertNull(San.parse(Position.start(), "e5"))
    }

    @Test fun pgnWithCommentsAndVariations() {
        val r = Pgn.parse(
            """[White "A"]
[Black "B"]

1. e4 {central} e5 (1... c5 2. Nf3) 2. Nf3! Nc6 ${'$'}1 1-0
""",
        )
        assertTrue(r.errors.isEmpty())
        val g = r.games.single()
        assertEquals(listOf("e4", "e5", "Nf3", "Nc6"), g.mainLine().map { it.san })
        assertEquals("central", g.mainLine()[0].comment)
        assertEquals(2, g.mainLine()[0].children.size)
        assertEquals("1-0", g.result)
    }

    @Test fun pgnKeepsValidGamesWhenOneIsBroken() {
        val r = Pgn.parse("[Event \"x\"]\n\n1. e4 e4 *\n\n[Event \"y\"]\n\n1. d4 d5 *\n")
        assertEquals(1, r.games.size)
        assertEquals(1, r.errors.size)
    }

    @Test fun pgnWriteParse() {
        val text = Pgn.write(mapOf("White" to "x"), listOf("e4", "e5"), "*")
        assertEquals(listOf("e4", "e5"), Pgn.parse(text).games.single().mainLine().map { it.san })
    }

    @Test fun repetitionAndStalemate() {
        var g = ChessGame(Position.start())
        for (u in listOf("g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8")) g = g.play(Move.fromUci(u)!!)
        assertEquals(GameStatus.REPETITION, g.status())
        assertTrue(Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").isStalemate())
    }

    @Test fun uciInfoParsing() {
        val info = UciParser.parseInfo("info depth 10 seldepth 12 multipv 2 score mate -3 nodes 5 pv e2e4 e7e5")
        assertNotNull(info)
        assertEquals(2, info!!.multiPv)
        assertEquals(-3, info.line.score.mateIn)
        assertEquals(listOf("e2e4", "e7e5"), info.line.pv)
    }
}
