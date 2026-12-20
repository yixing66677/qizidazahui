package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 经典图3中国飞行棋规则与 AI 单测（红、青、橙、绿各 4 架）。 */
class AeroplaneFourPlayerTest {

    private fun board() = Array(4) { IntArray(4) { AeroplaneRules.HANGAR } }

    private fun relOf(player: Int, abs: Int): Int =
        (abs - AeroplaneRules.STARTS4[player] + AeroplaneRules.OUTER) % AeroplaneRules.OUTER

    @Test
    fun fourStartsAreSymmetricAndOwnColorPatternMatchesBoard() {
        // 图3起点：红 N(13)、青 S(26)、橙 D(39)、绿 I(0)，间隔 13 格
        assertEquals(13, AeroplaneRules.STARTS4[0])
        assertEquals(26, AeroplaneRules.STARTS4[1])
        assertEquals(39, AeroplaneRules.STARTS4[2])
        assertEquals(0, AeroplaneRules.STARTS4[3])
        val expectedColors = intArrayOf(
            AeroplaneRules.COLOR_RED,
            AeroplaneRules.COLOR_CYAN,
            AeroplaneRules.COLOR_ORANGE,
            AeroplaneRules.COLOR_GREEN
        )
        for (p in 0 until 4) {
            assertEquals(expectedColors[p], AeroplaneRules.colorOfPlayer4(p))
            assertFalse("起飞点本身不算己方颜色格", AeroplaneRules.isOwnColorRel(0))
            for (rel in 1..49 step 4) {
                assertTrue(AeroplaneRules.isOwnColorRel(rel))
                val abs = AeroplaneRules.absTrackIndex4(p, rel)
                assertEquals(expectedColors[p], AeroplaneRules.trackColor(abs))
            }
            assertFalse(AeroplaneRules.isOwnColorRel(3))
            assertFalse(AeroplaneRules.isOwnColorRel(47))
        }
        // 入口 49 是最后一个同色格但不触发跳格
        assertEquals(AeroplaneRules.COLOR_RED, AeroplaneRules.trackColor(AeroplaneRules.absTrackIndex4(0, 49)))
        assertEquals(10, AeroplaneRules.absTrackIndex4(0, 49)) // W
        assertEquals(23, AeroplaneRules.absTrackIndex4(1, 49)) // R
        assertEquals(36, AeroplaneRules.absTrackIndex4(2, 49)) // C
        assertEquals(49, AeroplaneRules.absTrackIndex4(3, 49)) // H
    }

    @Test
    fun takeoffColorJumpShortcutBounceAndCapture() {
        // 非 6 不能起飞；掷 6 起飞落在相对 0，并撞掉对方起飞点上的飞机
        var p = board()
        assertNull(AeroplaneRules.resolve4(p, 0, 0, 5))
        p[0][0] = relOf(0, AeroplaneRules.STARTS4[1])
        val blueTakeoff = AeroplaneRules.resolve4(p, 1, 0, 6)!!
        assertEquals(0, blueTakeoff.newPos)
        assertEquals(1, blueTakeoff.captured)
        assertEquals(AeroplaneRules.HANGAR, p[0][0])

        // 同色跳格：红相对 2 掷 3 到 5（红格）→ 跳 4 到 9，撞掉三家停在该绝对格的飞机
        p = board()
        p[0][0] = 2
        val abs9 = AeroplaneRules.absTrackIndex4(0, 9)
        p[1][0] = relOf(1, abs9)
        p[2][0] = relOf(2, abs9)
        p[3][0] = relOf(3, abs9)
        val jump = AeroplaneRules.resolve4(p, 0, 0, 3)!!
        assertEquals(9, jump.newPos)
        assertTrue(jump.jumped)
        assertFalse(jump.shortcut)
        assertEquals(3, jump.captured)
        assertEquals(AeroplaneRules.HANGAR, p[1][0])
        assertEquals(AeroplaneRules.HANGAR, p[2][0])
        assertEquals(AeroplaneRules.HANGAR, p[3][0])

        // 直接落到虚线起点 17：沿虚线到 29，再因 29 为同色格跳到 33；两处落点均撞子
        p = board()
        p[0][0] = 13 // 己方颜色格，掷 4 → 17
        p[1][0] = relOf(1, AeroplaneRules.absTrackIndex4(0, 29))
        p[2][0] = relOf(2, AeroplaneRules.absTrackIndex4(0, 33))
        val sc = AeroplaneRules.resolve4(p, 0, 0, 4)!!
        assertEquals(33, sc.newPos)
        assertTrue(sc.shortcut)
        assertTrue(sc.jumped)
        assertEquals(2, sc.captured)
        assertEquals(AeroplaneRules.HANGAR, p[1][0])
        assertEquals(AeroplaneRules.HANGAR, p[2][0])

        // 由 13 同色跳到 17 也继续走虚线 → 33；从 12 掷 1 → 13 → 跳 17 → 飞 29 → 跳 33
        p = board()
        p[0][0] = 12
        p[3][0] = relOf(3, AeroplaneRules.absTrackIndex4(0, 33))
        val chain = AeroplaneRules.resolve4(p, 0, 0, 1)!!
        assertEquals(33, chain.newPos)
        assertTrue(chain.shortcut)
        assertTrue(chain.jumped)
        assertEquals(1, chain.captured)

        // 入口 49 不跳格；刚好进终点，超出则按超出的步数原路弹回
        p = board(); p[0][0] = 49
        assertEquals(50, AeroplaneRules.resolve4(p, 0, 0, 1)!!.newPos)
        p = board(); p[0][0] = 55
        val goal = AeroplaneRules.resolve4(p, 0, 0, 1)!!
        assertEquals(AeroplaneRules.GOAL, goal.newPos)
        assertTrue(goal.finished)
        p = board(); p[0][0] = 55
        val bounce = AeroplaneRules.resolve4(p, 0, 0, 3)!!
        assertEquals(54, bounce.newPos)
        assertFalse(bounce.finished)
        // 已完成飞机不可再动
        p = board(); p[0][0] = AeroplaneRules.GOAL
        assertNull(AeroplaneRules.resolve4(p, 0, 0, 6))
    }

    @Test
    fun fourPlayerAiTakesCaptureAndMovesLegally() {
        val p = board()
        p[0][0] = 5
        p[0][1] = 20
        p[0][2] = AeroplaneRules.GOAL
        p[0][3] = AeroplaneRules.GOAL
        // 红 5 + 2 = 7 → 绝对格 20（rel0+7=abs20）；蓝停在同绝对格
        p[1][0] = relOf(1, AeroplaneRules.absTrackIndex4(0, 7))
        p[1][1] = AeroplaneRules.GOAL
        p[1][2] = AeroplaneRules.GOAL
        p[1][3] = AeroplaneRules.GOAL
        assertEquals(0, AeroplaneAi.bestPlane4(p, 0, 2))

        // 四个玩家在任意骰面下 AI 返回的飞机都必须合法（或合法地返回 null）
        val random = java.util.Random(20261220)
        repeat(120) {
            val g = board()
            for (pl in 0 until 4) for (k in 0 until 4) {
                g[pl][k] = if (random.nextInt(4) == 0) AeroplaneRules.HANGAR else random.nextInt(AeroplaneRules.GOAL + 1)
            }
            val die = random.nextInt(1, 7)
            val mv = AeroplaneAi.bestPlane4(g, 0, die)
            if (mv != null) {
                val cp = Array(4) { g[it].copyOf() }
                assertTrue(AeroplaneRules.resolve4(cp, 0, mv, die) != null)
            }
        }
    }

    @Test
    fun fourPlayerAiGameFinishesWithinReasonableRolls() {
        val random = java.util.Random(4242)
        val planes = board()
        var winner = -1
        var turn = 0
        var rolls = 0
        while (winner < 0 && rolls < 4000) {
            rolls++
            val d = random.nextInt(1, 7)
            val mv = AeroplaneAi.bestPlane4(planes, turn, d)
            if (mv != null) AeroplaneRules.resolve4(planes, turn, mv, d)
            if (planes[turn].all { it == AeroplaneRules.GOAL }) {
                winner = turn
                break
            }
            if (d != 6) turn = (turn + 1) % 4
        }
        assertTrue("四色 AI 对局在 $rolls 次掷骰内无人获胜", winner in 0..3)
        println("Aeroplane 4P AI game finished in $rolls rolls, winner=$winner")
    }
}