package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 军棋暗棋/翻棋 AI 强化后的专项回归测试。 */
class JunqiModesAiUpgradeTest {

    @Test
    fun hiddenAiCapturesKnownWeakerEnemyWithinBudget() {
        val b = IntArray(JunqiRules.N)
        val known = BooleanArray(JunqiRules.N)
        // 黑方（AI，side=-1）连长在 (6,0)，已探明红方排长在 (6,1)
        b[JunqiRules.idx(6, 0)] = -JunqiRules.COMPANY
        b[JunqiRules.idx(6, 1)] = JunqiRules.PLATOON
        known[JunqiRules.idx(6, 1)] = true
        val t0 = System.nanoTime()
        val mv = JunqiHiddenAi.bestMove(b, -1, known, 300L)
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertNotNull(mv)
        assertEquals(JunqiRules.idx(6, 1), mv!!.to)
        assertTrue("暗棋搜索应在预算附近返回，实际 ${ms}ms", ms < 2000L)
    }

    @Test
    fun flipAiCapturesRevealedEnemyFlagWhenNoMinesRemain() {
        val b = IntArray(JunqiRules.N)
        val shown = BooleanArray(JunqiRules.N)
        b[JunqiRules.idx(1, 1)] = -JunqiRules.COMMANDER
        b[JunqiRules.idx(0, 1)] = JunqiRules.FLAG
        shown[JunqiRules.idx(1, 1)] = true
        shown[JunqiRules.idx(0, 1)] = true
        val act = JunqiFlipAi.bestAction(b, shown, -1, Random(1), 400L)
        assertTrue(act is JunqiFlipAi.FlipAction.Move)
        assertEquals(
            JunqiRules.idx(0, 1),
            (act as JunqiFlipAi.FlipAction.Move).move.to
        )
    }

    @Test
    fun flipAiRespectsMineProtectionEvenWithHiddenEnemyMine() {
        val b = IntArray(JunqiRules.N)
        val shown = BooleanArray(JunqiRules.N)
        b[JunqiRules.idx(1, 1)] = -JunqiRules.COMMANDER
        b[JunqiRules.idx(0, 1)] = JunqiRules.FLAG
        b[JunqiRules.idx(9, 0)] = JunqiRules.MINE // 敌方暗雷，未翻开
        shown[JunqiRules.idx(1, 1)] = true
        shown[JunqiRules.idx(0, 1)] = true
        val act = JunqiFlipAi.bestAction(b, shown, -1, Random(7), 300L)
        assertNotNull(act)
        if (act is JunqiFlipAi.FlipAction.Move) {
            assertFalse("地雷未清完时 AI 不应选择扛旗", act.move.to == JunqiRules.idx(0, 1))
            assertTrue(
                "AI 返回的移动必须是规则合法着法",
                JunqiRules.legalMoves(b, -1, shown, flipMode = true).any {
                    it.from == act.move.from && it.to == act.move.to
                }
            )
        }
    }

    @Test
    fun flipAiIsDeterministicAcrossDifferentUnrevealedLayoutsWithSamePublicInfo() {
        // 全暗翻棋开局：所有棋子位置占点相同、翻开状态全为 false，公共信息完全一致。
        // AI 不能因真实暗子摆法不同而给出不同选择。
        val b1 = JunqiRules.flipInitialState(Random(11))
        val b2 = JunqiRules.flipInitialState(Random(22))
        val shown = BooleanArray(JunqiRules.N)
        val a1 = JunqiFlipAi.bestAction(b1, shown, -1, Random(1), 500L)
        val a2 = JunqiFlipAi.bestAction(b2, shown, -1, Random(2), 500L)
        assertNotNull(a1)
        assertNotNull(a2)
        assertEquals("公共信息相同则暗子布局不应影响 AI 决策", a1, a2)
        if (a1 is JunqiFlipAi.FlipAction.Flip) {
            assertTrue(b1[a1.pos] != 0 && !shown[a1.pos])
        }
    }
}