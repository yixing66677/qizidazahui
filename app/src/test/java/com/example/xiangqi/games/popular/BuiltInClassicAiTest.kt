package com.example.xiangqi.games.popular

import com.example.xiangqi.games.draughts.DraughtsAi
import com.example.xiangqi.games.draughts.DraughtsRules
import com.example.xiangqi.games.draughts.DraughtsVariant
import com.example.xiangqi.games.malaysian.MalaysianAi
import com.example.xiangqi.games.malaysian.MalaysianRules
import com.example.xiangqi.games.backgammon.BackgammonGame
import com.example.xiangqi.games.backgammon.BgMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInClassicAiTest {

    // ---------- 马来西亚象棋 ----------

    @Test
    fun malaysianAiTakesHangingQueen() {
        val rules = MalaysianRules()
        val b = Array(8) { IntArray(8) }
        b[7][4] = MalaysianRules.KING                 // 白王
        b[0][4] = -MalaysianRules.KING                // 黑王
        b[4][3] = MalaysianRules.ROOK                 // 白车
        b[4][6] = -MalaysianRules.QUEEN               // 黑后无保护
        val mv = MalaysianAi(rules).bestMove(b, 0, 3, 500L)
        assertNotNull(mv)
        assertEquals(4, mv!!.fr); assertEquals(3, mv.fc)
        assertEquals(4, mv.tr); assertEquals(6, mv.tc)
    }

    @Test
    fun malaysianAiReturnsNullWhenNoLegalMove() {
        val rules = MalaysianRules()
        val b = Array(8) { IntArray(8) }
        b[0][0] = -MalaysianRules.KING
        b[2][1] = MalaysianRules.KING
        b[0][7] = MalaysianRules.ROOK                 // 车沿底线将杀，白王封住两个逃格
        val mv = MalaysianAi(rules).bestMove(b, 1, 2, 200L)
        assertTrue(mv == null)
    }

    // ---------- 跳棋 ----------

    @Test
    fun draughtsAiHonoursMandatoryCapture() {
        val rules = DraughtsRules(DraughtsVariant.ENGLISH)
        val b = Array(8) { IntArray(8) }
        b[5][1] = 1                                   // 黑兵
        b[4][2] = 3                                   // 白兵（可吃）
        b[7][7] = 1                                   // 另一枚只能平走的黑兵
        val moves = rules.legalMoves(b, 0)
        assertTrue(moves.isNotEmpty() && moves.all { it.captures.isNotEmpty() })
        val mv = DraughtsAi(rules).bestMove(b, 0, 3, null, 200L)
        assertNotNull(mv)
        assertTrue(mv!!.captures.isNotEmpty())
        assertEquals(5, mv.fr); assertEquals(1, mv.fc)
    }

    @Test
    fun draughtsAiChoosesLongerCaptureChain() {
        val rules = DraughtsRules(DraughtsVariant.BRAZILIAN)
        val b = Array(8) { IntArray(8) }
        b[6][1] = 1; b[5][2] = 3; b[3][4] = 3         // 黑兵连吃两子
        b[6][5] = 1; b[5][6] = 3                      // 另一路线只能吃一子
        val mv = DraughtsAi(rules).bestMove(b, 0, 4, null, 300L)
        assertNotNull(mv)
        assertEquals(2, mv!!.captures.size)
        assertEquals(6, mv.fr); assertEquals(1, mv.fc)
    }

    // ---------- 双陆棋 ----------

    @Test
    fun backgammonAiPrefersHittingBlotAtSameEndPosition() {
        val g = BackgammonGame()
        g.reset()
        g.white = IntArray(24); g.black = IntArray(24)
        g.white[10] = 1; g.offW = 14
        g.black[13] = 1; g.offB = 14
        g.barW = 0; g.barB = 0
        g.turn = 0; g.winner = 0
        g.dice = arrayListOf(3, 5)
        val legal = g.legalTurnMoves(0)
        val mv = g.aiBestMove(0)
        assertNotNull(mv)
        assertTrue("AI 必须返回合法着法", legal.any { it == mv })
        // 无论先走 3 还是先走 5，白子最终都停在 18；先走 3 可以顺手击中黑子，严格更优。
        assertEquals(10, mv!!.from)
        assertEquals(13, mv.to)
        assertEquals(3, mv.die)
    }

    @Test
    fun backgammonAiUsesAllFourDoublesDice() {
        val g = BackgammonGame()
        g.reset()
        g.white = IntArray(24); g.black = IntArray(24)
        g.white[0] = 1; g.offW = 14
        g.black[23] = 1; g.offB = 14
        g.barW = 0; g.barB = 0
        g.turn = 0; g.winner = 0
        g.dice = arrayListOf(4, 4, 4, 4)
        var played = 0
        while (g.dice.isNotEmpty() && g.winner == 0 && played < 6) {
            val mv: BgMove = g.aiBestMove(0) ?: break
            g.applyMove(mv)
            played++
        }
        assertEquals(4, played)
        assertEquals(1, g.white[16])
        assertEquals(0, g.offW - 14)
    }

    @Test
    fun backgammonAiSearchesFullTurnWithinReasonableTime() {
        val g = BackgammonGame()
        g.reset()
        g.dice = arrayListOf(6, 6, 6, 6)
        g.turn = 1
        val start = System.currentTimeMillis()
        val mv = g.aiBestMove(1)
        val cost = System.currentTimeMillis() - start
        assertNotNull(mv)
        assertTrue("开局豹子搜索不应卡顿，实际 ${cost}ms", cost < 4000L)
        // 确认搜索结束后游戏状态没有被 AI 污染。
        assertTrue(g.dice.size == 4 && g.turn == 1 && g.winner == 0)
    }
}