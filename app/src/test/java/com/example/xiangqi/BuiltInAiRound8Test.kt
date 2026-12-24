package com.example.xiangqi

import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZContext
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.MahjongAi
import com.example.xiangqi.games.popular.MahjongContext
import com.example.xiangqi.games.popular.MahjongGame
import com.example.xiangqi.games.popular.MahjongRules
import com.example.xiangqi.games.popular.MahjongScoring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInAiRound8Test {

    private fun emptyBattle(): MahjongGame {
        val g = MahjongGame()
        g.phase = 1; g.winner = -1; g.isDrawGame = false
        g.current = 0; g.lastDiscard = -1; g.lastDiscarder = -1
        g.humanMustDiscard = false; g.humanCanSelfWin = false; g.humanCanSelfKong = false
        g.aiMustDiscard = false
        return g
    }

    private fun fullDeckClassicPlayed(own: List<Int>, unseen: List<Int>): IntArray {
        val p = IntArray(18)
        for (r in 3..15) p[r] = 4
        p[16] = 1; p[17] = 1
        for (c in own) p[c]--
        for (c in unseen) p[c]--
        return p
    }

    // ---------------- 中国麻将：规则 ----------------

    @Test
    fun mahjongRejectsHandWithFiveCopiesOfSameTile() {
        // 五张 1 万 + 3 组面子：若不校验同牌超过 4 张，会被拆成 111 + 11 将而误判和牌。
        val illegal = listOf(0, 0, 0, 0, 0, 9, 10, 11, 18, 19, 20, 27, 27, 27)
        assertFalse("同牌五张不可能出现在合法麻将中", MahjongRules.canWin(illegal, 0))
        val legal = listOf(0, 1, 2, 9, 10, 11, 18, 19, 20, 27, 27, 27, 33, 33)
        assertTrue("正常四面子一雀头应可和牌", MahjongRules.canWin(legal, 0))
    }

    @Test
    fun mahjongAiPongPreemptsHumanChi() {
        val g = emptyBattle()
        g.current = 3
        // 人类手里有 1万、2万，能吃上家打出的 3万
        g.hands[0].addAll(listOf(0, 1, 9, 11, 13, 15, 17, 19, 21, 23, 25, 27, 29))
        // 电脑 A 有一对 3万且是散牌手，按增强 AI 会碰
        g.hands[1].addAll(listOf(2, 2, 0, 4, 6, 8, 10, 12, 14, 16, 20, 22, 24))
        g.hands[2].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30))
        g.hands[3].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26))
        g.wall.addAll(listOf(33, 33, 33))
        g.aiDiscard(3, 2)
        assertEquals("电脑能碰时，碰/杠必须优先于人类的吃", listOf(listOf(2, 2, 2)), g.melds[1])
        assertFalse("电脑已经碰牌，不应再等待人类吃牌", g.awaitHumanClaim)
        assertEquals(1, g.current)
        assertTrue(g.aiMustDiscard)
        assertTrue("人类手里的 1万2万不应被吃走", g.hands[0].containsAll(listOf(0, 1)))
        assertTrue("被碰走的 3万应从牌河移除", g.rivers[3].isEmpty())
    }

    @Test
    fun mahjongHumanAddedKongUpgradesPongAndDrawsReplacement() {
        val g = emptyBattle()
        g.current = 0
        g.humanMustDiscard = true
        g.humanCanSelfKong = true
        g.melds[0].add(listOf(2, 2, 2))
        g.hands[0].addAll(listOf(2, 9, 11, 13, 15, 17, 19, 21, 23, 25, 27))
        g.wall.addAll(listOf(33))
        val opts = g.humanSelfKongOptions()
        assertTrue("已碰 3万且手里还有一张 3万，应提供加杠", opts.any { it.tile == 2 && it.added })
        assertTrue(g.humanSelfKong(2))
        assertEquals(listOf(listOf(2, 2, 2, 2)), g.melds[0])
        assertFalse("加杠会消耗手里的第四张 3万", g.hands[0].contains(2))
        assertTrue("加杠后应从牌墙补一张牌", g.hands[0].contains(33))
        assertEquals(11, g.hands[0].size)
        assertTrue("加杠属于明杠，会破坏门前清", g.everOpenMeld[0])
        assertTrue(g.humanMustDiscard && g.humanCanSelfKong)
    }

    @Test
    fun mahjongHumanConcealedKongDrawsReplacementAndKeepsClosed() {
        val g = emptyBattle()
        g.current = 0
        g.humanMustDiscard = true
        g.humanCanSelfKong = true
        g.hands[0].addAll(listOf(0, 0, 0, 0, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21))
        g.wall.addAll(listOf(33))
        val opts = g.humanSelfKongOptions()
        assertTrue("手中四张 1万应提供暗杠", opts.any { it.tile == 0 && !it.added })
        assertTrue(g.humanSelfKong(0))
        assertEquals(listOf(listOf(0, 0, 0, 0)), g.melds[0])
        assertEquals(0, g.hands[0].count { it == 0 })
        assertTrue(g.hands[0].contains(33))
        assertEquals(11, g.hands[0].size)
        assertFalse("暗杠不破坏门前清", g.everOpenMeld[0])
        // 暗杠 + 10 张暗牌和牌时仍应计门前清
        val tenpaiWin = listOf(1, 2, 3, 4, 5, 6, 10, 11, 12, 27, 27)
        val sc = MahjongScoring.score(tenpaiWin, listOf(listOf(0, 0, 0, 0)), false, closed = !g.everOpenMeld[0])
        assertTrue("暗杠成和应保留门前清：${sc.summary}", sc.fans.any { it.name == "门前清" })
    }

    @Test
    fun mahjongSelfKongNotAllowedAfterPongOrChi() {
        val g = emptyBattle()
        g.humanMustDiscard = true
        g.humanCanSelfKong = false
        g.hands[0].addAll(listOf(0, 0, 0, 0, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21))
        g.wall.addAll(listOf(33))
        assertTrue("碰/吃后未摸牌，不能直接暗杠", g.humanSelfKongOptions().isEmpty())
        assertFalse(g.humanSelfKong(0))
    }

    @Test
    fun mahjongAddedKongCanBeRobbedByHuman() {
        val g = emptyBattle()
        g.current = 1
        // 人类 13 张听 3万：123筒 123条 东东东 中中 + 1万2万
        g.hands[0].addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31))
        // 电脑 A 已碰 3万，手里还有第四张 3万
        g.melds[1].add(listOf(2, 2, 2))
        g.everOpenMeld[1] = true
        g.hands[1].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 20, 22))
        // 电脑摸牌后加杠 3万，应被人类抢杠和
        g.wall.addAll(listOf(30, 30, 30))
        g.aiDrawAndCheck(1)
        assertTrue("人类应抢杠和", g.phase == 2)
        assertEquals(0, g.winner)
        assertFalse(g.isDrawGame)
        assertFalse(g.winSelfDraw)
        assertNotNull(g.winScore)
    }

    @Test
    fun mahjongAiDoesNotConcealedKongAwaySevenPairs() {
        // 四张 1万作两对 + 五对，已是七对和牌形状；暗杠会破坏七对，AI 不应杠。
        val hand = listOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5)
        assertFalse(
            MahjongAi.shouldSelfKong(hand, 0, emptyList(), IntArray(34), 0, added = false, context = null)
        )
    }

    @Test
    fun mahjongDangerDoesNotTreatLastNumberCopyAsZero() {
        // 手里最后一张 6万，另外三张已见：仍可能点炮给两面/嵌张/边张的顺子听牌。
        val ctx = MahjongContext(0, List(4) { emptyList() }, List(4) { emptyList() }, 40)
        val vis3 = IntArray(34).also { it[5] = 3 }
        val numberDanger = MahjongAi.dangerAgainst(5, listOf(5), vis3, ctx, 1)
        assertTrue("数牌绝张仍可能被顺子形待牌点炮：$numberDanger", numberDanger > 0.04)
        // 字牌待牌必须持有同字牌，四张全见/在自己手里时才是绝对安全。
        val visHonor3 = IntArray(34).also { it[31] = 3 }
        val honorDanger = MahjongAi.dangerAgainst(31, listOf(31), visHonor3, ctx, 1)
        assertEquals(0.0, honorDanger, 0.0001)
        // 同一张牌若外面还有一张未明（自己手里一张、已见两张），危险度应高于绝张。
        val vis2 = IntArray(34).also { it[5] = 2 }
        val oneLeftDanger = MahjongAi.dangerAgainst(5, listOf(5), vis2, ctx, 1)
        assertTrue("外面还有一张时比绝张更危险：$oneLeftDanger vs $numberDanger", oneLeftDanger > numberDanger)
    }

    @Test
    fun mahjongSaveLoadPreservesSelfKongAndOpenStatus() {
        val g = emptyBattle()
        g.humanMustDiscard = true; g.humanCanSelfKong = true
        g.melds[0].add(listOf(0, 0, 0, 0))
        g.melds[1].add(listOf(2, 2, 2))
        g.everOpenMeld[1] = true
        g.hands[0].addAll(listOf(1, 2, 3, 4, 5, 6, 10, 11, 12, 27, 27))
        val saved = g.saveState()
        val g2 = MahjongGame()
        assertTrue(g2.loadState(saved))
        assertTrue(g2.humanCanSelfKong)
        assertFalse("暗杠座位应保持门清", g2.everOpenMeld[0])
        assertTrue("碰牌座位应记录为已副露", g2.everOpenMeld[1])
        assertFalse(g2.everOpenMeld[2])
        assertEquals(listOf(listOf(0, 0, 0, 0)), g2.melds[0])
        // 旧版 20 段存档仍可读取，不因新增字段损坏
        val old = g.saveState().split("|").take(20).joinToString("|")
        assertTrue(g2.loadState(old))
    }

    @Test
    fun mahjongAiKeepsClosedPotentialAfterConcealedKong() {
        // 暗杠后仍然是门清：副露里只有暗杠时，番型潜力估算传入 closed=true 应高于按副露处理。
        val hand = listOf(1, 2, 3, 4, 5, 6, 10, 11, 12, 27, 27)
        val melds = listOf(listOf(0, 0, 0, 0))
        val closed = MahjongAi.estimateFanPotential(hand, melds, closed = true)
        val open = MahjongAi.estimateFanPotential(hand, melds, closed = false)
        assertTrue("暗杠保留门前清，潜力估算应更高：$closed vs $open", closed > open)
    }

    @Test
    fun mahjongEmptyWallEndsAsCleanDraw() {
        val g = emptyBattle()
        g.current = 1; g.aiMustDiscard = false; g.humanMustDiscard = true
        g.winScore = MahjongScoring.score(listOf(0, 0, 0, 9, 9, 9, 18, 18, 18, 27, 27, 27, 27, 31), emptyList(), true)
        g.aiDrawAndCheck(1)
        assertTrue(g.isDrawGame)
        assertEquals(2, g.phase)
        assertEquals(-1, g.winner)
        assertFalse("流局后不应残留可出牌标记", g.humanMustDiscard)
        assertFalse("流局后不应残留 AI 出牌标记", g.aiMustDiscard)
        assertFalse("流局后不应残留自摸标记", g.winSelfDraw)
        assertEquals("流局不应残留旧番型", null, g.winScore)
    }

    @Test
    fun mahjongHumanAddedKongCanBeRobbedByAi() {
        val g = emptyBattle()
        g.current = 0; g.humanMustDiscard = true; g.humanCanSelfKong = true
        g.melds[0].add(listOf(2, 2, 2))
        g.everOpenMeld[0] = true
        g.hands[0].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 20, 22, 24))
        // 电脑 A 听 3万：123筒 123条 东东东 中中 + 1万2万
        g.hands[1].addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31))
        g.hands[2].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30))
        g.hands[3].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30))
        g.wall.addAll(listOf(33, 33, 33))
        assertFalse(g.humanSelfKong(2))
        assertEquals(2, g.phase)
        assertEquals(1, g.winner)
        assertFalse(g.winSelfDraw)
        assertEquals("被抢杠时不能把碰升级成杠", listOf(listOf(2, 2, 2)), g.melds[0])
        assertTrue("被抢杠后原第四张 3万仍在手里", g.hands[0].contains(2))
    }

    @Test
    fun mahjongHumanConcealedKongCannotBeRobbed() {
        val g = emptyBattle()
        g.current = 0; g.humanMustDiscard = true; g.humanCanSelfKong = true
        g.hands[0].addAll(listOf(2, 2, 2, 2, 4, 6, 8, 10, 12, 14, 16, 20, 22, 24))
        // 电脑 A 听 3万，但暗杠不能抢
        g.hands[1].addAll(listOf(0, 1, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31))
        g.hands[2].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30))
        g.hands[3].addAll(listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30))
        g.wall.addAll(listOf(33, 33))
        assertTrue(g.humanSelfKong(2))
        assertEquals(1, g.phase)
        assertEquals("暗杠不能抢，仍应继续对局", -1, g.winner)
        assertEquals(listOf(listOf(2, 2, 2, 2)), g.melds[0])
        assertFalse(g.everOpenMeld[0])
    }

    // ---------------- 中国麻将：计番扩展 ----------------

    @Test
    fun mahjongScoringAddsNewCommonPatterns() {
        fun names(hand: List<Int>): Set<String> = MahjongScoring.score(hand, emptyList(), false).fans.map { it.name }.toSet()

        val ittsu = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 19, 20, 21, 27, 27)
        assertTrue("123m 456m 789m + 234p + 东东 应计一气通贯：${names(ittsu)}", "一气通贯" in names(ittsu))

        val sanshokuSeq = listOf(0, 1, 2, 9, 10, 11, 18, 19, 20, 3, 4, 5, 27, 27)
        assertTrue("三色同 123 应计三色同顺", "三色同顺" in names(sanshokuSeq))

        val sanshokuTriplet = listOf(1, 1, 1, 10, 10, 10, 19, 19, 19, 3, 3, 3, 27, 27)
        assertTrue("三色同 222 刻应计三色同刻", "三色同刻" in names(sanshokuTriplet))
        assertTrue("全刻子应计碰碰和", "碰碰和" in names(sanshokuTriplet))

        val pinfu = listOf(0, 1, 2, 3, 4, 5, 19, 20, 21, 22, 23, 24, 17, 17)
        assertTrue("四副顺子+数牌雀头应计平和", "平和" in names(pinfu))

        val terminalHonor = listOf(0, 1, 2, 9, 9, 9, 24, 25, 26, 27, 27, 27, 33, 33)
        assertTrue("每面子与雀头都含幺九/字牌应计全带幺", "全带幺" in names(terminalHonor))

        val smallWinds = listOf(27, 27, 27, 28, 28, 28, 29, 29, 29, 0, 1, 2, 30, 30)
        assertTrue("三风刻+第四风雀头应计小四喜", "小四喜" in names(smallWinds))
        assertFalse("小四喜不应同时计大四喜", "大四喜" in names(smallWinds))

        val bigWinds = listOf(27, 27, 27, 28, 28, 28, 29, 29, 29, 30, 30, 30, 33, 33)
        assertTrue("四风刻应计大四喜", "大四喜" in names(bigWinds))
        assertFalse("大四喜不应同时计小四喜", "小四喜" in names(bigWinds))
    }

    // ---------------- 斗地主：团队 AI 与叫地主评估 ----------------

    @Test
    fun ddzFarmerFeedsNonNextTeammateWithOneCard() {
        // 三人局：AI 坐 1 号位，地主 2 号位，队友 0 号位（人类）只剩 1 张。
        // 下家是地主，旧代码只看下家会漏掉队友助攻；现在应优先领单张 K 而不是对 5。
        val own = listOf(5, 5, 13)
        val unseen = listOf(3, 3, 4, 6, 6, 14)
        val played = fullDeckClassicPlayed(own, unseen)
        val ctx = DDZContext(
            seat = 1, landlord = 2, lastPlayer = -1,
            handSizes = intArrayOf(1, 3, 5), playedCounts = played
        )
        val lead = DDZBot.chooseLead(own, DDZMode.CLASSIC, ctx)
        assertEquals("队友只剩 1 张时应喂单张 K，而不是自己先出对 5", listOf(13), lead)
    }

    @Test
    fun ddzFourPlayerStrengthCountsBigJokersAndMultiCardBombs() {
        val strongFour = listOf(
            16, 16, 17, 17,
            5, 5, 5, 5,
            6, 6, 6, 6,
            7, 7, 7, 7,
            8, 8, 9, 9, 10, 10, 11, 11, 12
        )
        val junkFour = listOf(
            3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14
        )
        val strongScore = DDZBot.strength(strongFour, DDZMode.FOUR_PLAYER)
        val junkScore = DDZBot.strength(junkFour, DDZMode.FOUR_PLAYER)
        assertTrue("双王炸+多组多张炸弹应远强于散牌：$strongScore vs $junkScore", strongScore > junkScore)
        assertTrue("四人局强牌应达到 AI 叫地主门槛", strongScore >= 20)
    }

    @Test
    fun ddzStrengthRewardsRocketBombsAndLowTurns() {
        val strong = listOf(16, 17, 3, 3, 3, 3, 7, 8, 9, 10, 11, 12, 15, 15, 14, 14, 6)
        val junk = listOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 5, 6, 7, 8)
        assertTrue(
            "王炸+炸弹+顺子的强牌叫地主评分应高于烂牌",
            DDZBot.strength(strong) > DDZBot.strength(junk)
        )
        assertTrue("强牌应达到 AI 叫地主门槛", DDZBot.strength(strong) >= 14)
    }
}