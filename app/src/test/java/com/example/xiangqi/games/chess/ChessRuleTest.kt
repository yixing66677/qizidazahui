package com.example.xiangqi.games.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 国际象棋规则核心 ChessRule 的主机端单元测试（纯 Kotlin，无需设备）。
 * 运行：`./gradlew :app:testDebugUnitTest`
 */
class ChessRuleTest {

    @Test
    fun initialFen_roundTrip() {
        val s = ChessRule.initial()
        assertEquals(ChessRule.START_FEN, ChessRule.toFen(s))
    }

    @Test
    fun opening_has20LegalMoves() {
        assertEquals(20, ChessRule.allLegalMoves(ChessRule.initial()).size)
    }

    @Test
    fun uci_roundTrip() {
        val m = ChessRule.uciToMove("e2e4")
        // e2 = (row6,col4), e4 = (row4,col4)
        assertEquals(6, m.fromRow); assertEquals(4, m.fromCol)
        assertEquals(4, m.toRow); assertEquals(4, m.toCol)
        assertEquals("e2e4", ChessRule.moveToUci(m))
    }

    @Test
    fun promotion_producesFourMoves() {
        // 白兵在 a7(row1,col0)，前进到 a8 应升变出 4 种
        val s = ChessRule.parseFen("4k3/PPPPPPPP/8/8/8/8/8/4K3 w - - 0 1")
        val moves = ChessRule.legalMoves(s, 1, 0).filter { it.toRow == 0 && it.toCol == 0 }
        assertEquals(4, moves.size)
        assertTrue(moves.any { it.promo == 'Q' })
    }

    @Test
    fun castling_kingside_availableAndMovesRook() {
        val s = ChessRule.parseFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1")
        val castle = ChessRule.legalMoves(s, 7, 4).firstOrNull { it.toCol == 6 }
        assertTrue("应有短易位 e1g1", castle != null)
        ChessRule.applyMove(s, castle!!)
        // 易位后：王到 g1，车到 f1，h1 变空
        assertEquals('K', s.board[7][6])
        assertEquals('R', s.board[7][5])
        assertEquals(ChessRule.EMPTY, s.board[7][7])
    }

    @Test
    fun enPassant_captureRemovesPawn() {
        // 白兵 e5(row3,col4)，黑兵 d5(row3,col3)，ep 目标 d6(row2,col3)
        val s = ChessRule.parseFen("rnbqkbnr/ppp1pppp/8/3pP3/8/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 3")
        val ep = ChessRule.legalMoves(s, 3, 4).firstOrNull { it.toRow == 2 && it.toCol == 3 }
        assertTrue("应有吃过路兵 e5d6", ep != null)
        ChessRule.applyMove(s, ep!!)
        // 被吃的黑兵 d5 应消失，白兵到 d6
        assertEquals(ChessRule.EMPTY, s.board[3][3])
        assertEquals('P', s.board[2][3])
    }

    @Test
    fun pinnedEnPassant_isNotLegalAndNotInPositionKey() {
        // 白王 e1，白兵 e5 挡住黑车 e8 的直线；黑兵刚走 d7-d5，过路兵格 d6。
        // e5xd6 会让白兵离开 e 线并吃掉 d5，导致 e 线敞开、白王被黑车将军，属于非法着法；
        // 因此该局面在三次重复判定里不能把 d6 当作“可吃过路兵”的差异。
        val s = ChessRule.parseFen("4r2k/8/8/3pP3/8/8/8/4K3 w - d6 0 1")
        assertFalse(ChessRule.legalMoves(s, 3, 4).any { it.toRow == 2 && it.toCol == 3 })
        assertTrue(ChessRule.positionKey(s).endsWith("|-"))
    }

    @Test
    fun scholarsMate_isCheckmateForWhiteWin() {
        // 黑方走且被将死（Qxf7#）
        val s = ChessRule.parseFen("r1bqkbnr/pppp1Qpp/2n5/4p3/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 0 4")
        assertTrue(ChessRule.inCheck(s, false))
        assertFalse(ChessRule.hasAnyLegalMove(s))
        val r = ChessRule.result(s)
        assertTrue(r is ChessResult.Checkmate && r.whiteWins)
    }

    @Test
    fun stalemate_isDraw() {
        // 黑王 h8 无路但不被将 → 逼和
        val s = ChessRule.parseFen("7k/5K2/6Q1/8/8/8/8/8 b - - 0 1")
        assertFalse(ChessRule.inCheck(s, false))
        assertFalse(ChessRule.hasAnyLegalMove(s))
        assertEquals(true, ChessRule.result(s) is ChessResult.Stalemate)
    }
}
