package com.example.xiangqi

import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZCombo
import com.example.xiangqi.games.popular.DDZContext
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.DDZRules
import com.example.xiangqi.games.popular.DDZType
import com.example.xiangqi.games.popular.MahjongAi
import com.example.xiangqi.games.popular.MahjongClaimAction
import com.example.xiangqi.games.popular.MahjongContext
import com.example.xiangqi.games.popular.MahjongGame
import com.example.xiangqi.games.popular.MahjongTiles
import com.example.xiangqi.games.popular.McrRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 第六轮专项：中国麻将（简化麻将）超级升级 + 斗地主继续升级。 */
class BuiltInAiRound6Test {

    private fun emptyMahjongGame(): MahjongGame {
        val g = MahjongGame()
        g.newGame()
        for (i in 0..3) { g.hands[i].clear(); g.melds[i].clear(); g.rivers[i].clear() }
        g.wall.clear()
        g.phase = 1; g.winner = -1; g.isDrawGame = false
        g.current = 0; g.lastDiscard = -1; g.lastDiscarder = -1
        g.humanMustDiscard = false; g.humanCanSelfWin = false; g.aiMustDiscard = false
        return g
    }

    // ---------------- 中国麻将 AI ----------------

    @Test
    fun mahjongFanPotentialRecognizesFlushAndDragons() {
        val flush = listOf(0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4)
        val messy = listOf(0, 3, 6, 9, 12, 15, 18, 21, 24, 27, 30, 31, 32, 33)
        val fFlush = MahjongAi.estimateFanPotential(flush, emptyList())
        val fMessy = MahjongAi.estimateFanPotential(messy, emptyList())
        assertTrue("清一色潜力应明显高于散牌：$fFlush vs $fMessy", fFlush >= fMessy + 4.0)

        val bigDragons = listOf(31, 31, 31, 32, 32, 32, 33, 33, 33, 0, 1, 2, 27, 27)
        val smallDragons = listOf(31, 31, 31, 32, 32, 32, 33, 33, 3, 4, 5, 27, 27)
        val fBig = MahjongAi.estimateFanPotential(bigDragons, emptyList())
        val fSmall = MahjongAi.estimateFanPotential(smallDragons, emptyList())
        assertTrue("大三元潜力应高于小三元：$fBig vs $fSmall", fBig >= 11.0 && fBig > fSmall)

        val openMelds = listOf(listOf(31, 31, 31), listOf(32, 32, 32))
        val closedFan = MahjongAi.estimateFanPotential(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8), emptyList())
        val openFan = MahjongAi.estimateFanPotential(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8), openMelds)
        assertTrue("门前清潜力应高于已副露：$closedFan vs $openFan", closedFan > openFan)
    }

    @Test
    fun mahjongDefenseFoldsWithSafeTileWhenThreatened() {
        // 对手三副露 + 牌墙仅剩 8 张：高威胁；手里东已见 3 张 + 自己 1 张 = 绝张绝对安全。
        val hand = listOf(0, 4, 8, 9, 13, 17, 18, 22, 26, 1, 5, 27, 28, 29)
        val visible = IntArray(34)
        visible[27] = 3
        visible[31] = 3; visible[32] = 3; visible[33] = 3
        val oppMelds = listOf(
            emptyList<List<Int>>(),
            listOf(listOf(31, 31, 31), listOf(32, 32, 32), listOf(33, 33, 33)),
            emptyList(),
            emptyList()
        )
        val rivers = listOf(
            emptyList<Int>(),
            listOf(1, 5, 10, 14, 19, 23, 30, 3),
            emptyList<Int>(),
            emptyList<Int>()
        )
        val ctx = MahjongContext(0, rivers, oppMelds, wallRemaining = 8)
        val dangerSafe = MahjongAi.dangerAgainst(27, hand, visible, ctx, 1)
        val dangerMid = MahjongAi.dangerAgainst(4, hand, visible, ctx, 1)
        assertEquals("四张全见应是绝对安全牌", 0.0, dangerSafe, 1e-9)
        assertTrue("未见中张应比绝张危险：$dangerMid vs $dangerSafe", dangerMid > dangerSafe)

        val discard = MahjongAi.chooseDiscard(hand, 0, visible, ctx)
        assertEquals("高威胁弃和时应优先打绝对安全牌", 27, discard)
    }

    @Test
    fun mahjongAiChiClaimImprovesTenpaiAndGameExecutesChi() {
        val aiHand = listOf(0, 1, 4, 5, 9, 10, 11, 19, 20, 21, 27, 27, 30)
        val visible = IntArray(34).also { it[2] = 1 }
        val ctx = MahjongContext(1, List(4) { emptyList() }, List(4) { emptyList() }, wallRemaining = 20)
        val options = McrRules.chiOptions(aiHand, 2)
        assertEquals(listOf(listOf(0, 1, 2)), options)
        val claim = MahjongAi.chooseClaim(aiHand, 0, 2, canPong = false, canKong = false,
            chiOptions = options, visible = visible, context = ctx)
        assertEquals(MahjongClaimAction.CHI, claim.action)
        assertEquals(listOf(0, 1, 2), claim.chiOption)

        val g = emptyMahjongGame()
        // 人类手里有一张 3 万可打；其他三家为散牌避免碰/胡干扰
        g.hands[0].addAll(listOf(2, 10, 12, 14, 16, 18, 20, 22, 24, 26, 28, 29, 30))
        g.hands[1].addAll(aiHand)
        g.hands[2].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 32))
        g.hands[3].addAll(listOf(5, 7, 9, 11, 13, 15, 17, 19, 21, 23, 25, 27, 33))
        g.wall.addAll(listOf(1, 3, 5, 7, 9, 11))
        g.humanMustDiscard = true
        g.humanDiscard(2)
        assertTrue("下家电脑应吃上家的 3 万", g.melds[1].any { it.sorted() == listOf(0, 1, 2) })
        assertEquals(1, g.current)
        assertTrue(g.aiMustDiscard)
        assertEquals(11, g.hands[1].size)
        assertFalse(g.rivers[0].contains(2))
    }

    @Test
    fun mahjongEnhancedAiHandlesRandomPositionsQuickly() {
        val rng = Random(606)
        repeat(20) {
            val wall = MahjongTiles.newWall()
            val hands = Array(4) { ArrayList<Int>() }
            val rivers = Array(4) { ArrayList<Int>() }
            val melds = Array(4) { ArrayList<List<Int>>() }
            repeat(4) { s -> repeat(13) { hands[s].add(wall.removeAt(wall.size - 1)); hands[s].sort() } }
            val visible = IntArray(34)
            val ctx = MahjongContext(1, rivers.map { it.toList() }, melds.map { m -> m.map { it.toList() } }, wall.size)
            for (seat in 1..3) {
                hands[seat].add(wall.removeAt(wall.size - 1))
                val started = System.nanoTime()
                val tile = MahjongAi.chooseDiscard(hands[seat], 0, visible, ctx)
                val ms = (System.nanoTime() - started) / 1_000_000L
                assertTrue("AI 应打出自己手里的牌", tile in hands[seat])
                assertTrue("单步决策过慢: ${ms}ms", ms < 800L)
            }
        }
    }

    // ---------------- 斗地主 AI ----------------

    @Test
    fun ddzUnseenBeatRespectsOpponentOneCardLimit() {
        // 农民视角：地主只剩 1 张，未见牌里虽有更大的对子，但地主 1 张牌不可能出对子。
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in listOf(6, 6, 9)) played[c]--
        for (c in listOf(7, 7, 8, 10, 11, 12, 13)) played[c]--
        val ctx = DDZContext(1, landlord = 0, lastPlayer = -1, handSizes = intArrayOf(1, 3, 6), playedCounts = played)
        val lead = DDZBot.chooseLead(listOf(6, 6, 9), DDZMode.CLASSIC, ctx)
        assertEquals("地主 1 张时领对子 6 安全，应优先出完对子", listOf(6, 6), lead)
    }

    @Test
    fun ddzTwoCardOpponentPunishesDangerousLowSingle() {
        // 地主视角：两个农民各剩 2 张，未见牌只有 10/J/6/7（无大对子、无王炸）。
        // 领单 3 可能被 10/J 压住并让对方剩 1 张；领对 9 则压不住，应选对 9。
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in listOf(3, 9, 9, 10, 11, 6, 7)) played[c]--
        val ctx = DDZContext(0, landlord = 0, lastPlayer = -1, handSizes = intArrayOf(3, 2, 2), playedCounts = played)
        val lead = DDZBot.chooseLead(listOf(3, 9, 9), DDZMode.CLASSIC, ctx)
        assertEquals(listOf(9, 9), lead)
    }

    @Test
    fun ddzBombsThenFinishesWhenMemoryShowsSafeSetup() {
        // 有记牌信息时：9999 + 3，对手打出 A，炸弹后只剩最后一张 3，炸完领出即可走完。
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in listOf(9, 9, 9, 9, 3)) played[c]--
        for (c in listOf(4, 5, 6, 7, 8, 10, 11, 12, 12, 13, 13, 15, 15)) played[c]--
        val ctx = DDZContext(0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(5, 7, 6), playedCounts = played)
        val last = DDZCombo(DDZType.SINGLE, 14, 1, 1)
        val mv = DDZBot.chooseMove(listOf(9, 9, 9, 9, 3), last, DDZMode.CLASSIC, ctx)
        assertNotNull(mv)
        assertEquals(DDZType.BOMB, DDZRules.analyze(mv!!, DDZMode.CLASSIC)?.type)
    }

    @Test
    fun ddzFarmerFeedsTeammateLowSingleWithOneCardLeft() {
        // 农民视角：下家队友只剩 1 张，未见牌全比 3 大，地主手里还有 6 张。
        // 手牌 3/99/K 时领小单张 3 给队友创造走完机会，优于领对子或大单张。
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in listOf(3, 9, 9, 13)) played[c]--
        for (c in listOf(4, 5, 6, 7, 10, 11, 12)) played[c]--
        val ctx = DDZContext(1, landlord = 0, lastPlayer = -1, handSizes = intArrayOf(6, 4, 1), playedCounts = played)
        val lead = DDZBot.chooseLead(listOf(3, 9, 9, 13), DDZMode.CLASSIC, ctx)
        assertEquals("应领最小单张 3 帮助下家队友", listOf(3), lead)
    }
}