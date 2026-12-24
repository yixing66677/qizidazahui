package com.example.xiangqi.games.other

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class PentagoUpgradeTest {
    private fun emptyBoard() = IntArray(36)

    private fun hasAnyImmediateWin(board: IntArray, side: Int): Boolean {
        for (cell in 0 until 36) {
            if (board[cell] != 0) continue
            for (q in 0 until 4) for (cw in listOf(false, true)) {
                val after = PentagoRules.applyMove(board, side, PentagoRules.Move(cell, q, cw))
                if (PentagoRules.hasFive(after, side)) return true
            }
        }
        return false
    }

    private fun encodeState(b: IntArray, turn: Int, over: Boolean, winner: Int): String =
        b.joinToString(",") + "|$turn|${if (over) 1 else 0}|$winner"

    @Test fun everyFiveWindowLeavesAtLeastOneFreeQuadrant() {
        assertEquals(32, PentagoRules.WINDOWS.size)
        for (line in PentagoRules.WINDOWS) {
            val quads = line.map { PentagoRules.quadrantOf(it) }.toSet()
            assertTrue("一条五连线最多跨 3 个象限，才保证补位后还能转空闲象限", quads.size <= 3)
        }
    }

    @Test fun decodeStateValidatesAllFields() {
        val empty = emptyBoard()
        val ok = PentagoRules.decodeState(encodeState(empty, 1, false, 0))
        assertNotNull(ok)
        assertEquals(1, ok!!.turn)
        assertFalse(ok.over)
        assertEquals(0, ok.winner)
        // 允许蓝方（2）先手
        assertNotNull(PentagoRules.decodeState(encodeState(empty, 2, false, 0)))
        // 合法红胜：红 5 子、蓝 4 子
        val win = emptyBoard()
        for (c in 0..4) win[c] = 1
        for (c in intArrayOf(20, 24, 30, 31)) win[c] = 2
        val st = PentagoRules.decodeState(encodeState(win, 1, true, 1))
        assertNotNull(st)
        assertEquals(1, st!!.winner)
        // 旋转把对手转出五连也合法：胜者不必等于 turn
        assertNotNull(PentagoRules.decodeState(encodeState(win, 2, true, 1)))

        // 格式/范围错误
        assertNull(PentagoRules.decodeState(null))
        assertNull(PentagoRules.decodeState(""))
        assertNull(PentagoRules.decodeState("1,2,3"))
        assertNull(PentagoRules.decodeState(empty.joinToString(",") + "|1|0|0|extra"))
        val bad = empty.copyOf(); bad[0] = 3
        assertNull(PentagoRules.decodeState(encodeState(bad, 1, false, 0)))
        assertNull(PentagoRules.decodeState(encodeState(empty, 3, false, 0)))
        assertNull(PentagoRules.decodeState(encodeState(empty, 1, false, 1)))
        assertNull(PentagoRules.decodeState(encodeState(empty, 1, false, 2)))
        // 棋子数差超过 1
        val many = emptyBoard(); for (c in 0..4) many[c] = 1
        assertNull(PentagoRules.decodeState(encodeState(many, 1, false, 0)))
        // 未结束却已有五连
        val undecidedWin = win.copyOf()
        val c2 = undecidedWin.count { it == 1 }; val c3 = undecidedWin.count { it == 2 }
        assertTrue(c2 == 5 && c3 == 4)
        assertNull(PentagoRules.decodeState(encodeState(undecidedWin, 1, false, 0)))
        // 结束但声称的胜者没有五连
        val noWin = emptyBoard()
        noWin[0] = 1; noWin[1] = 1; noWin[30] = 2; noWin[31] = 2
        assertNull(PentagoRules.decodeState(encodeState(noWin, 1, true, 1)))
        assertNull(PentagoRules.decodeState(encodeState(noWin, 1, true, 2)))
        // 结束平局但不满足满盘无五连
        assertNull(PentagoRules.decodeState(encodeState(noWin, 1, true, 0)))
        assertNull(PentagoRules.decodeState(encodeState(win, 1, true, 0)))
        // 双方同时五连：胜者必须是最后落子方（turn）
        val both = emptyBoard()
        for (c in 0..4) both[c] = 1
        for (c in 30..34) both[c] = 2
        assertNotNull(PentagoRules.decodeState(encodeState(both, 1, true, 1)))
        assertNotNull(PentagoRules.decodeState(encodeState(both, 2, true, 2)))
        assertNull(PentagoRules.decodeState(encodeState(both, 2, true, 1)))
        assertNull(PentagoRules.decodeState(encodeState(both, 1, true, 2)))
        // 棋盘已满但未结束
        val full = IntArray(36) { if (it % 2 == 0) 1 else 2 }
        assertNull(PentagoRules.decodeState(encodeState(full, 1, false, 0)))
    }

    @Test fun aiFindsRotationOnlyFiveNotJustPlacement() {
        // 红方：row0 有 3,4；q0 底行有 12,13,14。落子 5 后把 q0 顺时针转，12,13,14 转到 0,1,2 形成 0..4 五连。
        val b = emptyBoard()
        for (c in intArrayOf(3, 4, 12, 13, 14)) b[c] = 1
        for (c in intArrayOf(24, 25, 30, 31, 32)) b[c] = 2
        assertFalse("落子前不应已有五连", PentagoRules.hasFive(b, 1))
        val before = b.copyOf()
        val m = PentagoAi.bestMove(b, 1, 2, 400L)
        assertNotNull(m)
        assertArrayEquals("AI 不得修改输入棋盘", before, b)
        val after = PentagoRules.applyMove(b, 1, m!!)
        assertTrue("必须找到靠旋转成五的一步杀", PentagoRules.hasFive(after, 1))
    }

    @Test fun aiFindsRotationWinForSide2() {
        val b = emptyBoard()
        for (c in intArrayOf(3, 4, 12, 13, 14)) b[c] = 2
        for (c in intArrayOf(24, 25, 30, 31, 32)) b[c] = 1
        val m = PentagoAi.bestMove(b, 2, 1, 300L)
        assertNotNull(m)
        val after = PentagoRules.applyMove(b, 2, m!!)
        assertTrue(PentagoRules.hasFive(after, 2))
    }

    @Test fun aiBlocksOpponentFourThreatWhenNoOwnWin() {
        val b = emptyBoard()
        // 蓝方 row1: 6,7,8,9 四缺一（10），轮到红方必须防
        for (c in intArrayOf(6, 7, 8, 9)) b[c] = 2
        for (c in intArrayOf(0, 5, 30, 35)) b[c] = 1
        assertTrue("构造局面：蓝方有一步杀", hasAnyImmediateWin(b, 2))
        assertFalse("构造局面：红方没有立即获胜", hasAnyImmediateWin(b, 1))
        val before = b.copyOf()
        val m = PentagoAi.bestMove(b, 1, 2, 500L)
        assertNotNull(m)
        assertArrayEquals(before, b)
        assertTrue("落点必须为空", b[m!!.cell] == 0)
        val after = PentagoRules.applyMove(b, 1, m)
        assertFalse("红方走完必须消除蓝方一步杀", hasAnyImmediateWin(after, 2))
    }

    @Test fun allLevelsReturnLegalMovesAndRespectBudgetOnMidgame() {
        val b = emptyBoard()
        // 构造中等复杂度局面（双方各 5 子，无五连）：红分散、蓝分散但互相牵制
        for (c in intArrayOf(0, 7, 12, 20, 33)) b[c] = 1
        for (c in intArrayOf(2, 8, 15, 25, 34)) b[c] = 2
        val before = b.copyOf()
        val budgets = longArrayOf(150L, 400L, 500L)
        for (lv in 0..2) {
            val t0 = System.nanoTime()
            val m = PentagoAi.bestMove(b, 1, lv, budgets[lv])
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertNotNull("等级 $lv 必须返回着法", m)
            assertTrue("等级 $lv 超时过多: ${ms}ms", ms < budgets[lv] + 1600)
            assertTrue("落点必须为空", b[m!!.cell] == 0)
            assertTrue(m.quadrant in 0..3)
            assertArrayEquals("不得修改输入", before, b)
            // 同一局面重复调用应确定且合法
            val m2 = PentagoAi.bestMove(b, 1, lv, budgets[lv])
            assertEquals(m, m2)
        }
    }

    @Test fun aiMovesStayLegalThroughSelfPlayUntilGameEnds() {
        val rnd = Random(20261221)
        val b = emptyBoard()
        var side = 1
        var plies = 0
        var finished = false
        while (plies < 40) {
            val before = b.copyOf()
            val m = PentagoAi.bestMove(b, side, 0, 40L)
            assertNotNull(m)
            assertArrayEquals(before, b)
            assertTrue("AI 选了已占格 ${m!!.cell}", b[m.cell] == 0)
            val after = PentagoRules.applyMove(b, side, m)
            for (i in 0 until 36) b[i] = after[i]
            val w = PentagoRules.winnerAfter(b, side)
            plies++
            if (w != 0) { finished = true; assertTrue(PentagoRules.hasFive(b, w)); break }
            if (b.none { it == 0 }) { finished = true; assertEquals(0, w); break }
            side = 3 - side
        }
        assertTrue("自对弈应在 40 手内结束，实际 $plies 手", finished)
        val diff = kotlin.math.abs(b.count { it == 1 } - b.count { it == 2 })
        assertTrue("棋子数差必须合法", diff <= 1)
        // 随机挑若干非终局局面也能返回合法着法
        val randomBoard = emptyBoard()
        var placed = 0
        while (placed < 14) {
            val cell = rnd.nextInt(36)
            if (randomBoard[cell] == 0) {
                randomBoard[cell] = if (placed % 2 == 0) 1 else 2
                placed++
            }
        }
        if (!PentagoRules.hasFive(randomBoard, 1) && !PentagoRules.hasFive(randomBoard, 2)) {
            val m = PentagoAi.bestMove(randomBoard, 1, 1, 250L)
            assertNotNull(m)
            assertTrue(randomBoard[m!!.cell] == 0)
        }
    }

    @Test fun aiNeverMissesImmediateWinOnRandomBoards() {
        val rnd = Random(77123)
        var testedWins = 0
        for (n in 0 until 80) {
            val b = emptyBoard()
            // 随机放 4~8 个红子和相同/相差 1 的蓝子，保证无现成五连
            val cells = (0 until 36).shuffled(rnd)
            val count = 4 + rnd.nextInt(5)
            var idx = 0
            for (k in 0 until count) { b[cells[idx++]] = 1 }
            for (k in 0 until count) { b[cells[idx++]] = 2 }
            if (PentagoRules.hasFive(b, 1) || PentagoRules.hasFive(b, 2)) continue
            for (side in intArrayOf(1, 2)) {
                val winExists = hasAnyImmediateWin(b, side)
                if (!winExists) continue
                val before = b.copyOf()
                val m = PentagoAi.bestMove(b, side, 0, 60L)
                assertNotNull(m)
                assertArrayEquals(before, b)
                val after = PentagoRules.applyMove(b, side, m!!)
                assertTrue("局面存在一步杀时 AI 必须立刻走成五连", PentagoRules.hasFive(after, side))
                testedWins++
            }
        }
        assertTrue("随机样本里应覆盖到足够多的一步杀局面: $testedWins", testedWins >= 10)
    }
}