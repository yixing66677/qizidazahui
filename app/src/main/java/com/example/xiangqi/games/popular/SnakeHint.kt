package com.example.xiangqi.games.popular

import kotlin.math.abs

/** 贪吃蛇内置提示（纯逻辑，可 JVM 单测）：排除反向与立即死亡方向，结合 BFS 寻食和剩余空间评分。 */
object SnakeHint {
    data class Recommendation(val dx: Int, val dy: Int, val message: String)

    private fun inside(cols: Int, rows: Int, x: Int, y: Int): Boolean = x in 0 until cols && y in 0 until rows

    private fun floodCount(cols: Int, rows: Int, sx: Int, sy: Int, blocked: Set<Pair<Int, Int>>): Int {
        val seen = BooleanArray(cols * rows)
        val qx = IntArray(cols * rows); val qy = IntArray(cols * rows)
        var qh = 0; var qt = 0
        qx[qt] = sx; qy[qt] = sy; qt++
        seen[sy * cols + sx] = true
        var count = 0
        val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        while (qh < qt) {
            val x = qx[qh]; val y = qy[qh]; qh++
            count++
            for ((adx, ady) in dirs) {
                val nx = x + adx; val ny = y + ady
                if (!inside(cols, rows, nx, ny)) continue
                val key = ny * cols + nx
                if (seen[key]) continue
                if (blocked.contains(nx to ny)) continue
                seen[key] = true
                qx[qt] = nx; qy[qt] = ny; qt++
            }
        }
        return count
    }

    /** 从蛇头 BFS 到食物，避开 blocked，返回最短路径的第一步方向；到不了返回 null。 */
    private fun bfsFirstStep(
        cols: Int, rows: Int, head: Pair<Int, Int>, food: Pair<Int, Int>, blocked: Set<Pair<Int, Int>>
    ): Pair<Int, Int>? {
        if (food.first < 0 || food.second < 0) return null
        val seen = BooleanArray(cols * rows)
        val qx = IntArray(cols * rows); val qy = IntArray(cols * rows)
        val fx = IntArray(cols * rows); val fy = IntArray(cols * rows)
        var qh = 0; var qt = 0
        qx[qt] = head.first; qy[qt] = head.second; qt++
        seen[head.second * cols + head.first] = true
        val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        while (qh < qt) {
            val x = qx[qh]; val y = qy[qh]; val sdx = fx[qh]; val sdy = fy[qh]; qh++
            for ((adx, ady) in dirs) {
                val nx = x + adx; val ny = y + ady
                if (!inside(cols, rows, nx, ny)) continue
                val key = ny * cols + nx
                if (seen[key]) continue
                if (blocked.contains(nx to ny)) continue
                seen[key] = true
                val ndx = if (x == head.first && y == head.second) adx else sdx
                val ndy = if (x == head.first && y == head.second) ady else sdy
                if (nx == food.first && ny == food.second) return ndx to ndy
                qx[qt] = nx; qy[qt] = ny; fx[qt] = ndx; fy[qt] = ndy; qt++
            }
        }
        return null
    }

    /**
     * [snake] 蛇头在前、蛇尾在后；[curDx]/[curDy] 为当前实际行进方向。
     * 没有安全方向（或棋盘已满）时返回 null。
     */
    fun recommend(
        cols: Int, rows: Int, snake: List<Pair<Int, Int>>, curDx: Int, curDy: Int, food: Pair<Int, Int>
    ): Recommendation? {
        if (snake.isEmpty() || cols <= 0 || rows <= 0) return null
        if (food.first < 0 || food.second < 0) return null
        val head = snake.first()
        val dirs = listOf(1 to 0, -1 to 0, 0 to -1, 0 to 1)
        val bodyWithTail = snake.toSet()
        val bodyNoTail = snake.dropLast(1).toSet()
        val bfsStep = bfsFirstStep(cols, rows, head, food, bodyNoTail)
        var best: Pair<Int, Int>? = null
        var bestScore = -1e18
        for ((ndx, ndy) in dirs) {
            if (SnakeRules.isOpposite(curDx, curDy, ndx, ndy)) continue
            val nx = head.first + ndx; val ny = head.second + ndy
            if (!inside(cols, rows, nx, ny)) continue
            // 非吃食物时蛇尾当拍会让出，因此按去掉尾格判断是否撞身
            if (bodyNoTail.contains(nx to ny)) continue
            val eats = nx == food.first && ny == food.second
            val blockedAfter: Set<Pair<Int, Int>> =
                if (eats) bodyWithTail else bodyNoTail.filterTo(HashSet()) { it != snake.last() }
            val space = floodCount(cols, rows, nx, ny, blockedAfter)
            val newLen = snake.size + if (eats) 1 else 0
            val dist = abs(nx - food.first) + abs(ny - food.second)
            var score = space * 2.0 - dist * 3.0
            if (eats) score += 1000.0
            if (space < newLen) score -= 500.0
            if (bfsStep != null && bfsStep.first == ndx && bfsStep.second == ndy) score += 400.0
            if (score > bestScore) { bestScore = score; best = ndx to ndy }
        }
        val b = best ?: return null
        val name = when (b) {
            1 to 0 -> "右 →"
            -1 to 0 -> "左 ←"
            0 to -1 -> "上 ↑"
            else -> "下 ↓"
        }
        return Recommendation(b.first, b.second, "提示：建议下一格向 $name 移动（橙色格为建议落点）")
    }
}