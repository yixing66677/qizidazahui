package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NicheCardLogicTest {
    private fun gd(rank: Int, suit: Int, deck: Int = 0): GdCard {
        val local = if (rank >= 16) 52 + (rank - 16) else (rank - 1) * 4 + suit
        return GdCard(deck * 54 + local)
    }

    @Test
    fun guandanPatternsAndAi() {
        val s1 = gd(2, 0); val a1 = gd(1, 1)
        val single2 = GdRules.evaluate(listOf(s1))!!
        val singleA = GdRules.evaluate(listOf(a1))!!
        assertEquals(GdType.SINGLE, single2.type)
        assertTrue("级牌2比A大", GdRules.canBeat(single2, singleA))
        assertFalse(GdRules.canBeat(singleA, single2))

        // 顺子 3-7 与同花顺、炸弹大小
        val straight = GdRules.evaluate(listOf(gd(3, 0), gd(4, 1), gd(5, 2), gd(6, 3), gd(7, 0)))!!
        assertEquals(GdType.STRAIGHT, straight.type)
        val sf = GdRules.evaluate(listOf(gd(3, 0), gd(4, 0), gd(5, 0, 1), gd(6, 0, 1), gd(7, 0, 1)))!!
        assertEquals(GdType.STRAIGHT_FLUSH, sf.type)
        val bomb8 = GdRules.evaluate(listOf(gd(8, 0), gd(8, 1), gd(8, 2), gd(8, 3)))!!
        val bomb9 = GdRules.evaluate(listOf(gd(9, 0), gd(9, 1), gd(9, 2), gd(9, 3, 1)))!!
        assertEquals(GdType.BOMB, bomb8.type)
        assertTrue(GdRules.canBeat(bomb8, straight))
        assertTrue(GdRules.canBeat(bomb9, bomb8))
        assertTrue(GdRules.canBeat(sf, bomb9))
        val jokerBomb = GdRules.evaluate(listOf(gd(16, 0), gd(16, 0, 1), gd(17, 0), gd(17, 0, 1)))!!
        assertEquals(GdType.JOKER_BOMB, jokerBomb.type)
        assertTrue(GdRules.canBeat(jokerBomb, sf))

        // AI：领牌出最小单张；不压队友；跟对手出最小能压过的牌
        val hand = listOf(gd(1, 0), gd(13, 1), gd(3, 2))
        val lead = GuandanAi.decide(hand, null, -1, 0)!!
        assertEquals(GdType.SINGLE, lead.type)
        assertEquals(3, lead.mainValue)
        val partnerCurrent = GdRules.evaluate(listOf(gd(9, 0)))!!
        assertNull("不压队友", GuandanAi.decide(hand, partnerCurrent, GdRules.partnerOf(0), 0))
        val oppCurrent = GdRules.evaluate(listOf(gd(5, 0)))!!
        val follow = GuandanAi.decide(listOf(gd(13, 1), gd(7, 2), gd(3, 1)), oppCurrent, 1, 0)!!
        assertEquals(7, follow.mainValue)
    }

    @Test
    fun guandanAiKeepsCombinationsAndBlocksOneCardOpponent() {
        // 手里有对 9 + 单 10，跟单 8 时应拆 10 保留对 9，而不是机械出最小 9 把对子拆散
        val single8 = GdRules.evaluate(listOf(gd(8, 0)))!!
        val follow = GuandanAi.decide(
            listOf(gd(9, 0), gd(9, 1), gd(10, 2)), single8, 1, 0
        )!!
        assertEquals(GdType.SINGLE, follow.type)
        assertEquals("应保留对 9，改出单 10", 10, follow.mainValue)

        // 领牌时应优先走顺子 4-8，留下对 3，而不是把 8 张牌拆成更多手
        val leadHand = listOf(
            gd(3, 0), gd(3, 1), gd(4, 2), gd(5, 3), gd(6, 0, 1), gd(7, 1, 1), gd(8, 2, 1)
        )
        val lead = GuandanAi.decide(leadHand, null, -1, 0)!!
        assertEquals(GdType.STRAIGHT, lead.type)
        assertEquals(8, lead.mainValue)

        // 下家对手只剩 1 张：手里有能压的单 10 和炸弹 5555 时，应直接用炸弹锁死这一轮
        val current = GdRules.evaluate(listOf(gd(9, 0)))!!
        val bombHand = listOf(gd(10, 0), gd(5, 0), gd(5, 1), gd(5, 2), gd(5, 3))
        val sizes = intArrayOf(5, 1, 5, 5)
        val block = GuandanAi.decide(bombHand, current, 1, 0, sizes)!!
        assertTrue("下家只剩一张应出炸弹封锁", block.isBomb)
        assertEquals(5, block.mainValue)
    }

    @Test
    fun guandanThreePairsAndTwoTriples() {
        // 三连对（连对）：334455，以及 QKA 的 A 当大
        val low = listOf(gd(3, 0), gd(3, 1), gd(4, 0), gd(4, 1), gd(5, 0), gd(5, 1))
        val high = listOf(gd(12, 0), gd(12, 1), gd(13, 0), gd(13, 1), gd(1, 0), gd(1, 1))
        val pLow = GdRules.evaluate(low)!!
        val pHigh = GdRules.evaluate(high)!!
        assertEquals(GdType.THREE_PAIRS, pLow.type)
        assertEquals(5, pLow.mainValue)
        assertEquals(GdType.THREE_PAIRS, pHigh.type)
        assertEquals(14, pHigh.mainValue)
        assertTrue(GdRules.canBeat(pHigh, pLow))
        assertFalse(GdRules.canBeat(pLow, pHigh))

        // 钢板（两连三张）：777888、KKKAAA
        val steel = listOf(gd(7, 0), gd(7, 1), gd(7, 2), gd(8, 0), gd(8, 1), gd(8, 2))
        val steelHigh = listOf(gd(13, 0), gd(13, 1), gd(13, 2), gd(1, 0), gd(1, 1), gd(1, 2))
        val pSteel = GdRules.evaluate(steel)!!
        val pSteelHigh = GdRules.evaluate(steelHigh)!!
        assertEquals(GdType.TWO_TRIPLES, pSteel.type)
        assertEquals(8, pSteel.mainValue)
        assertEquals(GdType.TWO_TRIPLES, pSteelHigh.type)
        assertEquals(14, pSteelHigh.mainValue)
        assertTrue(GdRules.canBeat(pSteelHigh, pSteel))
        assertFalse(GdRules.canBeat(pSteel, pSteelHigh))
        assertFalse(GdRules.canBeat(pSteel, pLow))

        // AI 能识别并用一手连对/钢板直接走完
        val lead1 = GuandanAi.decide(low, null, -1, 0)!!
        assertEquals(GdType.THREE_PAIRS, lead1.type)
        val lead2 = GuandanAi.decide(steel, null, -1, 0)!!
        assertEquals(GdType.TWO_TRIPLES, lead2.type)
    }

    @Test
    fun texasHoldemEvalAndAi() {
        val royal = listOf(
            PokerCard(10, 0), PokerCard(11, 0), PokerCard(12, 0), PokerCard(13, 0), PokerCard(14, 0),
            PokerCard(2, 3), PokerCard(3, 2)
        )
        val quads = listOf(
            PokerCard(9, 0), PokerCard(9, 1), PokerCard(9, 2), PokerCard(9, 3),
            PokerCard(14, 0), PokerCard(13, 0), PokerCard(12, 0)
        )
        val rScore = TexasHoldemEval.evaluate7(royal)
        val qScore = TexasHoldemEval.evaluate7(quads)
        assertEquals("同花顺", TexasHoldemEval.categoryName(rScore))
        assertEquals("四条", TexasHoldemEval.categoryName(qScore))
        assertTrue(rScore > qScore)

        val wheel = listOf(
            PokerCard(14, 0), PokerCard(2, 1), PokerCard(3, 2), PokerCard(4, 3), PokerCard(5, 0),
            PokerCard(13, 1), PokerCard(12, 2)
        )
        assertEquals("顺子", TexasHoldemEval.categoryName(TexasHoldemEval.evaluate7(wheel)))
        val flush = listOf(
            PokerCard(2, 1), PokerCard(5, 1), PokerCard(8, 1), PokerCard(11, 1), PokerCard(13, 1),
            PokerCard(3, 0), PokerCard(7, 2)
        )
        assertEquals("同花", TexasHoldemEval.categoryName(TexasHoldemEval.evaluate7(flush)))
        assertTrue(TexasHoldemEval.evaluate7(flush) > TexasHoldemEval.evaluate7(wheel))

        val aa = listOf(PokerCard(14, 0), PokerCard(14, 1))
        val eq = TexasHoldemAi.winRate(aa, emptyList(), 400, Random(7))
        assertTrue("AA 对随机牌胜率应大于 0.7，实际 $eq", eq > 0.7)
        val stoneCold = listOf(PokerCard(7, 0), PokerCard(8, 0))
        val board = listOf(PokerCard(5, 0), PokerCard(6, 0), PokerCard(9, 0), PokerCard(2, 2), PokerCard(3, 1))
        val locked = TexasHoldemAi.winRate(stoneCold, board, 60, Random(3))
        assertTrue("已成 9 高同花顺应必胜，实际 $locked", locked > 0.999)

        assertEquals(
            TexasHoldemAi.Action.RAISE,
            TexasHoldemAi.decide(aa, emptyList(), 0, 30, true, 1000, 0, 2, Random(11))
        )
        assertEquals(
            TexasHoldemAi.Action.FOLD,
            TexasHoldemAi.decide(listOf(PokerCard(7, 0), PokerCard(2, 1)), emptyList(), 400, 100, true, 1000, 0, 2, Random(13))
        )
    }

    @Test
    fun unoDeckRulesAndAi() {
        val deck = UnoRules.fullDeck()
        assertEquals(108, deck.size)
        assertEquals(108, deck.map { it.id }.toSet().size)
        assertEquals(4, deck.count { it.kind == UnoKind.WILD })
        assertEquals(4, deck.count { it.kind == UnoKind.WILD4 })
        for (c in 0..3) {
            val mine = deck.filter { it.color == c }
            assertEquals(25, mine.size)
            assertEquals(1, mine.count { it.kind == UnoKind.NUM && it.num == 0 })
            assertEquals(2, mine.count { it.kind == UnoKind.NUM && it.num == 7 })
            assertEquals(2, mine.count { it.kind == UnoKind.DRAW2 })
        }

        val red5 = deck.first { it.color == 0 && it.kind == UnoKind.NUM && it.num == 5 }
        val red7 = deck.first { it.color == 0 && it.kind == UnoKind.NUM && it.num == 7 }
        val blue7 = deck.first { it.color == 3 && it.kind == UnoKind.NUM && it.num == 7 }
        val blue5 = deck.first { it.color == 3 && it.kind == UnoKind.NUM && it.num == 5 }
        val redSkip = deck.first { it.color == 0 && it.kind == UnoKind.SKIP }
        val blueSkip = deck.first { it.color == 3 && it.kind == UnoKind.SKIP }
        val wild = deck.first { it.kind == UnoKind.WILD }
        assertTrue(UnoRules.canPlay(red7, red5, 0))       // 同色
        assertTrue(UnoRules.canPlay(blue7, red7, 0))      // 同数字
        assertTrue(UnoRules.canPlay(redSkip, blueSkip, 3)) // 同功能
        assertFalse(UnoRules.canPlay(blue7, red5, 0))     // 接不上
        assertTrue(UnoRules.canPlay(wild, blue5, 3))      // 万能
        assertEquals(1, UnoRules.nextSeat(0, 1, 1))
        assertEquals(3, UnoRules.nextSeat(0, -1, 1))
        assertEquals(2, UnoRules.nextSeat(0, 1, 2))

        // AI 优先出功能牌
        val hand = listOf(redSkip, blue5, blue7)
        val d = UnoAi.decide(hand, red5, 0, 1, Random(1))
        assertNotNull(d.card)
        assertEquals(UnoKind.SKIP, d.card!!.kind)
        assertEquals(0, d.color)

        // 只有万能牌时优先 +4，颜色选手里最多的颜色
        val wild4 = deck.first { it.kind == UnoKind.WILD4 }
        val wildOnly = listOf(wild, wild4, red5)
        val d2 = UnoAi.decide(wildOnly, blue7, 3, 1, Random(2))
        assertEquals(UnoKind.WILD4, d2.card!!.kind)
        assertEquals(0, d2.color)

        // 接不上返回 null 需要抽牌
        val d3 = UnoAi.decide(listOf(blue5, blueSkip), red7, 0, 1, Random(3))
        assertNull(d3.card)

        // 有普通同色牌可出且下家不危险时，应保留万能+4，不随手浪费
        val red7b = deck.first { it.color == 0 && it.kind == UnoKind.NUM && it.num == 7 && it.id != red7.id }
        val red9 = deck.first { it.color == 0 && it.kind == UnoKind.NUM && it.num == 9 }
        val keepWild = UnoAi.decide(listOf(red7b, red9, wild4), red5, 0, 1, Random(5), 5)
        assertNotNull(keepWild.card)
        assertEquals("普通牌够用时保留万能+4", UnoKind.NUM, keepWild.card!!.kind)
        assertEquals(0, keepWild.card!!.color)

        // 下家只剩 1 张时，应优先用 +4 封死对手
        val threatPlay = UnoAi.decide(listOf(red7b, red9, wild4), red5, 0, 1, Random(5), 1)
        assertEquals(UnoKind.WILD4, threatPlay.card!!.kind)
        assertEquals("+4 变色选剩余手牌最多的红色", 0, threatPlay.color)
    }

    @Test
    fun hivePlacementQueenAndSurround() {
        // 空棋盘：只能落在原点 (0,0)
        val empty = HiveRules.initial(0)
        val opening = HiveRules.legalMoves(empty)
        assertEquals(11, opening.size)
        assertTrue(opening.all { it.place && it.to == Hex(0, 0) })

        val s1 = HiveRules.applyMove(empty, opening[3]) // 先手放甲虫在原点
        assertEquals(1, s1.turn)
        val reply = HiveRules.legalMoves(s1)
        assertEquals(66, reply.size) // 11 枚 × 6 个邻格
        assertTrue(reply.all { it.place && Hex.dist(it.to, Hex(0, 0)) == 1 })

        // 第 4 手必须放蜂后，且蜂后没上场前不能移动棋子
        val forced = HiveState().apply { turn = 0 }
        fun putManual(st: HiveState, id: Int, c: Hex) {
            st.cells.getOrPut(Hex.key(c.q, c.r)) { ArrayList() }.add(id)
            st.pos[id] = c
            st.placedCount[HiveRules.ownerOf(id)]++
        }
        putManual(forced, 1, Hex(0, 0))
        putManual(forced, 2, Hex(1, 0))
        putManual(forced, 3, Hex(0, 1))
        val forcedMoves = HiveRules.legalMoves(forced)
        assertTrue(forcedMoves.isNotEmpty())
        assertTrue(forcedMoves.all { it.place && it.pieceId == HiveRules.queenId(0) })
    }

    @Test
    fun hiveMovementRules() {
        fun st(turn: Int = 0) = HiveState().apply { this.turn = turn }
        fun put(st: HiveState, id: Int, c: Hex) {
            st.cells.getOrPut(Hex.key(c.q, c.r)) { ArrayList() }.add(id)
            st.pos[id] = c
            st.placedCount[HiveRules.ownerOf(id)]++
        }
        // 蚂蚁必须贴着蜂巢走：能到 (0,1)，不能飞到 (1,1) 外侧
        val antState = st(0)
        put(antState, 0, Hex(0, 0))
        put(antState, 8, Hex(1, 0))
        put(antState, 11, Hex(-1, 0))
        val antDest = HiveRules.destinations(antState, 8, Hex(1, 0))
        assertTrue("蚂蚁应能绕到 (0,1)", Hex(0, 1) in antDest)
        assertFalse("蚂蚁不能甩开蜂巢去 (1,1)", Hex(1, 1) in antDest)

        // 蚱蜢直线跳过连续棋子落第一空格
        val ghState = st(0)
        put(ghState, 0, Hex(0, -1))
        put(ghState, 5, Hex(0, 0))
        put(ghState, 1, Hex(1, 0))
        put(ghState, 2, Hex(2, 0))
        put(ghState, 3, Hex(1, -1)) // 把蜂后和右侧两子连起来，挪走蚱蜢后蜂巢仍连通
        val ghDest = HiveRules.destinations(ghState, 5, Hex(0, 0))
        assertTrue("蚱蜢应跳过连续两子落到 (3,0)", Hex(3, 0) in ghDest)
        assertFalse(Hex(1, 0) in ghDest)

        // 甲虫能爬到对方棋子上，叠住后对方蚂蚁不能动
        val beetleState = st(0)
        put(beetleState, 0, Hex(0, 0))
        put(beetleState, 3, Hex(1, 0))
        put(beetleState, 1, Hex(0, 1))
        put(beetleState, 2, Hex(1, 1))
        put(beetleState, 19, Hex(2, 0))
        put(beetleState, 11, Hex(2, -1)) // 后手蜂后（让后手可以走子）
        val bMoves = HiveRules.legalMoves(beetleState).filter { !it.place && it.pieceId == 3 }
        assertTrue("甲虫应能爬到 (2,0) 叠住蚂蚁", bMoves.any { it.to == Hex(2, 0) })
        val bm = bMoves.first { it.to == Hex(2, 0) }
        HiveRules.makeMove(beetleState, bm)
        assertEquals(3, beetleState.topAt(Hex(2, 0)))
        assertEquals(1, beetleState.turn)
        assertFalse("被叠住的蚂蚁不能动",
            HiveRules.legalMoves(beetleState).any { !it.place && it.pieceId == 19 })

        // 围死蜂后：甲虫从叠着的 (1,0) 爬到 (0,1)，补上第 6 个邻格
        fun winSetup(): HiveState {
            val s = st(1)
            put(s, 0, Hex(0, 0))
            put(s, 1, Hex(1, 0))
            put(s, 14, Hex(1, 0)) // 后手甲虫叠在先手棋子上
            put(s, 2, Hex(1, -1))
            put(s, 3, Hex(0, -1))
            put(s, 12, Hex(-1, 0))
            put(s, 13, Hex(-1, 1))
            put(s, 11, Hex(2, -1))
            return s
        }
        val winState = winSetup()
        val winMove = HiveRules.legalMoves(winState).firstOrNull {
            !it.place && it.pieceId == 14 && it.to == Hex(0, 1)
        }
        assertNotNull("甲虫补位应合法", winMove)
        HiveRules.makeMove(winState, winMove!!)
        assertTrue(winState.over)
        assertEquals(1, winState.winner)

        // AI 能抓住一步围死蜂后的机会；普通开局也能给出合法着法
        val aiWin = HiveAi.bestMove(winSetup(), 1, Random(5), 400)
        assertNotNull(aiWin)
        assertEquals(14, aiWin!!.pieceId)
        assertEquals(Hex(0, 1), aiWin.to)
        val aiOpen = HiveAi.bestMove(HiveRules.initial(0), 0, Random(9), 300)
        assertNotNull(aiOpen)
        assertEquals(Hex(0, 0), aiOpen!!.to)
        assertTrue(aiOpen.place)
    }

    @Test
    fun hiveThreefoldRepetitionIsDraw() {
        val s = HiveRules.initial(0)
        val q0 = HiveRules.legalMoves(s).first { it.place && it.pieceId == HiveRules.queenId(0) }
        assertTrue(HiveRules.makeMove(s, q0))
        val q1 = HiveRules.legalMoves(s).first { it.place && it.pieceId == HiveRules.queenId(1) }
        // 先算出“双方各放蜂后”后的局面指纹，再人为把计数设成 2，模拟第三次走到同一局面
        val preview = s.copy()
        assertTrue(HiveRules.makeMove(preview, q1))
        val key = HiveRules.positionKey(preview)
        assertFalse(preview.over)
        s.repCounts[key] = 2
        assertTrue(HiveRules.makeMove(s, q1))
        assertTrue("同一局面第三次出现应判和", s.over)
        assertEquals(-1, s.winner)
        assertEquals(3, s.repCounts[key])
        // 复制和 AI 评估也应把和棋当 0 分处理
        val copy = s.copy()
        assertEquals(3, copy.repCounts[key])
        assertEquals(0, HiveAi.evalFor(s, 0))
        assertEquals(0, HiveAi.evalFor(s, 1))
    }

    @Test
    fun texasUncalledBetRefund() {
        // 人类全下 70，电脑已下 100：电脑多出的 30 应退回，底池只保留双方都能匹配的 140
        val f1 = TexasRules.refundUncalled(170, 70, 100, 100, 0, 900)
        assertEquals(140, f1.pot)
        assertEquals(70, f1.hBet); assertEquals(70, f1.aBet); assertEquals(70, f1.currentBet)
        assertEquals(0, f1.hStack); assertEquals(930, f1.aStack)

        // 电脑全下 50，人类已下 100：人类多出的 50 应退回
        val f2 = TexasRules.refundUncalled(150, 100, 50, 100, 800, 0)
        assertEquals(100, f2.pot)
        assertEquals(50, f2.hBet); assertEquals(50, f2.aBet); assertEquals(50, f2.currentBet)
        assertEquals(850, f2.hStack); assertEquals(0, f2.aStack)

        // 没有全下或下注相等时不动
        val f3 = TexasRules.refundUncalled(120, 60, 60, 60, 500, 500)
        assertEquals(120, f3.pot)
        assertEquals(60, f3.hBet); assertEquals(60, f3.aBet)
        val f4 = TexasRules.refundUncalled(90, 70, 20, 70, 0, 800)
        assertEquals(90, f4.pot)
        assertEquals(70, f4.hBet); assertEquals(20, f4.aBet)
    }
}