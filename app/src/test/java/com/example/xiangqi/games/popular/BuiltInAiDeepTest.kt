package com.example.xiangqi.games.popular

import com.example.xiangqi.games.connect4.Connect4Ai
import com.example.xiangqi.games.connect4.Connect4GameManager
import com.example.xiangqi.games.connect6.Connect6Ai
import com.example.xiangqi.games.connect6.Connect6GameManager
import com.example.xiangqi.games.gomoku.GomokuAi
import com.example.xiangqi.games.gomoku.GomokuRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本轮“内置 AI 巨幅优化”的深度战术/性能回归测试。 */
class BuiltInAiDeepTest {

    // ---------- 五子棋 ----------
    @Test fun gomokuBlocksOpenThree() {
        val b = GomokuRule.emptyBoard(15)
        for (c in 5..7) b[7][c] = GomokuRule.BLACK
        b[0][0] = GomokuRule.WHITE
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 450)
        assertNotNull(mv)
        assertTrue("应封堵活三两端 (7,4) 或 (7,8)，实际 $mv", mv == (7 to 4) || mv == (7 to 8))
    }

    // ---------- 四子棋 ----------
    @Test fun connect4BlocksVerticalThreat() {
        val g = Connect4GameManager()
        g.debugBoard(arrayOf(
            "0000000", "0000000", "0000000", "0002000", "0002000", "0002000"
        ), Connect4GameManager.P1)
        val col = Connect4Ai.bestColumn(g.board, Connect4GameManager.P1, timeMs = 250)
        assertEquals(3, col)
    }

    // ---------- 六子棋 ----------
    @Test fun connect6TwoMoveOpeningIsFastAndPure() {
        val n = Connect6GameManager.SIZE
        val board = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        board[9][9] = Connect6GameManager.WHITE
        val copy = Array(n) { board[it].copyOf() }
        val start = System.currentTimeMillis()
        val moves = Connect6Ai.bestMoves(board, Connect6GameManager.BLACK, 2)
        val cost = System.currentTimeMillis() - start
        assertEquals(2, moves.size)
        assertEquals("选点不能重复", 2, moves.toSet().size)
        for ((r, c) in moves) assertEquals(Connect6GameManager.EMPTY, board[r][c])
        for (r in 0 until n) assertTrue(copy[r].contentEquals(board[r]))
        assertTrue("六子棋两子组合搜索不应卡死，实际 ${cost}ms", cost < 3500L)
    }

    // ---------- 2048 ----------
    @Test fun game2048SearchRespectsBudgetAndDoesNotMutate() {
        val g = Array(4) { IntArray(4) }
        g[0] = intArrayOf(2, 4, 8, 16)
        g[1] = intArrayOf(16, 8, 4, 2)
        g[2] = intArrayOf(4, 8, 16, 0)
        g[3] = intArrayOf(2, 4, 8, 4)
        val copy = Array(4) { g[it].copyOf() }
        val start = System.currentTimeMillis()
        val dir = Game2048Ai.bestDirection(g)
        val cost = System.currentTimeMillis() - start
        assertTrue("应有一个合法方向，实际 $dir", dir in 0..3)
        assertNotNull(Game2048Ai.slide(g, dir))
        for (r in 0..3) assertTrue(copy[r].contentEquals(g[r]))
        assertTrue("2048 期望搜索应在时间预算内返回，实际 ${cost}ms", cost < 3000L)
    }

    // ---------- 俄罗斯方块 ----------
    @Test fun tetrisFindsTetrisFourLineClear() {
        val b = Array(20) { IntArray(10) }
        for (r in 16..19) for (c in 1..9) b[r][c] = 1
        val iShape = listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1)
        val plan = TetrisAi.bestPlacement(b, iShape, 1)
        assertNotNull(plan)
        assertEquals("应竖放 I 块一次消四行", 4, plan!!.linesCleared)
        assertEquals(0, plan.targetX)
        assertEquals(16, plan.targetY)
        assertEquals(1, plan.rotateSteps)
    }

    // ---------- 斗地主 ----------
    @Test fun ddzPrefersBombInterceptOverOrdinaryBeatWhenOpponentHasOneCard() {
        val hand = listOf(3, 6, 9, 9, 9, 9)
        val last = DDZCombo(DDZType.SINGLE, 5, 1, 1)
        // 地主是 seat0；seat1 出了一张 5 后只剩最后一张，普通 6 可能被其最后一张反压，应直接用炸弹锁死牌权。
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(6, 1, 8))
        val mv = DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx)
        assertNotNull(mv)
        assertEquals(DDZType.BOMB, DDZRules.analyze(mv!!, DDZMode.CLASSIC)?.type)
    }

    @Test fun ddzDoesNotBreakBombToBeatOrdinaryCard() {
        val hand = listOf(3, 9, 9, 9, 9, 12)
        val last = DDZCombo(DDZType.SINGLE, 4, 1, 1)
        val ctx = DDZContext(seat = 0, landlord = 0, lastPlayer = 1, handSizes = intArrayOf(6, 8, 8))
        val mv = DDZBot.chooseMove(hand, last, DDZMode.CLASSIC, ctx)
        assertNotNull(mv)
        // 不应从炸弹里拆一张 9 出去压单 4，普通单张 12 足够。
        assertFalse("不能拆炸弹", mv!!.count { it == 9 } in 1..3)
    }

    // ---------- 麻将 ----------
    @Test fun mahjongMeldEvaluationForcesDiscardAfterClaim() {
        // 假设已有一副露，手上 11 张 = 234m 567m 456p + 东东，本身已构成 3 面子+雀头，
        // 碰后仍必须打出一张，因此“打完一张后的真实向听”应是听牌 0，而不是 -1。
        val hand = listOf(1, 2, 3, 4, 5, 6, 21, 22, 23, 27, 27)
        assertEquals(-1, MahjongShanten.shanten(hand, 1))
        assertEquals(0, MahjongShanten.bestShantenAfterDiscard(hand, 1))
    }
}