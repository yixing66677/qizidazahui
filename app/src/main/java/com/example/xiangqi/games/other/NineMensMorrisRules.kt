package com.example.xiangqi.games.other

/** 九子棋纯规则：24 点棋盘拓扑、成三、吃子保护、摆子/走子/三子飞行与困毙判断。 */
object NineMensMorrisRules {
    /** 24 个交叉点的连线邻接表：外圈 0-2/9-14/21-23、中圈 3-5/10-13/18-20、内圈 6-8/11-12/15-17。 */
    val ADJ = arrayOf(
        intArrayOf(1, 9), intArrayOf(0, 2, 4), intArrayOf(1, 14), intArrayOf(4, 10),
        intArrayOf(1, 3, 5, 7), intArrayOf(4, 13), intArrayOf(7, 11), intArrayOf(4, 6, 8, 16),
        intArrayOf(7, 12), intArrayOf(0, 10, 21), intArrayOf(3, 9, 11, 18), intArrayOf(6, 10, 15),
        intArrayOf(8, 13, 17), intArrayOf(5, 12, 14, 20), intArrayOf(2, 13, 23), intArrayOf(11, 16, 18),
        intArrayOf(7, 15, 17, 19), intArrayOf(12, 16, 20), intArrayOf(10, 15, 19), intArrayOf(16, 18, 20, 22),
        intArrayOf(13, 17, 19), intArrayOf(9, 22), intArrayOf(19, 21, 23), intArrayOf(14, 22)
    )
    /** 16 条成三直线：8 条横线 + 8 条竖线（含四条中线）。 */
    val LINES = arrayOf(
        intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(9, 10, 11), intArrayOf(12, 13, 14),
        intArrayOf(15, 16, 17), intArrayOf(18, 19, 20), intArrayOf(21, 22, 23),
        intArrayOf(0, 9, 21), intArrayOf(3, 10, 18), intArrayOf(6, 11, 15), intArrayOf(1, 4, 7),
        intArrayOf(16, 19, 22), intArrayOf(8, 12, 17), intArrayOf(5, 13, 20), intArrayOf(2, 14, 23)
    )

    fun inMill(board: IntArray, i: Int, p: Int): Boolean =
        LINES.any { l -> l.contains(i) && l.all { board[it] == p } }

    fun removable(board: IntArray, p: Int): List<Int> {
        val all = (0..23).filter { board[it] == p }
        val free = all.filter { !inMill(board, it, p) }
        return if (free.isNotEmpty()) free else all
    }

    fun total(board: IntArray, hand: IntArray, p: Int): Int = board.count { it == p } + hand[p - 1]

    fun movingPhase(hand: IntArray): Boolean = hand[0] == 0 && hand[1] == 0

    fun canMoveFrom(board: IntArray, hand: IntArray, i: Int): List<Int> {
        val p = board[i]
        if (p == 0) return emptyList()
        return if (movingPhase(hand) && board.count { it == p } == 3) (0..23).filter { board[it] == 0 }
        else ADJ[i].filter { board[it] == 0 }
    }

    fun hasAnyMove(board: IntArray, hand: IntArray, p: Int): Boolean {
        if (hand[p - 1] > 0) return board.any { it == 0 }
        return (0..23).any { board[it] == p && canMoveFrom(board, hand, it).isNotEmpty() }
    }

    /** 走子阶段无吃子计数：仅走子阶段累计；摆子阶段、刚结束摆子或吃子后归零。 */
    fun advanceQuietPlies(current: Int, captured: Boolean, placed: Boolean, hand: IntArray): Int =
        if (placed || !movingPhase(hand) || captured) 0 else current + 1
}