package com.example.xiangqi.games.other

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 第四轮内置 AI 补漏回归测试：军棋明棋（JunqiAi）的战术、合法性与时间预算。 */
class BuiltInAiRound4Test {

    @Test
    fun junqiRevealedAiMustStopImmediateFlagCapture() {
        val board = IntArray(JunqiRules.N)
        val redFlag = JunqiRules.idx(11, 1)
        val blackEngineer = JunqiRules.idx(11, 2)
        val redCommander = JunqiRules.idx(10, 2)
        val blackFlag = JunqiRules.idx(0, 1)
        board[redFlag] = JunqiRules.FLAG
        board[blackEngineer] = -JunqiRules.ENGINEER
        board[redCommander] = JunqiRules.COMMANDER
        board[blackFlag] = -JunqiRules.FLAG
        val before = board.copyOf()

        // 红方若不先吃掉紧邻军旗的黑工兵，黑方下一手直接扛旗；搜索必须选择吃掉工兵。
        val mv = JunqiAi.bestMove(board, 1, 2, 300L)
        assertNotNull(mv)
        assertEquals(redCommander, mv!!.from)
        assertEquals(blackEngineer, mv.to)
        assertArrayEquals("搜索不得改动传入棋盘", before, board)
    }

    @Test
    fun junqiRevealedAiEngineerPrefersClearingMine() {
        val board = IntArray(JunqiRules.N)
        val redFlag = JunqiRules.idx(11, 1)
        val blackFlag = JunqiRules.idx(6, 2)   // 黑旗就在黑雷正后方（非行营、非铁路）
        val engineer = JunqiRules.idx(8, 2)    // 行营里的工兵，只能一步步走
        val blackMine = JunqiRules.idx(7, 2)
        val blackPlatoon = JunqiRules.idx(0, 0)
        board[redFlag] = JunqiRules.FLAG
        board[blackFlag] = -JunqiRules.FLAG
        board[engineer] = JunqiRules.ENGINEER
        board[blackMine] = -JunqiRules.MINE
        board[blackPlatoon] = -JunqiRules.PLATOON
        val legal = JunqiRules.legalMoves(board, 1).toSet()
        val before = board.copyOf()

        // 工兵排掉黑雷后下一步即可扛旗，3 层搜索应直接选择排雷。
        val mv = JunqiAi.bestMove(board, 1, 3, 400L)
        assertNotNull(mv)
        assertTrue("返回着法必须合法", mv in legal)
        assertEquals(engineer, mv!!.from)
        assertEquals(blackMine, mv.to)
        assertArrayEquals(before, board)
    }

    @Test
    fun junqiRevealedAiInitialBoardReturnsLegalMoveWithoutMutation() {
        val board = JunqiRules.initialState(Random(42))
        val before = board.copyOf()
        val legal = JunqiRules.legalMoves(board, 1).toSet()
        assertTrue("开局应有合法着法", legal.isNotEmpty())

        val start = System.currentTimeMillis()
        val mv = JunqiAi.bestMove(board, 1, 4, 300L)
        val cost = System.currentTimeMillis() - start
        assertNotNull(mv)
        assertTrue("返回着法必须属于合法着法集合", mv in legal)
        assertArrayEquals("搜索不得改动传入棋盘", before, board)
        assertTrue("开局 4 层搜索不应卡顿，实际 ${cost}ms", cost < 3000L)

        assertNull("空棋盘没有着法时返回 null", JunqiAi.bestMove(IntArray(JunqiRules.N), 1, 2, 100L))
    }

    @Test
    fun junqiRevealedAiMidgameStaysDeterministicAndWithinBudget() {
        val board = JunqiRules.initialState(Random(7))
        var side = 1
        repeat(6) {
            val moves = JunqiRules.legalMoves(board, side)
            assertTrue("推进过程中不应无子可动", moves.isNotEmpty())
            JunqiRules.applyMove(board, moves[it % moves.size])
            side = -side
        }
        val legal = JunqiRules.legalMoves(board, side).toSet()
        val before = board.copyOf()
        val start = System.currentTimeMillis()
        val first = JunqiAi.bestMove(board, side, 6, 500L)
        val cost = System.currentTimeMillis() - start
        assertNotNull(first)
        assertTrue("中局返回着法必须合法", first in legal)
        assertArrayEquals("搜索后棋盘必须保持不变", before, board)
        assertTrue("6 层 500ms 预算下不应严重超时，实际 ${cost}ms", cost < 3500L)

        val second = JunqiAi.bestMove(board, side, 6, 500L)
        assertEquals("同一局面重复搜索应得到相同着法", first, second)
    }
}