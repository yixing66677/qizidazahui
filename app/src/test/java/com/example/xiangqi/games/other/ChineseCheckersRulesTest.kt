package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChineseCheckersRulesTest {

    @Test fun initialBoardHasTenPiecesPerSideAnd121Holes() {
        assertEquals(121, ChineseCheckersRules.N)
        val cells = ChineseCheckersRules.initialCells()
        assertEquals(10, cells.count { it == 1 })
        assertEquals(10, cells.count { it == 2 })
        assertEquals(101, cells.count { it == 0 })
        // 顶部尖顶为红方起点，底部尖顶为蓝方起点
        val top = ChineseCheckersRules.id(0, 0)
        val bottom = ChineseCheckersRules.id(16, 0)
        assertTrue(top >= 0 && bottom >= 0)
        assertEquals(1, cells[top])
        assertEquals(2, cells[bottom])
        assertTrue(ChineseCheckersRules.inGoal(bottom, 1))
        assertTrue(ChineseCheckersRules.inGoal(top, 2))
        assertEquals(6, ChineseCheckersRules.neighbors(ChineseCheckersRules.id(4, 0)).size)
    }

    @Test fun jumpedStartSquareCannotBeReusedAsMidpoint() {
        // 行 4 中心 x=0 放出发子，x=2 放唯一跳板；先跳到 x=4 后，起点 x=0 已经空出。
        val cells = IntArray(ChineseCheckersRules.N)
        val start = ChineseCheckersRules.id(4, 0)
        val bridge = ChineseCheckersRules.id(4, 2)
        val landing = ChineseCheckersRules.id(4, 4)
        val illegalViaStart = ChineseCheckersRules.id(4, -4)
        cells[start] = 1
        cells[bridge] = 1

        val reach = ChineseCheckersRules.reachableFrom(cells, start)
        assertTrue(reach.contains(landing))
        // 从 landing 往左跳：中间是已空出的 start，不能再把它当跳板跳到 -4
        assertFalse(reach.contains(illegalViaStart))
        // 起点自身也不能作为着法终点
        assertFalse(reach.contains(start))
        // 单步只能从起点走一格，不能在跳到 landing 后再走一格
        assertFalse(reach.contains(ChineseCheckersRules.id(4, 6)))
    }

    @Test fun chainedJumpOverOtherPieceStillWorks() {
        val cells = IntArray(ChineseCheckersRules.N)
        val start = ChineseCheckersRules.id(4, 0)
        val bridge1 = ChineseCheckersRules.id(4, 2)
        val landing1 = ChineseCheckersRules.id(4, 4)
        val bridge2 = ChineseCheckersRules.id(4, 6)
        val landing2 = ChineseCheckersRules.id(4, 8)
        cells[start] = 1
        cells[bridge1] = 1
        cells[bridge2] = 2
        val reach = ChineseCheckersRules.reachableFrom(cells, start)
        assertTrue(reach.contains(landing1))
        assertTrue(reach.contains(landing2))
    }
}