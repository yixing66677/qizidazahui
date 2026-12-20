package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SolitaireRulesTest {

    private fun card(suit: Int, rank: Int, up: Boolean = true): Pair<Int, Boolean> =
        (suit * 13 + rank - 1) to up

    @Test fun cardIdentityAndColor() {
        assertEquals(0, SolitaireRules.suit(0))
        assertEquals(1, SolitaireRules.rank(0))
        assertEquals(13, SolitaireRules.rank(12))
        assertEquals(13, SolitaireRules.rank(51))
        assertFalse(SolitaireRules.isRed(0))   // 黑桃 A
        assertTrue(SolitaireRules.isRed(13))   // 红桃 A
        assertTrue(SolitaireRules.isRed(26))   // 方块 A
        assertFalse(SolitaireRules.isRed(39))  // 梅花 A
    }

    @Test fun spiderRunRequiresSameSuitDescendingFaceUp() {
        // 黑桃 8-7-6 同花连续，合法
        val ok = listOf(card(0, 8), card(0, 7), card(0, 6))
        assertTrue(SolitaireRules.spiderRunValid(ok, 0))
        assertTrue(SolitaireRules.spiderRunValid(ok, 1))
        assertTrue(SolitaireRules.spiderRunValid(ok, 2))
        // 黑桃 6 下面压着背面牌，不能整叠搬
        assertFalse(SolitaireRules.spiderRunValid(ok + card(0, 5, up = false), 0))
        // 混花色（黑桃 8 接红桃 7）在蜘蛛中不合法
        assertFalse(SolitaireRules.spiderRunValid(listOf(card(0, 8), card(1, 7)), 0))
        // 点数不连续
        assertFalse(SolitaireRules.spiderRunValid(listOf(card(0, 8), card(0, 6)), 0))
        // 升序不合法
        assertFalse(SolitaireRules.spiderRunValid(listOf(card(0, 6), card(0, 7)), 0))
        // 起点是背面或越界
        assertFalse(SolitaireRules.spiderRunValid(listOf(card(0, 8, false)), 0))
        assertFalse(SolitaireRules.spiderRunValid(ok, -1))
        assertFalse(SolitaireRules.spiderRunValid(ok, 3))
    }

    @Test fun alternatingRunRequiresRedBlackDescendingFaceUp() {
        // 红桃 7 - 黑桃 6 - 方块 5 合法
        val ok = listOf(card(1, 7), card(0, 6), card(2, 5))
        assertTrue(SolitaireRules.alternatingRunValid(ok, 0))
        assertTrue(SolitaireRules.alternatingRunValid(ok, 2))
        // 同色（红桃 7 - 方块 6）不合法
        assertFalse(SolitaireRules.alternatingRunValid(listOf(card(1, 7), card(2, 6)), 0))
        // 背面牌不合法
        assertFalse(SolitaireRules.alternatingRunValid(listOf(card(1, 7), card(0, 6, false)), 0))
        // 点数顺序错误
        assertFalse(SolitaireRules.alternatingRunValid(listOf(card(0, 6), card(1, 7)), 0))
    }

    @Test fun tableauPlacementRules() {
        // 接龙：空列只能放 K
        assertTrue(SolitaireRules.canPlaceOnTableau(null, card(0, 13).first, emptyRequiresKing = true))
        assertFalse(SolitaireRules.canPlaceOnTableau(null, card(0, 12).first, emptyRequiresKing = true))
        // 空当接龙：空列任意牌都能放
        assertTrue(SolitaireRules.canPlaceOnTableau(null, card(0, 12).first, emptyRequiresKing = false))
        assertTrue(SolitaireRules.canPlaceOnTableau(null, card(0, 1).first, emptyRequiresKing = false))
        // 非空列：红黑交替、点数小 1
        assertTrue(SolitaireRules.canPlaceOnTableau(card(1, 8).first, card(0, 7).first, emptyRequiresKing = true))
        assertTrue(SolitaireRules.canPlaceOnTableau(card(0, 8).first, card(2, 7).first, emptyRequiresKing = false))
        assertFalse(SolitaireRules.canPlaceOnTableau(card(1, 8).first, card(2, 7).first, emptyRequiresKing = true))
        assertFalse(SolitaireRules.canPlaceOnTableau(card(1, 8).first, card(0, 6).first, emptyRequiresKing = true))
        assertFalse(SolitaireRules.canPlaceOnTableau(card(1, 8).first, card(0, 9).first, emptyRequiresKing = true))
    }

    @Test fun foundationAcceptsOnlyNextRankSameSuit() {
        // 每个花色都从 A(1) 依次收到 K(13)
        for (s in 0..3) {
            for (r in 1..13) {
                assertTrue(SolitaireRules.foundationAccepts(r - 1, s * 13 + r - 1))
                assertFalse(SolitaireRules.foundationAccepts(r - 1, s * 13 + (r % 13)))
            }
            assertFalse(SolitaireRules.foundationAccepts(0, s * 13 + 1))   // 空回收区不能先放 2
            assertFalse(SolitaireRules.foundationAccepts(13, s * 13 + 12)) // 已收满不能再收
        }
    }

    @Test fun freeCellCapacityFormula() {
        assertEquals(1, SolitaireRules.freeCellCapacity(0, 0))
        assertEquals(5, SolitaireRules.freeCellCapacity(4, 0))
        assertEquals(8, SolitaireRules.freeCellCapacity(3, 1))
        assertEquals(12, SolitaireRules.freeCellCapacity(2, 2))
        assertEquals(80, SolitaireRules.freeCellCapacity(4, 4))
        // 异常输入做上限/下限保护
        assertEquals(1, SolitaireRules.freeCellCapacity(-3, 0))
        assertEquals(5 * 128, SolitaireRules.freeCellCapacity(4, 20))
    }

    @Test fun validRunStartsEnumeratesEveryLegalSubRun() {
        // 红桃 8-黑桃 7-方块 6 整叠合法时，0/1/2 都可作为一次搬运的起点
        val col = listOf(card(1, 8), card(0, 7), card(2, 6))
        assertEquals(listOf(0, 1, 2), SolitaireRules.validRunStarts(col, spider = false))
        // 如果 7-方块 6 断开了，则只有单独的 6（索引 2）可以搬
        val broken = listOf(card(1, 8), card(1, 7), card(2, 6))
        assertEquals(listOf(2), SolitaireRules.validRunStarts(broken, spider = false))
        // 蜘蛛要求同花色：黑桃 8-7-6 三个起点都合法；混一张花色后只剩尾部同花子叠
        val spider = listOf(card(0, 8), card(0, 7), card(0, 6))
        assertEquals(listOf(0, 1, 2), SolitaireRules.validRunStarts(spider, spider = true))
        val mixed = listOf(card(0, 8), card(1, 7), card(1, 6))
        assertEquals(listOf(1, 2), SolitaireRules.validRunStarts(mixed, spider = true))
        // 背面牌/空列不产生起点
        assertEquals(emptyList<Int>(), SolitaireRules.validRunStarts(listOf(card(0, 8, false)), spider = true))
        assertEquals(emptyList<Int>(), SolitaireRules.validRunStarts(emptyList(), spider = false))
    }
}