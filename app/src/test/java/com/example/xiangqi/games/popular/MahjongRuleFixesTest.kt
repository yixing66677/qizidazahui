package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MahjongRuleFixesTest {

    @Test
    fun riichiDragonDoraCycleFollowsWhiteGreenRed() {
        // 编号：31 中、32 发、33 白；宝牌循环必须是 白(33) -> 发(32) -> 中(31) -> 白(33)
        assertEquals(32, RiichiRules.doraFromIndicator(33)) // 白指示 -> 发宝牌
        assertEquals(31, RiichiRules.doraFromIndicator(32)) // 发指示 -> 中宝牌
        assertEquals(33, RiichiRules.doraFromIndicator(31)) // 中指示 -> 白宝牌
        // 风牌 东->南->西->北->东；数牌 9->1
        assertEquals(28, RiichiRules.doraFromIndicator(27))
        assertEquals(30, RiichiRules.doraFromIndicator(29))
        assertEquals(27, RiichiRules.doraFromIndicator(30))
        assertEquals(0, RiichiRules.doraFromIndicator(8))
    }

    @Test
    fun chiitoitsuCanCombineWithHonroutou() {
        // 七对子且全部由幺九/字牌组成：1m1m 9m9m 1p1p 9p9p 东东 南南 西西
        val hand = listOf(0, 0, 8, 8, 18, 18, 26, 26, 27, 27, 28, 28, 29, 29)
        val sc = RiichiRules.bestScore(
            hand, winTile = 29, openMelds = emptyList(), tsumo = false,
            seatWind = 1, prevalentWind = 0
        )
        assertTrue(sc.valid)
        assertTrue(sc.yaku.any { it.name == "七对子" && it.han == 2 })
        assertTrue("七对子混老头应计 2 番", sc.yaku.any { it.name == "混老头" && it.han == 2 })
        assertFalse("两门数牌不能组成混一色", sc.yaku.any { it.name == "混一色" })
        assertEquals(4, sc.han)
        assertEquals(25, sc.fu)
    }

    @Test
    fun ippatsuRequiresRiichi() {
        // 门清自摸 123m456m789m123p55s：无一发却传 ippatsu=true，不应计一发
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 18, 19, 20, 22, 22)
        val sc = RiichiRules.bestScore(
            hand, winTile = 22, openMelds = emptyList(), tsumo = true,
            riichi = false, ippatsu = true, seatWind = 1, prevalentWind = 0
        )
        assertTrue(sc.valid)
        assertFalse(sc.yaku.any { it.name == "一发" })
    }

    @Test
    fun riichiPassingWinCreatesPermanentFuriten() {
        val g = RiichiMahjongGame(buildEvents = false)
        val hand13 = mutableListOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 18, 19, 20, 22)
        g.hands[0].clear(); g.hands[0].addAll(hand13)
        g.rivers[0].clear()
        g.riichiDeclared[0] = true
        assertTrue("手牌应听 5s", g.waitTiles(0).contains(22))
        assertFalse(g.isFuriten(0))
        g.passWin(0)
        assertTrue(g.isFuriten(0))
        // 模拟下一次自摸清掉同巡振听，但立直见逃的永久振听仍应保留
        g.tempFuriten[0] = false
        assertTrue("立直后见逃必须永久振听", g.isFuriten(0))

        // 未立直时见逃只产生同巡振听，摸牌后解除
        g.hands[1].clear(); g.hands[1].addAll(hand13)
        g.rivers[1].clear()
        g.passWin(1)
        assertTrue(g.isFuriten(1))
        g.tempFuriten[1] = false
        assertFalse(g.isFuriten(1))
    }

    @Test
    fun mcrRobbingKongCountsFourthTileCorrectly() {
        val g = McrMahjongGame()
        // 碰出的刻子已经亮明 3 张
        g.melds[0].add(McrMeld(1, 5, 3, false, 1))
        assertEquals(3, g.visibleCount(5))
        // 普通荣和：和牌张若在牌河，visibleCount 含它，需减去后仍不足 3 张 —— 非绝张
        assertFalse(g.is4thTile(5, selfDrawn = false, handFull = emptyList()))
        // 抢杠和：第 4 张还在加杠者手里，不在牌河；3 张已亮明，应算和绝张
        assertTrue(g.is4thTile(5, selfDrawn = false, handFull = emptyList(), robbingKong = true))
        // 若牌河中已有一张普通弃牌 + 刻子3张，普通荣和也构成绝张
        g.rivers[2].add(5)
        assertTrue(g.is4thTile(5, selfDrawn = false, handFull = emptyList()))
    }
}