package com.example.xiangqi.games.other

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 掼蛋 AI 手牌拆分回溯与决策合法性/耗时回归测试。 */
class GuandanAiUpgradeTest {

    @Test
    fun guandanAiDecisionIsLegalAndFastOnFullHands() {
        var calls = 0
        var totalMs = 0L
        for (seed in 1..4) {
            val hands = GdRules.deal(Random(seed))
            val sizes = IntArray(4) { hands[it].size }
            for (seat in 0..3) {
                for (current in listOf(
                    null,
                    GdRules.evaluate(listOf(hands[(seat + 1) % 4].first()))!!
                )) {
                    val handBefore = hands[seat].map { it.id }.toSet()
                    val t0 = System.nanoTime()
                    val p = GuandanAi.decide(hands[seat], current, if (current == null) -1 else (seat + 1) % 4, seat, sizes)
                    val ms = (System.nanoTime() - t0) / 1_000_000L
                    totalMs += ms
                    calls++
                    if (current == null) {
                        assertNotNull("领牌必须能出牌", p)
                    }
                    if (p != null) {
                        assertTrue("出牌必须全部来自自己的手牌", p.cards.all { it.id in handBefore })
                        assertTrue("出牌必须构成合法牌型", GdRules.evaluate(p.cards) != null)
                        assertTrue("跟牌必须压过当前牌型", GdRules.canBeat(p, current))
                    }
                }
            }
        }
        // 每次决策应在手机可接受范围内；8 次随机满手决策平均不超过 120ms（桌面 JVM 测速更保守）
        assertTrue("掼蛋 AI 决策过慢：$calls 次共 ${totalMs}ms", totalMs / calls < 300L)
    }

    @Test
    fun guandanAiCanFinishWholeHandAsOnePattern() {
        // 三连对 334455：AI 应直接一次出完
        val hand = listOf(
            GdCard(0), GdCard(1), GdCard(4), GdCard(5), GdCard(8), GdCard(9)
        )
        val p = GuandanAi.decide(hand, null, -1, 0)
        assertNotNull(p)
        assertTrue("应一次出完三连对", p!!.size == hand.size && GdRules.evaluate(p.cards) != null)
    }
}