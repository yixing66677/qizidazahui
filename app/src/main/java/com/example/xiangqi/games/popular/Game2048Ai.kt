package com.example.xiangqi.games.popular

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * 2048 内置提示 AI：
 * 快速滑行模拟 + 迭代加深期望极大极小（落子/生成随机块）+ 置换表 +
 * 空格、平滑、单调、蛇形路径、合并潜力与角点启发评估。
 * 随机块生成位置很多时采用确定性的均匀抽样，并用时间预算保护，保证提示响应迅速。
 */
object Game2048Ai {
    data class Slide(val grid: Array<IntArray>, val gain: Int)

    private const val NEG = -1e18
    private const val LOG2 = 0.6931471805599453
    private const val TT_SIZE = 1 shl 13
    private const val TT_MASK = TT_SIZE - 1
    private val DIR_ORDER = intArrayOf(0, 1, 2, 3)

    private fun lg(v: Int): Double {
        if (v <= 0) return 0.0
        if ((v and (v - 1)) == 0) return Integer.numberOfTrailingZeros(v).toDouble()
        return ln(v.toDouble()) / LOG2
    }

    private fun collapseLine(line: IntArray, out: IntArray): Int {
        val nz = IntArray(4)
        var n = 0
        for (v in line) if (v != 0) nz[n++] = v
        var i = 0
        var j = 0
        var gain = 0
        while (i < n) {
            if (i + 1 < n && nz[i] == nz[i + 1]) {
                val v = nz[i] * 2
                out[j++] = v
                gain += v
                i += 2
            } else {
                out[j++] = nz[i]
                i++
            }
        }
        while (j < 4) out[j++] = 0
        return gain
    }

    /** 方向：0 左，1 上，2 右，3 下。棋盘无变化时返回 null。 */
    fun slide(grid: Array<IntArray>, dir: Int): Slide? {
        val out = Array(4) { IntArray(4) }
        val line = IntArray(4)
        val res = IntArray(4)
        var gain = 0
        var changed = false
        for (i in 0..3) {
            when (dir) {
                0 -> for (j in 0..3) line[j] = grid[i][j]
                1 -> for (j in 0..3) line[j] = grid[j][i]
                2 -> for (j in 0..3) line[j] = grid[i][3 - j]
                else -> for (j in 0..3) line[j] = grid[3 - j][i]
            }
            gain += collapseLine(line, res)
            when (dir) {
                0 -> for (j in 0..3) out[i][j] = res[j]
                1 -> for (j in 0..3) out[j][i] = res[j]
                2 -> for (j in 0..3) out[i][3 - j] = res[j]
                else -> for (j in 0..3) out[3 - j][i] = res[j]
            }
            for (j in 0..3) if (res[j] != line[j]) changed = true
        }
        return if (changed) Slide(out, gain) else null
    }

    private fun evaluate(g: Array<IntArray>): Double {
        var empties = 0
        var smooth = 0.0
        var maxTile = 0
        var maxR = -1
        var maxC = -1
        var sumLog = 0.0
        val logs = DoubleArray(16)
        for (r in 0..3) for (c in 0..3) {
            val v = g[r][c]
            if (v == 0) {
                empties++
                continue
            }
            val lv = lg(v)
            logs[r * 4 + c] = lv
            if (v > maxTile) { maxTile = v; maxR = r; maxC = c }
            sumLog += lv
            if (c < 3 && g[r][c + 1] != 0) smooth -= abs(lv - lg(g[r][c + 1]))
            if (r < 3 && g[r + 1][c] != 0) smooth -= abs(lv - lg(g[r + 1][c]))
        }
        if (maxTile == 0) return empties * 2.6

        fun lineMono(i0: Int, i1: Int, i2: Int, i3: Int): Double {
            val vals = intArrayOf(i0, i1, i2, i3)
            var inc = 0.0
            var dec = 0.0
            var prev = -1.0
            for (idx in vals) {
                val cur = logs[idx]
                if (cur <= 0.0) continue
                if (prev >= 0.0) {
                    if (prev > cur) dec += prev - cur else inc += cur - prev
                }
                prev = cur
            }
            return min(inc, dec)
        }
        // 用下标数组避免在循环里反复分配 IntArray
        var mono = 0.0
        for (r in 0..3) {
            mono += lineMono(r * 4, r * 4 + 1, r * 4 + 2, r * 4 + 3)
            mono += lineMono(r, r + 4, r + 8, r + 12)
        }

        // 合并潜力：相邻相等且非零的棋子留一点奖励，鼓励不破坏未来合并。
        var mergePairs = 0
        for (r in 0..3) for (c in 0..3) {
            val v = g[r][c]
            if (v == 0) continue
            if (c < 3 && g[r][c + 1] == v) mergePairs++
            if (r < 3 && g[r + 1][c] == v) mergePairs++
        }

        // 蛇形路径：最大牌越靠近某个角的蛇头、沿蛇形递减越顺畅越好。
        var snakeBest = -1e18
        for (startBottom in 0..1) for (startRight in 0..1) {
            var sum = 0.0
            var weight = 1.0
            for (rowStep in 0..3) {
                val r = if (startBottom == 0) rowStep else 3 - rowStep
                val leftToRight = ((rowStep and 1) == 0) == (startRight == 0)
                for (colStep in 0..3) {
                    val c = if (leftToRight) colStep else 3 - colStep
                    sum += logs[r * 4 + c] * weight
                    weight *= 0.88
                }
            }
            if (sum > snakeBest) snakeBest = sum
        }

        val cornerBonus = run {
            val edge = maxR == 0 || maxR == 3 || maxC == 0 || maxC == 3
            val corner = (maxR == 0 || maxR == 3) && (maxC == 0 || maxC == 3)
            when {
                corner -> lg(maxTile) * 1.35
                edge -> -lg(maxTile) * 0.45
                else -> -lg(maxTile) * 1.15
            }
        }
        return empties * 2.55 + smooth * 0.14 - mono * 1.25 + cornerBonus +
            sumLog * 0.035 + snakeBest * 0.20 + mergePairs * 0.10
    }

    /** 取均匀分布的至多 maxCells 个空格，避免随机块分支数指数爆炸。 */
    private fun pickCells(g: Array<IntArray>, maxCells: Int): List<Pair<Int, Int>> {
        val all = ArrayList<Pair<Int, Int>>(16)
        for (r in 0..3) for (c in 0..3) if (g[r][c] == 0) all.add(r to c)
        if (all.size <= maxCells) return all
        val picked = ArrayList<Pair<Int, Int>>(maxCells)
        val used = HashSet<Int>(maxCells * 2)
        for (k in 0 until maxCells) {
            val idx = if (maxCells <= 1) 0 else k * (all.size - 1) / (maxCells - 1)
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

    private class Search(val deadlineNs: Long) {
        var nodes = 0L
        var aborted = false
        var checkTime = true
        val keys = Array(5) { LongArray(TT_SIZE) { -1L } }
        val vals = Array(5) { DoubleArray(TT_SIZE) }
        val valid = Array(5) { BooleanArray(TT_SIZE) }

        fun outOfTime(): Boolean {
            if (aborted) return true
            if (!checkTime) return false
            nodes++
            if ((nodes and 63L) == 0L && System.nanoTime() > deadlineNs) {
                aborted = true
            }
            return aborted
        }

        private fun keyOf(g: Array<IntArray>): Long {
            var key = 0L
            for (r in 0..3) for (c in 0..3) {
                val v = g[r][c]
                val exp = if (v == 0) 0 else Integer.numberOfTrailingZeros(v)
                if (v != 0 && (v and (v - 1)) != 0) return -1L
                if (exp > 15) return -1L
                key = (key shl 4) or exp.toLong()
            }
            return key
        }

        private fun ttIndex(key: Long): Int = ((key xor (key ushr 32)) * -7046029254386353131L ushr 48).toInt() and TT_MASK

        fun chanceNode(g: Array<IntArray>, depth: Int): Double {
            if (outOfTime()) return evaluate(g)
            val maxCells = when {
                depth >= 2 -> 4
                depth == 1 -> 5
                else -> 3
            }
            val list = spawns(g, maxCells)
            if (list.isEmpty()) return evaluate(g) - 1e5
            var sum = 0.0
            var weightSum = 0.0
            for ((ng, p) in list) {
                if (outOfTime()) break
                val v = if (depth <= 0) evaluate(ng) else maxNode(ng, depth)
                sum += p * v
                weightSum += p
                if (aborted) break
            }
            return if (weightSum > 0.0) sum / weightSum else evaluate(g) - 1e5
        }

        fun maxNode(g: Array<IntArray>, depth: Int): Double {
            if (depth <= 0) return evaluate(g)
            if (outOfTime()) return evaluate(g)
            val key = keyOf(g)
            // keyOf 用 -1 表示棋盘出现超过 15 次方或非 2 的幂，跳过置换表即可。
            val ti = if (key != -1L) ttIndex(key) else -1
            if (ti >= 0 && depth < valid.size && valid[depth][ti] && keys[depth][ti] == key) {
                return vals[depth][ti]
            }
            var best = NEG
            var any = false
            for (d in DIR_ORDER) {
                val s = slide(g, d) ?: continue
                any = true
                val sc = chanceNode(s.grid, depth - 1)
                if (sc > best) best = sc
                if (aborted) break
            }
            if (!any) return evaluate(g) - 1e6
            if (ti >= 0 && depth < valid.size && !aborted) {
                keys[depth][ti] = key
                vals[depth][ti] = best
                valid[depth][ti] = true
            }
            return best
        }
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
            val deadline = System.nanoTime() + 300_000_000L
            val search = Search(deadline)
            // 第一层分支很小，必须完整算完作为保底。
            search.checkTime = false
            var bestDir = roots[0].first
            var bestScore = NEG
            for (depth in 1..4) {
                var localDir = roots[0].first
                var localScore = NEG
                var complete = true
                for ((d, s) in roots) {
                    if (depth > 1 && search.outOfTime()) { complete = false; break }
                    val sc = search.chanceNode(s.grid, depth) + lg(s.gain + 1) * 0.3
                    if (search.aborted && depth > 1) { complete = false; break }
                    if (sc > localScore) {
                        localScore = sc
                        localDir = d
                    }
                }
                if (complete) {
                    bestDir = localDir
                    bestScore = localScore
                }
                if (depth == 1) search.checkTime = true
                if (search.aborted) break
                if (System.nanoTime() > deadline) break
            }
            if (bestScore <= NEG / 2) bestDir = roots[0].first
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