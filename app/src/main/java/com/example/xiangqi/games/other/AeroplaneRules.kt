package com.example.xiangqi.games.other

/**
 * 经典中国飞行棋（图3 棋盘）规则核心（纯 Kotlin，可 JVM 单测）。
 *
 * 棋盘：四角基地（右上红、右下青、左下橙、左上绿），外圈 52 个圆点格顺时针排列，
 * 每方 4 架飞机。每方相对自己的进度：
 *   0..49  外圈 50 格（0 = 己方起飞点，49 = 己方跑道入口，也是己方最后一个颜色格）；
 *   50..55 己方颜色跑道 6 个圆点；
 *   56     中心终点。
 * 规则：
 *   - 掷出 6 才能从基地起飞到己方起飞点（相对 0）；掷出 6 可再掷一次。
 *   - 外圈颜色按 橙、绿、红、青 每 4 格循环；己方颜色格位于相对进度 1、5、…、45、49。
 *     落在己方颜色格（除入口 49）向前跳 4 格。
 *   - 相对进度 17（字母捷径格：红 T / 青 E / 橙 J / 绿 O）沿虚线飞到相对 29；
 *     到达 29 后因它也是己方颜色格，再向前跳 4 格到 33；若由 13 同色跳到 17 也继续沿虚线飞到 33。
 *   - 恰好到达 56（中心终点）才算完成；点数超出时到终点后按超出步数原路弹回。
 *   - 每次落在外圈格（含跳格/捷径落点）都会把该格上的对手飞机全部撞回基地；己方飞机可叠放，
 *     跑道与终点安全。起飞点上的飞机同样会被撞回。
 */
object AeroplaneRules {
    const val PLAYERS = 4
    const val OUTER = 52

    /** 己方相对进度 0..49 为外圈，50..55 为跑道 6 个圆点，56 为中心终点。 */
    const val RUNWAY_START = 50
    const val RUNWAY_END = 55
    const val GOAL = 56
    const val HANGAR = -1

    /** 外圈颜色编号：0 橙、1 绿、2 红、3 青。 */
    const val COLOR_ORANGE = 0
    const val COLOR_GREEN = 1
    const val COLOR_RED = 2
    const val COLOR_CYAN = 3

    /**
     * 经典四色玩家编号：0 红（右上）、1 青（右下）、2 橙（左下）、3 绿（左上），顺时针行动。
     * 外圈起飞点绝对下标：红 N(13)、青 S(26)、橙 D(39)、绿 I(0)。
     */
    const val RED = 0
    const val CYAN = 1
    const val ORANGE = 2
    const val GREEN = 3

    val STARTS4 = intArrayOf(13, 26, 39, 0)

    /** 旧双人接口保留：红、青两方。 */
    val STARTS = intArrayOf(13, 26)

    /** 捷径触发相对进度 17 → 目标相对进度 29（到 29 后再同色跳 4 格到 33）。 */
    const val SHORTCUT_TRIGGER = 17
    const val SHORTCUT_DEST = 29

    fun absTrackIndex(player: Int, relPos: Int): Int = (STARTS[player] + relPos) % OUTER

    fun absTrackIndex4(player: Int, relPos: Int): Int = (STARTS4[player] + relPos) % OUTER

    /** 外圈绝对格颜色编号：0 橙、1 绿、2 红、3 青。 */
    fun trackColor(absIndex: Int): Int = ((absIndex % 4) + 4) % 4

    /** 某玩家自己的颜色编号（0 橙、1 绿、2 红、3 青）。 */
    fun colorOfPlayer4(player: Int): Int = (STARTS4[player] + 1) % 4

    /** 该相对进度是否为己方颜色格（1,5,…,49）。 */
    fun isOwnColorRel(rel: Int): Boolean = rel in 1..49 && rel % 4 == 1

    data class Outcome(
        val newPos: Int,
        val captured: Int,
        val jumped: Boolean,
        val shortcut: Boolean,
        val finished: Boolean,
        /** 经典图3规则没有跑道交叉堵路，保留字段恒为 false 以兼容旧调用。 */
        val blocked: Boolean = false
    )

    /** 旧双人接口（红、青两方）。 */
    fun resolve(planes: Array<IntArray>, player: Int, plane: Int, die: Int): Outcome? =
        resolveInternal(planes, STARTS, player, plane, die)

    /** 经典四色飞行棋：planes 为 n×4（n 位玩家，按顺时针轮转）。 */
    fun resolve4(planes: Array<IntArray>, player: Int, plane: Int, die: Int): Outcome? =
        resolveInternal(planes, STARTS4, player, plane, die)

    private fun resolveInternal(
        planes: Array<IntArray>,
        starts: IntArray,
        player: Int,
        plane: Int,
        die: Int
    ): Outcome? {
        if (die !in 1..6) return null
        if (player !in planes.indices || plane !in 0..3) return null
        val n = planes.size
        if (starts.size < n) return null
        val from = planes[player][plane]
        if (from == GOAL) return null

        var landing: Int
        if (from == HANGAR) {
            if (die != 6) return null
            landing = 0
        } else {
            val raw = from + die
            landing = if (raw > GOAL) 2 * GOAL - raw else raw
        }

        var captured = 0
        fun captureAt(rel: Int) {
            if (rel !in 0..49) return
            val abs = (starts[player] + rel) % OUTER
            for (opp in 0 until n) {
                if (opp == player) continue
                for (k in 0 until 4) {
                    val op = planes[opp][k]
                    if (op in 0..49 && (starts[opp] + op) % OUTER == abs) {
                        planes[opp][k] = HANGAR
                        captured++
                    }
                }
            }
        }

        var cur = landing
        var jumped = false
        var shortcut = false

        if (cur in 0..49) {
            captureAt(cur)
            if (cur == SHORTCUT_TRIGGER) {
                // 直接落在虚线起点 17：飞到 29，再因 29 为己方颜色格跳到 33
                cur = SHORTCUT_DEST
                shortcut = true
                captureAt(cur)
                cur += 4
                jumped = true
                captureAt(cur)
            } else if (isOwnColorRel(cur) && cur != 49) {
                // 落在己方颜色格：向前跳 4 格；若正好跳到虚线起点 17，继续沿虚线飞
                cur += 4
                jumped = true
                captureAt(cur)
                if (cur == SHORTCUT_TRIGGER) {
                    cur = SHORTCUT_DEST
                    shortcut = true
                    captureAt(cur)
                    cur += 4
                    captureAt(cur)
                }
            }
            landing = cur
        }

        planes[player][plane] = landing
        return Outcome(landing, captured, jumped, shortcut, landing == GOAL, false)
    }
}