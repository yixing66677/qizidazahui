package com.example.xiangqi.games.shogi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 将棋规则 ShogiRule 的主机端单元测试。
 */
class ShogiRuleTest {

    private val START_SFEN = "lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL b - 1"

    @Test
    fun fenRoundTrip() {
        assertEquals(START_SFEN, ShogiRule.toFen(ShogiRule.initial()))
    }

    @Test
    fun coordinateRoundTrip() {
        // 标准 USI：(row6,col2)=7g，(row5,col2)=7f
        val m = ShogiMove(6, 2, 5, 2)
        assertEquals("7g7f", ShogiRule.moveToUci(m))
        val p = ShogiRule.parseUci("7g7f")!!
        assertEquals(6, p.fromRow); assertEquals(2, p.fromCol)
        assertEquals(5, p.toRow); assertEquals(2, p.toCol)
    }

    @Test
    fun pawnCanAdvance() {
        val s = ShogiRule.initial()
        // 先手步兵在 row6（rank3），可前进到 row5（rank4）
        val moves = ShogiRule.pseudoMoves(s, 6, 4)
        assertTrue(moves.any { it.toRow == 5 && it.toCol == 4 })
    }

    @Test
    fun openingHasLegalMoves() {
        val s = ShogiRule.initial()
        assertTrue(ShogiRule.legalMoves(s, sente = true).isNotEmpty())
    }

    @Test
    fun lanceCannotMoveWhenBlocked() {
        val s = ShogiRule.initial()
        // 先手香车在 (8,0)，前方 (7,0) 空、(6,0) 有己兵 → 香只能到 (7,0)
        val moves = ShogiRule.pseudoMoves(s, 8, 0)
        assertTrue(moves.any { it.toRow == 7 && it.toCol == 0 })
        assertTrue(moves.none { it.toRow == 6 && it.toCol == 0 })
    }

    @Test
    fun parseDropPromoteAndResign() {
        // 标准 USI 打入 P*5e：5 列 → col=4，e 行 → row=4
        val d = ShogiRule.parseUci("P*5e")!!
        assertEquals(-1, d.fromRow)
        assertEquals('P', d.drop)
        assertEquals(4, d.toRow); assertEquals(4, d.toCol)
        // 成子 7g7f+：先手 7 七 步兵前进到 7 六 并成子
        val p = ShogiRule.parseUci("7g7f+")!!
        assertTrue(p.promo)
        assertEquals(6, p.fromRow); assertEquals(2, p.fromCol)
        assertEquals(5, p.toRow); assertEquals(2, p.toCol)
        // resign/none 越界安全→null
        assertEquals(null, ShogiRule.parseUci("resign"))
        assertEquals(null, ShogiRule.parseUci("none"))
    }
}
