package com.example.xiangqi.games.other

/**
 * 中国跳棋（121 孔六角星）的纯 Kotlin 规则辅助，供界面与 JVM 单测共用。
 *
 * 连跳关键点：第一步跳离后，起点已经空出来，后续连跳不能再把起点当成跳板，
 * 也不能把“落在起点”当成一个有效着法。
 */
object ChineseCheckersRules {
    const val N = 121
    const val ROWS = 17

    private val ROW_LEN = intArrayOf(1, 2, 3, 4, 13, 12, 11, 10, 9, 10, 11, 12, 13, 4, 3, 2, 1)
    private val ROW_X = Array(ROWS) { r -> IntArray(ROW_LEN[r]) { k -> -(ROW_LEN[r] - 1) + 2 * k } }
    private val INDEX = HashMap<Int, Int>()

    /** 每孔的原始行号与横向坐标（cx 以 2 为步长）。 */
    val CR = IntArray(N)
    val CX = IntArray(N)

    private val orthoDirs = arrayOf(
        intArrayOf(0, 4), intArrayOf(0, -4),
        intArrayOf(2, 2), intArrayOf(2, -2),
        intArrayOf(-2, 2), intArrayOf(-2, -2)
    )

    init {
        var idx = 0
        for (r in 0 until ROWS) for (x in ROW_X[r]) {
            INDEX[key(r, x)] = idx
            CR[idx] = r
            CX[idx] = x
            idx++
        }
    }

    private fun key(r: Int, x: Int) = (r + 1) * 100 + (x + 40)

    fun id(r: Int, x: Int): Int = INDEX[key(r, x)] ?: -1

    /** 开局：上方 10 孔红方（1），下方 10 孔蓝方（2）。 */
    fun initialCells(): IntArray = IntArray(N) { i ->
        when {
            CR[i] <= 3 -> 1
            CR[i] >= 13 -> 2
            else -> 0
        }
    }

    /** 1=红方（上方，目标下方 cr>=13）；2=蓝方（下方，目标上方 cr<=3）。 */
    fun inGoal(i: Int, player: Int): Boolean = if (player == 1) CR[i] >= 13 else CR[i] <= 3

    fun neighbors(i: Int): List<Int> {
        val r = CR[i]
        val x = CX[i]
        val out = ArrayList<Int>(6)
        for (dx in intArrayOf(-2, 2)) {
            val j = id(r, x + dx)
            if (j >= 0) out.add(j)
        }
        for (dr in intArrayOf(-1, 1)) for (dx in intArrayOf(-1, 1)) {
            val j = id(r + dr, x + dx)
            if (j >= 0) out.add(j)
        }
        return out
    }

    /** 从 start 出发所有单步/连跳可到达的空格（不能边跳边停，也不能折返落在起点）。 */
    fun reachableFrom(cells: IntArray, start: Int): Set<Int> {
        val result = HashSet<Int>()
        // 规则：一步只能选择“走一格”或“连续跳”，不能在跳跃途中再走一格
        for (nb in neighbors(start)) if (cells[nb] == 0) result.add(nb)

        val visited = HashSet<Int>()
        val stack = ArrayList<Int>()
        visited.add(start)
        stack.add(start)
        while (stack.isNotEmpty()) {
            val cur = stack.removeAt(stack.size - 1)
            val r = CR[cur]
            val x = CX[cur]
            for (d in orthoDirs) {
                val mr = r + d[0] / 2
                val mx = x + d[1] / 2
                val tr = r + d[0]
                val tx = x + d[1]
                val mid = id(mr, mx)
                val to = id(tr, tx)
                if (mid < 0 || to < 0) continue
                // 起点在第一步后已经空出，不能作为后续跳跃的中间跳板，也不能作为着法终点。
                if (mid != start && cells[mid] != 0 && to != start && cells[to] == 0) {
                    result.add(to)
                    if (visited.add(to)) stack.add(to)
                }
            }
        }
        return result
    }
}