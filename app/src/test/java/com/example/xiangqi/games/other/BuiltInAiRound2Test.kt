package com.example.xiangqi.games.other

import com.example.xiangqi.games.connect6.Connect6Ai
import com.example.xiangqi.games.connect6.Connect6GameManager
import com.example.xiangqi.games.popular.Game2048Ai
import com.example.xiangqi.games.popular.TetrisAi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 第二轮内置 AI 深度优化回归测试。 */
class BuiltInAiRound2Test {

    // ---------- 德州扑克 ----------
    @Test
    fun texasHoldemRiverExactEnumerationAndDecisions() {
        val aa = listOf(PokerCard(14, 0), PokerCard(14, 1))
        val river = listOf(
            PokerCard(2, 2), PokerCard(7, 1), PokerCard(9, 3),
            PokerCard(11, 0), PokerCard(13, 2)
        )
        val e1 = TexasHoldemAi.winRate(aa, river, 5, Random(1))
        val e2 = TexasHoldemAi.winRate(aa, river, 600, Random(99))
        assertEquals("河牌圈应精确枚举，结果不随迭代次数/随机种子变化", e1, e2, 0.0)
        assertTrue(e1 in 0.0..1.0)

        val sfHole = listOf(PokerCard(7, 0), PokerCard(8, 0))
        val sfBoard = listOf(
            PokerCard(5, 0), PokerCard(6, 0), PokerCard(9, 0),
            PokerCard(2, 2), PokerCard(3, 1)
        )
        assertEquals(1.0, TexasHoldemAi.winRate(sfHole, sfBoard, 5, Random(3)), 1e-12)

        // 牌型细分比较：A 满条 > K 满条，A/K 带 Q 踢脚 > A/K 带 J 踢脚，最小顺 < 6 高顺
        val acesFull = listOf(
            PokerCard(14, 0), PokerCard(14, 1), PokerCard(14, 2),
            PokerCard(13, 0), PokerCard(13, 1), PokerCard(2, 2), PokerCard(3, 3)
        )
        val kingsFull = listOf(
            PokerCard(13, 0), PokerCard(13, 1), PokerCard(13, 2),
            PokerCard(14, 0), PokerCard(14, 1), PokerCard(2, 2), PokerCard(3, 3)
        )
        assertTrue(TexasHoldemEval.evaluate7(acesFull) > TexasHoldemEval.evaluate7(kingsFull))
        val akq = listOf(
            PokerCard(14, 0), PokerCard(14, 1), PokerCard(13, 2),
            PokerCard(13, 3), PokerCard(12, 0), PokerCard(2, 1), PokerCard(3, 2)
        )
        val akj = listOf(
            PokerCard(14, 0), PokerCard(14, 1), PokerCard(13, 2),
            PokerCard(13, 3), PokerCard(11, 0), PokerCard(2, 1), PokerCard(3, 2)
        )
        assertTrue(TexasHoldemEval.evaluate7(akq) > TexasHoldemEval.evaluate7(akj))
        val wheel = listOf(
            PokerCard(14, 0), PokerCard(2, 1), PokerCard(3, 2),
            PokerCard(4, 3), PokerCard(5, 0), PokerCard(13, 1), PokerCard(12, 2)
        )
        val sixHigh = listOf(
            PokerCard(6, 0), PokerCard(2, 1), PokerCard(3, 2),
            PokerCard(4, 3), PokerCard(5, 0), PokerCard(13, 1), PokerCard(12, 2)
        )
        assertTrue(TexasHoldemEval.evaluate7(sixHigh) > TexasHoldemEval.evaluate7(wheel))

        val nutsHole = listOf(PokerCard(14, 0), PokerCard(13, 0))
        val nutsBoard = listOf(
            PokerCard(12, 0), PokerCard(11, 0), PokerCard(10, 0),
            PokerCard(2, 1), PokerCard(3, 2)
        )
        assertEquals(
            TexasHoldemAi.Action.RAISE,
            TexasHoldemAi.decide(nutsHole, nutsBoard, 100, 300, true, 1000, 1, 2, Random(5))
        )
        val junk = listOf(PokerCard(7, 2), PokerCard(2, 3))
        val junkBoard = listOf(
            PokerCard(14, 0), PokerCard(13, 1), PokerCard(11, 2),
            PokerCard(9, 3), PokerCard(4, 0)
        )
        assertEquals(
            "无听牌的弱牌面对免费过牌应过牌，不应乱加注",
            TexasHoldemAi.Action.CALL,
            TexasHoldemAi.decide(junk, junkBoard, 0, 100, true, 1000, 0, 2, Random(5))
        )
    }

    // ---------- 播棋 ----------
    @Test
    fun owareMasterSearchIsPureLegalAndResponsive() {
        val board = OwareRules.initial()
        val copy = board.copyOf()
        val t0 = System.nanoTime()
        val mv = OwareAi.bestMove(board, 0, 0, 1, 2, 700L)
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("初始局面大师档应返回合法着法", mv in OwareRules.legalMoves(board, 1))
        assertArrayEquals("AI 不应修改传入棋盘", copy, board)
        assertTrue("播棋大师档不应卡死，实际 ${ms}ms", ms < 2000L)

        // 随机走一段中局后再搜一次，覆盖置换表、连吃与终局判断
        var b = OwareRules.initial()
        var c1 = 0
        var c2 = 0
        var side = 1
        val rng = Random(42)
        repeat(10) {
            if (OwareRules.captureWinner(c1, c2) == 0) {
                val moves = OwareRules.legalMoves(b, side)
                if (moves.isNotEmpty()) {
                    val res = OwareRules.applyMove(b, moves[rng.nextInt(moves.size)], side)
                    if (res != null) {
                        b = res.board
                        if (side == 1) c1 += res.gain else c2 += res.gain
                    }
                }
                side = 3 - side
            }
        }
        val legal = OwareRules.legalMoves(b, side)
        if (legal.isNotEmpty()) {
            val m2 = OwareAi.bestMove(b, c1, c2, side, 2, 500L)
            assertTrue(m2 in legal)
        }
    }

    // ---------- Pentago ----------
    @Test
    fun pentagoMasterSearchIsPureAndLegal() {
        val board = IntArray(36)
        board[14] = 1; board[15] = 2
        board[21] = 1; board[22] = 2
        val copy = board.copyOf()
        val t0 = System.nanoTime()
        val mv = PentagoAi.bestMove(board, 1, 2, 500L)
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertNotNull(mv)
        assertTrue(copy.contentEquals(board))
        // 落点必须是空格，且旋转后棋盘合法（不会凭空改变棋子数）
        assertEquals(0, board[mv!!.cell])
        val after = PentagoRules.applyMove(board, 1, mv)
        assertEquals(5, after.count { it != 0 })
        assertTrue("旋转五子棋大师档搜索不应卡死，实际 ${ms}ms", ms < 2000L)
    }

    // ---------- 点格棋 ----------
    @Test
    fun dotsBoxesMasterSafeMoveAndExactEndgame() {
        val edges = BooleanArray(40)
        val owners = IntArray(16)
        val copyE = edges.copyOf()
        val copyO = owners.copyOf()
        val t0 = System.nanoTime()
        val pick = DotsBoxesAi.bestEdge(edges, owners, 1, 2, 400L, Random(7))
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertTrue(pick in DotsBoxesRules.availableEdges(edges))
        assertEquals("开局不应白送三边格", 0, DotsBoxesRules.boxesGainedBy(edges, owners, pick))
        assertArrayEquals(copyE, edges)
        assertArrayEquals(copyO, owners)
        assertTrue("点格棋大师档不应卡死，实际 ${ms}ms", ms < 2000L)

        // 只剩一条边时走残局精确求解，必须选中该边
        val endEdges = BooleanArray(40) { true }
        val lastEdge = DotsBoxesRules.hEdge(4, 0)
        endEdges[lastEdge] = false
        val endOwners = IntArray(16)
        for (lv in 0..2) {
            assertEquals(lastEdge, DotsBoxesAi.bestEdge(endEdges, endOwners, 1, lv, 300L, Random(2)))
        }
        assertEquals(1, DotsBoxesRules.boxesGainedBy(endEdges, endOwners, lastEdge))
    }

    // ---------- 翻棋 ----------
    @Test
    fun banqiFindsFreeCaptureWithoutMutatingState() {
        val s = BanqiRules.newNormal(0, java.util.Random(3), firstSide = 1)
        s.hidden.fill(true)
        val from = 3 * BanqiRules.COLS + 1
        val to = 3 * BanqiRules.COLS + 2
        s.hidden[from] = false
        s.piece[from] = BanqiRules.code(1, BanqiRules.CHARIOT)
        s.hidden[to] = false
        s.piece[to] = BanqiRules.code(2, BanqiRules.HORSE)
        s.turn = 0
        s.quietPlies = 0
        s.winner = -1
        val pieceCopy = s.piece.copyOf()
        val hiddenCopy = s.hidden.copyOf()
        val sideCopy = s.sideOf.copyOf()
        val quietCopy = s.quietPlies

        val mv = BanqiAi.chooseMove(s, 0, 2)
        assertNotNull(mv)
        assertFalse("红车应直接吃掉相邻黑马而不是翻棋", mv!!.isFlip)
        assertEquals(from, mv.from)
        assertEquals(to, mv.to)
        assertArrayEquals(pieceCopy, s.piece)
        assertArrayEquals(hiddenCopy, s.hidden)
        assertArrayEquals(sideCopy, s.sideOf)
        assertEquals(quietCopy, s.quietPlies)
        assertEquals(0, s.turn)
    }

    // ---------- 六子棋 ----------
    @Test
    fun connect6BlocksFourTwoKillAndWinsImmediately() {
        val n = Connect6GameManager.SIZE
        // 白棋 4 子 + 两端 2 空（4+2 窗）：黑棋若不占其中一端，白棋下一回合两子直接连六。
        val board = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        for (c in 5..8) board[9][c] = Connect6GameManager.WHITE
        board[0][0] = Connect6GameManager.BLACK
        val copy = Array(n) { board[it].copyOf() }
        val moves = Connect6Ai.bestMoves(board, Connect6GameManager.BLACK, 2)
        assertEquals(2, moves.size)
        assertEquals(2, moves.toSet().size)
        assertTrue("必须拆掉白棋 4+2 必杀窗，实际 $moves",
            moves.any { it == (9 to 4) || it == (9 to 9) })
        for (r in 0 until n) assertTrue(copy[r].contentEquals(board[r]))

        // 己方已有 5 连两端成六：必须直接连六
        val b2 = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        for (c in 5..9) b2[9][c] = Connect6GameManager.BLACK
        b2[0][0] = Connect6GameManager.WHITE
        val wins = Connect6Ai.bestMoves(b2, Connect6GameManager.BLACK, 2)
        assertEquals(setOf(9 to 4, 9 to 10), wins.toSet())

        // 对手已有两个单子成六点：两子必须全部堵住
        val b3 = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        for (c in 5..9) b3[9][c] = Connect6GameManager.WHITE
        b3[0][0] = Connect6GameManager.BLACK
        val blocks = Connect6Ai.bestMoves(b3, Connect6GameManager.BLACK, 2)
        assertEquals(setOf(9 to 4, 9 to 10), blocks.toSet())
    }

    // ---------- 2048 ----------
    @Test
    fun game2048SlideAllDirectionsAndOneMergeRule() {
        val g = Array(4) { IntArray(4) }
        g[0] = intArrayOf(2, 2, 2, 2)
        g[1] = intArrayOf(4, 4, 8, 8)
        g[2] = intArrayOf(2, 4, 8, 0)
        g[3] = intArrayOf(2, 2, 4, 4)
        val left = Game2048Ai.slide(g, 0)!!
        assertEquals(listOf(4, 4, 0, 0), left.grid[0].toList())
        assertEquals(listOf(8, 16, 0, 0), left.grid[1].toList())
        assertEquals(listOf(2, 4, 8, 0), left.grid[2].toList())
        assertEquals(listOf(4, 8, 0, 0), left.grid[3].toList())
        assertEquals(4 + 4 + 8 + 16 + 4 + 8, left.gain)

        val right = Game2048Ai.slide(g, 2)!!
        assertEquals(listOf(0, 0, 4, 4), right.grid[0].toList())
        assertEquals(listOf(0, 0, 8, 16), right.grid[1].toList())

        val col = Array(4) { IntArray(4) }
        col[0][0] = 2; col[1][0] = 2; col[2][0] = 4; col[3][0] = 4
        val down = Game2048Ai.slide(col, 3)!!
        assertEquals(listOf(0, 0, 4, 8), down.grid.map { it[0] })
        assertEquals(12, down.gain)
        val up = Game2048Ai.slide(col, 1)!!
        assertEquals(listOf(4, 8, 0, 0), up.grid.map { it[0] })
        assertEquals(12, up.gain)
    }

    // ---------- 俄罗斯方块 ----------
    @Test
    fun tetrisAllSevenPiecesFindLegalPlacement() {
        val shapes = listOf(
            listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1) to 1,          // I
            listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1) to 2,          // O
            listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1) to 3,          // T
            listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1) to 4,          // S
            listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1) to 5,          // Z
            listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1) to 6,          // J
            listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1) to 7           // L
        )
        for ((shape, color) in shapes) {
            val board = Array(20) { IntArray(10) }
            val plan = TetrisAi.bestPlacement(board, shape, color)
            assertNotNull("方块 $color 在空棋盘应找到落点", plan)
            val p = plan!!
            assertEquals(TetrisAi.rotatedShape(shape, color, p.rotateSteps), p.shape)
            assertTrue(p.targetX >= 0)
            assertTrue(p.targetY >= 0)
            for ((x, y) in p.shape) {
                assertTrue(x + p.targetX in 0 until TetrisAi.COLS)
                assertTrue(y + p.targetY in 0 until TetrisAi.ROWS)
            }
            assertEquals(20 - (p.shape.maxOf { it.second } + 1), p.targetY)
            for (r in 0 until 20) assertArrayEquals(IntArray(10), board[r])
        }
    }
}