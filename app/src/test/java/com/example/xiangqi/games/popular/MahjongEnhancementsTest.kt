package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MahjongEnhancementsTest {

    private fun battle(): MahjongGame {
        val g = MahjongGame()
        g.newGame()
        for (i in 0..3) { g.hands[i].clear(); g.melds[i].clear(); g.rivers[i].clear() }
        g.wall.clear()
        g.phase = 1; g.winner = -1; g.isDrawGame = false
        g.current = 0; g.lastDiscard = -1; g.lastDiscarder = -1
        g.humanMustDiscard = false; g.humanCanSelfWin = false; g.aiMustDiscard = false
        return g
    }

    private val junkA = listOf(4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26, 30)
    private val junkB = listOf(4, 5, 7, 8, 10, 11, 13, 14, 16, 17, 19, 20, 22)

    @Test fun thirteenOrphansWinsAndScores() {
        val hand = listOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33, 33)
        assertTrue(MahjongRules.canWin(hand, 0))
        val sc = MahjongScoring.score(hand, emptyList(), selfDrawn = false)
        assertTrue(sc.fans.any { it.name == "十三幺" && it.value == 13 })
        assertTrue(sc.total >= 13)
        // 少一种幺九/字牌则不能算十三幺，也不能按普通型成和
        val missing = hand.toMutableList().also { it[0] = 1 }
        assertFalse(MahjongRules.canWin(missing, 0))
    }

    @Test fun sevenPairsAndChinitsuScoring() {
        // 1 2 3 4 5 7 9 万各一对，纯万子七对
        val hand = listOf(0, 0, 2, 2, 4, 4, 6, 6, 8, 8, 1, 1, 3, 3)
        assertTrue(MahjongRules.canWin(hand, 0))
        val sc = MahjongScoring.score(hand, emptyList(), selfDrawn = false)
        assertTrue(sc.fans.any { it.name == "七对" && it.value == 2 })
        assertTrue(sc.summary, sc.fans.any { it.name == "清一色" && it.value == 6 })
        assertTrue(sc.fans.any { it.name == "门前清" && it.value == 1 })
        assertFalse(sc.fans.any { it.name == "碰碰和" })
    }

    @Test fun bigThreeDragonsAndAllTripletsWithMelds() {
        // 大三元：中发白三副刻子 + 123万 + 东东
        val big = listOf(0, 1, 2, 27, 27, 31, 31, 31, 32, 32, 32, 33, 33, 33)
        val scBig = MahjongScoring.score(big, emptyList(), selfDrawn = false)
        assertTrue(scBig.fans.any { it.name == "大三元" && it.value == 8 })
        assertFalse(scBig.fans.any { it.name == "小三元" })

        // 碰碰和 + 混老头 + 混一色：111万 999万 + 东东 将，副露中中中、发发发
        val concealed = listOf(0, 0, 0, 8, 8, 8, 27, 27)
        val melds = listOf(listOf(31, 31, 31), listOf(32, 32, 32))
        val sc = MahjongScoring.score(concealed, melds, selfDrawn = false)
        assertTrue(sc.fans.any { it.name == "碰碰和" && it.value == 2 })
        assertTrue(sc.fans.any { it.name == "混老头" && it.value == 2 })
        assertTrue(sc.fans.any { it.name == "混一色" && it.value == 3 })
        // 有副露不算门前清
        assertFalse(sc.fans.any { it.name == "门前清" })
    }

    @Test fun humanChiOnlyFromUpperHouseAndConsumesTiles() {
        val g = battle()
        g.hands[0].addAll(listOf(0, 1, 10, 11, 12, 19, 20, 21, 27, 27, 28, 28, 30))
        g.hands[1].addAll(junkA)
        g.hands[2].addAll(junkB)
        g.hands[3].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26))
        g.wall.addAll(listOf(30, 30, 30)) // 牌墙非空才允许吃碰杠
        g.aiDiscard(3, 2) // 上家打 3 万
        assertTrue(g.awaitHumanClaim)
        assertEquals(listOf(listOf(0, 1, 2)), g.claimChiOptions)
        assertFalse(g.claimPong)
        g.humanChi(listOf(0, 1, 2))
        assertTrue(g.humanMustDiscard)
        assertEquals(0, g.current)
        assertEquals(listOf(listOf(0, 1, 2)), g.melds[0])
        assertEquals(11, g.hands[0].size)
        assertFalse(g.hands[0].contains(0))
        assertFalse(g.hands[0].contains(1))
        assertFalse(g.rivers[3].contains(2))
        assertFalse(g.awaitHumanClaim)
        assertEquals(-1, g.lastDiscard)
    }

    @Test fun cannotChiFromNonUpperHouse() {
        val g = battle()
        g.hands[0].addAll(listOf(0, 1, 10, 11, 12, 19, 20, 21, 27, 27, 28, 28, 30))
        g.hands[1].addAll(junkA.map { it + 1 })
        g.hands[2].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26))
        g.hands[3].addAll(junkB.map { it + 1 })
        g.wall.addAll(listOf(30, 30, 30))
        g.aiDiscard(2, 2) // 对家打 3 万：不能吃
        assertFalse(g.claimChiOptions.any { it.sorted() == listOf(0, 1, 2) })
        assertFalse(g.claimPong)
        assertFalse(g.claimWin)
    }

    @Test fun aiPongsHumanDiscardAndMustDiscardWithoutDrawing() {
        val g = battle()
        g.hands[0].addAll(listOf(2, 10, 11, 12, 19, 20, 21, 27, 28, 29, 30, 31, 32))
        // 电脑 A 手里两张 3 万，能碰；其余牌是散牌不会直接荣和
        g.hands[1].addAll(listOf(2, 2, 0, 4, 6, 8, 10, 12, 14, 16, 20, 22, 24))
        g.hands[2].addAll(junkA)
        g.hands[3].addAll(junkB)
        g.wall.addAll(listOf(30, 30, 30))
        g.humanMustDiscard = true
        g.humanDiscard(2)
        assertTrue(g.melds[1].contains(listOf(2, 2, 2)))
        assertEquals(1, g.current)
        assertTrue(g.aiMustDiscard)
        assertEquals(11, g.hands[1].size)
        assertEquals(3, g.wall.size) // 碰牌不摸牌
        assertTrue(g.rivers[0].isEmpty())
        assertFalse(g.phase == 2)
    }

    @Test fun aiKongsHumanDiscardAndDrawsReplacement() {
        val g = battle()
        g.hands[0].addAll(listOf(2, 10, 11, 12, 19, 20, 21, 27, 28, 29, 30, 31, 32))
        g.hands[1].addAll(listOf(2, 2, 2, 0, 4, 6, 8, 10, 12, 14, 16, 20, 22))
        g.hands[2].addAll(junkA)
        g.hands[3].addAll(junkB)
        g.wall.addAll(listOf(30, 30, 30))
        g.humanMustDiscard = true
        g.humanDiscard(2)
        assertEquals(listOf(listOf(2, 2, 2, 2)), g.melds[1])
        assertEquals(1, g.current)
        assertTrue(g.aiMustDiscard)
        assertEquals(11, g.hands[1].size) // 13 - 3 + 1 张补牌
        assertEquals(2, g.wall.size)
    }

    @Test fun emptyWallBlocksPongAndKongClaimsButAllowsRon() {
        val g = battle()
        g.hands[0].addAll(listOf(2, 2, 2, 10, 11, 12, 19, 20, 21, 27, 28, 29, 30))
        g.hands[1].addAll(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 26))
        g.hands[2].addAll(junkA)
        g.hands[3].addAll(junkB)
        // 牌墙已空：对最后一张弃牌只能胡，不能碰/杠/吃
        g.aiDiscard(1, 2)
        assertFalse(g.claimKong)
        assertFalse(g.claimPong)
        assertTrue(g.claimChiOptions.isEmpty())
    }

    @Test fun selfDrawWinRecordsFanScore() {
        val g = battle()
        g.hands[0].addAll(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 27, 27, 27, 31, 31))
        g.humanCanSelfWin = true
        g.humanSelfWin()
        assertEquals(2, g.phase)
        assertEquals(0, g.winner)
        assertNotNull(g.winScore)
        assertTrue(g.winScore!!.fans.any { it.name == "自摸" })
        assertTrue(g.winScore!!.fans.any { it.name == "门前清" })
        assertTrue(g.winSelfDraw)
    }
}