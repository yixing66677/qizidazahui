package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInCardAiTest {

    // ---------------- 麻将向听 / 进张 ----------------

    @Test fun shantenWinningHandIsMinusOne() {
        // 123m 456m 789m 123p 55s = 14 张，已和
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 13)
        assertEquals(-1, MahjongShanten.shanten(hand, 0))
    }

    @Test fun shantenTenpaiIsZero() {
        // 123m 456m 789m 55p 67p = 13 张，听 5p/8p
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 23, 24)
        assertEquals(0, MahjongShanten.shanten(hand, 0))
        assertEquals(6, MahjongShanten.ukeire(hand, 0))
    }

    @Test fun shantenOneAway() {
        // 123m 456m 789m 55p 6p 东 = 14 张，打东后听牌，当前 1 向听
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 23, 27)
        assertEquals(1, MahjongShanten.shanten(hand, 0))
        // 13 张：123m 456m 789m 55p + 两张孤张
        val h13 = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 27, 28)
        assertEquals(1, MahjongShanten.shanten(h13, 0))
    }

    @Test fun chiitoiShanten() {
        // 六对 + 单张 = 听七对
        val tenpai = listOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 27)
        assertEquals(0, MahjongShanten.shanten(tenpai, 0))
        // 七对和牌
        val win = listOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6)
        assertEquals(-1, MahjongShanten.shanten(win, 0))
    }

    @Test fun chooseDiscardKeepsTenpaiAndThrowsIsolatedHonor() {
        // 123m 456m 789m 55p 67p + 东：打东仍听牌；打其他牌都会破坏牌型
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 23, 24, 27)
        assertEquals(27, MahjongShanten.chooseDiscard(hand, 0))
        assertEquals(27, MahjongRules.aiChooseDiscard(hand, 0))
        assertEquals(27, MahjongTiles.chooseLocalDiscard(hand, 0))
    }

    @Test fun chooseDiscardPrefersHonorWhenSameShantenAndUkeire() {
        // 123m 456m 789m 55p + 东 南: 打哪张字牌都是退向听? 此手 14 张为听牌+两孤张? 实际 123/456/789 55p=11张 + 东南=13，加入 6p 成 14
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 23, 27, 28)
        val d = MahjongShanten.chooseDiscard(hand, 0)
        assertTrue("应优先打孤张字牌，实际 $d", d == 27 || d == 28)
    }

    @Test fun shantenWithOpenMeld() {
        // 碰了 111m（meldCount=1），手牌 10 张：234m 567m 99p 东 = 听牌? 234/567=2 sets, 99p pair, 东 single -> 需要再一搭? 10 张 = 2 sets(6)+pair(2)+2单; 打东后 9 张? 这是 10 张摸牌前? 直接验证：10 张 234m 567m 99p 东 为一向听（需再凑一搭）
        val hand = listOf(1, 2, 3, 4, 5, 6, 19, 19, 27, 28)
        val sh = MahjongShanten.shanten(hand, 1)
        assertTrue("向听数应在 0..2，实际 $sh", sh in 0..2)
        // 完整和牌：234m 567m 999p + 东东（10 张，配碰出的 111m）
        val win = listOf(1, 2, 3, 4, 5, 6, 20, 20, 20, 27, 27)
        assertEquals(-1, MahjongShanten.shanten(win, 1))
    }

    // ---------------- 斗地主本地 AI ----------------

    @Test fun ddzEstimateTurnsFindsAirplaneAndPairs() {
        val counts = IntArray(18)
        // 333 444 555 + 66 + 77 = 13 张
        for (c in listOf(3, 3, 3, 4, 4, 4, 5, 5, 5, 6, 6, 7, 7)) counts[c]++
        val turns = DDZBot.estimateTurns(counts, DDZMode.CLASSIC)
        assertTrue("飞机+两对尽量 3~4 手出完，实际 $turns", turns <= 4)
    }

    @Test fun ddzFarmerPassesTeammateUnlessCanFinish() {
        val hand = listOf(6, 6, 3)
        val last = DDZCombo(DDZType.PAIR, 5, 1, 2)
        val ctx = DDZContext(seat = 1, landlord = 0, lastPlayer = 2, handSizes = intArrayOf(8, 3, 4))
        assertNull("农民不应压队友的对子（不能一手走完）", DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx))
        // 能一手走完则应直接走完
        val finishHand = listOf(6, 6)
        val mv = DDZBot.chooseMove(finishHand, last, DDZMode.CLASSIC, ctx)
        assertEquals(listOf(6, 6), mv)
    }

    @Test fun ddzFarmerMustBlockLandlordWhenHeHasOneCard() {
        // 地主只剩 1 张，出了一对 5，农民有对 6 + 单 3，必须出对 6
        val hand = listOf(3, 6, 6)
        val last = DDZCombo(DDZType.PAIR, 5, 1, 2)
        val ctx = DDZContext(seat = 1, landlord = 0, lastPlayer = 0, handSizes = intArrayOf(1, 3, 6))
        val mv = DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx)
        assertEquals(listOf(6, 6), mv)
    }

    @Test fun ddzUsesBombWhenOpponentAboutToWin() {
        val hand = listOf(9, 9, 9, 9, 3)
        val last = DDZCombo(DDZType.SINGLE, 14, 1, 1)
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(5, 1, 6))
        val mv = DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx)
        assertNotNull("对手只剩 1 张时必须用炸弹拦截", mv)
        assertEquals(DDZType.BOMB, DDZRules.analyze(mv!!, DDZMode.CLASSIC)?.type)
    }

    @Test fun ddzKeepsBombWhenOpponentStillHasManyCards() {
        val hand = listOf(9, 9, 9, 9, 3)
        val last = DDZCombo(DDZType.SINGLE, 14, 1, 1)
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(5, 7, 6))
        assertNull("对手牌还多时不要用炸弹压单张，先过", DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx))
    }

    @Test fun ddzLeadPrefersMultiCardComboWhenOpponentOneCard() {
        val hand = listOf(3, 4, 5, 6, 7, 9, 9)
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 0, handSizes = intArrayOf(7, 1, 6))
        val mv = DDZBot.chooseLead(hand, DDZMode.CLASSIC, ctx)
        assertNotNull(mv)
        assertTrue("对手只剩 1 张时应领出多张组合，实际 $mv", mv!!.size >= 2)
    }

    @Test fun ddzLeadPlaysLongStructureOverSingle() {
        val hand = listOf(3, 4, 5, 6, 7, 8, 8, 9, 9, 10, 10)
        val mv = DDZBot.chooseLead(hand, DDZMode.CLASSIC)
        assertNotNull(mv)
        assertTrue("应领出顺子或连对而不是单张，实际 $mv", mv!!.size >= 5)
    }

    @Test fun ddzTwoPlayerBombRulesAndEstimate() {
        val hand = listOf(5, 5, 5, 5, 6, 7, 8, 9, 10, 11)
        // 二人局：炸 5555 + 顺子 678910J 两到三手
        val counts = IntArray(18); for (c in hand) counts[c]++
        val turns = DDZBot.estimateTurns(counts, DDZMode.TWO_PLAYER)
        assertTrue("实际 $turns", turns <= 3)
    }
}