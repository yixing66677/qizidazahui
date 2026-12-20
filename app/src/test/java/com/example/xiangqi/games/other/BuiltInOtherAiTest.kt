package com.example.xiangqi.games.other

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInOtherAiTest {

    @Test
    fun chineseCheckersAiAdvancesWithoutMutatingBoard() {
        val cells = ChineseCheckersRules.initialCells()
        val before = cells.copyOf()
        val mv = ChineseCheckersAi.bestMove(cells, 2)
        assertNotNull(mv)
        assertArrayEquals(before, cells)
        assertEquals(2, before[mv!!.from])
        assertTrue(ChineseCheckersRules.reachableFrom(before, mv.from).contains(mv.to))
        assertTrue(ChineseCheckersRules.CR[mv.to] <= ChineseCheckersRules.CR[mv.from] ||
            ChineseCheckersRules.inGoal(mv.to, 2))
    }

    @Test
    fun junqiAiTakesEnemyFlag() {
        val b = IntArray(JunqiRules.N)
        val from = JunqiRules.idx(10, 1)
        val to = JunqiRules.idx(11, 1)
        b[from] = -JunqiRules.ENGINEER
        b[to] = JunqiRules.FLAG
        val mv = JunqiAi.bestMove(b, -1, 2, 300L)
        assertNotNull(mv)
        assertEquals(from, mv!!.from)
        assertEquals(to, mv.to)
    }

    @Test
    fun junqiAiCapturesLowerPieceWithCommander() {
        val b = IntArray(JunqiRules.N)
        val blackCommander = JunqiRules.idx(6, 0)
        val redPlatoon = JunqiRules.idx(7, 0)
        b[blackCommander] = -JunqiRules.COMMANDER
        b[redPlatoon] = JunqiRules.PLATOON // 大子吃小子白赚，不应错过
        val mv = JunqiAi.bestMove(b, -1, 2, 300L)
        assertNotNull(mv)
        assertEquals(blackCommander, mv!!.from)
        assertEquals(redPlatoon, mv.to)
    }

    @Test
    fun jungleAiEntersDenToWin() {
        val b = IntArray(JungleAi.N)
        val from = 7 * JungleAi.COLS + 3
        val den = 8 * JungleAi.COLS + 3
        b[from] = -7 // 黑狮紧贴红方兽穴
        b[8 * JungleAi.COLS + 0] = 1 // 红鼠
        val mv = JungleAi.bestMove(b, -1, 2, 300L)
        assertNotNull(mv)
        assertEquals(from, mv!!.first)
        assertEquals(den, mv.second)
    }

    @Test
    fun jieqiAiCapturesRevealedRook() {
        val state = JieqiRules.State(IntArray(JieqiRules.N), BooleanArray(JieqiRules.N), JieqiRules.buildOrigin())
        val bk = 0 * 9 + 3
        val br = 4 * 9 + 5
        val rr = 4 * 9 + 7
        val rk = 9 * 9 + 4
        state.board[bk] = 11; state.revealed[bk] = true
        state.board[br] = 12; state.revealed[br] = true
        state.board[rr] = 2; state.revealed[rr] = true
        state.board[rk] = 1; state.revealed[rk] = true
        val mv = JieqiAi.bestMove(state, 2)
        assertNotNull(mv)
        assertEquals(br, mv!!.first)
        assertEquals(rr, mv.second)
    }

    @Test
    fun jieqiAiDoesNotPeekHiddenIdentity() {
        val mk = { hiddenCode: Int ->
            val s = JieqiRules.State(IntArray(JieqiRules.N), BooleanArray(JieqiRules.N), JieqiRules.buildOrigin())
            val bk = 0 * 9 + 3; val br = 4 * 9 + 5; val rr = 4 * 9 + 7; val rk = 9 * 9 + 4
            s.board[bk] = 11; s.revealed[bk] = true
            s.board[br] = 12; s.revealed[br] = true
            s.board[rr] = 2; s.revealed[rr] = true
            s.board[rk] = 1; s.revealed[rk] = true
            // 黑方一枚暗子：真实身份分别是马或车，AI 都不应该看见。
            val hidden = 2 * 9 + 1
            s.board[hidden] = hiddenCode
            s
        }
        val a = mk(14) // 黑马
        val b = mk(12) // 黑车
        assertArrayEquals(JieqiAi.sanitize(a).board, JieqiAi.sanitize(b).board)
        assertEquals(JieqiAi.bestMove(a, 2), JieqiAi.bestMove(b, 2))
    }

    @Test
    fun nineMensMorrisAiFormsMillAndRemovesOpponent() {
        val board = IntArray(24)
        board[0] = 2; board[1] = 2          // 电脑再占 2 即成三连
        board[3] = 1; board[15] = 1; board[21] = 1
        val hand = intArrayOf(3, 2)         // 双方仍在摆子阶段
        val mv = NineMensMorrisAi.bestMove(board, hand, 2, 4, 400L)
        assertNotNull(mv)
        assertEquals(2, mv!!.to)
        assertTrue("成三后必须移除一颗红子", mv.remove in intArrayOf(3, 15, 21))
    }

    @Test
    fun aeroplaneAiChoosesCaptureOverEqualAdvance() {
        val planes = Array(2) { IntArray(4) { AeroplaneRules.HANGAR } }
        planes[0][0] = 5            // 红机差 2 格到外圈 7，可撞蓝机
        planes[0][1] = 20           // 另一架红机走 2 格不会撞子
        planes[0][2] = AeroplaneRules.GOAL
        planes[0][3] = AeroplaneRules.GOAL
        planes[1][0] = 33           // 蓝机相对 33 -> 绝对 (26+33)%52 = 7
        planes[1][1] = AeroplaneRules.GOAL
        planes[1][2] = AeroplaneRules.GOAL
        planes[1][3] = AeroplaneRules.GOAL
        assertEquals(0, AeroplaneAi.bestPlane(planes, 0, 2))
    }
}