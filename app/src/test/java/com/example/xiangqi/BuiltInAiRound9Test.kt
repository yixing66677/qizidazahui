package com.example.xiangqi

import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZContext
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.DDZRules
import com.example.xiangqi.games.popular.MahjongGame
import com.example.xiangqi.games.popular.MahjongScoring
import com.example.xiangqi.games.popular.MahjongShanten
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInAiRound9Test {

    private fun fullDeckClassicPlayed(own: List<Int>, unseen: List<Int>): IntArray {
        val p = IntArray(18)
        for (r in 3..15) p[r] = 4
        p[16] = 1; p[17] = 1
        for (c in own) p[c]--
        for (c in unseen) p[c]--
        return p
    }

    // ---------------- 中国麻将：计番 / 存档 / 安全度 ----------------

    @Test
    fun mahjongThirteenOrphansKeepsConcealedBonus() {
        val orphans = listOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33, 0)
        val sc = MahjongScoring.score(orphans, emptyList(), false)
        assertTrue("门清十三幺应计门前清：${sc.summary}", sc.fans.any { it.name == "门前清" })
        assertTrue(sc.fans.any { it.name == "十三幺" })
        assertEquals("门清十三幺应为 1+13 = 14 番", 14, sc.total)
        val tsumo = MahjongScoring.score(orphans, emptyList(), true)
        assertEquals("自摸门清十三幺应为 1+1+13 = 15 番", 15, tsumo.total)
    }

    @Test
    fun mahjongPureTerminalHandCountsAllTerminals() {
        // 111m 999m 111p 999p 99s：无字牌，但每副面子和雀头都带幺九，应计全带幺。
        val pure = listOf(0, 0, 0, 8, 8, 8, 9, 9, 9, 17, 17, 17, 26, 26)
        val sc = MahjongScoring.score(pure, emptyList(), false)
        assertTrue("纯幺九刻子手应计全带幺：${sc.summary}", sc.fans.any { it.name == "全带幺" })
        assertTrue(sc.fans.any { it.name == "碰碰和" })
    }

    @Test
    fun mahjongMixedOldManDoesNotDoubleCountAllTerminals() {
        // 111m 999m 东东东 白白白 南南：混老头已整体覆盖，不应再重复计全带幺。
        val mixedOld = listOf(0, 0, 0, 8, 8, 8, 27, 27, 27, 31, 31, 31, 28, 28)
        val sc = MahjongScoring.score(mixedOld, emptyList(), false)
        assertTrue(sc.fans.any { it.name == "混老头" })
        assertFalse("混老头不应重复计全带幺：${sc.summary}", sc.fans.any { it.name == "全带幺" })
    }

    @Test
    fun mahjongLegacySaveWithoutOpenFlagInfersOpenMelds() {
        val g = MahjongGame()
        g.newGame()
        g.melds[0].add(listOf(0, 1, 2))
        g.everOpenMeld[0] = true
        // 旧版本存档只有 21 段，没有最后的 everOpenMeld 段。
        val legacy = g.saveState().substringBeforeLast("|")
        val restored = MahjongGame()
        assertTrue(restored.loadState(legacy))
        assertTrue("旧存档已有吃/碰/杠副露时不能误判为门前清", restored.everOpenMeld[0])
    }

    @Test
    fun mahjongShantenDeadNumberIsNotAbsolutelySafe() {
        val visible = IntArray(34)
        visible[4] = 3   // 5m：手里 1 张 + 牌河 3 张，绝张
        visible[27] = 3  // 东：手里 1 张 + 牌河 3 张，绝张
        val numberBonus = MahjongShanten.safetyBonus(4, visible, 1)
        val honorBonus = MahjongShanten.safetyBonus(27, visible, 1)
        assertTrue("数牌绝张仍可能被顺子待牌点和，安全加分不应达到字牌绝对安全水平：$numberBonus", numberBonus < 70)
        assertTrue("字牌四张全见才是绝对安全牌：$honorBonus", honorBonus >= 120)
    }

    // ---------------- 斗地主：牌型张数上限 ----------------

    @Test
    fun ddzClassicRejectsImpossibleDuplicateCards() {
        assertNull("经典模式两张小王不可能是对子", DDZRules.analyze(listOf(16, 16), DDZMode.CLASSIC))
        assertNull("经典模式两张大王不可能是对子", DDZRules.analyze(listOf(17, 17), DDZMode.CLASSIC))
        assertNull("经典模式同点数超过 4 张非法", DDZRules.analyze(listOf(3, 3, 3, 3, 3), DDZMode.CLASSIC))
        assertEquals(1, DDZRules.analyze(listOf(16), DDZMode.CLASSIC)?.size)
        assertNotNull(DDZRules.analyze(listOf(16, 17), DDZMode.CLASSIC))
    }

    @Test
    fun ddzTwoPlayerModeRejectsCardsRemovedFromDeck() {
        assertNull("二人模式牌库已去掉 3 和 4", DDZRules.analyze(listOf(3), DDZMode.TWO_PLAYER))
        assertNull(DDZRules.analyze(listOf(4, 4), DDZMode.TWO_PLAYER))
        assertNull(DDZRules.analyze(listOf(16, 16), DDZMode.TWO_PLAYER))
        assertNotNull("二人模式仍可出普通对子", DDZRules.analyze(listOf(5, 5), DDZMode.TWO_PLAYER))
        assertNotNull("二人模式单张小王合法", DDZRules.analyze(listOf(16), DDZMode.TWO_PLAYER))
    }

    @Test
    fun ddzFourPlayerModeAllowsDoubleDeckButCapsCopies() {
        assertNotNull("四人双副牌允许一对小王", DDZRules.analyze(listOf(16, 16), DDZMode.FOUR_PLAYER))
        assertNull("四人双副牌也只有两张小王", DDZRules.analyze(listOf(16, 16, 16), DDZMode.FOUR_PLAYER))
        assertNotNull("四人模式允许 8 张同点数炸弹", DDZRules.analyze(List(8) { 5 }, DDZMode.FOUR_PLAYER))
        assertNull("四人模式同点数最多 8 张", DDZRules.analyze(List(9) { 5 }, DDZMode.FOUR_PLAYER))
    }

    // ---------------- 斗地主 AI：两手必胜残局 ----------------

    @Test
    fun ddzLeadRocketThenLastPairIsGuaranteedWin() {
        // 王炸 + 一对 5：不是六张四带二，必须拆成两手；先出王炸锁定牌权再出对 5 走完。
        val own = listOf(5, 5, 16, 17)
        val lead = DDZBot.chooseLead(own, DDZMode.CLASSIC, null)
        assertEquals("王炸 + 一手对子时应先出王炸，下一轮一手走完", listOf(16, 17), lead)
    }

    @Test
    fun ddzFollowWithRocketThenLastComboIsGuaranteedWin() {
        val own = listOf(7, 7, 7, 7, 16, 17)
        val ctx = DDZContext(
            seat = 0, landlord = 2, lastPlayer = 2,
            handSizes = intArrayOf(6, 5, 5), playedCounts = null
        )
        val move = DDZBot.chooseMove(own, DDZRules.analyze(listOf(13)), DDZMode.CLASSIC, ctx)
        assertEquals("地主出 K、自己王炸 + 炸弹且王炸后只剩一手，应直接王炸锁定胜局", listOf(16, 17), move)
    }

    @Test
    fun ddzLeadSafeBombThenLastSingleIsGuaranteedWin() {
        // 对手未见的牌里有三张 9，可以压三带一/对子/单张；但没人有四张同点，8888 炸弹无人能压。
        // 先出炸弹 8888，留单张 3，下一轮直接走完。
        val own = listOf(3, 8, 8, 8, 8)
        val unseen = listOf(9, 9, 9, 10, 11, 12, 13, 14, 15)
        val played = fullDeckClassicPlayed(own, unseen)
        val ctx = DDZContext(
            seat = 0, landlord = 0, lastPlayer = -1,
            handSizes = intArrayOf(5, 5, 4), playedCounts = played
        )
        val lead = DDZBot.chooseLead(own, DDZMode.CLASSIC, ctx)?.sorted()
        assertEquals("记牌确认无人能压炸弹时应先出炸弹，下一轮单张走完", listOf(8, 8, 8, 8), lead)
    }
}