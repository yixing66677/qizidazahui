package com.example.xiangqi.games.popular

import com.example.xiangqi.games.connect4.Connect4Ai
import com.example.xiangqi.games.connect4.Connect4GameManager
import com.example.xiangqi.games.connect6.Connect6Ai
import com.example.xiangqi.games.connect6.Connect6GameManager
import com.example.xiangqi.games.gomoku.GomokuAi
import com.example.xiangqi.games.gomoku.GomokuRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInBoardAiTest {

    @Test fun gomokuEmptyBoardPlaysCenter() {
        val board = GomokuRule.emptyBoard(15)
        assertEquals(7 to 7, GomokuAi.bestMove(board, GomokuRule.BLACK, timeMs = 120))
    }

    @Test fun gomokuTakesImmediateWin() {
        val b = GomokuRule.emptyBoard(15)
        for (c in 3..6) b[7][c] = GomokuRule.WHITE
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 400)
        assertNotNull(mv)
        val (r, c) = mv!!
        assertEquals(7, r)
        assertTrue("应下在 (7,2) 或 (7,7) 立即成五，实际 $mv", c == 2 || c == 7)
    }

    @Test fun gomokuBlocksOpponentFour() {
        val b = GomokuRule.emptyBoard(15)
        // 黑棋四连 3..6，左端 (7,2) 已被白堵住，只剩 (7,7) 必须封堵
        for (c in 3..6) b[7][c] = GomokuRule.BLACK
        b[7][2] = GomokuRule.WHITE
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 500)
        assertEquals(7 to 7, mv)
    }

    @Test fun gomokuRespectsForbiddenCallback() {
        val b = GomokuRule.emptyBoard(15)
        for (c in 3..6) b[7][c] = GomokuRule.WHITE
        // 两个成五点里右侧被禁，必须选左侧
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 400) { r, c -> r == 7 && c == 7 }
        assertEquals(7 to 2, mv)
    }

    @Test fun gomokuNeverReturnsOccupiedCell() {
        val b = GomokuRule.emptyBoard(15)
        b[7][7] = GomokuRule.BLACK
        b[7][8] = GomokuRule.WHITE
        val mv = GomokuAi.bestMove(b, GomokuRule.WHITE, timeMs = 150)
        assertNotNull(mv)
        assertEquals(GomokuRule.EMPTY, b[mv!!.first][mv.second])
    }

    @Test fun connect4TakesImmediateWin() {
        val g = Connect4GameManager()
        // 人为构造：P1 在最底行 0,1,2 三连，轮到 P1
        g.debugBoard(arrayOf(
            "0000000", "0000000", "0000000", "0000000", "2000000", "1110000"
        ), Connect4GameManager.P1)
        val col = Connect4Ai.bestColumn(g.board, g.turn, timeMs = 200)
        assertEquals(3, col)
    }

    @Test fun connect4BlocksOpponentWin() {
        val g = Connect4GameManager()
        // P2 在底行 3,4,5 三连，左侧 2 已被 P1 占住，必须堵第 6 列
        g.debugBoard(arrayOf(
            "0000000", "0000000", "0000000", "0000000", "0000000", "0012220"
        ), Connect4GameManager.P1)
        val col = Connect4Ai.bestColumn(g.board, g.turn, timeMs = 250)
        assertEquals(6, col)
    }

    @Test fun connect4PrefersOwnWinOverBlocking() {
        val g = Connect4GameManager()
        // P1 底行 0,1,2 三连；P2 底行 4,5,6 三连，P1 应直接第 3 列获胜而不是去堵
        g.debugBoard(arrayOf(
            "0000000", "0000000", "0000000", "0000000", "0000000", "1110222"
        ), Connect4GameManager.P1)
        val col = Connect4Ai.bestColumn(g.board, g.turn, timeMs = 250)
        assertEquals(3, col)
    }

    @Test fun connect4OpeningTakesCenter() {
        val g = Connect4GameManager()
        val col = Connect4Ai.bestColumn(g.board, g.turn, timeMs = 150)
        assertEquals(3, col)
    }

    @Test fun connect6OpeningSingleStoneCenter() {
        val board = Array(Connect6GameManager.SIZE) { CharArray(Connect6GameManager.SIZE) { Connect6GameManager.EMPTY } }
        val mv = Connect6Ai.bestMoves(board, Connect6GameManager.BLACK, 1)
        assertEquals(listOf(9 to 9), mv)
    }

    @Test fun connect6BlocksBothOpenWinningPoints() {
        val n = Connect6GameManager.SIZE
        val board = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        for (c in 3..7) board[9][c] = Connect6GameManager.WHITE
        // 白棋两端 (9,2) 和 (9,8) 都能成六，黑方本回合两子必须全部堵住
        val moves = Connect6Ai.bestMoves(board, Connect6GameManager.BLACK, 2)
        assertEquals(2, moves.size)
        assertEquals(setOf(9 to 2, 9 to 8), moves.toSet())
    }

    @Test fun connect6TakesImmediateSix() {
        val n = Connect6GameManager.SIZE
        val board = Array(n) { CharArray(n) { Connect6GameManager.EMPTY } }
        for (c in 3..7) board[9][c] = Connect6GameManager.BLACK
        board[9][2] = Connect6GameManager.WHITE // 只留右端 (9,8) 成六
        val moves = Connect6Ai.bestMoves(board, Connect6GameManager.BLACK, 2)
        assertTrue(moves.isNotEmpty())
        assertEquals(9 to 8, moves.first())
        assertFalse(board[9][8] != Connect6GameManager.EMPTY)
    }
}