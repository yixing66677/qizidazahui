package com.example.xiangqi.games.draughts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 弗里斯兰跳棋：王普通移动只能走对角线；横竖方向只用于吃子，且按同色格间距 2 计算。 */
class DraughtsRuleTest {

    private fun emptyBoard(): Array<IntArray> = Array(10) { IntArray(10) }

    @Test
    fun frisianKingSimpleMovesAreDiagonalOnly() {
        val rules = DraughtsRules(DraughtsVariant.FRISIAN)
        val board = emptyBoard()
        board[5][5] = 2 // 黑王
        val moves = rules.legalMoves(board, 0)
        assertTrue(moves.isNotEmpty())
        assertTrue(moves.all { kotlin.math.abs(it.tr - it.fr) == kotlin.math.abs(it.tc - it.fc) })
        assertFalse(moves.any { it.tr == it.fr || it.tc == it.fc })
    }

    @Test
    fun frisianManCapturesOrthogonallyOnSameColourSquares() {
        val rules = DraughtsRules(DraughtsVariant.FRISIAN)
        val board = emptyBoard()
        board[5][5] = 1 // 黑兵
        board[5][7] = 3 // 白兵，同色格水平相邻（坐标差 2）
        val moves = rules.legalMoves(board, 0)
        val cap = moves.firstOrNull { it.fr == 5 && it.fc == 5 && it.tr == 5 && it.tc == 9 }
        assertNotNull("弗里斯兰兵应能横向跳过同色格上的敌子落到 (5,9)", cap)
        cap!!
        assertEquals(listOf(5 to 7), cap.captures)
        val next = rules.apply(board, cap)
        assertEquals(0, next[5][5])
        assertEquals(0, next[5][7])
        assertEquals(1, next[5][9])
    }

    @Test
    fun frisianKingCapturesOrthogonallyOnSameColourSquares() {
        val rules = DraughtsRules(DraughtsVariant.FRISIAN)
        val board = emptyBoard()
        board[5][5] = 2 // 黑王
        board[5][7] = 3 // 白兵
        val moves = rules.legalMoves(board, 0)
        assertTrue(moves.any {
            it.fr == 5 && it.fc == 5 && it.tr == 5 && it.tc == 9 &&
                it.captures == listOf(5 to 7)
        })
    }

    @Test
    fun englishDraughtsCanHaveTwoCaptureRoutesWithSameEndpoint() {
        val rules = DraughtsRules(DraughtsVariant.ENGLISH)
        val board = Array(8) { IntArray(8) }
        board[5][5] = 1 // 黑兵
        board[4][4] = 3; board[4][6] = 3
        board[2][4] = 3; board[2][6] = 3
        val moves = rules.legalMoves(board, 0).filter {
            it.fr == 5 && it.fc == 5 && it.tr == 1 && it.tc == 5 && it.captures.size == 2
        }
        assertEquals(2, moves.size)
        val routes = moves.map { it.captures.toSet() }.toSet()
        assertEquals(
            setOf(setOf(4 to 4, 2 to 4), setOf(4 to 6, 2 to 6)),
            routes
        )
    }
}