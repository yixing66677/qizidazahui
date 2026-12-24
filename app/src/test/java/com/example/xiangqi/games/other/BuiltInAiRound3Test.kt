package com.example.xiangqi.games.other

import com.example.xiangqi.games.backgammon.BackgammonGame
import com.example.xiangqi.games.backgammon.BgMove
import com.example.xiangqi.games.popular.MahjongGame
import com.example.xiangqi.games.popular.MahjongShanten
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 第三轮内置 AI 深度优化回归测试：双陆棋期望应手、麻将向听/鸣牌/安全牌、Hex/Havannah 战术。 */
class BuiltInAiRound3Test {

    // ---------------- 双陆棋 ----------------

    @Test
    fun backgammonExpectimaxReturnsLegalMoveKeepsStateAndIsDeterministic() {
        val g = BackgammonGame()
        g.reset()
        g.turn = 0
        g.dice = arrayListOf(3, 5)
        val snap = g.saveState()
        val beforeW = g.white.copyOf()
        val beforeB = g.black.copyOf()
        val legal = g.legalTurnMoves(0)
        assertTrue("开局 3/5 应有多个合法首步，实际 ${legal.size}", legal.size >= 2)
        val start = System.currentTimeMillis()
        val mv: BgMove? = g.aiBestMove(0)
        val cost = System.currentTimeMillis() - start
        assertNotNull(mv)
        assertTrue("AI 必须返回合法首步", legal.any { it == mv })
        assertTrue("期望应手搜索不应卡顿，实际 ${cost}ms", cost < 4000L)
        assertArrayEquals("搜索后白方棋盘不能残留临时改动", beforeW, g.white)
        assertArrayEquals("搜索后黑方棋盘不能残留临时改动", beforeB, g.black)
        assertEquals("搜索后骰子必须还原", listOf(3, 5), g.dice)
        assertEquals(0, g.turn)
        assertEquals(0, g.winner)
        // 同一局面重复调用必须稳定给出同一首步
        val g2 = BackgammonGame().also { it.loadState(snap) }
        assertEquals(mv, g2.aiBestMove(0))
    }

    @Test
    fun backgammonMidgameOpponentRollExpectationStaysResponsive() {
        val g = BackgammonGame()
        g.reset()
        g.white = IntArray(24); g.black = IntArray(24)
        g.white[5] = 2; g.white[12] = 3; g.white[19] = 2; g.white[22] = 1; g.offW = 6
        g.black[2] = 2; g.black[9] = 3; g.black[16] = 2; g.black[21] = 1; g.offB = 7
        g.barW = 1; g.barB = 0
        g.turn = 0; g.winner = 0
        g.dice = arrayListOf(2, 4)
        val legal = g.legalTurnMoves(0)
        assertTrue("中局进牢后应有多个合法首步，实际 ${legal.size}", legal.size >= 2)
        val start = System.currentTimeMillis()
        val mv = g.aiBestMove(0)
        val cost = System.currentTimeMillis() - start
        assertNotNull(mv)
        assertTrue(legal.any { it == mv })
        assertTrue("中局含进牢与接触，耗时应可控，实际 ${cost}ms", cost < 4500L)
        assertEquals(1, g.barW)
        assertEquals(listOf(2, 4), g.dice)
        assertEquals(0, g.turn)
    }

    // ---------------- 麻将向听 / 决策 ----------------

    @Test
    fun kokushiShantenDetectsTenpaiAndWin() {
        val orphans = listOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33)
        assertEquals("13 种幺九字牌齐全是十三幺听牌", 0, MahjongShanten.shanten(orphans, 0))
        val win = orphans + 0
        assertEquals("再添一张成对即和牌", -1, MahjongShanten.shanten(win, 0))
        val oneMissing = orphans.dropLast(1) + listOf(1)
        assertEquals("缺一种幺九字牌应为一向听", 1, MahjongShanten.shanten(oneMissing, 0))
    }

    @Test
    fun sevenPairsQuadRuleDiffersBetweenSimplifiedAndRiichi() {
        // 4 张东 + 4 对字牌 + 单张白：简化规则算听牌（四张当两对），立直不算
        val tenpai = listOf(27, 27, 27, 27, 28, 28, 29, 29, 30, 30, 31, 31, 32)
        assertEquals(0, MahjongShanten.shanten(tenpai, 0, allowQuadAsTwoPairs = true))
        assertTrue(
            "立直七对子不能把四张同牌当两对，实际 ${MahjongShanten.shanten(tenpai, 0, allowQuadAsTwoPairs = false)}",
            MahjongShanten.shanten(tenpai, 0, allowQuadAsTwoPairs = false) > 0
        )
        // 4 张东 + 5 对字牌：简化规则直接和牌，立直不算和
        val win = tenpai + 32
        assertEquals(-1, MahjongShanten.shanten(win, 0, allowQuadAsTwoPairs = true))
        assertTrue(MahjongShanten.shanten(win, 0, allowQuadAsTwoPairs = false) >= 0)
    }

    @Test
    fun discardPrefersAbsolutelySafeTileWhenOtherwiseEqual() {
        // 123m 456m 789m 55p 6p 东 南：打东或南向听/进张相同；东已见 3 张且手里 1 张 = 绝对安全
        val hand = listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 22, 22, 23, 27, 28)
        val visible = IntArray(34)
        visible[27] = 3
        val discard = MahjongShanten.chooseDiscard(hand, 0, visible)
        assertEquals("同价值时应优先打已经绝张的安全牌", 27, discard)
    }

    @Test
    fun simplifiedMahjongAiRefusesPongThatRuinsSevenPairsTenpai() {
        val g = MahjongGame()
        g.newGame()
        for (i in 0..3) { g.hands[i].clear(); g.melds[i].clear(); g.rivers[i].clear() }
        g.wall.clear()
        g.phase = 1; g.winner = -1; g.isDrawGame = false
        g.current = 0; g.lastDiscard = -1; g.lastDiscarder = -1
        g.humanMustDiscard = false; g.humanCanSelfWin = false; g.aiMustDiscard = false

        g.hands[0].addAll(listOf(27, 10, 11, 12, 19, 20, 21, 1, 4, 7, 13, 16, 25))
        // 电脑 A 听七对：6 对字牌 + 单张白；碰东会破坏七对听牌
        val aiHand = listOf(27, 27, 28, 28, 29, 29, 30, 30, 31, 31, 32, 32, 33)
        g.hands[1].addAll(aiHand)
        g.hands[2].addAll(listOf(0, 3, 6, 9, 12, 15, 18, 21, 24, 2, 5, 8, 14))
        g.hands[3].addAll(listOf(1, 4, 7, 10, 13, 16, 19, 22, 25, 3, 6, 9, 15))
        g.wall.addAll(listOf(30, 30, 30, 30))

        val before = MahjongShanten.shanten(aiHand, 0)
        val afterPong = MahjongShanten.bestShantenAfterDiscard(
            aiHand.filterIndexed { idx, _ -> idx != 0 && idx != 1 }, 1
        )
        assertTrue("测试局面必须满足：碰后向听数变差（$before -> $afterPong）", afterPong > before)

        g.humanMustDiscard = true
        g.humanDiscard(27)
        assertTrue("AI 不应碰掉自己的七对听牌", g.melds[1].isEmpty())
        assertEquals(1, g.current)
        assertFalse(g.aiMustDiscard)
    }

    // ---------------- Hex / Havannah ----------------

    @Test
    fun hexFindsDoubleThreatWhenNoImmediateWin() {
        val n = HexRules.N
        val board = IntArray(HexRules.CELLS)
        // 红方在第 4 行连到第 6 列（0 起），未到第 8 列；下一手在合适的第 7 列落子可同时产生两个右边界胜点
        for (c in 0..6) board[4 * n + c] = 1
        assertFalse(HexRules.hasWon(board, 1))
        val mv = HexAi.bestMove(board, 1, 1, 300L, Random(7))
        assertTrue("应返回空位", mv in 0 until HexRules.CELLS && board[mv] == 0)
        board[mv] = 1
        assertFalse("双杀点本身不应直接已经成线", HexRules.hasWon(board, 1))
        var winningMoves = 0
        for (i in 0 until HexRules.CELLS) {
            if (board[i] != 0) continue
            board[i] = 1
            if (HexRules.hasWon(board, 1)) winningMoves++
            board[i] = 0
        }
        board[mv] = 0
        assertTrue("该落子后应至少有两个不同的一步制胜点，实际 $winningMoves", winningMoves >= 2)
    }

    @Test
    fun havannahMidgameAiIsLegalResponsiveAndPure() {
        val board = IntArray(HavannahRules.CELL_COUNT)
        board[HavannahRules.CENTER] = 1
        val ring = HavannahRules.NEIGHBORS[HavannahRules.CENTER]
        if (ring.isNotEmpty()) board[ring[0]] = 2
        if (ring.size > 1) board[ring[1]] = 1
        val copy = board.copyOf()
        val start = System.currentTimeMillis()
        val mv = HavannahAi.bestMove(board, 2, 2, 450L, Random(11))
        val cost = System.currentTimeMillis() - start
        assertTrue("应返回合法空位", mv in 0 until HavannahRules.CELL_COUNT && board[mv] == 0)
        assertArrayEquals("AI 不能修改传入棋盘", copy, board)
        assertTrue("Havannah 搜索不应卡顿，实际 ${cost}ms", cost < 2500L)
    }
}