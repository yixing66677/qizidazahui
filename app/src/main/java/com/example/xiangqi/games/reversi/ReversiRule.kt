package com.example.xiangqi.games.reversi

/**
 * 黑白棋（Reversi/Othello）规则核心（纯 Kotlin，可主机单测）。
 *
 * 8×8 棋盘，黑先。落子必须把对方一条(或多条)直线上被两端夹住的连续子翻转为己方；
 * 无法落子则 pass；双方都无走法或棋盘下满则结束，子多者胜。
 *
 * 坐标：board[row][col]，col=file(0=a..7=h)，row=rank-1(0=第1行..7=第8行)。
 * Edax 坐标如 "d3" = 列d(3)、行3 → row=2、col=3。
 * 棋子：' ' 空、'X' 黑、'O' 白。
 */
const val REVERSI_SIZE = 8

/** 一步落子（仅需落点）。 */
data class ReversiMove(val row: Int, val col: Int)

/** 对局结果。 */
sealed class ReversiResult {
    object Playing : ReversiResult()
    data class Win(val blackWins: Boolean) : ReversiResult()
    object Draw : ReversiResult()
}

object ReversiRule {

    const val EMPTY: Char = ' '
    const val BLACK: Char = 'X'
    const val WHITE: Char = 'O'

    private val DIRS = arrayOf(
        intArrayOf(-1, -1), intArrayOf(-1, 0), intArrayOf(-1, 1),
        intArrayOf(0, -1), intArrayOf(0, 1),
        intArrayOf(1, -1), intArrayOf(1, 0), intArrayOf(1, 1)
    )

    fun emptyBoard(): Array<CharArray> = Array(REVERSI_SIZE) { CharArray(REVERSI_SIZE) { EMPTY } }

    fun cloneBoard(b: Array<CharArray>): Array<CharArray> = Array(REVERSI_SIZE) { r -> b[r].clone() }

    /** 标准开局：白 d4/e5，黑 d5/e4（黑先）。 */
    fun initial(): Array<CharArray> {
        val b = emptyBoard()
        b[3][3] = WHITE; b[4][4] = WHITE   // d4, e5
        b[3][4] = BLACK; b[4][3] = BLACK   // e4, d5
        return b
    }

    fun inBoard(r: Int, c: Int): Boolean = r in 0 until REVERSI_SIZE && c in 0 until REVERSI_SIZE

    fun opponent(s: Char): Char = if (s == BLACK) WHITE else BLACK

    /** 若 (r,c) 对 side 是合法落子，返回该落子会翻转的所有格子；非法返回空列表。 */
    fun flipsFor(board: Array<CharArray>, r: Int, c: Int, side: Char): List<Pair<Int, Int>> {
        if (!inBoard(r, c) || board[r][c] != EMPTY) return emptyList()
        val opp = opponent(side)
        val flips = ArrayList<Pair<Int, Int>>()
        for (d in DIRS) {
            val line = ArrayList<Pair<Int, Int>>()
            var rr = r + d[0]; var cc = c + d[1]
            while (inBoard(rr, cc) && board[rr][cc] == opp) {
                line.add(rr to cc); rr += d[0]; cc += d[1]
            }
            if (line.isNotEmpty() && inBoard(rr, cc) && board[rr][cc] == side) {
                flips.addAll(line)
            }
        }
        return flips
    }

    /** 某方的全部合法落子。 */
    fun legalMoves(board: Array<CharArray>, side: Char): List<ReversiMove> {
        val list = ArrayList<ReversiMove>()
        for (r in 0 until REVERSI_SIZE) for (c in 0 until REVERSI_SIZE) {
            if (flipsFor(board, r, c, side).isNotEmpty()) list.add(ReversiMove(r, c))
        }
        return list
    }

    fun hasLegalMove(board: Array<CharArray>, side: Char): Boolean {
        for (r in 0 until REVERSI_SIZE) for (c in 0 until REVERSI_SIZE) {
            if (flipsFor(board, r, c, side).isNotEmpty()) return true
        }
        return false
    }

    /** 执行落子（原地修改）：放置并翻转，返回翻转数；非法返回 -1。 */
    fun applyMove(board: Array<CharArray>, r: Int, c: Int, side: Char): Int {
        val flips = flipsFor(board, r, c, side)
        if (flips.isEmpty()) return -1
        board[r][c] = side
        for ((fr, fc) in flips) board[fr][fc] = side
        return flips.size
    }

    fun count(board: Array<CharArray>, side: Char): Int {
        var n = 0
        for (r in 0 until REVERSI_SIZE) for (c in 0 until REVERSI_SIZE) if (board[r][c] == side) n++
        return n
    }

    /** 下一手该谁走：优先对手，对手无子可走则本方继续(pass)，都无则返回 0(结束)。 */
    fun nextTurn(board: Array<CharArray>, justMoved: Char): Char {
        val opp = opponent(justMoved)
        if (hasLegalMove(board, opp)) return opp
        if (hasLegalMove(board, justMoved)) return justMoved   // 对手 pass
        return ' '                                              // 双方都无 → 结束
    }

    fun isOver(board: Array<CharArray>): Boolean =
        !hasLegalMove(board, BLACK) && !hasLegalMove(board, WHITE)

    fun result(board: Array<CharArray>): ReversiResult {
        if (!isOver(board)) return ReversiResult.Playing
        val b = count(board, BLACK); val w = count(board, WHITE)
        return when {
            b > w -> ReversiResult.Win(true)
            w > b -> ReversiResult.Win(false)
            else -> ReversiResult.Draw
        }
    }

    /** 落子 → Edax 坐标（如 d3）。 */
    fun moveToEdax(m: ReversiMove): String = "${('a' + m.col)}${m.row + 1}"

    /** Edax 坐标（如 d3/F5）→ (row,col)。 */
    fun parseEdaxMove(raw: String): ReversiMove? {
        val t = raw.trim().lowercase()
        val m = Regex("([a-h])([1-8])").find(t) ?: return null
        val col = m.groupValues[1][0] - 'a'
        val row = m.groupValues[2][0] - '1'
        return ReversiMove(row, col)
    }
}
