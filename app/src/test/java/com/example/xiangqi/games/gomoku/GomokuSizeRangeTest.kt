package com.example.xiangqi.games.gomoku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 自由五子棋 13～22 路扩展的回归测试。 */
class GomokuSizeRangeTest {

    private fun emptySave(n: Int, rule: Int = GomokuRule.RULE_FREE): String {
        val rows = List(n) { " ".repeat(n) }.joinToString("/")
        return "$n|$rows|${GomokuRule.BLACK}||0,0,22,22|$rule"
    }

    @Test
    fun freeSizesCover13To22() {
        assertEquals((13..22).toList(), GomokuRule.FREE_SIZES)
        assertEquals(13, GomokuRule.MIN_FREE_SIZE)
        assertEquals(22, GomokuRule.MAX_FREE_SIZE)
        assertTrue(GomokuRule.isValidFreeSize(13))
        assertTrue(GomokuRule.isValidFreeSize(22))
        assertFalse(GomokuRule.isValidFreeSize(12))
        assertFalse(GomokuRule.isValidFreeSize(23))
    }

    @Test
    fun freeSizesResetSaveLoadAndEnginePositionRoundTrip() {
        for (n in 13..22) {
            val g = GomokuGameManager()
            g.reset(n, GomokuRule.RULE_FREE)
            assertEquals("第 $n 路未生效", n, g.size)
            assertEquals(n, g.board.size)
            assertEquals(n, g.board[0].size)
            assertTrue(g.play(0, 0))
            assertTrue(g.play(n - 1, n - 1))
            assertTrue(g.play(1, 1))

            val cmd = GomokuRule.toPiskvorkBoard(g.board, g.turn)
            assertTrue("第 $n 路引擎命令应带 START $n", cmd.startsWith("START $n\nBOARD\n"))
            assertTrue(cmd.contains("0,0,2"))
            assertTrue(cmd.contains("${n - 1},${n - 1},1"))

            val saved = g.saveState()
            val restored = GomokuGameManager()
            assertTrue("第 $n 路存档应可载入", restored.loadState(saved, GomokuRule.RULE_FREE))
            assertEquals(n, restored.size)
            assertEquals(saved, restored.saveState())
        }
    }

    @Test
    fun standardAndRenjuStayAt15() {
        val g = GomokuGameManager()
        g.reset(22, GomokuRule.RULE_STANDARD)
        assertEquals(15, g.size)
        g.reset(13, GomokuRule.RULE_RENJU)
        assertEquals(15, g.size)
        assertTrue(g.loadState(emptySave(15, GomokuRule.RULE_RENJU), GomokuRule.RULE_RENJU))
    }

    @Test
    fun loadStateRejectsSizesOutside13To22() {
        val g = GomokuGameManager()
        g.reset(15, GomokuRule.RULE_FREE)
        assertTrue(g.play(7, 7))
        val before = g.saveState()
        for (n in listOf(5, 9, 12, 23, 25)) {
            assertFalse("$n 路应被拒绝", g.loadState(emptySave(n), GomokuRule.RULE_FREE))
            assertEquals("坏存档不应污染当前对局", before, g.saveState())
        }
    }

    @Test
    fun loadStateRejectsNon15BoardForStandardOrRenju() {
        val g = GomokuGameManager()
        assertFalse(g.loadState(emptySave(13, GomokuRule.RULE_STANDARD), GomokuRule.RULE_STANDARD))
        assertFalse(g.loadState(emptySave(22, GomokuRule.RULE_RENJU), GomokuRule.RULE_RENJU))
        assertTrue(g.loadState(emptySave(20, GomokuRule.RULE_FREE), GomokuRule.RULE_FREE))
    }

    @Test
    fun legacySaveWithoutRuleFieldLoadsAsFree() {
        val rows = List(13) { " ".repeat(13) }.joinToString("/")
        val legacy = "13|$rows|${GomokuRule.BLACK}||0,0,22,22"
        val g = GomokuGameManager()
        assertTrue(g.loadState(legacy, GomokuRule.RULE_FREE))
        assertEquals(13, g.size)
        assertEquals(GomokuRule.RULE_FREE, g.rule)
    }

    @Test
    fun resetSanitizesInvalidFreeSize() {
        val g = GomokuGameManager()
        g.reset(9, GomokuRule.RULE_FREE)
        assertEquals(GOMOKU_SIZE, g.size)
        g.reset(23, GomokuRule.RULE_FREE)
        assertEquals(GOMOKU_SIZE, g.size)
    }

    @Test
    fun largeBoardWinAndMoveParsingUseBoardSize() {
        val b = GomokuRule.emptyBoard(22)
        for (c in 17..21) GomokuRule.place(b, 21, c, GomokuRule.WHITE)
        assertTrue(GomokuRule.checkWin(b, 21, 21, GomokuRule.RULE_FREE))
        assertEquals(21 to 21, GomokuRule.parsePiskvorkMove("21,21", 22))
        assertEquals(null, GomokuRule.parsePiskvorkMove("22,22", 22))
        assertEquals(21 to 0, GomokuRule.parsePiskvorkMove("a22", 22))
    }
}