package com.example.xiangqi.games.other

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QuoridorUpgradeTest {
    private fun bits(vararg slots: Int): String =
        CharArray(64) { if (slots.contains(it)) '1' else '0' }.joinToString("")

    private fun state(
        pawns: String = "76,4",
        walls: String = "10,10",
        turn: String = "1",
        over: String = "0",
        winner: String = "0",
        horizontal: String = "1",
        h: String = bits(),
        v: String = bits()
    ): String = listOf(pawns, walls, turn, over, winner, horizontal, h, v).joinToString("|")

    @Test
    fun quoridorDecodeStateAcceptsValidAndEndedPositions() {
        val init = QuoridorRules.decodeState(state())
        assertNotNull(init)
        assertEquals(76, init!!.pawns[0])
        assertEquals(4, init.pawns[1])
        assertEquals(1, init.turn)
        assertFalse(init.over)
        assertTrue(init.wallHorizontal)

        // 一面横墙、首尾相接的另一面横墙（间隔一格，不重叠）
        val walls = QuoridorRules.decodeState(
            state(walls = "8,10", turn = "2", horizontal = "0", h = bits(0, 2))
        )
        assertNotNull(walls)
        assertEquals(8, walls!!.wallsLeft[0])
        assertEquals(2, walls.turn)
        assertFalse(walls.wallHorizontal)
        assertTrue(walls.hWalls[0] && walls.hWalls[2])
        assertTrue(QuoridorRules.isWallLayoutValid(walls.hWalls, walls.vWalls))

        // 终局：红方到达顶行，winner=1
        val ended = QuoridorRules.decodeState(state(pawns = "4,40", over = "1", winner = "1"))
        assertNotNull(ended)
        assertTrue(ended!!.over)
        assertEquals(1, ended.winner)
    }

    @Test
    fun quoridorDecodeStateRejectsCorruptOrRuleBreakingSaves() {
        // 坏字符
        assertNull(QuoridorRules.decodeState(state(h = "2" + "0".repeat(63))))
        assertNull(QuoridorRules.decodeState(state(winner = "x")))
        // 回合/分隔/重复棋子
        assertNull(QuoridorRules.decodeState(state(turn = "3")))
        assertNull(QuoridorRules.decodeState(state() + "|extra"))
        assertNull(QuoridorRules.decodeState(state(pawns = "4,4")))
        assertNull(QuoridorRules.decodeState(state(pawns = "81,4")))
        // 相邻横墙重叠（槽 0 与槽 1 叠一格）
        assertNull(QuoridorRules.decodeState(state(walls = "8,10", h = bits(0, 1))))
        // 相邻竖墙重叠
        assertNull(QuoridorRules.decodeState(state(walls = "10,8", v = bits(0, 8))))
        // 同槽位横竖交叉
        assertNull(QuoridorRules.decodeState(state(walls = "9,9", h = bits(0), v = bits(0))))
        // 已放围栏数与双方剩余围栏数不一致
        assertNull(QuoridorRules.decodeState(state(h = bits(0))))
        // 终局标记与棋子/胜者矛盾
        assertNull(QuoridorRules.decodeState(state(over = "1", winner = "0")))
        assertNull(QuoridorRules.decodeState(state(over = "1", winner = "1")))
        assertNull(QuoridorRules.decodeState(state(pawns = "4,40", over = "1", winner = "2")))
        assertNull(QuoridorRules.decodeState(state(pawns = "4,40")))
        assertNull(QuoridorRules.decodeState(state(winner = "1")))
        assertNull(QuoridorRules.decodeState(null))
    }

    @Test
    fun quoridorWallLayoutAllowsEndToEndButNotAdjacentOverlapOrCross() {
        val h = BooleanArray(64); val v = BooleanArray(64)
        h[0] = true; h[2] = true
        assertTrue(QuoridorRules.isWallLayoutValid(h, v))
        h[1] = true
        assertFalse(QuoridorRules.isWallLayoutValid(h, v))

        val h2 = BooleanArray(64); val v2 = BooleanArray(64)
        v2[0] = true; v2[8] = true // 同一列相邻竖墙：wr0 与 wr1 重叠在 wr1
        assertFalse(QuoridorRules.isWallLayoutValid(h2, v2))
        v2[8] = false; v2[16] = true // 隔一格首尾相接：wr0 与 wr2
        assertTrue(QuoridorRules.isWallLayoutValid(h2, v2))
        h2[0] = true; v2[0] = true // 同槽位交叉
        assertFalse(QuoridorRules.isWallLayoutValid(h2, v2))
        // 不同槽位的横竖墙端点相接（T 形）允许
        val h3 = BooleanArray(64); val v3 = BooleanArray(64)
        h3[0] = true; v3[1] = true
        assertTrue(QuoridorRules.isWallLayoutValid(h3, v3))
    }

    @Test
    fun quoridorAiJumpsAroundOpponentOnGoalRowToWin() {
        val pawns = intArrayOf(1 * 9 + 4, 0 * 9 + 4)
        val h = BooleanArray(64); val v = BooleanArray(64)
        val legal = QuoridorRules.pawnMoves(pawns[0], pawns[1], h, v)
        assertTrue("规则本身应允许绕跳上顶行", legal.any { it / 9 == 0 })
        val mv = QuoridorAi.bestMove(
            pawns, intArrayOf(10, 10), h, v, 1, 2, 200L
        )
        assertNotNull(mv)
        assertFalse(mv!!.isWall)
        assertTrue("应选择绕跳直接到顶行获胜", mv.to / 9 == 0 && mv.to in legal)
    }

    @Test
    fun quoridorAiTakesOwnImmediateWinBeforeBlockingOpponent() {
        // 蓝方在 7 行、红方在 1 行，双方都只差一步；蓝方先走，必须先自己冲线获胜
        val pawns = intArrayOf(1 * 9 + 4, 7 * 9 + 4)
        val h = BooleanArray(64); val v = BooleanArray(64)
        val legal = QuoridorRules.pawnMoves(pawns[1], pawns[0], h, v)
        val mv = QuoridorAi.bestMove(pawns, intArrayOf(10, 10), h, v, 2, 2, 250L)
        assertNotNull(mv)
        assertFalse(mv!!.isWall)
        assertTrue("蓝方应直接走到第 8 行", mv.to / 9 == 8 && mv.to in legal)
    }

    @Test
    fun quoridorAiBlocksOpponentImmediateWinEvenOnOpenBoard() {
        // 红方 (1,4) 下一步可上到 (0,4) 获胜；蓝方在远处，必须放横墙封住第 4 列
        val pawns = intArrayOf(1 * 9 + 4, 0 * 9 + 1)
        val walls = intArrayOf(10, 10)
        val h = BooleanArray(64); val v = BooleanArray(64)
        val mv = QuoridorAi.bestMove(pawns, walls, h, v, 2, 2, 350L)
        assertNotNull(mv)
        assertTrue("必须放墙封堵，实际：$mv", mv!!.isWall)
        assertTrue(QuoridorRules.canPlaceWall(mv.wallKind, mv.wr, mv.wc, pawns, h, v, walls, 2))
        val hh = h.copyOf(); val vv = v.copyOf()
        QuoridorRules.applyWall(mv.wallKind, mv.wr, mv.wc, hh, vv)
        assertTrue("封堵后红方不能再一步获胜", QuoridorRules.bfsDist(pawns[0], 0, hh, vv) > 1)
    }

    @Test
    fun quoridorAiUsesPawnMoveWhenNoWallsLeft() {
        val pawns = intArrayOf(5 * 9 + 4, 3 * 9 + 4)
        val h = BooleanArray(64); val v = BooleanArray(64)
        val legal = QuoridorRules.pawnMoves(pawns[0], pawns[1], h, v)
        val mv = QuoridorAi.bestMove(pawns, intArrayOf(0, 10), h, v, 1, 2, 200L)
        assertNotNull(mv)
        assertFalse(mv!!.isWall)
        assertTrue(mv.to in legal)
    }

    @Test
    fun quoridorAiReturnsLegalMovesAcrossRandomPositionsAndLevels() {
        for (seed in 1..6) {
            val rnd = Random(seed * 7919)
            val pawns = QuoridorRules.initialPawns()
            val walls = QuoridorRules.initialWallsLeft()
            val h = BooleanArray(64); val v = BooleanArray(64)
            var turn = if (seed % 2 == 0) 1 else 2
            for (ply in 0 until 16) {
                val pMoves = QuoridorRules.pawnMoves(pawns[turn - 1], pawns[2 - turn], h, v)
                    .filter { it / 9 != QuoridorRules.targetRow(turn) }
                val wMoves = ArrayList<QuoridorAi.Move>()
                val totalWallsUsed = 20 - walls[0] - walls[1]
                if (walls[turn - 1] > 0 && totalWallsUsed < 8) {
                    for (kind in 0..1) for (wr in 0 until 8) for (wc in 0 until 8) {
                        if (QuoridorRules.canPlaceWall(kind, wr, wc, pawns, h, v, walls, turn)) {
                            wMoves.add(QuoridorAi.Move(true, kind, wr, wc))
                        }
                    }
                }
                val useWall = wMoves.isNotEmpty() && (pMoves.isEmpty() || rnd.nextInt(100) < 32)
                if (useWall) {
                    val m = wMoves[rnd.nextInt(wMoves.size)]
                    QuoridorRules.applyWall(m.wallKind, m.wr, m.wc, h, v)
                    walls[turn - 1]--
                } else if (pMoves.isNotEmpty()) {
                    pawns[turn - 1] = pMoves[rnd.nextInt(pMoves.size)]
                } else {
                    break
                }
                turn = 3 - turn
            }
            for (level in 0..2) {
                val pBefore = pawns.copyOf(); val wBefore = walls.copyOf()
                val hBefore = h.copyOf(); val vBefore = v.copyOf()
                val legalPawns = QuoridorRules.pawnMoves(pawns[turn - 1], pawns[2 - turn], h, v)
                val budget = when (level) { 0 -> 60L; 1 -> 90L; else -> 160L }
                val started = System.nanoTime()
                val mv = QuoridorAi.bestMove(pawns, walls, h, v, turn, level, budget)
                val elapsed = (System.nanoTime() - started) / 1_000_000L
                assertNotNull("seed=$seed level=$level", mv)
                if (mv!!.isWall) {
                    assertTrue("seed=$seed level=$level 非法墙位 $mv",
                        QuoridorRules.canPlaceWall(mv.wallKind, mv.wr, mv.wc, pawns, h, v, walls, turn))
                } else {
                    assertTrue("seed=$seed level=$level 非法走子 $mv", mv.to in legalPawns)
                }
                assertArrayEquals(pBefore, pawns)
                assertArrayEquals(wBefore, walls)
                assertArrayEquals(hBefore, h)
                assertArrayEquals(vBefore, v)
                assertTrue("seed=$seed level=$level 搜索耗时异常: ${elapsed}ms", elapsed < 2500L)
            }
        }
    }
}