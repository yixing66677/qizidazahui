package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NicheBoardLogicTest {
    // ---------- Hex ----------
    @Test fun hexRulesAndAi() {
        val empty = IntArray(HexRules.CELLS)
        val n = HexRules.N
        val red = IntArray(HexRules.CELLS)
        for (c in 0 until n) red[4 * n + c] = 1
        assertTrue(HexRules.hasWon(red, 1)); assertFalse(HexRules.hasWon(red, 2))
        red[4 * n + 3] = 0
        assertFalse(HexRules.hasWon(red, 1))
        val blue = IntArray(HexRules.CELLS)
        for (r in 0 until n) blue[r * n + 2] = 2
        assertTrue(HexRules.hasWon(blue, 2))
        // 空盘优先中心
        assertEquals(4 * n + 4, HexAi.bestMove(empty, 1, 0, 200L, Random(1)))
        // 红方一步制胜（可能有多个成线点，验证结果确实成线）
        val win = IntArray(HexRules.CELLS)
        for (c in 0 until n - 1) win[3 * n + c] = 1
        val winMove = HexAi.bestMove(win, 1, 1, 300L, Random(2))
        assertTrue(winMove in 0 until HexRules.CELLS && win[winMove] == 0)
        win[winMove] = 1
        assertTrue(HexRules.hasWon(win, 1))
        // 蓝方差一步，红方必须堵
        val block = IntArray(HexRules.CELLS)
        for (r in 0 until n - 1) block[r * n + 2] = 2
        block[0] = 1
        assertEquals((n - 1) * n + 2, HexAi.bestMove(block, 1, 1, 300L, Random(3)))
    }

    // ---------- Quoridor ----------
    @Test fun quoridorRulesAndAi() {
        val h = BooleanArray(64); val v = BooleanArray(64)
        // 直跳与绕跳
        val pawns = intArrayOf(4 * 9 + 4, 4 * 9 + 5)
        val jump = QuoridorRules.pawnMoves(pawns[0], pawns[1], h, v)
        assertTrue(jump.contains(4 * 9 + 6))
        v[4 * 8 + 5] = true // 挡住直跳落点 (4,6) 之间的竖墙
        val sideJump = QuoridorRules.pawnMoves(pawns[0], pawns[1], h, v)
        assertFalse(sideJump.contains(4 * 9 + 6))
        assertTrue(sideJump.contains(3 * 9 + 5) && sideJump.contains(5 * 9 + 5))
        v[4 * 8 + 5] = false
        // 不放死路规则：底部封到只剩第 8 列
        val h2 = BooleanArray(64)
        for (c in intArrayOf(0, 2, 4)) h2[7 * 8 + c] = true // 合法首尾相接：封住第 0~5 列，6~8 列仍通
        val p0 = QuoridorRules.initialPawns(); val w0 = QuoridorRules.initialWallsLeft()
        assertTrue(QuoridorRules.canPlaceWall(0, 7, 6, p0, h2, BooleanArray(64), w0, 1))
        h2[7 * 8 + 6] = true // 再封 6~7 列，仅第 8 列可通行
        assertFalse("与 wc4 相邻重叠的槽位应禁止", QuoridorRules.canPlaceWall(0, 7, 5, p0, h2, BooleanArray(64), w0, 1))
        assertFalse("与 wc6 相邻重叠的槽位应禁止", QuoridorRules.canPlaceWall(0, 7, 7, p0, h2, BooleanArray(64), w0, 1))
        // 交叉冲突 & 重叠冲突
        val h3 = BooleanArray(64); val v3 = BooleanArray(64)
        assertTrue(QuoridorRules.canPlaceWall(0, 3, 3, p0, h3, v3, w0, 1))
        QuoridorRules.applyWall(0, 3, 3, h3, v3)
        assertFalse(QuoridorRules.canPlaceWall(1, 3, 3, p0, h3, v3, w0, 1))
        assertFalse(QuoridorRules.canPlaceWall(0, 3, 3, p0, h3, v3, w0, 1))
        // 墙用完不能放
        val noWalls = intArrayOf(0, 10)
        assertFalse(QuoridorRules.canPlaceWall(0, 0, 0, p0, BooleanArray(64), BooleanArray(64), noWalls, 1))
        // 蓝方必须拦住离底线只差一步的红方
        val p2 = intArrayOf(1 * 9 + 0, 0 * 9 + 4)
        val mv = QuoridorAi.bestMove(p2, intArrayOf(10, 10), BooleanArray(64), BooleanArray(64), 2, 1, 500L)
        assertNotNull(mv)
        assertTrue("move=$mv", mv!!.isWall)
        val hh = BooleanArray(64); val vv = BooleanArray(64)
        QuoridorRules.applyWall(mv.wallKind, mv.wr, mv.wc, hh, vv)
        assertTrue(QuoridorRules.bfsDist(p2[0], 0, hh, vv) > 1)
    }

    // ---------- Havannah 成环 ----------
    @Test fun havannahRingWinRule() {
        val center = HavannahRules.CENTER
        val ring = IntArray(61)
        for (nb in HavannahRules.NEIGHBORS[center]) ring[nb] = 1
        assertTrue("六颗子围住中心空格应判成环获胜", HavannahRules.hasWon(ring, 1))
        ring[center] = 2
        assertTrue("围住对方棋子同样算环", HavannahRules.hasWon(ring, 1))
        // 三颗互相紧邻的子是三角形，围不住任何格子，不算赢
        val triangle = IntArray(61)
        val nbs = HavannahRules.NEIGHBORS[center]
        triangle[center] = 1; triangle[nbs[0]] = 1; triangle[nbs[1]] = 1
        assertFalse("三子三角形不算环", HavannahRules.hasWon(triangle, 1))
        // 盘面内部一条直链没碰三边/两角，也没围住格子，不算赢
        val chain = IntArray(61)
        for (q in -2..2) chain[HavannahRules.indexOf(q, 0)] = 1
        assertFalse("普通直链不算赢", HavannahRules.hasWon(chain, 1))
    }

    // ---------- Havannah ----------
    @Test fun havannahRulesAndAi() {
        assertEquals(61, HavannahRules.CELL_COUNT)
        assertEquals(6, HavannahRules.CORNERS.toSet().size)
        // 沿一条边连接相邻两个角
        val edgeWin = IntArray(61)
        val c0 = HavannahRules.CORNERS[0]; val c1 = HavannahRules.CORNERS[1]
        for (r in 0 downTo -4) {
            val idx = HavannahRules.indexOf(4, r)
            assertTrue(idx >= 0); edgeWin[idx] = 1
        }
        assertTrue(HavannahRules.hasWon(edgeWin, 1)); assertFalse(HavannahRules.hasWon(edgeWin, 2))
        // 连三条边（不碰角）：依次靠近 q=4、q+r=4、r=4 三条边
        val threeEdges = IntArray(61)
        val path = listOf(4 to -1, 3 to 0, 3 to 1, 2 to 2, 1 to 3, 0 to 3, -1 to 4)
        for ((q, r) in path) {
            val idx = HavannahRules.indexOf(q, r)
            assertTrue("cell $q,$r", idx >= 0)
            threeEdges[idx] = 1
        }
        assertTrue(HavannahRules.hasWon(threeEdges, 1))
        threeEdges[HavannahRules.indexOf(2, 2)] = 0
        assertFalse(HavannahRules.hasWon(threeEdges, 1))
        // 没连成两角/三边不算赢
        val partial = IntArray(61)
        partial[c0] = 1; partial[HavannahRules.indexOf(4, -1)] = 1; partial[c1] = 1
        assertFalse(HavannahRules.hasWon(partial, 1))
        // 一步成角胜：已占 (4,0),(4,-1),(4,-2),(4,-3)，补 (4,-4) 连起角 0 与角 1
        val b = IntArray(61)
        b[HavannahRules.indexOf(4, 0)] = 1
        b[HavannahRules.indexOf(4, -1)] = 1
        b[HavannahRules.indexOf(4, -2)] = 1
        b[HavannahRules.indexOf(4, -3)] = 1
        b[HavannahRules.indexOf(0, 0)] = 2
        val target = HavannahRules.indexOf(4, -4)
        assertEquals(target, HavannahAi.bestMove(b, 1, 1, 250L, Random(4)))
        // 对手差一步成角，AI 必须堵
        val b2 = IntArray(61)
        b2[HavannahRules.indexOf(4, 0)] = 2
        b2[HavannahRules.indexOf(4, -1)] = 2
        b2[HavannahRules.indexOf(4, -2)] = 2
        b2[HavannahRules.indexOf(4, -3)] = 2
        b2[HavannahRules.indexOf(0, 0)] = 1
        assertEquals(target, HavannahAi.bestMove(b2, 1, 1, 250L, Random(5)))
    }

    // ---------- Pentago ----------
    @Test fun pentagoRulesAndAi() {
        val b = IntArray(36); b[0] = 1
        assertEquals(2, PentagoRules.rotate(b, 0, true).indexOf(1))
        assertEquals(12, PentagoRules.rotate(b, 0, false).indexOf(1))
        assertEquals(2, PentagoRules.applyMove(IntArray(36), 1, PentagoRules.Move(0, 0, true)).indexOf(1))
        // 五连判定
        val row = IntArray(36); for (c in 0..4) row[c] = 1
        assertTrue(PentagoRules.hasFive(row, 1)); assertFalse(PentagoRules.hasFive(row, 2))
        val diag = IntArray(36); for (k in 0..4) diag[k * 6 + k] = 2
        assertTrue(PentagoRules.hasFive(diag, 2))
        // 落子方五连优先（双方同时五连时落子方胜）
        val both = IntArray(36)
        for (c in 0..4) both[c] = 1
        for (c in 1..5) both[30 + c] = 2
        assertEquals(1, PentagoRules.winnerAfter(both, 1))
        assertEquals(2, PentagoRules.winnerAfter(both, 2))
        // AI 找到立即五连的一步
        val near = IntArray(36)
        for (c in 0..3) near[c] = 1
        near[18] = 2; near[25] = 2
        val m = PentagoAi.bestMove(near, 1, 1, 300L)
        assertNotNull(m)
        val after = PentagoRules.applyMove(near, 1, m!!)
        assertTrue(PentagoRules.hasFive(after, 1))
    }

    // ---------- 点格棋 ----------
    @Test fun dotsAndBoxesRulesAndAi() {
        val e = BooleanArray(40); val o = IntArray(16)
        val box0 = DotsBoxesRules.boxEdges(0)
        e[box0[0]] = true; e[box0[2]] = true; e[box0[3]] = true
        assertEquals(1, DotsBoxesRules.applyEdge(e, o, box0[1], 1))
        assertEquals(1, o[0])
        // 一子吃两格
        val e2 = BooleanArray(40); val o2 = IntArray(16)
        val b0 = DotsBoxesRules.boxEdges(0); val b1 = DotsBoxesRules.boxEdges(1)
        for (x in b0) if (x != DotsBoxesRules.vEdge(0, 1)) e2[x] = true
        for (x in b1) if (x != DotsBoxesRules.vEdge(0, 1)) e2[x] = true
        assertEquals(2, DotsBoxesRules.applyEdge(e2, o2, DotsBoxesRules.vEdge(0, 1), 2))
        assertEquals(2, o2.count { it == 2 })
        // AI 立刻补盒
        val e3 = BooleanArray(40); val o3 = IntArray(16)
        val bb = DotsBoxesRules.boxEdges(5)
        for (i in 0..2) e3[bb[i]] = true
        val chosen = DotsBoxesAi.bestEdge(e3, o3, 1, 1, 200L, Random(6))
        assertEquals(bb[3], chosen)
        // 有安全边时不白送三边格
        val e4 = BooleanArray(40); val o4 = IntArray(16)
        val avail = DotsBoxesRules.availableEdges(e4)
        val pick = DotsBoxesAi.bestEdge(e4, o4, 1, 1, 300L, Random(7))
        assertTrue(pick in avail)
        assertTrue(DotsBoxesRules.boxesGainedBy(e4, o4, pick) == 0)
    }

    // ---------- Oware ----------
    @Test fun owareRulesAndAi() {
        val b = OwareRules.initial()
        val last = OwareRules.sow(b, 0)
        assertEquals(4, last)
        assertEquals(0, b[0])
        for (i in 1..4) assertEquals(5, b[i])
        // 正常吃子
        val capBoard = IntArray(12)
        capBoard[5] = 1; capBoard[6] = 1; capBoard[7] = 1
        val r1 = OwareRules.applyMove(capBoard, 5, 1)
        assertNotNull(r1)
        assertEquals(2, r1!!.gain)
        assertEquals(0, r1.board[6]); assertEquals(1, r1.board[7])
        // 连吃
        val chain = IntArray(12)
        chain[5] = 2; chain[6] = 1; chain[7] = 2; chain[8] = 1
        val r2 = OwareRules.applyMove(chain, 5, 1)
        assertNotNull(r2)
        assertEquals(5, r2!!.gain)
        assertEquals(0, r2.board[6]); assertEquals(0, r2.board[7])
        // 不能把对手吃光（Grand Slam 保护）
        val slam = IntArray(12)
        slam[5] = 1; slam[6] = 1
        val r3 = OwareRules.applyMove(slam, 5, 1)
        assertNotNull(r3)
        assertEquals(0, r3!!.gain)
        assertEquals(2, r3.board[6])
        // 对方半区为空：必须喂子
        val feed = IntArray(12)
        feed[0] = 1; feed[5] = 1
        val lm = OwareRules.legalMoves(feed, 1)
        assertTrue(lm.contains(5)); assertFalse(lm.contains(0))
        // 播种超过 11 粒时要跳过起手坑
        val big = IntArray(12)
        big[0] = 12
        val r4 = OwareRules.applyMove(big, 0, 1)
        assertNotNull(r4)
        assertEquals(0, r4!!.board[0])
        assertEquals(2, r4.board[1])
        for (i in 2..11) assertEquals(1, r4.board[i])

        // AI 优先吃 5 子
        val tactic = IntArray(12)
        for (i in 0..4) tactic[i] = 1
        tactic[5] = 2; tactic[6] = 1; tactic[7] = 2; tactic[8] = 1
        for (i in 9..11) tactic[i] = 1
        val mv = OwareAi.bestMove(tactic, 0, 0, 1, 1, 300L)
        assertEquals(5, mv)
        val res = OwareRules.applyMove(tactic, mv, 1)
        assertEquals(5, res!!.gain)
        // 抢先吃满 25 粒立即获胜
        assertEquals(1, OwareRules.captureWinner(25, 20))
        assertEquals(2, OwareRules.captureWinner(24, 25))
        assertEquals(0, OwareRules.captureWinner(24, 24))
    }
}