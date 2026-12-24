package com.example.xiangqi

import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZCombo
import com.example.xiangqi.games.popular.DDZContext
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.DDZRules
import com.example.xiangqi.games.popular.DDZType
import com.example.xiangqi.games.popular.MahjongAi
import com.example.xiangqi.games.popular.MahjongContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第七轮专项：中国麻将深度强化 + 斗地主继续强化。 */
class BuiltInAiRound7Test {

    private fun ctx(seat: Int = 0, wall: Int = 40): MahjongContext = MahjongContext(
        seat = seat,
        rivers = List(4) { emptyList() },
        melds = List(4) { emptyList() },
        wallRemaining = wall
    )

    private fun fullDeckClassicPlayed(own: List<Int>, unseen: List<Int>): IntArray {
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in own) played[c]--
        for (c in unseen) played[c]--
        return played
    }

    // ---------------- 中国麻将 AI ----------------

    @Test
    fun mahjongAvoidsDeadTenpaiInsteadOfKeepingUselessWait() {
        // 123m 456m 789m 111p + 东 + 南。东、南各已见 3 张，四种和牌张全部绝张：
        // 打东/南是“死听”；拆一组牌改打一向听才有真正有效进张。
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 18, 18, 18, 27, 28)
        val visible = IntArray(34).also { it[27] = 3; it[28] = 3 }
        val discard = MahjongAi.chooseDiscard(hand, 0, visible, ctx())
        assertTrue("应打出手牌中的牌", discard in hand)
        assertFalse("不应守着绝张的死听打东", discard == 27)
        assertFalse("不应守着绝张的死听打南", discard == 28)
    }

    @Test
    fun mahjongSmallThreeDragonsPotentialRequiresRealDragonPair() {
        val twoTripletsSingle = listOf(31, 31, 31, 32, 32, 32, 33, 0, 1, 2, 3, 4, 5, 27)
        val twoTripletsPair = listOf(31, 31, 31, 32, 32, 32, 33, 33, 0, 1, 2, 3, 4, 5)
        val fSingle = MahjongAi.estimateFanPotential(twoTripletsSingle, emptyList())
        val fPair = MahjongAi.estimateFanPotential(twoTripletsPair, emptyList())
        assertTrue("两张箭刻+第三张单张不应算小三元，箭刻+箭牌对子应多约 4 番：$fSingle vs $fPair", fPair - fSingle >= 3.9)
    }

    @Test
    fun mahjongTenpaiChoosesHigherScoringWaitAtEqualOuts() {
        // 234m 567m 发发发 白白白 + 1m + 中。
        // 打 1m 听中（中中作将）：小三元4 + 混一色3 + 门前清1 = 8番；
        // 打中听 1m：混一色3 + 门前清1 = 4番；两边都是 3 张有效牌，应选打 1m 追求高番。
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 31, 32, 32, 32, 33, 33, 33)
        val discard = MahjongAi.chooseDiscard(hand, 0, IntArray(34), ctx())
        assertEquals("应保留中对子听小三元，打掉 1 万", 0, discard)
    }

    @Test
    fun mahjongDangerUsesMildSujiAdjustment() {
        val empty = emptyList<Int>()
        val visible = IntArray(34)
        val riverWith4 = MahjongContext(0, listOf(empty, listOf(3), empty, empty), List(4) { emptyList() }, 40)
        val riverWith6 = MahjongContext(0, listOf(empty, listOf(5), empty, empty), List(4) { emptyList() }, 40)
        val suji = MahjongAi.dangerAgainst(0, empty, visible, riverWith4, 1)
        val nonSuji = MahjongAi.dangerAgainst(0, empty, visible, riverWith6, 1)
        assertTrue("对手打过 4 万时，1 万应有温和筋牌折减：$suji vs $nonSuji", suji > 0.0 && suji < nonSuji * 0.95)
    }

    // ---------------- 斗地主 AI ----------------

    @Test
    fun ddzFarmerAvoidsLowSingleWhenLandlordTwoCardsCanBeat() {
        // 农民视角：地主剩 2 张，未见牌 5/6/7/8/10/10/J。
        // 领单 3 几乎必被地主用一张大牌压住并剩 1 张；领对 9 只有在 10、10 都在地主手里时才被压（约 1/21）。
        val own = listOf(3, 9, 9)
        val unseen = listOf(5, 6, 7, 8, 10, 10, 11)
        val played = fullDeckClassicPlayed(own, unseen)
        val context = DDZContext(seat = 1, landlord = 0, lastPlayer = -1,
            handSizes = intArrayOf(2, 3, 5), playedCounts = played)
        val lead = DDZBot.chooseLead(own, DDZMode.CLASSIC, context)
        assertEquals("应领对 9 而不是送地主的单 3", listOf(9, 9), lead)
    }

    @Test
    fun ddzFarmerOneCardTeammateOnlyFeedsSingleNotPair() {
        // 下家队友只剩 1 张；手牌 55K、未见 33/4/66/A。
        // 领 K 可保留对 5 且可能让持 A 的队友直接走完；对子不能喂 1 张队友，不应再拿到助攻加分。
        val own = listOf(5, 5, 13)
        val unseen = listOf(3, 3, 4, 6, 6, 14)
        val played = fullDeckClassicPlayed(own, unseen)
        val context = DDZContext(seat = 1, landlord = 0, lastPlayer = -1,
            handSizes = intArrayOf(5, 3, 1), playedCounts = played)
        val lead = DDZBot.chooseLead(own, DDZMode.CLASSIC, context)
        assertEquals("队友剩 1 张时只应喂单张，实际 $lead", listOf(13), lead)
    }

    @Test
    fun ddzTripleSingleKeepsPairInsteadOfBreakingIt() {
        // 手牌 333 44 5：带翅膀应优先带孤张 5，留下对 44（剩一手），而不是拆对子带 4。
        val lead = DDZBot.chooseLead(listOf(3, 3, 3, 4, 4, 5), DDZMode.CLASSIC)
        assertEquals(listOf(3, 3, 3, 5), lead)
    }

    @Test
    fun ddzFourPlayerAirplanePairWingsPreferPurePairs() {
        // 四人局：333 444 555 66 77，飞机带对翅应带 66、77，留下三张 555 一手走完。
        val hand = listOf(3, 3, 3, 4, 4, 4, 5, 5, 5, 6, 6, 7, 7)
        val lead = DDZBot.chooseLead(hand, DDZMode.FOUR_PLAYER)
        assertNotNull(lead)
        val combo = DDZRules.analyze(lead!!, DDZMode.FOUR_PLAYER)
        assertEquals("实际领出 $lead", DDZType.AIRPLANE_PAIR, combo?.type)
        assertEquals("应选 333444 带 6677 留下 555，实际 $lead", listOf(3, 3, 3, 4, 4, 4, 6, 6, 7, 7), lead)
    }

    @Test
    fun ddzLandlordKeepsBombWhenOnlyBigCardAndBombChoices() {
        // 回归检查：普通能压时仍优先保留炸弹；对手只剩 1 张时（且非最后一张出牌）直接走完优先。
        val hand = listOf(9, 9, 9, 9, 3)
        val last = DDZCombo(DDZType.SINGLE, 14, 1, 1)
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(5, 7, 6))
        assertEquals(null, DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx))
    }

    @Test
    fun ddzBeatingAirplaneSlicesAndPairStraightUseRealRanks() {
        // 回归：跟牌候选生成时嵌套 repeat 的 it 曾遮蔽外层点数，导致连对/飞机候选带成 0,1,2 全被过滤。
        val lastPair = DDZRules.analyze(listOf(3, 3, 4, 4, 5, 5), DDZMode.CLASSIC)
        assertEquals(DDZType.PAIR_STRAIGHT, lastPair?.type)
        assertEquals(listOf(4, 4, 5, 5, 6, 6), DDZBot.chooseMove(listOf(4, 4, 5, 5, 6, 6), lastPair, DDZMode.CLASSIC))

        val lastAir = DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 6, 8), DDZMode.CLASSIC)
        assertEquals(DDZType.AIRPLANE_SINGLE, lastAir?.type)
        assertEquals(listOf(4, 4, 4, 5, 5, 5, 7, 9), DDZBot.chooseMove(listOf(4, 4, 4, 5, 5, 5, 7, 9), lastAir, DDZMode.CLASSIC))

        val lastFourAir = DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 6, 6, 7, 7), DDZMode.FOUR_PLAYER)
        assertEquals(DDZType.AIRPLANE_PAIR, lastFourAir?.type)
        assertEquals(
            listOf(4, 4, 4, 5, 5, 5, 6, 6, 7, 7),
            DDZBot.chooseMove(listOf(4, 4, 4, 5, 5, 5, 6, 6, 7, 7), lastFourAir, DDZMode.FOUR_PLAYER)
        )
    }
}