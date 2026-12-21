package com.example.xiangqi.games.other

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.random.Random

/** 数字华容道 / N 数码：通用规则（3×3～8×8）；4×4 及以下用 IDA* + 曼哈顿距离 + 线性冲突求解，超时用加权 A* 兜底。 */
object Puzzle15Logic {
    fun solved(n: Int): IntArray = IntArray(n * n) { i -> if (i == n * n - 1) 0 else i + 1 }

    fun isSolved(board: IntArray): Boolean {
        val last = board.size - 1
        for (i in 0 until last) if (board[i] != i + 1) return false
        return board[last] == 0
    }

    fun neighbors(blank: Int, n: Int): List<Int> {
        val r = blank / n
        val c = blank % n
        val out = ArrayList<Int>(4)
        if (r > 0) out.add(blank - n)
        if (r < n - 1) out.add(blank + n)
        if (c > 0) out.add(blank - 1)
        if (c < n - 1) out.add(blank + 1)
        return out
    }

    /** 标准可解性判断（通用版）：宽度为偶数时看“逆序数 + 空格距底行数”的奇偶性。 */
    fun solvable(board: IntArray, n: Int): Boolean {
        val vals = board.filter { it != 0 }
        var inv = 0
        for (i in vals.indices) for (j in i + 1 until vals.size) if (vals[i] > vals[j]) inv++
        if (n % 2 == 1) return inv % 2 == 0
        val blank = board.indexOf(0)
        val blankRowFromBottom = n - blank / n
        return (inv + blankRowFromBottom) % 2 == 1
    }

    /** 从完成态随机倒着走若干步打乱，既随机又保证一定有解；避免马上走回头路。 */
    fun shuffle(n: Int, steps: Int, rng: Random = Random.Default): IntArray {
        val board = solved(n)
        var blank = board.size - 1
        var prev = -1
        repeat(steps.coerceAtLeast(1)) {
            val cands = neighbors(blank, n).filter { it != prev }
            val pick = cands[rng.nextInt(cands.size)]
            board[blank] = board[pick]
            board[pick] = 0
            prev = blank
            blank = pick
        }
        if (isSolved(board)) return shuffle(n, steps, rng)
        return board
    }
}

object Puzzle15Ai {
    private const val FOUND = -1
    private const val INF = 1_000_000

    private class Abort : RuntimeException(null, null, false, false)

    /** 每次求解独立的上下文：预计算目标坐标、复用启发式临时数组，避免每个节点反复分配内存。 */
    private class Solver(val n: Int, val deadlineNs: Long) {
        var nodes = 0
        val goalRow = IntArray(n * n)
        val goalCol = IntArray(n * n)
        private val rowTiles = IntArray(n * n)
        private val colTiles = IntArray(n * n)
        private val rowCount = IntArray(n)
        private val colCount = IntArray(n)

        init {
            for (v in 1 until n * n) {
                goalRow[v] = (v - 1) / n
                goalCol[v] = (v - 1) % n
            }
        }

        fun heuristic(board: IntArray): Int {
            java.util.Arrays.fill(rowCount, 0)
            java.util.Arrays.fill(colCount, 0)
            var score = 0
            for (i in board.indices) {
                val v = board[i]
                if (v == 0) continue
                val gr = goalRow[v]
                val gc = goalCol[v]
                val r = i / n
                val c = i % n
                score += abs(r - gr) + abs(c - gc)
                if (r == gr) {
                    val base = r * n
                    rowTiles[base + rowCount[r]++] = v
                }
                if (c == gc) {
                    val base = c * n
                    colTiles[base + colCount[c]++] = v
                }
            }
            // 线性冲突：同一行/列里已经到目标行/列，但相对顺序反了，每对至少多走 2 步。
            for (r in 0 until n) {
                val base = r * n
                val cnt = rowCount[r]
                for (i in 0 until cnt) for (j in i + 1 until cnt) {
                    if (goalCol[rowTiles[base + i]] > goalCol[rowTiles[base + j]]) score += 2
                }
            }
            for (c in 0 until n) {
                val base = c * n
                val cnt = colCount[c]
                for (i in 0 until cnt) for (j in i + 1 until cnt) {
                    if (goalRow[colTiles[base + i]] > goalRow[colTiles[base + j]]) score += 2
                }
            }
            return score
        }

        fun tick() {
            nodes++
            if ((nodes and 1023) == 0 && System.nanoTime() > deadlineNs) throw Abort()
        }
    }

    private fun keyOf(board: IntArray): Long {
        var h = 0L
        for (i in board.indices) h = h or ((board[i].toLong() and 15L) shl (i * 4))
        return h
    }

    fun heuristic(board: IntArray, n: Int): Int = Solver(n, Long.MAX_VALUE).heuristic(board)

    private fun dfs(
        s: Solver, b: IntArray, blank: Int, prevBlank: Int, g: Int, bound: Int,
        tt: HashMap<Long, Int>, path: ArrayList<Int>
    ): Int {
        s.tick()
        val h = s.heuristic(b)
        val f = g + h
        if (f > bound) return f
        if (h == 0) return FOUND
        val key = keyOf(b)
        val old = tt[key]
        if (old != null && old <= g) return INF
        tt[key] = g

        var min = INF
        val n = s.n
        val r = blank / n
        val c = blank % n
        val posBuf = IntArray(4)
        var pc = 0
        if (r > 0) posBuf[pc++] = blank - n
        if (r < n - 1) posBuf[pc++] = blank + n
        if (c > 0) posBuf[pc++] = blank - 1
        if (c < n - 1) posBuf[pc++] = blank + 1
        val candPos = IntArray(4)
        val candH = IntArray(4)
        var cnt = 0
        for (k in 0 until pc) {
            val pos = posBuf[k]
            if (pos == prevBlank) continue
            val tile = b[pos]
            b[blank] = tile; b[pos] = 0
            val hv = s.heuristic(b)
            b[pos] = tile; b[blank] = 0
            candPos[cnt] = pos; candH[cnt] = hv; cnt++
        }
        // 按子节点启发值从小到大尝试（这里只有 3 个，直接选择排序）
        for (step in 0 until cnt) {
            var bestIdx = -1; var bestH = Int.MAX_VALUE
            for (k in 0 until cnt) if (candH[k] < bestH) { bestH = candH[k]; bestIdx = k }
            val pos = candPos[bestIdx]
            candH[bestIdx] = Int.MAX_VALUE
            val tile = b[pos]
            b[blank] = tile
            b[pos] = 0
            path.add(tile)
            var t = INF
            try {
                t = dfs(s, b, pos, blank, g + 1, bound, tt, path)
            } finally {
                if (t != FOUND) {
                    path.removeAt(path.size - 1)
                    b[pos] = tile
                    b[blank] = 0
                }
            }
            if (t == FOUND) return FOUND
            if (t < min) min = t
        }
        return min
    }

    private fun idaSolve(board: IntArray, n: Int, budgetMs: Long): List<Int>? {
        if (Puzzle15Logic.isSolved(board)) return emptyList()
        if (!Puzzle15Logic.solvable(board, n)) return null
        if (n > 4) return null // 4 bit/格的状态打包仅支持 4×4 及以下
        val s = Solver(n, System.nanoTime() + budgetMs.coerceAtLeast(40L) * 1_000_000L)
        val b = board.copyOf()
        val blank = b.indexOf(0)
        val tt = HashMap<Long, Int>(1 shl 15)
        var bound = s.heuristic(b)
        val path = ArrayList<Int>()
        try {
            val maxBound = n * n * 6
            while (bound <= maxBound) {
                if (System.nanoTime() > s.deadlineNs) return null
                tt.clear()
                val t = dfs(s, b, blank, -1, 0, bound, tt, path)
                if (t == FOUND) return path.toList()
                if (t >= INF) return null
                bound = t
            }
        } catch (_: Abort) {
            return null
        }
        return null
    }

    private class WNode(
        val board: IntArray, val blank: Int, val g: Int, val f: Int,
        val parent: WNode?, val tile: Int
    )

    /** 加权 A*（greedy 偏重启发式）兜底：不保证最短，但能在 IDA* 超时后快速找到一条完整可行路径。 */
    private fun weightedAStar(board: IntArray, n: Int, budgetMs: Long): List<Int>? {
        if (Puzzle15Logic.isSolved(board)) return emptyList()
        if (n > 4) return null
        val s = Solver(n, System.nanoTime() + budgetMs.coerceAtLeast(60L) * 1_000_000L)
        val weight = 7
        val start = board.copyOf()
        val h0 = s.heuristic(start)
        val pq = PriorityQueue<WNode> { a, b ->
            if (a.f != b.f) a.f - b.f else b.g - a.g
        }
        val root = WNode(start, start.indexOf(0), 0, h0 * weight, null, -1)
        pq.add(root)
        val bestG = HashMap<Long, Int>(1 shl 14)
        bestG[keyOf(start)] = 0
        var expanded = 0
        while (pq.isNotEmpty()) {
            expanded++
            if ((expanded and 255) == 0 && System.nanoTime() > s.deadlineNs) return null
            if (expanded > 150000) return null
            val cur = pq.poll() ?: break
            if (s.heuristic(cur.board) == 0) {
                val out = ArrayList<Int>()
                var p: WNode? = cur
                while (p != null && p.parent != null) { out.add(p.tile); p = p.parent }
                out.reverse()
                return out
            }
            val curKey = keyOf(cur.board)
            val stored = bestG[curKey]
            if (stored != null && cur.g > stored) continue
            val r = cur.blank / n; val c = cur.blank % n
            val prevBlank = cur.parent?.blank ?: -1
            val positions = IntArray(4); var cnt = 0
            if (r > 0) positions[cnt++] = cur.blank - n
            if (r < n - 1) positions[cnt++] = cur.blank + n
            if (c > 0) positions[cnt++] = cur.blank - 1
            if (c < n - 1) positions[cnt++] = cur.blank + 1
            for (k in 0 until cnt) {
                val pos = positions[k]
                if (pos == prevBlank) continue
                val nb = cur.board.copyOf()
                val tile = nb[pos]
                nb[cur.blank] = tile; nb[pos] = 0
                val ng = cur.g + 1
                val key = keyOf(nb)
                val old = bestG[key]
                if (old != null && old <= ng) continue
                bestG[key] = ng
                pq.add(WNode(nb, pos, ng, ng + weight * s.heuristic(nb), cur, tile))
            }
        }
        return null
    }

    /** 求完整解（返回依次要滑入空格的牌号）：4×4 及以下先跑 IDA*，超时再跑加权 A*；更大盘面返回 null。 */
    fun solve(board: IntArray, n: Int, budgetMs: Long = 1800L): List<Int>? {
        if (Puzzle15Logic.isSolved(board)) return emptyList()
        if (n > 4) return null // 4 bit/格的状态打包仅支持 4×4 及以下，大盘面由 nextMove 启发式兜底
        if (!Puzzle15Logic.solvable(board, n)) return null
        val total = budgetMs.coerceAtLeast(120L)
        val idaBudget = (total * 3 / 4).coerceAtLeast(60L)
        val path = idaSolve(board, n, idaBudget)
        if (path != null) return path
        return weightedAStar(board, n, (total - idaBudget).coerceAtLeast(60L))
    }

    /** 只取下一步：4×4 及以下优先用搜索（含加权 A* 兜底）；更大盘面或搜索超时后，退化为邻居里启发值最低的合法一步（尽量不回退刚走的那张牌）。 */
    fun nextMove(board: IntArray, n: Int, budgetMs: Long = 650L, avoidTile: Int = -1): Int {
        val path = solve(board, n, budgetMs)
        if (path != null && path.isNotEmpty()) return path[0]
        val blank = board.indexOf(0)
        val b = board.copyOf()
        val s = Solver(n, Long.MAX_VALUE)
        var bestTile = -1
        var bestH = Int.MAX_VALUE
        for (pos in Puzzle15Logic.neighbors(blank, n)) {
            val tile = b[pos]
            if (tile == avoidTile) continue
            b[blank] = tile
            b[pos] = 0
            val h = s.heuristic(b)
            b[pos] = tile
            b[blank] = 0
            if (h < bestH) { bestH = h; bestTile = tile }
        }
        if (bestTile < 0) {
            for (pos in Puzzle15Logic.neighbors(blank, n)) {
                val tile = b[pos]
                b[blank] = tile
                b[pos] = 0
                val h = s.heuristic(b)
                b[pos] = tile
                b[blank] = 0
                if (h < bestH) { bestH = h; bestTile = tile }
            }
        }
        return bestTile
    }
}