package com.example.xiangqi.games.reversi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 黑白棋规则 ReversiRule 的主机端单元测试。
 */
class ReversiRuleTest {

    @Test
    fun initialPosition_hasFourStones() {
        val b = ReversiRule.initial()
        assertEquals(ReversiRule.WHITE, b[3][3])  // d4
        assertEquals(ReversiRule.BLACK, b[3][4])  // e4
        assertEquals(ReversiRule.BLACK, b[4][3])  // d5
        assertEquals(ReversiRule.WHITE, b[4][4])  // e5
        assertEquals(2, ReversiRule.count(b, ReversiRule.BLACK))
        assertEquals(2, ReversiRule.count(b, ReversiRule.WHITE))
    }

    @Test
    fun blackOpening_hasFourLegalMoves() {
        // 标准开局黑方合法点：d3, c4, e6, f5
        val moves = ReversiRule.legalMoves(ReversiRule.initial(), ReversiRule.BLACK)
        assertEquals(4, moves.size)
        val names = moves.map { ReversiRule.moveToEdax(it) }.toSet()
        assertEquals(setOf("d3", "c4", "e6", "f5"), names)
    }

    @Test
    fun flipOnD3_turnsD4ToBlack() {
        val b = ReversiRule.initial()
        val flips = ReversiRule.flipsFor(b, 2, 3, ReversiRule.BLACK) // d3 = row2,col3
        assertTrue(flips.contains(3 to 3)) // d4 被翻转
        val n = ReversiRule.applyMove(b, 2, 3, ReversiRule.BLACK)
        assertTrue(n >= 1)
        assertEquals(ReversiRule.BLACK, b[2][3]) // 落子
        assertEquals(ReversiRule.BLACK, b[3][3]) // d4 翻黑
    }

    @Test
    fun coordinateRoundTrip() {
        val m = ReversiMove(2, 3)
        assertEquals("d3", ReversiRule.moveToEdax(m))
        val p = ReversiRule.parseEdaxMove("d3")!!
        assertEquals(2, p.row); assertEquals(3, p.col)
        val q = ReversiRule.parseEdaxMove("F5")!!
        assertEquals(4, q.row); assertEquals(5, q.col)
    }

    @Test
    fun notOverAtStart() {
        assertEquals(ReversiResult.Playing, ReversiRule.result(ReversiRule.initial()))
    }
}
