package com.example.xiangqi.games.popular

/**
 * 俄罗斯方块与 Guideline 对齐的纯规则/计分逻辑：
 * - 3 角 T-spin 判定（最后一次操作必须是一次成功旋转）；
 * - T-spin、Tetris、B2B、Combo、Perfect Clear 计分；
 * - T-spin 路径动作的统一编码与文字描述，供 AI、View 自动执行和测试共用。
 */
object TetrisRules {
    const val COLS = 10
    const val ROWS = 20

    /** T-spin 动作路径编码：负数/0 为单个操作，正数 N 表示非锁定下落 N 格。 */
    const val SPIN_STEP_LEFT = -1
    const val SPIN_STEP_RIGHT = -2
    const val SPIN_STEP_ROTATE = 0

    data class LockOutcome(
        val scoreGain: Int,
        val nextCombo: Int,
        val nextBackToBack: Boolean,
        val tSpin: Boolean,
        val tSpinZero: Boolean,
        val perfectClear: Boolean,
        val difficult: Boolean
    )

    private fun isOccupied(x: Int, y: Int, occupied: (Int, Int) -> Boolean): Boolean = occupied(x, y)

    /**
     * 标准 3 角判定：T 块中心四角中至少 3 格被墙/地板/已有方块占据。
     * [shape] 是当前 T 块的局部坐标，[px]/[py] 为方块原点。
     */
    fun isTSpin(
        px: Int,
        py: Int,
        shape: List<Pair<Int, Int>>,
        occupied: (Int, Int) -> Boolean
    ): Boolean {
        if (shape.size != 4) return false
        val cells = shape.toHashSet()
        val center = shape.firstOrNull { (x, y) ->
            val neighbors = listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)
            neighbors.count { it in cells } == 3
        } ?: return false
        val cx = px + center.first
        val cy = py + center.second
        val corners = listOf(
            cx - 1 to cy - 1,
            cx + 1 to cy - 1,
            cx - 1 to cy + 1,
            cx + 1 to cy + 1
        )
        return corners.count { isOccupied(it.first, it.second, occupied) } >= 3
    }

    /** 按棋盘坐标判断是否被已有方块或边界占据；顶部 y&lt;0 视为开放，左右墙和地板算占据。 */
    fun occupiedOnBoard(board: Array<IntArray>, x: Int, y: Int): Boolean {
        if (x !in 0 until COLS) return true
        if (y >= ROWS) return true
        if (y < 0) return false
        return board[y][x] != 0
    }

    fun isTSpinOnBoard(
        px: Int,
        py: Int,
        shape: List<Pair<Int, Int>>,
        board: Array<IntArray>
    ): Boolean = isTSpin(px, py, shape) { x, y -> occupiedOnBoard(board, x, y) }

    /** 位棋盘行掩码版本，供 AI 搜索使用。 */
    fun occupiedOnRows(rows: IntArray, x: Int, y: Int): Boolean {
        if (x !in 0 until COLS) return true
        if (y >= ROWS) return true
        if (y < 0) return false
        return ((rows[y] ushr x) and 1) != 0
    }

    fun isTSpinOnRows(
        px: Int,
        py: Int,
        shape: List<Pair<Int, Int>>,
        rows: IntArray
    ): Boolean = isTSpin(px, py, shape) { x, y -> occupiedOnRows(rows, x, y) }

    fun isPerfectClear(board: Array<IntArray>): Boolean =
        board.all { row -> row.all { it == 0 } }

    fun isPerfectClearRows(rows: IntArray): Boolean =
        rows.all { it == 0 }

    /**
     * 锁定结算：
     * - 普通消行 100/300/500/800；T-spin 0/1/2/3 行 400/800/1200/1600；
     * - Tetris 或带消行的 T-spin 属于难消行，连续难消行触发 B2B 1.5 倍加成；
     * - Combo 从第 2 连起每连 +50；
     * - 全清额外奖励 800/1200/1800/2000，全部乘以当前等级。
     */
    fun lockOutcome(
        cleared: Int,
        tSpin: Boolean,
        perfectClear: Boolean,
        level: Int,
        comboBefore: Int,
        backToBackBefore: Boolean
    ): LockOutcome {
        val lv = maxOf(1, level)
        val tSpinClear = tSpin && cleared > 0
        val difficult = cleared == 4 || tSpinClear
        val base = when {
            tSpin -> when (cleared) {
                0 -> 400
                1 -> 800
                2 -> 1200
                3 -> 1600
                else -> 1600 + (cleared - 3) * 400
            }
            else -> when (cleared) {
                0 -> 0
                1 -> 100
                2 -> 300
                3 -> 500
                else -> 800 + (cleared - 4) * 200
            }
        }
        val b2bBonus = if (difficult && backToBackBefore) base / 2 else 0
        val nextCombo = if (cleared > 0) comboBefore + 1 else 0
        val comboBonus = if (cleared > 0 && nextCombo > 1) (nextCombo - 1) * 50 else 0
        val pcBonus = if (perfectClear && cleared > 0) {
            when (cleared) {
                1 -> 800
                2 -> 1200
                3 -> 1800
                4 -> 2000
                else -> 2000 + (cleared - 4) * 400
            }
        } else {
            0
        }
        val gain = (base + b2bBonus + comboBonus + pcBonus) * lv
        val nextB2b = when {
            cleared == 0 -> backToBackBefore
            difficult -> true
            else -> false
        }
        return LockOutcome(
            scoreGain = gain,
            nextCombo = nextCombo,
            nextBackToBack = nextB2b,
            tSpin = tSpin,
            tSpinZero = tSpin && cleared == 0,
            perfectClear = perfectClear && cleared > 0,
            difficult = difficult
        )
    }

    /** 把 T-spin 路径编码转成人类可读步骤，如“向右 3 格，下落 16 格，旋转 2 次”。 */
    fun describeSpinActions(actions: List<Int>): String {
        if (actions.isEmpty()) return ""
        val parts = ArrayList<String>()
        var i = 0
        while (i < actions.size) {
            val a = actions[i]
            when {
                a == SPIN_STEP_LEFT -> {
                    var n = 0
                    while (i < actions.size && actions[i] == SPIN_STEP_LEFT) { n++; i++ }
                    parts.add("向左 $n 格")
                }
                a == SPIN_STEP_RIGHT -> {
                    var n = 0
                    while (i < actions.size && actions[i] == SPIN_STEP_RIGHT) { n++; i++ }
                    parts.add("向右 $n 格")
                }
                a == SPIN_STEP_ROTATE -> {
                    var n = 0
                    while (i < actions.size && actions[i] == SPIN_STEP_ROTATE) { n++; i++ }
                    parts.add("旋转 $n 次")
                }
                a > 0 -> {
                    parts.add("下落 $a 格")
                    i++
                }
                else -> i++
            }
        }
        return parts.joinToString("，")
    }
}