package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DDZRulesTest {

    @Test
    fun deckSizesAndDealCountsMatchModes() {
        assertEquals(54, DDZRules.newDeck(DDZMode.CLASSIC).size)
        assertEquals(46, DDZRules.newDeck(DDZMode.TWO_PLAYER).size)
        assertEquals(108, DDZRules.newDeck(DDZMode.FOUR_PLAYER).size)

        val classic = DouDiZhuGame().apply { mode = DDZMode.CLASSIC; deal() }
        assertEquals(3, classic.playerCount)
        assertEquals(17, classic.hands[0].size)
        assertEquals(17, classic.hands[1].size)
        assertEquals(17, classic.hands[2].size)
        assertEquals(3, classic.bottom.size)
        assertEquals(54, classic.hands.sumOf { it.size } + classic.bottom.size)

        // 46 张二人版：每人17张、3张底牌，另有9张盖牌作废
        val two = DouDiZhuGame().apply { mode = DDZMode.TWO_PLAYER; deal() }
        assertEquals(2, two.playerCount)
        assertEquals(17, two.hands[0].size)
        assertEquals(17, two.hands[1].size)
        assertEquals(3, two.bottom.size)
        assertEquals(46, two.hands.sumOf { it.size } + two.bottom.size + 9)

        val four = DouDiZhuGame().apply { mode = DDZMode.FOUR_PLAYER; deal() }
        assertEquals(4, four.playerCount)
        for (s in 0..3) assertEquals(25, four.hands[s].size)
        assertEquals(8, four.bottom.size)
        assertEquals(108, four.hands.sumOf { it.size } + four.bottom.size)
    }

    @Test
    fun classicCombosAndIllegalSequences() {
        val straight = DDZRules.analyze(listOf(3, 4, 5, 6, 7), DDZMode.CLASSIC)
        assertNotNull(straight)
        assertEquals(DDZType.STRAIGHT, straight!!.type)
        assertEquals(3, straight.main)
        assertEquals(5, straight.len)

        // 2 不能进顺子
        assertNull(DDZRules.analyze(listOf(11, 12, 13, 14, 15), DDZMode.CLASSIC))
        // 王不能进顺子/连对
        assertNull(DDZRules.analyze(listOf(14, 15, 16, 17), DDZMode.CLASSIC))

        val rocket = DDZRules.analyze(listOf(16, 17), DDZMode.CLASSIC)!!
        assertEquals(DDZType.ROCKET, rocket.type)
        val bomb = DDZRules.analyze(listOf(9, 9, 9, 9), DDZMode.CLASSIC)!!
        assertEquals(DDZType.BOMB, bomb.type)
        assertTrue(DDZRules.beats(rocket, bomb, DDZMode.CLASSIC))
        assertFalse(DDZRules.beats(bomb, rocket, DDZMode.CLASSIC))

        val tripleWithPair = DDZRules.analyze(listOf(5, 5, 5, 8, 8), DDZMode.CLASSIC)!!
        assertEquals(DDZType.TRIPLE_PAIR, tripleWithPair.type)
        val airplane = DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4), DDZMode.CLASSIC)!!
        assertEquals(DDZType.AIRPLANE, airplane.type)
        val fourTwo = DDZRules.analyze(listOf(6, 6, 6, 6, 9, 10), DDZMode.CLASSIC)!!
        assertEquals(DDZType.FOUR_TWO_SINGLE, fourTwo.type)
        val fourTwoPairs = DDZRules.analyze(listOf(6, 6, 6, 6, 9, 9, 10, 10), DDZMode.CLASSIC)!!
        assertEquals(DDZType.FOUR_TWO_PAIR, fourTwoPairs.type)
    }

    @Test
    fun fourPlayerBombAndRocketRules() {
        // 两副牌：4张王为天王炸，4张以下同点不是炸弹
        val rocket = DDZRules.analyze(listOf(16, 16, 17, 17), DDZMode.FOUR_PLAYER)!!
        assertEquals(DDZType.ROCKET, rocket.type)
        assertNull(DDZRules.analyze(listOf(16, 17), DDZMode.FOUR_PLAYER))
        val bomb4 = DDZRules.analyze(listOf(5, 5, 5, 5), DDZMode.FOUR_PLAYER)!!
        val bomb5 = DDZRules.analyze(listOf(5, 5, 5, 5, 5), DDZMode.FOUR_PLAYER)!!
        val bomb6 = DDZRules.analyze(listOf(4, 4, 4, 4, 4, 4), DDZMode.FOUR_PLAYER)!!
        assertEquals(DDZType.BOMB, bomb4.type)
        assertEquals(DDZType.BOMB, bomb5.type)
        assertTrue(DDZRules.beats(bomb5, bomb4, DDZMode.FOUR_PLAYER))
        assertTrue(DDZRules.beats(bomb6, bomb5, DDZMode.FOUR_PLAYER))
        assertFalse(DDZRules.beats(bomb4, bomb5, DDZMode.FOUR_PLAYER))
        assertTrue(DDZRules.beats(rocket, bomb6, DDZMode.FOUR_PLAYER))
        // 四人局不能三带一
        assertNull(DDZRules.analyze(listOf(5, 5, 5, 8), DDZMode.FOUR_PLAYER))
    }

    @Test
    fun twoPlayerPassReturnsLeadWithoutDeadlock() {
        val g = DouDiZhuGame().apply { mode = DDZMode.TWO_PLAYER; deal() }
        g.assignLandlord(0)
        g.lastCards = null; g.lastCombo = null
        val lead = listOf(g.hands[0].first())
        assertTrue(g.play(0, lead))
        assertEquals(1, g.current)
        assertTrue(g.pass(1))
        // 二人局一人不出即回到最后出牌者，并且新一轮清空上一手
        assertEquals(0, g.current)
        assertNull(g.lastCombo)
        assertNull(g.lastCards)
    }
}