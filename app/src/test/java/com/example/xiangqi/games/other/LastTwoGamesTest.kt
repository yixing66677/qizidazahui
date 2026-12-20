package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第 8 轮（最后两项）：九子棋与井字棋的规则、AI 与提示逻辑回归测试。 */
class LastTwoGamesTest {

    // ---------------- 井字棋 ----------------
    private fun ticTacToeHumanCanForceWin(board: IntArray): Boolean {
        val w = TicTacToeLogic.winner(board)
        if (w == TicTacToeLogic.HUMAN) return true
        if (w == TicTacToeLogic.AI || TicTacToeLogic.isFull(board)) return false
        for (i in 0..8) {
            if (board[i] != TicTacToeLogic.EMPTY) continue
            board[i] = TicTacToeLogic.HUMAN
            if (TicTacToeLogic.winner(board) == TicTacToeLogic.HUMAN) { board[i] = TicTacToeLogic.EMPTY; return true }
            if (!TicTacToeLogic.isFull(board)) {
                val ai = TicTacToeLogic.bestMove(board, TicTacToeLogic.AI)
                if (ai >= 0) {
                    board[ai] = TicTacToeLogic.AI
                    if (TicTacToeLogic.winner(board) != TicTacToeLogic.AI && ticTacToeHumanCanForceWin(board)) {
                        board[ai] = TicTacToeLogic.EMPTY
                        board[i] = TicTacToeLogic.EMPTY
                        return true
                    }
                    board[ai] = TicTacToeLogic.EMPTY
                }
            }
            board[i] = TicTacToeLogic.EMPTY
        }
        return false
    }

    @Test fun ticTacToeAiTakesImmediateWin() {
        // O 在 0、1，下 2 直接成三；X 在 3、7 无直接胜点
        val b = intArrayOf(2, 2, 0, 1, 0, 0, 0, 1, 0)
        assertEquals(2, TicTacToeLogic.bestMove(b, TicTacToeLogic.AI))
    }

    @Test fun ticTacToeAiBlocksHumanThreat() {
        // X 在 0、1 威胁 2；O 只有中心 4，没有立即获胜点，必须堵 2
        val b = intArrayOf(1, 1, 0, 0, 2, 0, 0, 0, 0)
        assertEquals(2, TicTacToeLogic.bestMove(b, TicTacToeLogic.AI))
    }

    @Test fun ticTacToeAiNeverLosesExhaustive() {
        // 穷举人类所有落点选择，修复后的 O 不应存在任何被 X 强制获胜的分支
        assertFalse(ticTacToeHumanCanForceWin(IntArray(9)))
    }

    @Test fun ticTacToeNoMutationAndTerminalGuard() {
        val b = intArrayOf(1, 1, 0, 0, 2, 0, 0, 0, 0)
        val copy = b.copyOf()
        TicTacToeLogic.bestMove(b, TicTacToeLogic.HUMAN)
        assertTrue(b.contentEquals(copy))
        val won = intArrayOf(1, 1, 1, 2, 2, 0, 0, 0, 0)
        assertEquals(-1, TicTacToeLogic.bestMove(won, TicTacToeLogic.AI))
        assertEquals(TicTacToeLogic.HUMAN, TicTacToeLogic.winner(won))
    }

    @Test fun ticTacToeHintTakesWinAndBlocks() {
        // 提示（人类 X）：有胜点先取胜点
        val win = intArrayOf(1, 1, 0, 0, 2, 0, 0, 0, 2)
        assertEquals(2, TicTacToeLogic.bestMove(win, TicTacToeLogic.HUMAN))
        // 自己无胜点时，必须堵住 O 的 0-1-2 三连威胁
        val block = intArrayOf(2, 2, 0, 0, 1, 0, 0, 0, 0)
        assertEquals(2, TicTacToeLogic.bestMove(block, TicTacToeLogic.HUMAN))
        assertEquals("第1行 第3列", TicTacToeLogic.moveName(2))
    }

    // ---------------- 九子棋 ----------------
    @Test fun nineMensMorrisTopologyIsSymmetricAndComplete() {
        val adj = NineMensMorrisRules.ADJ
        assertEquals(24, adj.size)
        for (i in 0..23) {
            assertFalse(adj[i].contains(i))
            for (j in adj[i]) {
                assertTrue("邻接必须双向", adj[j].contains(i))
                assertTrue(j in 0..23)
            }
            assertEquals("邻接不应重复", adj[i].size, adj[i].toSet().size)
        }
        assertEquals(16, NineMensMorrisRules.LINES.size)
        val lineKeys = HashSet<List<Int>>()
        for (l in NineMensMorrisRules.LINES) {
            assertEquals(3, l.size)
            assertTrue("每条线三个点必须首尾相连", adj[l[0]].contains(l[1]) && adj[l[1]].contains(l[2]))
            assertTrue(lineKeys.add(l.toList().sorted()))
        }
    }

    @Test fun nineMensMorrisMillProtectionAndAllInMillsException() {
        val b = IntArray(24)
        b[0] = 1; b[1] = 1; b[2] = 1       // 黑方成三
        b[6] = 1                           // 黑方还有一颗散子可被吃
        b[9] = 2; b[10] = 2; b[14] = 2     // 白方散子
        val rem = NineMensMorrisRules.removable(b, 1)
        assertTrue("成三中的黑子不能被吃", rem.none { it in 0..2 })
        assertEquals(setOf(6), rem.toSet())

        // 白方所有子都在三连里时，允许拆掉任意一颗
        val allMill = IntArray(24)
        allMill[3] = 2; allMill[4] = 2; allMill[5] = 2
        allMill[6] = 1; allMill[11] = 1; allMill[15] = 1
        assertEquals(setOf(3, 4, 5), NineMensMorrisRules.removable(allMill, 2).toSet())
    }

    @Test fun nineMensMorrisFlyingOnlyWithThreePiecesInMovingPhase() {
        val b = IntArray(24)
        b[0] = 1; b[1] = 1; b[3] = 1       // 黑方恰好 3 子，且不在同一直线
        val movingHand = intArrayOf(0, 0)
        val fly = NineMensMorrisRules.canMoveFrom(b, movingHand, 0)
        assertEquals("三子飞行可去任意空点", 21, fly.size)
        assertTrue(fly.contains(23))

        b[6] = 1                           // 4 子时不能飞，只能沿邻接线走
        val walk = NineMensMorrisRules.canMoveFrom(b, movingHand, 6)
        assertEquals(listOf(7, 11), walk)

        val placingHand = intArrayOf(1, 0) // 仍在摆子阶段，即便盘面只有 3 子也不能飞
        assertEquals(listOf(9), NineMensMorrisRules.canMoveFrom(b, placingHand, 0).filter { it == 9 })
        assertFalse(NineMensMorrisRules.canMoveFrom(b.copyOf().also { it[6] = 0 }, placingHand, 0).contains(23))
    }

    @Test fun nineMensMorrisBlockadeAndPlacementMoves() {
        val b = IntArray(24)
        b[0] = 1; b[1] = 1; b[2] = 1; b[3] = 1
        b[9] = 2; b[4] = 2; b[14] = 2; b[10] = 2
        val movingHand = intArrayOf(0, 0)
        assertFalse("4 子黑方被彻底堵死", NineMensMorrisRules.hasAnyMove(b, movingHand, 1))
        assertTrue(NineMensMorrisRules.hasAnyMove(b, movingHand, 2))
        val placingHand = intArrayOf(1, 0)
        assertTrue("摆子阶段有空位就能落子", NineMensMorrisRules.hasAnyMove(b, placingHand, 1))
    }

    @Test fun nineMensMorrisQuietPliesOnlyCountInMovingPhase() {
        val placing = intArrayOf(2, 1)
        val moving = intArrayOf(0, 0)
        assertEquals(0, NineMensMorrisRules.advanceQuietPlies(17, captured = false, placed = true, hand = placing))
        assertEquals(0, NineMensMorrisRules.advanceQuietPlies(17, captured = true, placed = true, hand = moving))
        assertEquals(0, NineMensMorrisRules.advanceQuietPlies(17, captured = false, placed = true, hand = moving))
        assertEquals(18, NineMensMorrisRules.advanceQuietPlies(17, captured = false, placed = false, hand = moving))
        assertEquals(0, NineMensMorrisRules.advanceQuietPlies(17, captured = true, placed = false, hand = moving))
    }

    @Test fun nineMensMorrisAiFlightMoveIsLegal() {
        val b = IntArray(24)
        b[0] = 2; b[3] = 2; b[8] = 2
        b[4] = 1; b[7] = 1; b[14] = 1
        val hand = intArrayOf(0, 0)
        val mv = NineMensMorrisAi.bestMove(b, hand, 2, 4, 400L)
        assertNotNull(mv)
        assertTrue(mv!!.from in 0..23)
        assertTrue(b[mv.from] == 2)
        assertTrue(NineMensMorrisRules.canMoveFrom(b, hand, mv.from).contains(mv.to))
    }
}