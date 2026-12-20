package com.example.xiangqi.games.gomoku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 五子棋规则核心 GomokuRule 的主机端单元测试。
 */
class GomokuRuleTest {

    private fun board(): Array<CharArray> = GomokuRule.emptyBoard()

    @Test
    fun horizontalFiveWins() {
        val b = board()
        for (c in 0..4) GomokuRule.place(b, 7, c, GomokuRule.BLACK)
        assertTrue(GomokuRule.checkWin(b, 7, 4))
    }

    @Test
    fun verticalFiveWins() {
        val b = board()
        for (r in 2..6) GomokuRule.place(b, r, 10, GomokuRule.WHITE)
        assertTrue(GomokuRule.checkWin(b, 4, 10))
    }

    @Test
    fun diagonalFiveWins() {
        val b = board()
        for (i in 0..4) GomokuRule.place(b, 3 + i, 3 + i, GomokuRule.BLACK)
        assertTrue(GomokuRule.checkWin(b, 5, 5))
    }

    @Test
    fun fourInRowNotWin() {
        val b = board()
        for (c in 0..3) GomokuRule.place(b, 7, c, GomokuRule.BLACK)
        assertFalse(GomokuRule.checkWin(b, 7, 3))
    }

    @Test
    fun brokenLineNotWin() {
        // X X . X X 不构成五连
        val b = board()
        GomokuRule.place(b, 7, 0, GomokuRule.BLACK)
        GomokuRule.place(b, 7, 1, GomokuRule.BLACK)
        GomokuRule.place(b, 7, 3, GomokuRule.BLACK)
        GomokuRule.place(b, 7, 4, GomokuRule.BLACK)
        assertFalse(GomokuRule.checkWin(b, 7, 4))
    }

    @Test
    fun resultAfterWinningMove() {
        val b = board()
        for (c in 0..4) GomokuRule.place(b, 7, c, GomokuRule.WHITE)
        val r = GomokuRule.resultAfterMove(b, 7, 4, GomokuRule.WHITE)
        assertTrue(r is GomokuResult.Win && !r.blackWins)
    }

    @Test
    fun engineCommandsContainBoardAndSide() {
        val b = board()
        GomokuRule.place(b, 7, 7, GomokuRule.BLACK)
        val cmd = GomokuRule.toEngineCommands(b, true)
        assertTrue(cmd.startsWith("force\nboard\n"))
        // 15 行盘面
        val lines = cmd.split("\n")
        // force, board, 15行, 空行, black
        assertEquals("black", lines.last())
        assertTrue(lines.size >= 19)
    }

    @Test
    fun parseMove_fileRank() {
        // "h8" → col=h-a=7, row=8-1=7
        val p = GomokuRule.parseMove("h8")
        assertEquals(7, p!!.first)
        assertEquals(7, p.second)
    }
}
