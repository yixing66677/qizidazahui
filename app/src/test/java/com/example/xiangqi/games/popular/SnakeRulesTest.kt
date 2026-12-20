package com.example.xiangqi.games.popular

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnakeRulesTest {

    @Test
    fun oppositeDirectionIsCheckedAgainstCurrentMovement() {
        // 当前向右：向左是反向，不能接受
        assertTrue(SnakeRules.isOpposite(1, 0, -1, 0))
        // 当前向右：向上/向下是垂直转向，可以接受
        assertFalse(SnakeRules.isOpposite(1, 0, 0, -1))
        assertFalse(SnakeRules.isOpposite(1, 0, 0, 1))
        // 当前向上：向下是反向，左右可以接受
        assertTrue(SnakeRules.isOpposite(0, -1, 0, 1))
        assertFalse(SnakeRules.isOpposite(0, -1, -1, 0))
        assertFalse(SnakeRules.isOpposite(0, -1, 1, 0))
        // 非法零向量不会被误判为反向
        assertFalse(SnakeRules.isOpposite(0, 0, 0, 0))
    }
}