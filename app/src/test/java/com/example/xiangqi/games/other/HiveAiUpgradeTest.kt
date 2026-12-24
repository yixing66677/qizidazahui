package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class HiveAiUpgradeTest {
    private fun st(turn: Int = 0) = HiveState().apply { this.turn = turn }

    private fun put(st: HiveState, id: Int, c: Hex) {
        st.cells.getOrPut(Hex.key(c.q, c.r)) { ArrayList() }.add(id)
        st.pos[id] = c
        st.placedCount[HiveRules.ownerOf(id)]++
    }

    @Test
    fun hiveSearchKeyIgnoresCellInsertionOrderButTracksTurnAndStack() {
        val a = st(0)
        put(a, 0, Hex(0, 0))
        put(a, 8, Hex(1, 0))
        put(a, 3, Hex(1, 0))
        put(a, 11, Hex(0, 1))

        val b = st(0)
        put(b, 11, Hex(0, 1))
        put(b, 8, Hex(1, 0))
        put(b, 3, Hex(1, 0))
        put(b, 0, Hex(0, 0))
        assertEquals("指纹不应依赖 cells 插入顺序", HiveRules.searchKey(a), HiveRules.searchKey(b))

        val otherTurn = a.copy().apply { turn = 1 }
        assertNotEquals("行动方不同指纹应不同", HiveRules.searchKey(a), HiveRules.searchKey(otherTurn))

        val reversedStack = st(0)
        put(reversedStack, 0, Hex(0, 0))
        put(reversedStack, 3, Hex(1, 0))
        put(reversedStack, 8, Hex(1, 0))
        put(reversedStack, 11, Hex(0, 1))
        assertNotEquals("叠子顺序不同指纹应不同", HiveRules.searchKey(a), HiveRules.searchKey(reversedStack))
    }

    @Test
    fun hiveEvalRewardsBeetlePinAndPenalizesPinnedQueen() {
        val free = st(0)
        put(free, 0, Hex(0, 0))
        put(free, 11, Hex(3, 0))
        put(free, 3, Hex(2, 0))
        val pinned = st(0)
        put(pinned, 0, Hex(0, 0))
        put(pinned, 11, Hex(3, 0))
        put(pinned, 3, Hex(3, 0))
        assertTrue(
            "我方甲虫压住对方蜂后应显著加分",
            HiveAi.evalFor(pinned, 0) > HiveAi.evalFor(free, 0) + 800
        )

        val safe = st(0)
        put(safe, 0, Hex(0, 0))
        put(safe, 11, Hex(3, 0))
        put(safe, 14, Hex(2, 0))
        val myPinned = st(0)
        put(myPinned, 0, Hex(0, 0))
        put(myPinned, 11, Hex(3, 0))
        put(myPinned, 14, Hex(0, 0))
        assertTrue(
            "我方蜂后被对方甲虫压住应显著扣分",
            HiveAi.evalFor(myPinned, 0) < HiveAi.evalFor(safe, 0) - 900
        )
    }

    @Test
    fun hiveAiAvoidsImmediateQueenSurroundThreat() {
        // 先手蜂后在 (0,0) 已有 5 个邻格被占，唯一空位 E=(0,1)；
        // 后手甲虫 14 在 (1,1) 正威胁下一步爬到 E 围死先手蜂后。
        val s = st(0)
        put(s, 0, Hex(0, 0))
        put(s, 3, Hex(2, 0))
        put(s, 11, Hex(1, 0))
        put(s, 12, Hex(1, -1))
        put(s, 13, Hex(0, -1))
        put(s, 15, Hex(-1, 0))
        put(s, 16, Hex(-1, 1))
        put(s, 14, Hex(1, 1))

        val legal = HiveRules.legalMoves(s)
        val pin = legal.firstOrNull { !it.place && it.pieceId == 3 && it.to == Hex(1, 1) }
        assertNotNull("先手甲虫应能爬到 (1,1) 压住威胁甲虫", pin)
        val blunder = legal.firstOrNull {
            !it.place && it.pieceId == 3 && it.to != Hex(1, 1) && it.to != Hex(0, 1)
        }
        assertNotNull("应存在不钉住对手甲虫的送杀着法", blunder)
        val afterBlunder = s.copy()
        HiveRules.makeMove(afterBlunder, blunder!!)
        val opponentWin = HiveRules.legalMoves(afterBlunder).firstOrNull { m ->
            val n = afterBlunder.copy()
            HiveRules.makeMove(n, m)
            n.over && n.winner == 1
        }
        assertNotNull("不处理威胁时后手应有一步围杀", opponentWin)

        val aiEasy = HiveAi.bestMove(s, 0, Random(1), 300)
        assertEquals("入门档也应避免一步被杀", pin, aiEasy)
        val aiMedium = HiveAi.bestMove(s, 1, Random(2), 400)
        assertEquals("中级档应钉住威胁甲虫", pin, aiMedium)
        val start = System.nanoTime()
        val aiHard = HiveAi.bestMove(s, 2, Random(3), 150)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertEquals("高级档在限时内也应选择解杀着法", pin, aiHard)
        assertTrue("高级档限时搜索不应超时过久，实际 ${elapsedMs}ms", elapsedMs < 3000)
    }

    @Test
    fun hiveAiSelfPlayStaysLegalAndKeepsBoardConsistent() {
        val s = HiveRules.initial(0)
        val rng = Random(42)
        var plies = 0
        while (!s.over && plies < 24) {
            val moves = HiveRules.legalMoves(s)
            if (moves.isEmpty()) break
            val keyBefore = HiveRules.positionKey(s)
            val searchKeyBefore = HiveRules.searchKey(s)
            val turnBefore = s.turn
            val level = when {
                plies % 5 == 0 -> 2
                plies % 2 == 0 -> 0
                else -> 1
            }
            val budget = if (level == 2) 120L else 80L
            val m = HiveAi.bestMove(s, level, rng, budget)
            assertNotNull("第 $plies 手 AI 应返回着法", m)
            assertTrue("第 $plies 手返回的着法必须合法", m in moves)
            assertEquals("AI 不应修改原局面重复指纹", keyBefore, HiveRules.positionKey(s))
            assertEquals("AI 不应修改原局面搜索指纹", searchKeyBefore, HiveRules.searchKey(s))
            assertEquals("AI 不应修改行动方", turnBefore, s.turn)
            assertTrue("第 $plies 手落子应成功", HiveRules.makeMove(s, m!!))
            plies++
            for ((k, stack) in s.cells) {
                assertTrue("格子 $k 不应留下空栈", stack.isNotEmpty())
                for (id in stack) assertEquals("pos 与 cells 必须一致", Hex.ofKey(k), s.pos[id])
            }
        }
        assertTrue("应至少完成数手对弈", plies >= 2)
    }
}