package com.example.xiangqi

import com.example.xiangqi.games.gomoku.GomokuGameManager
import com.example.xiangqi.games.gomoku.GomokuRule
import com.example.xiangqi.games.other.BanqiMove
import com.example.xiangqi.games.other.BanqiRules
import com.example.xiangqi.games.other.QuoridorRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第九轮第二轮：棋类规则边界回归（翻棋终局优先级、步步为营围栏重叠、五子棋存档历史校验）。 */
class BuiltInBoardRound9Test {

    @Test
    fun banqiWinByNoMovesTakesPriorityOver120QuietDraw() {
        val s = BanqiRules.newGod(0)
        s.isGod = false
        s.hidden.fill(false)
        s.piece.fill(0)
        s.pool.clear()
        s.sideOf[0] = 1
        s.sideOf[1] = 2
        s.turn = 0
        s.quietPlies = 119
        s.winner = -1
        // 棋盘 8 行 × 4 列：31=(7,3) 黑卒；红方双车分别占 27=(6,3) 堵上方，
        // 29=(7,1) 平移到 30=(7,2) 后堵住左侧；黑卒(等级1)不能吃红车。
        s.piece[27] = BanqiRules.code(1, BanqiRules.CHARIOT)
        s.piece[29] = BanqiRules.code(1, BanqiRules.CHARIOT)
        s.piece[31] = BanqiRules.code(2, BanqiRules.SOLDIER)
        assertTrue(BanqiRules.applyMove(s, BanqiMove(29, 30)))
        assertTrue("刚好第 120 个安静半回合并困死对手应判红胜", s.winner == 0)
        assertFalse("不应误判和棋", s.winner == 2)
    }

    @Test
    fun quoridorRejectsOverlappingAdjacentParallelWalls() {
        val pawns = QuoridorRules.initialPawns()
        val walls = QuoridorRules.initialWallsLeft()

        // 横墙：占满 wc、wc+1 两列；同排相邻槽位重叠，隔一格的端到端相接合法
        val h = BooleanArray(64)
        val v = BooleanArray(64)
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.H_KIND, 0, 0, pawns, h, v, walls, 1))
        QuoridorRules.applyWall(QuoridorRules.H_KIND, 0, 0, h, v)
        assertFalse(QuoridorRules.canPlaceWall(QuoridorRules.H_KIND, 0, 1, pawns, h, v, walls, 1))
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.H_KIND, 0, 2, pawns, h, v, walls, 1))
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.H_KIND, 1, 0, pawns, h, v, walls, 1))
        assertFalse(QuoridorRules.canPlaceWall(QuoridorRules.V_KIND, 0, 0, pawns, h, v, walls, 1))

        // 竖墙：占满 wr、wr+1 两行；同列相邻槽位重叠，隔一格的端到端相接合法
        val h2 = BooleanArray(64)
        val v2 = BooleanArray(64)
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.V_KIND, 0, 0, pawns, h2, v2, walls, 1))
        QuoridorRules.applyWall(QuoridorRules.V_KIND, 0, 0, h2, v2)
        assertFalse(QuoridorRules.canPlaceWall(QuoridorRules.V_KIND, 1, 0, pawns, h2, v2, walls, 1))
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.V_KIND, 2, 0, pawns, h2, v2, walls, 1))
        assertTrue(QuoridorRules.canPlaceWall(QuoridorRules.V_KIND, 0, 1, pawns, h2, v2, walls, 1))
        assertFalse(QuoridorRules.canPlaceWall(QuoridorRules.H_KIND, 0, 0, pawns, h2, v2, walls, 1))
    }

    @Test
    fun gomokuLoadStateRejectsHistoryWithDuplicateOrEmptyCells() {
        val rows = Array(15) { CharArray(15) { GomokuRule.EMPTY } }
        rows[7][7] = GomokuRule.BLACK
        val board = rows.joinToString("/") { String(it) }
        val g = GomokuGameManager()
        g.reset(15, GomokuRule.RULE_FREE)
        val before = g.saveState()

        val good = "15|$board|${GomokuRule.WHITE}|7,7|0,0,4,2|${GomokuRule.RULE_FREE}"
        val duplicate = "15|$board|${GomokuRule.WHITE}|7,7 7,7|0,0,4,2|${GomokuRule.RULE_FREE}"
        val emptyCell = "15|$board|${GomokuRule.WHITE}|0,0|0,0,4,2|${GomokuRule.RULE_FREE}"
        assertFalse("重复落子记录应被拒绝", g.loadState(duplicate, GomokuRule.RULE_FREE))
        assertFalse("指向空点的历史应被拒绝", g.loadState(emptyCell, GomokuRule.RULE_FREE))
        assertTrue("坏存档不应污染当前对局", before == g.saveState())
        assertTrue("合法历史应可载入", g.loadState(good, GomokuRule.RULE_FREE))
    }
}