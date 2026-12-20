package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MinesweeperGameTest {

    @Test
    fun firstClickIsAlwaysBlankAndFloodsOpenArea() {
        for (seed in 1..60) {
            val g = MinesweeperGame(9, 9, 10)
            val r = 4
            val c = 4
            assertTrue(g.tap(r, c, Random(seed)))
            assertFalse("首点不能是雷 seed=$seed", g.mine[r][c])
            assertEquals("首点周围不能有雷 seed=$seed", 0, g.adjacentMines(r, c))
            // 首点 + 8 邻域都应在首点安全区内，至少翻出 9 格
            assertTrue("首点应连片展开 seed=$seed, opened=${g.revealedCount}", g.revealedCount >= 9)
            assertFalse(g.ended && !g.won)
        }
    }

    @Test
    fun firstClickAtCornerIsAlsoSafeAndFloodsNeighbors() {
        for (seed in 1..30) {
            val g = MinesweeperGame(9, 9, 10)
            g.tap(0, 0, Random(seed * 7 + 3))
            assertFalse(g.mine[0][0])
            assertEquals(0, g.adjacentMines(0, 0))
            // 角落安全区 2×2，至少翻出 4 格
            assertTrue("角落首点至少展开 4 格，实际 ${g.revealedCount}", g.revealedCount >= 4)
            assertFalse(g.ended && !g.won)
        }
    }

    @Test
    fun highDensityFallsBackToSafeFirstCellOnly() {
        // 4×4 放 14 雷，首点周围 3×3 放不下所有雷，只能保证首点自身安全
        val g = MinesweeperGame(4, 4, 14)
        assertTrue(g.tap(1, 1, Random(9)))
        assertFalse(g.mine[1][1])
        assertEquals(-1, g.explodedR)
        assertFalse(g.ended && !g.won)
    }

    @Test
    fun floodRevealsBlankRegionAndStopsAtNumbers() {
        // 固定布局：左下角空白区域，中间一条数字边界，右侧 2×2 雷区
        val g = MinesweeperGame(5, 4, 4)
        g.loadLayoutForTest(
            listOf(
                "....*",
                "....*",
                "....*",
                "....*"
            )
        )
        // 上述布局实际 4 雷在最后一列全列；点击 (0,0) 会展开前四列所有安全格
        g.tap(0, 0)
        assertTrue(g.ended)
        assertTrue(g.won)
        assertEquals(16, g.revealedCount)
        // 胜利后自动补齐全部雷旗，并把旗数归零
        assertEquals(0, g.flagsLeft)
        for (r in 0 until g.rows) for (c in 0 until g.cols) {
            assertEquals(g.mine[r][c], g.flagged[r][c])
        }
    }

    @Test
    fun chordOpensNeighborsWhenFlagCountMatches() {
        val g = MinesweeperGame(3, 3, 1)
        g.loadLayoutForTest(
            listOf(
                "*..",
                "...",
                "..."
            )
        )
        // 先翻开中心数字 1
        assertTrue(g.tap(1, 1))
        assertEquals(1, g.revealedCount)
        assertEquals(1, g.adjacentMines(1, 1))
        // 旗数不匹配时点数字不生效
        assertFalse(g.tap(1, 1))
        // 插上正确的旗后再点数字，和弦展开其余安全格并获胜
        assertTrue(g.toggleFlag(0, 0))
        assertTrue(g.tap(1, 1))
        assertTrue(g.won)
        assertTrue(g.ended)
        assertEquals(8, g.revealedCount)
    }

    @Test
    fun chordOnWrongFlagCanHitMine() {
        val g = MinesweeperGame(3, 3, 1)
        g.loadLayoutForTest(
            listOf(
                "*..",
                "...",
                "..."
            )
        )
        g.tap(1, 1)
        // 故意把旗插在错误的安全格 (2,2)
        assertTrue(g.toggleFlag(2, 2))
        // 旗数仍为 1，和弦会翻开未插旗的 (0,0) 地雷
        assertTrue(g.tap(1, 1))
        assertTrue(g.ended)
        assertFalse(g.won)
        assertEquals(0, g.explodedR)
        assertEquals(0, g.explodedC)
        assertTrue(g.revealed[0][0])
    }

    @Test
    fun steppingOnMineEndsGameAndRevealsAllMines() {
        val g = MinesweeperGame(2, 2, 2)
        g.loadLayoutForTest(
            listOf(
                "**",
                ".."
            )
        )
        assertTrue(g.tap(0, 0))
        assertTrue(g.ended)
        assertFalse(g.won)
        assertEquals(0, g.explodedR)
        assertEquals(0, g.explodedC)
        assertTrue(g.revealed[0][0])
        assertTrue(g.revealed[0][1])
        // 结束后不可再操作
        assertFalse(g.tap(1, 0))
        assertFalse(g.toggleFlag(1, 1))
    }

    @Test
    fun flagsRespectLimitAndCannotOverwriteRevealedCells() {
        val g = MinesweeperGame(3, 3, 1)
        g.loadLayoutForTest(
            listOf(
                "*..",
                "...",
                "..."
            )
        )
        g.tap(1, 1)
        assertFalse(g.toggleFlag(1, 1)) // 已翻开不能插旗
        assertTrue(g.toggleFlag(0, 0))
        assertEquals(0, g.flagsLeft)
        assertFalse(g.toggleFlag(2, 2)) // 旗子用完
        assertTrue(g.toggleFlag(0, 0))  // 取消插旗返还旗数
        assertEquals(1, g.flagsLeft)
    }
}