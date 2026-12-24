package com.example.xiangqi.games.other

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BuiltInAiDeepeningTest {
    @Test
    fun quoridorAiReturnsLegalMoveWithoutMutatingInputs() {
        val pawns = QuoridorRules.initialPawns()
        val walls = QuoridorRules.initialWallsLeft()
        val h = BooleanArray(64)
        val v = BooleanArray(64)
        val pawnsBefore = pawns.copyOf()
        val wallsBefore = walls.copyOf()
        val hBefore = h.copyOf()
        val vBefore = v.copyOf()
        val pawnMoves = QuoridorRules.pawnMoves(pawns[0], pawns[1], h, v)

        val started = System.nanoTime()
        val mv = QuoridorAi.bestMove(pawns, walls, h, v, 1, 2, 250L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertArrayEquals(pawnsBefore, pawns)
        assertArrayEquals(wallsBefore, walls)
        assertArrayEquals(hBefore, h)
        assertArrayEquals(vBefore, v)
        if (mv!!.isWall) {
            assertTrue(QuoridorRules.canPlaceWall(mv.wallKind, mv.wr, mv.wc, pawns, h, v, walls, 1))
        } else {
            assertTrue(mv.to in pawnMoves)
        }
        assertTrue("步步为营 AI 搜索耗时过长: ${elapsedMs}ms", elapsedMs < 4000L)
    }

    @Test
    fun quoridorAiTakesImmediateFinish() {
        val pawns = intArrayOf(1 * QuoridorRules.N + 0, 8 * QuoridorRules.N + 4)
        val mv = QuoridorAi.bestMove(
            pawns, intArrayOf(10, 10), BooleanArray(64), BooleanArray(64), 1, 2, 250L
        )
        assertNotNull(mv)
        assertFalse(mv!!.isWall)
        assertEquals(0, mv.to)
    }

    @Test
    fun hiveAiReturnsLegalMoveAndLeavesStateUntouched() {
        val s = HiveState().apply { turn = 0 }
        fun put(id: Int, c: Hex) {
            s.cells.getOrPut(Hex.key(c.q, c.r)) { ArrayList() }.add(id)
            s.pos[id] = c
            s.placedCount[HiveRules.ownerOf(id)]++
        }
        put(0, Hex(0, 0))
        put(11, Hex(1, 0))
        put(8, Hex(0, 1))
        put(3, Hex(1, -1))
        put(19, Hex(-1, 0))
        put(14, Hex(0, -1))
        val keyBefore = HiveRules.positionKey(s)
        val cellsBefore = s.cells.mapValues { it.value.toList() }
        val posBefore = s.pos.copyOf()
        val placedBefore = s.placedCount.copyOf()
        val legal = HiveRules.legalMoves(s)

        val started = System.nanoTime()
        val mv = HiveAi.bestMove(s, 2, Random(7), 300L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertTrue("AI 应返回合法着法: $mv", mv in legal)
        assertEquals(keyBefore, HiveRules.positionKey(s))
        assertEquals(cellsBefore, s.cells.mapValues { it.value.toList() })
        assertArrayEquals(posBefore, s.pos)
        assertArrayEquals(placedBefore, s.placedCount)
        assertEquals(0, s.turn)
        assertFalse(s.over)
        assertTrue("昆虫棋 AI 搜索耗时过长: ${elapsedMs}ms", elapsedMs < 4000L)
    }

    @Test
    fun chineseCheckersMasterAiReturnsLegalMoveWithoutMutatingBoard() {
        val cells = ChineseCheckersRules.initialCells()
        val before = cells.copyOf()
        val started = System.nanoTime()
        val mv = ChineseCheckersAi.bestMove(cells, 1, 2)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertNotNull(mv)
        assertArrayEquals(before, cells)
        assertEquals(1, before[mv!!.from])
        assertTrue(ChineseCheckersRules.reachableFrom(before, mv.from).contains(mv.to))
        assertTrue("中国跳棋大师档耗时过长: ${elapsedMs}ms", elapsedMs < 4000L)
    }

    @Test
    fun aeroplaneAiPrefersFinishingAndDoesNotMutateBoard() {
        val planes = Array(2) { IntArray(4) { AeroplaneRules.HANGAR } }
        planes[0][0] = 54
        planes[0][1] = 55
        planes[0][2] = AeroplaneRules.GOAL
        planes[0][3] = AeroplaneRules.GOAL
        planes[1][0] = 20
        planes[1][1] = AeroplaneRules.GOAL
        planes[1][2] = AeroplaneRules.GOAL
        planes[1][3] = AeroplaneRules.GOAL
        val before = Array(2) { planes[it].copyOf() }
        val started = System.nanoTime()
        val mv = AeroplaneAi.bestPlane(planes, 0, 1)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertEquals(1, mv)
        for (i in 0 until 2) assertArrayEquals(before[i], planes[i])
        assertTrue("飞行棋 AI 决策耗时过长: ${elapsedMs}ms", elapsedMs < 2000L)
    }

    @Test
    fun aeroplaneFourPlayerAiPrefersFinishingAndDoesNotMutateBoard() {
        val p = Array(4) { IntArray(4) { AeroplaneRules.HANGAR } }
        p[0][0] = 55
        p[0][1] = 10
        p[0][2] = AeroplaneRules.GOAL
        p[0][3] = AeroplaneRules.GOAL
        val before = Array(4) { p[it].copyOf() }
        val started = System.nanoTime()
        val mv = AeroplaneAi.bestPlane4(p, 0, 1)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertEquals(0, mv)
        for (i in 0 until 4) assertArrayEquals(before[i], p[i])
        assertTrue("四色飞行棋 AI 决策耗时过长: ${elapsedMs}ms", elapsedMs < 3000L)
    }
}