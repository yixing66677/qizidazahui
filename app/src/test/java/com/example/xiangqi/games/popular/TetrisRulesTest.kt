package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T-spin 判定、B2B/Combo/全清计分与动作描述纯逻辑单测。 */
class TetrisRulesTest {

    @Test
    fun tSpinDetectionUsesThreeCornerRuleAndBoardBoundaries() {
        val t = TetrisAi.rawRotated(listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1), 3, 2)
        val board = Array(20) { IntArray(10) }
        for (x in 0 until 10) {
            if (x !in 4..6) board[18][x] = 1
            if (x != 5) board[19][x] = 1
        }
        board[17][4] = 1
        // 中心 (5,18) 的四角：左上/左下/右下被占，右上 (6,17) 留空，正好 3 角。
        assertTrue(TetrisRules.isTSpinOnBoard(4, 17, t, board))
        board[17][4] = 0
        assertFalse("只剩 2 个角时不应判 T-spin", TetrisRules.isTSpinOnBoard(4, 17, t, board))
        val empty = Array(20) { IntArray(10) }
        assertTrue(TetrisRules.occupiedOnBoard(empty, -1, 10))
        assertTrue(TetrisRules.occupiedOnBoard(empty, 10, 10))
        assertTrue(TetrisRules.occupiedOnBoard(empty, 5, 20))
        assertFalse("顶部 y<0 视为开放", TetrisRules.occupiedOnBoard(empty, 5, -1))
        assertFalse(TetrisRules.isTSpinOnBoard(4, 17, t, empty))
    }

    @Test
    fun ordinaryTspinB2bComboAndPerfectClearScoring() {
        val single = TetrisRules.lockOutcome(1, false, false, 1, 0, false)
        assertEquals(100, single.scoreGain)
        assertEquals(1, single.nextCombo)
        assertFalse(single.nextBackToBack)
        assertFalse(single.difficult)

        val tetris = TetrisRules.lockOutcome(4, false, false, 1, 0, false)
        assertEquals(800, tetris.scoreGain)
        assertTrue(tetris.nextBackToBack)
        assertTrue(tetris.difficult)

        val b2bTetris = TetrisRules.lockOutcome(4, false, false, 1, 0, true)
        assertEquals("连续 Tetris 应有 1.5 倍 B2B 加成", 1200, b2bTetris.scoreGain)

        val tSpinZero = TetrisRules.lockOutcome(0, true, false, 1, 4, true)
        assertEquals("T-spin 不消行 400 分，且保留 B2B/清零连击", 400, tSpinZero.scoreGain)
        assertEquals(0, tSpinZero.nextCombo)
        assertTrue(tSpinZero.nextBackToBack)
        assertTrue(tSpinZero.tSpinZero)

        val tSpinDouble = TetrisRules.lockOutcome(2, true, false, 1, 0, false)
        assertEquals(1200, tSpinDouble.scoreGain)
        assertTrue(tSpinDouble.difficult)
        assertTrue(tSpinDouble.nextBackToBack)

        val b2bComboTSpin = TetrisRules.lockOutcome(1, true, false, 1, 2, true)
        // 800 基础 + 400 B2B + 100 Combo（第 3 连）
        assertEquals(1300, b2bComboTSpin.scoreGain)

        val comboLevel = TetrisRules.lockOutcome(1, false, false, 2, 1, false)
        // (100 基础 + 50 二连) * 2 级
        assertEquals(300, comboLevel.scoreGain)

        val pc = TetrisRules.lockOutcome(4, false, true, 1, 0, false)
        assertEquals("Tetris + 全清", 800 + 2000, pc.scoreGain)
        assertTrue(pc.perfectClear)

        val normalBreaksB2b = TetrisRules.lockOutcome(1, false, false, 1, 0, true)
        assertEquals(100, normalBreaksB2b.scoreGain)
        assertFalse("普通单消应中断 B2B", normalBreaksB2b.nextBackToBack)

        val noClear = TetrisRules.lockOutcome(0, false, false, 1, 4, true)
        assertEquals(0, noClear.scoreGain)
        assertEquals(0, noClear.nextCombo)
        assertTrue("不消行不中断 B2B", noClear.nextBackToBack)
    }

    @Test
    fun spinActionDescriptionIsHumanReadable() {
        val text = TetrisRules.describeSpinActions(
            listOf(
                TetrisRules.SPIN_STEP_ROTATE,
                TetrisRules.SPIN_STEP_RIGHT,
                17,
                TetrisRules.SPIN_STEP_ROTATE
            )
        )
        assertEquals("旋转 1 次，向右 1 格，下落 17 格，旋转 1 次", text)
        assertEquals("", TetrisRules.describeSpinActions(emptyList()))
    }
}