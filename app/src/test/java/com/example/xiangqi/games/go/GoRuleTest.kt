package com.example.xiangqi.games.go

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 围棋规则 GoRule 的主机端单元测试。
 */
class GoRuleTest {

    private fun board(): Array<CharArray> = GoRule.emptyBoard(9) // 小盘便于测试

    @Test
    fun liberties_corner_edge_center() {
        val b = board()
        b[0][0] = GoRule.BLACK
        b[0][4] = GoRule.BLACK
        b[4][4] = GoRule.BLACK
        assertEquals(2, GoRule.liberties(b, 0, 0))   // 角
        assertEquals(3, GoRule.liberties(b, 0, 4))   // 边
        assertEquals(4, GoRule.liberties(b, 4, 4))   // 中
    }

    @Test
    fun captureSingleStone() {
        val b = board()
        b[0][0] = GoRule.WHITE
        b[0][1] = GoRule.BLACK
        // 白角子只剩一气 (1,0)；黑下 (1,0) 提白
        assertTrue(GoRule.isLegal(b, 1, 0, GoRule.BLACK))
        val removed = GoRule.play(b, 1, 0, GoRule.BLACK)
        assertEquals(1, removed)
        assertEquals(GoRule.EMPTY, b[0][0])
    }

    @Test
    fun connectedGroupSharesLiberties() {
        val b = board()
        b[4][4] = GoRule.BLACK; b[4][5] = GoRule.BLACK
        // 两连黑子：气应为 6（各自外气去重）
        assertEquals(6, GoRule.liberties(b, 4, 4))
    }

    @Test
    fun suicideIsIllegal() {
        val b = board()
        // 白围住空点 (4,4) 的四个邻
        b[3][4] = GoRule.WHITE; b[5][4] = GoRule.WHITE
        b[4][3] = GoRule.WHITE; b[4][5] = GoRule.WHITE
        // 黑下 (4,4) 无气且提不掉白（白有外气）→ 自杀非法
        assertFalse(GoRule.isLegal(b, 4, 4, GoRule.BLACK))
    }

    @Test
    fun koPointIsIllegal() {
        val b = board()
        assertFalse(GoRule.isLegal(b, 2, 2, GoRule.BLACK, koPoint = (2 to 2)))
    }

    @Test
    fun gtpCoordinatesSkipI() {
        // 列字母跳过 I：col0=A, col7=H, col8=J
        assertEquals("D16", GoRule.toGtp(GoMove(15, 3)))
        assertEquals("J1", GoRule.toGtp(GoMove(0, 8)))
        val p = GoRule.parseGtp("D16")!!
        assertEquals(15, p.row); assertEquals(3, p.col)
        assertEquals(null, GoRule.parseGtp("PASS"))
    }

    @Test
    fun deadMarkIsRemovedBeforeAreaScore() {
        val b = board()
        // 白(4,4)只有一口气(4,5)，被黑三面包围；确认白子是死子后拿掉再数子
        b[3][4] = GoRule.BLACK; b[5][4] = GoRule.BLACK; b[4][3] = GoRule.BLACK
        b[4][4] = GoRule.WHITE
        // 不标记死子时，空区同时接触黑白，不算任何一方地
        assertEquals(3 to 1, GoRule.areaScore(b))
        val dead = Array(9) { BooleanArray(9) }
        dead[4][4] = true
        // 拿掉白死子后整盘空区只接触黑棋 → 黑 81 子/地，白 0
        assertEquals(81 to 0, GoRule.areaScoreWithDead(b, dead))
    }

    @Test
    fun deadPhaseRequiresMarkingAndBothConfirmations() {
        val g = GoGameManager()
        g.blackIsComputer = false; g.whiteIsComputer = false
        g.reset(9)
        val b = GoRule.emptyBoard(9)
        b[3][4] = GoRule.BLACK; b[5][4] = GoRule.BLACK; b[4][3] = GoRule.BLACK
        b[4][4] = GoRule.WHITE
        g.setPosition(b, true)

        g.pass()
        assertFalse(g.isDeadPhase())
        g.pass()
        assertTrue(g.isDeadPhase())
        assertEquals(null, g.result())
        assertFalse(g.canPlay(0, 0))

        // 点击整块白子标记/取消，改动会清空已确认状态
        assertTrue(g.toggleDeadAt(4, 4))
        assertTrue(g.deadMarks[4][4])
        assertTrue(g.confirmDead(GoRule.BLACK))
        assertTrue(g.blackDeadConfirmed); assertFalse(g.whiteDeadConfirmed)
        assertEquals(null, g.result())
        assertTrue(g.toggleDeadAt(4, 4))
        assertFalse(g.deadMarks[4][4])
        assertFalse(g.blackDeadConfirmed); assertFalse(g.whiteDeadConfirmed)

        // 重新标记白死子并双方确认后，拿走死子按中国规则数子
        assertTrue(g.toggleDeadAt(4, 4))
        assertTrue(g.confirmDead(GoRule.BLACK))
        assertTrue(g.confirmDead(GoRule.WHITE))
        assertFalse(g.isDeadPhase())
        val r = g.result()
        assertTrue(r != null && r.contains("黑 81") && r.contains("白 0"))
        assertFalse(g.canPlay(0, 0))
    }

    @Test
    fun deadPhaseSaveLoadUndoAndResume() {
        val g = GoGameManager()
        g.blackIsComputer = false; g.whiteIsComputer = false
        g.reset(9)
        val b = GoRule.emptyBoard(9)
        b[3][4] = GoRule.BLACK; b[5][4] = GoRule.BLACK; b[4][3] = GoRule.BLACK
        b[4][4] = GoRule.WHITE
        g.setPosition(b, true)
        g.pass(); g.pass()
        assertTrue(g.isDeadPhase())
        g.toggleDeadAt(4, 4)
        g.confirmDead(GoRule.BLACK)

        // 存档/读档保留死子标记与确认状态
        val saved = g.saveState()
        val g2 = GoGameManager()
        assertTrue(g2.loadState(saved))
        assertTrue(g2.isDeadPhase())
        assertTrue(g2.deadMarks[4][4])
        assertTrue(g2.blackDeadConfirmed); assertFalse(g2.whiteDeadConfirmed)
        assertTrue(g2.confirmDead(GoRule.WHITE))
        assertTrue(g2.result() != null)

        // 双方有争议可恢复对弈：撤销两手停一手，回到正常落子
        val g3 = GoGameManager()
        g3.blackIsComputer = false; g3.whiteIsComputer = false
        g3.reset(9)
        g3.setPosition(b, true)
        g3.pass(); g3.pass()
        assertTrue(g3.isDeadPhase())
        g3.toggleDeadAt(4, 4)
        g3.resumeFromDeadPhase()
        assertFalse(g3.isDeadPhase())
        assertEquals(null, g3.result())
        assertTrue(g3.canPlay(0, 0))
        assertEquals(0, g3.moveList().size)
        // 再连续两次停一手仍会重新进入死子确认，且旧标记已清空
        g3.pass(); g3.pass()
        assertTrue(g3.isDeadPhase())
        assertFalse(g3.deadMarks[4][4])
    }

    @Test
    fun deadPhaseUndoExitsScoring() {
        val g = GoGameManager()
        g.blackIsComputer = false; g.whiteIsComputer = false
        g.reset(9)
        g.pass(); g.pass()
        assertTrue(g.isDeadPhase())
        assertTrue(g.undoOne())
        assertFalse(g.isDeadPhase())
        assertTrue(g.canPlay(0, 0))
    }
}
