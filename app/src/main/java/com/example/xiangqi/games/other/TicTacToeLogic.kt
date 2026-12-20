package com.example.xiangqi.games.other

/** 井字棋纯规则与 minimax（评分始终以电脑 O 为视角：O 胜为正、X 胜为负）。 */
object TicTacToeLogic {
    const val EMPTY = 0
    const val HUMAN = 1
    const val AI = 2
    private val LINES = arrayOf(
        intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
        intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
        intArrayOf(0, 4, 8), intArrayOf(2, 4, 6)
    )
    /** 人类/提示的候选顺序：中心、四角、四边；同分时优先靠前的位置。 */
    private val HUMAN_ORDER = intArrayOf(4, 0, 2, 6, 8, 1, 3, 5, 7)
    private val AI_ORDER = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8)

    fun winner(b: IntArray): Int {
        for (l in LINES) {
            if (b[l[0]] != EMPTY && b[l[0]] == b[l[1]] && b[l[1]] == b[l[2]]) return b[l[0]]
        }
        return EMPTY
    }

    fun isFull(b: IntArray): Boolean = b.none { it == EMPTY }

    /**
     * player 为接下来要落子的一方；落子后必须把 [player] 换成对手，否则搜索会默认同一方连走。
     */
    fun minimax(b: IntArray, depth: Int, player: Int): Int {
        val w = winner(b)
        if (w == AI) return 10 - depth
        if (w == HUMAN) return depth - 10
        if (isFull(b)) return 0
        return if (player == AI) {
            var best = -10
            for (i in 0..8) if (b[i] == EMPTY) {
                b[i] = AI
                best = maxOf(best, minimax(b, depth + 1, HUMAN))
                b[i] = EMPTY
            }
            best
        } else {
            var best = 10
            for (i in 0..8) if (b[i] == EMPTY) {
                b[i] = HUMAN
                best = minOf(best, minimax(b, depth + 1, AI))
                b[i] = EMPTY
            }
            best
        }
    }

    /** 返回 player 的最佳落点（0..8），无子可下或局面已结束返回 -1。不修改 board。 */
    fun bestMove(board: IntArray, player: Int): Int {
        if (winner(board) != EMPTY || isFull(board)) return -1
        val order = if (player == HUMAN) HUMAN_ORDER else AI_ORDER
        val next = if (player == AI) HUMAN else AI
        var best = -1
        var bestScore = if (player == AI) Int.MIN_VALUE else Int.MAX_VALUE
        for (i in order) {
            if (board[i] != EMPTY) continue
            board[i] = player
            val sc = minimax(board, 1, next)
            board[i] = EMPTY
            if (player == AI) {
                if (sc > bestScore) { bestScore = sc; best = i }
            } else {
                if (sc < bestScore) { bestScore = sc; best = i }
            }
        }
        return best
    }

    fun moveName(cell: Int): String = "第${cell / 3 + 1}行 第${cell % 3 + 1}列"
}