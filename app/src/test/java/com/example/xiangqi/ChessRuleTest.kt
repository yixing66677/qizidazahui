package com.example.xiangqi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ChessRule 规则核心的主机端单元测试（纯 Kotlin，不依赖 Android）。
 * 运行：`./gradlew :app:testDebugUnitTest`
 */
class ChessRuleTest {

    @Test
    fun initialFen_isStandard() {
        val fen = ChessRule.toFen(ChessRule.initialBoard(), Side.RED)
        assertEquals(
            "rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w",
            fen
        )
    }

    @Test
    fun fen_roundTrip() {
        val original = ChessRule.initialBoard()
        val fen = ChessRule.toFen(original, Side.BLACK)
        val (parsed, side) = ChessRule.parseFen(fen)
        assertEquals(Side.BLACK, side)
        for (r in 0 until BOARD_ROWS) for (c in 0 until BOARD_COLS) {
            assertEquals(original[r][c], parsed[r][c])
        }
    }

    @Test
    fun horse_isBlockedByLeg() {
        val b = ChessRule.emptyBoard()
        b[9][4] = Piece.R_HORSE          // 红马
        b[8][4] = Piece.R_PAWN           // 正前方蹩腿
        val moves = ChessRule.pseudoLegalMoves(b, 9, 4)
        // 向上跳的两步应被蹩腿
        assertTrue(moves.none { it.toRow == 7 && it.toCol == 3 })
        assertTrue(moves.none { it.toRow == 7 && it.toCol == 5 })
        // 向下的跳法仍合法
        assertTrue(moves.any { it.toRow == 8 && it.toCol == 2 })
    }

    @Test
    fun cannon_capturesOnlyWithScreen() {
        val b = ChessRule.emptyBoard()
        b[9][4] = Piece.R_CANNON         // 红炮
        b[7][4] = Piece.R_PAWN           // 炮架
        b[5][4] = Piece.B_PAWN           // 目标（敌子）
        val moves = ChessRule.pseudoLegalMoves(b, 9, 4)
        // 有炮架时可隔子吃 (5,4)
        assertTrue(moves.any { it.toRow == 5 && it.toCol == 4 })
        // 不能直接吃到紧邻炮架前的空格 (7,4) 是敌我? 红兵为同方，不应落子
        assertFalse(moves.any { it.toRow == 7 && it.toCol == 4 })
    }

    @Test
    fun flyingGeneral_isIllegal() {
        val b = ChessRule.emptyBoard()
        b[9][4] = Piece.R_KING
        b[0][4] = Piece.B_KING
        // 将帅对脸：中间无子
        assertTrue(ChessRule.kingsFacing(b))
        // 将帅照面时红帅不能“飞过河”吃黑将，只能在九宫内一步走开或挡住；直接吃对方将帅不是合法着法
        assertTrue(ChessRule.pseudoLegalMoves(b, 9, 4).all { it.toRow in 7..9 && it.toCol in 3..5 })
        val legal = ChessRule.legalMoves(b, 9, 4)
        assertTrue(legal.none { it.toRow == 0 && it.toCol == 4 })
        // 红帅向上走一步仍然照面，属于送将，必须被过滤；左右走开才合法
        assertTrue(legal.none { it.toRow == 8 && it.toCol == 4 })
        assertTrue(legal.any { it.toRow == 9 && it.toCol == 3 })
        assertTrue(legal.any { it.toRow == 9 && it.toCol == 5 })
        b[5][4] = Piece.R_PAWN
        assertFalse(ChessRule.kingsFacing(b))
    }

    @Test
    fun elephant_cannotCrossRiver() {
        val b = ChessRule.emptyBoard()
        b[9][2] = Piece.R_ELEPHANT       // 红相在底线
        val moves = ChessRule.pseudoLegalMoves(b, 9, 2)
        // 所有落点必须仍在红方半区（row>=5）
        assertTrue(moves.isNotEmpty())
        assertTrue(moves.all { it.toRow >= 5 })
    }

    @Test
    fun uci_moveRoundTrip() {
        val m = Move(7, 1, 7, 4)         // 红炮 内部(row7,col1) → UCI b2 平到 e2
        val uci = ChessRule.moveToUci(m)
        assertEquals("b2e2", uci)
        val back = ChessRule.uciToMove(uci)!!
        assertEquals(m, back)
    }
}
