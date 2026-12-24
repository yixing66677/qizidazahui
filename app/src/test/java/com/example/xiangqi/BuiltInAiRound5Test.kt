package com.example.xiangqi

import com.example.xiangqi.games.gomoku.GomokuAi
import com.example.xiangqi.games.gomoku.GomokuRule
import com.example.xiangqi.games.other.JieqiAi
import com.example.xiangqi.games.other.JieqiRules
import com.example.xiangqi.games.other.JungleAi
import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZContext
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.DDZRules
import com.example.xiangqi.games.popular.DouDiZhuGame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 第五轮：揭棋 / 斗兽棋 / 五子棋 / 斗地主 内置 AI 加强后的专项测试。 */
class BuiltInAiRound5Test {

    @Test
    fun jieqiEnhancedAiReturnsLegalMoveWithoutMutatingPublicState() {
        val state = JieqiRules.initialState(Random(2025))
        val boardBefore = state.board.copyOf()
        val revBefore = state.revealed.copyOf()
        val originBefore = state.origin.copyOf()
        val legal = JieqiRules.legalMoves(state, 1)
        val started = System.nanoTime()
        val mv = JieqiAi.bestMove(state, 1, 300L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertTrue("AI 应返回合法着法: $mv", mv!! in legal)
        assertArrayEquals(boardBefore, state.board)
        assertArrayEquals(revBefore, state.revealed)
        assertArrayEquals(originBefore, state.origin)
        assertTrue("揭棋 AI 搜索耗时过长: ${elapsedMs}ms", elapsedMs < 3500L)
    }

    @Test
    fun jungleEnhancedAiReturnsLegalMoveWithoutMutatingBoard() {
        val b = IntArray(JungleAi.N)
        b[0 * JungleAi.COLS + 0] = -7
        b[0 * JungleAi.COLS + 6] = -6
        b[1 * JungleAi.COLS + 1] = -1
        b[8 * JungleAi.COLS + 0] = 7
        b[8 * JungleAi.COLS + 6] = 6
        b[7 * JungleAi.COLS + 5] = 1
        val before = b.copyOf()
        val legal = JungleAi.legalMoves(b, -1)
        val started = System.nanoTime()
        val mv = JungleAi.bestMove(b, -1, 4, 300L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertTrue("AI 应返回合法着法: $mv", mv!! in legal)
        assertArrayEquals(before, b)
        assertTrue("斗兽棋 AI 搜索耗时过长: ${elapsedMs}ms", elapsedMs < 3500L)
    }

    @Test
    fun gomokuVcfFindsOpenFourForcingWin() {
        val b = GomokuRule.emptyBoard(15)
        for (c in 1..3) b[7][c] = GomokuRule.WHITE
        b[0][0] = GomokuRule.BLACK
        b[0][1] = GomokuRule.BLACK
        val before = GomokuRule.cloneBoard(b)
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 400L)
        assertEquals(7 to 4, mv)
        for (r in b.indices) assertArrayEquals(before[r], b[r])
    }

    @Test
    fun gomokuSideAwareForbiddenOnlyRestrictsBlack() {
        val b = GomokuRule.emptyBoard(15)
        for (c in 3..6) b[7][c] = GomokuRule.WHITE
        // 白棋两端 (7,2) 与 (7,7) 都能立即成五；回调只禁黑棋 (7,7)，白棋应仍可走那里。
        val mv = GomokuAi.bestMoveWithForbidden(b, GomokuRule.WHITE, timeMs = 300L) { side, r, c ->
            side == GomokuRule.BLACK && r == 7 && c == 7
        }
        assertEquals(7 to 7, mv)
    }

    @Test
    fun gomokuFree22BoardStillReturnsLegalMove() {
        val b = GomokuRule.emptyBoard(22)
        assertEquals(11 to 11, GomokuAi.bestMove(b, GomokuRule.BLACK, timeMs = 120L))
        b[11][11] = GomokuRule.BLACK
        b[11][12] = GomokuRule.WHITE
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 250L)
        assertNotNull(mv)
        assertEquals(GomokuRule.EMPTY, b[mv!!.first][mv.second])
    }

    @Test
    fun ddzExactSmallEndgameTurnsAndMemoryInference() {
        val counts = IntArray(18)
        for (c in listOf(3, 3, 3, 4, 4, 4, 5, 5)) counts[c]++
        assertEquals(1, DDZBot.estimateTurns(counts, DDZMode.CLASSIC))

        val counts2 = IntArray(18)
        for (c in listOf(3, 4, 5, 6, 7, 9, 12, 12)) counts2[c]++
        assertEquals(3, DDZBot.estimateTurns(counts2, DDZMode.CLASSIC))

        // 记牌推断：手牌 3,3,9，对手最少剩 2 张；未见牌只有 10、11。
        // 领出 9 可能被 10/11 压；领出对 3 对手压不住，且出完后只剩一手，应优先出对 3。
        val played = IntArray(18)
        for (r in 3..15) played[r] = 4
        played[16] = 1; played[17] = 1
        for (c in listOf(3, 3, 9)) played[c]--
        played[10]--; played[11]--
        val hand = listOf(3, 3, 9)
        val ctx = DDZContext(0, 0, -1, intArrayOf(3, 2, 10), played)
        val lead = DDZBot.chooseLead(hand, DDZMode.CLASSIC, ctx)
        assertEquals(listOf(3, 3), lead)
        assertTrue(DDZRules.analyze(lead!!, DDZMode.CLASSIC) != null)
    }

    @Test
    fun ddzFourPlayerLeadStaysFastAndLegalWithMemoryContext() {
        val g = DouDiZhuGame()
        g.mode = DDZMode.FOUR_PLAYER
        g.deal()
        g.assignLandlord(0)
        val played = IntArray(18)
        for (round in g.history) for (c in round) played[c]++
        val ctx = DDZContext(0, g.landlord, g.lastPlayer, IntArray(g.playerCount) { g.hands[it].size }, played)
        val started = System.nanoTime()
        val mv = DDZBot.chooseLead(g.hands[0], DDZMode.FOUR_PLAYER, ctx)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertTrue("四人斗地主 AI 出牌应合法: $mv", DDZRules.analyze(mv!!, DDZMode.FOUR_PLAYER) != null)
        assertTrue("四人斗地主 AI 决策过慢: ${elapsedMs}ms", elapsedMs < 3000L)
    }
}