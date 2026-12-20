package com.example.xiangqi.games.popular

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * 2048 内置提示 AI：
 * 滑动模拟 + 迭代加深期望极大极小（落子/生成随机块）+ 空格、平滑、单调与角点启发评估。
 * 随机块生成位置很多时采用确定性的均匀抽样，并用时间预算保护，保证提示响应迅速。
 */
object Game2048Ai {
    data class Slide(val grid: Array<IntArray>, val gain: Int)

    private const val NEG = -1e18
    private var searchDeadline = Long.MAX_VALUE
    private val LOG2 = ln(2.0)

    private fun lg(v: Int): Double = ln(v.toDouble()) / LOG2

    private fun collapse(vals: IntArray): Pair<IntArray, Int> {
        val nz = ArrayList<Int>(4)
        for (v in vals) if (v != 0) nz.add(v)
        val out = ArrayList<Int>(4)
        var gain = 0
        var i = 0
        while (i < nz.size) {
            if (i + 1 < nz.size && nz[i] == nz[i + 1]) {
                val v = nz[i] * 2
                out.add(v); gain += v; i += 2
            } else {
                out.add(nz[i]); i++
            }
        }
        while (out.size < 4) out.add(0)
        return out.toIntArray() to gain
    }

    /** 方向：0 左，1 上，2 右，3 下。棋盘无变化时返回 null。 */
    fun slide(grid: Array<IntArray>, dir: Int): Slide? {
        val out = Array(4) { grid[it].copyOf() }
        var gain = 0
        for (i in 0..3) {
            val coords = ArrayList<Pair<Int, Int>>(4)
            when (dir) {
                0 -> for (j in 0..3) coords.add(i to j)
                2 -> for (j in 3 downTo 0) coords.add(i to j)
                1 -> for (j in 0..3) coords.add(j to i)
                else -> for (j in 3 downTo 0) coords.add(j to i)
            }
            val vals = IntArray(4) { grid[coords[it].first][coords[it].second] }
            val (res, g) = collapse(vals)
            gain += g
            for (k in 0..3) out[coords[k].first][coords[k].second] = res[k]
        }
        var changed = false
        for (r in 0..3) for (c in 0..3) if (out[r][c] != grid[r][c]) changed = true
        return if (changed) Slide(out, gain) else null
    }

    private fun evaluate(g: Array<IntArray>): Double {
        var empties = 0
        var smooth = 0.0
        var mono = 0.0
        var maxTile = 0
        var maxR = -1
        var maxC = -1
        var sumLog = 0.0
        for (r in 0..3) for (c in 0..3) {
            val v = g[r][c]
            if (v == 0) { empties++; continue }
            if (v > maxTile) { maxTile = v; maxR = r; maxC = c }
            sumLog += lg(v)
            if (c < 3 && g[r][c + 1] != 0) smooth -= abs(lg(v) - lg(g[r][c + 1]))
            if (r < 3 && g[r + 1][c] != 0) smooth -= abs(lg(v) - lg(g[r + 1][c]))
        }
        fun lineMono(vals: IntArray): Double {
            var inc = 0.0
            var dec = 0.0
            var prev = 0
            for (v in vals) {
                if (v == 0) continue
                if (prev != 0) {
                    if (prev > v) dec += lg(prev) - lg(v) else inc += lg(v) - lg(prev)
                }
                prev = v
            }
            return min(inc, dec)
        }
        for (r in 0..3) {
            mono += lineMono(IntArray(4) { g[r][it] })
            mono += lineMono(IntArray(4) { g[it][r] })
        }
        // 最大数在角上最稳定，在边上次之，在腹地最差。
        val cornerBonus = if (maxTile > 0) {
            val edge = maxR == 0 || maxR == 3 || maxC == 0 || maxC == 3
            val corner = (maxR == 0 || maxR == 3) && (maxC == 0 || maxC == 3)
            when {
                corner -> lg(maxTile) * 1.1
                edge -> -lg(maxTile) * 0.35
                else -> -lg(maxTile) * 0.9
            }
        } else 0.0
        // 大牌与相邻牌差太大时略微惩罚；空格权重保证不会自杀式堵死。
        return empties * 2.45 + smooth * 0.16 - mono * 1.35 + cornerBonus + sumLog * 0.04
    }

    /** 取均匀分布的至多 maxCells 个空格，避免随机块分支数指数爆炸。 */
    private fun pickCells(g: Array<IntArray>, maxCells: Int): List<Pair<Int, Int>> {
        val all = ArrayList<Pair<Int, Int>>(16)
        for (r in 0..3) for (c in 0..3) if (g[r][c] == 0) all.add(r to c)
        if (all.size <= maxCells) return all
        val picked = ArrayList<Pair<Int, Int>>(maxCells)
        val used = HashSet<Int>(maxCells * 2)
        for (k in 0 until maxCells) {
            val idx = k * (all.size - 1) / (maxCells - 1)
            if (used.add(idx)) picked.add(all[idx])
        }
        return picked
    }

    private fun spawns(g: Array<IntArray>, maxCells: Int): List<Pair<Array<IntArray>, Double>> {
        val cells = pickCells(g, maxCells)
        if (cells.isEmpty()) return emptyList()
        val res = ArrayList<Pair<Array<IntArray>, Double>>(cells.size * 2)
        val cellShare = 0.9 / cells.size
        val fourShare = 0.1 / cells.size
        for ((r, c) in cells) {
            val g2 = Array(4) { g[it].copyOf() }
            g2[r][c] = 2
            res.add(g2 to cellShare)
            val g4 = Array(4) { g[it].copyOf() }
            g4[r][c] = 4
            res.add(g4 to fourShare)
        }
        return res
    }

    private fun outOfTime(): Boolean = System.nanoTime() > searchDeadline

    private fun chanceNode(g: Array<IntArray>, depth: Int): Double {
        val list = spawns(g, if (depth >= 2) 6 else 10)
        if (list.isEmpty()) return evaluate(g) - 1e5
        var sum = 0.0
        for ((ng, p) in list) {
            if (outOfTime()) return evaluate(ng)
            sum += p * (if (depth <= 0) evaluate(ng) else maxNode(ng, depth))
        }
        return sum
    }

    private fun maxNode(g: Array<IntArray>, depth: Int): Double {
        if (depth <= 0 || outOfTime()) return evaluate(g)
        var best = NEG
        var any = false
        for (d in 0..3) {
            val s = slide(g, d) ?: continue
            any = true
            val sc = chanceNode(s.grid, depth - 1)
            if (sc > best) best = sc
        }
        return if (any) best else evaluate(g) - 1e6
    }

    /** 返回推荐方向 0/1/2/3（左/上/右/下）；无路可走返回 -1。不修改传入棋盘。 */
    fun bestDirection(grid: Array<IntArray>): Int {
        val roots = ArrayList<Pair<Int, Slide>>(4)
        for (d in 0..3) {
            val s = slide(grid, d) ?: continue
            roots.add(d to s)
        }
        if (roots.isEmpty()) return -1
        synchronized(this) {
            searchDeadline = System.nanoTime() + 300_000_000L
            var bestDir = roots[0].first
            var bestScore = NEG
            try {
                // 迭代加深：至少完成一层评估，时间允许时继续加深到 3 层（共 4 步博弈）。
                for (depth in 1..3) {
                    var localDir = roots[0].first
                    var localScore = NEG
                    for ((d, s) in roots) {
                        val sc = chanceNode(s.grid, depth) + lg(s.gain + 1) * 0.3
                        if (sc > localScore) {
                            localScore = sc
                            localDir = d
                        }
                        if (outOfTime() && depth > 1) break
                    }
                    if (depth == 1 || !outOfTime()) {
                        bestDir = localDir
                        bestScore = localScore
                    }
                    if (outOfTime()) break
                }
                if (bestScore <= NEG / 2) bestDir = roots[0].first
            } finally {
                searchDeadline = Long.MAX_VALUE
            }
            return bestDir
        }
    }

    fun directionName(dir: Int): String = when (dir) {
        0 -> "← 向左"
        1 -> "↑ 向上"
        2 -> "→ 向右"
        3 -> "↓ 向下"
        else -> "无"
    }
}