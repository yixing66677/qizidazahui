package com.example.xiangqi.games.other

import kotlin.random.Random

/** 数独：终盘生成、唯一解挖洞、MRV 回溯求解、冲突检测与逻辑提示。 */
object SudokuLogic {
    data class Hint(val index: Int, val value: Int, val wrong: Boolean = false)
    data class Puzzle(val given: BooleanArray, val solution: IntArray, val puzzle: IntArray)

    fun generateSolution(rng: Random = Random.Default): IntArray {
        val digitMap = (1..9).shuffled(rng)
        val rowOrder = ArrayList<Int>(9)
        for (band in (0..2).shuffled(rng)) for (r in (0..2).shuffled(rng)) rowOrder.add(band * 3 + r)
        val colOrder = ArrayList<Int>(9)
        for (stack in (0..2).shuffled(rng)) for (c in (0..2).shuffled(rng)) colOrder.add(stack * 3 + c)
        val out = IntArray(81)
        for (r in 0..8) for (c in 0..8) {
            val base = (rowOrder[r] * 3 + rowOrder[r] / 3 + colOrder[c]) % 9
            out[r * 9 + c] = digitMap[base]
        }
        return out
    }

    /** 按给定格数目标挖洞，每次都验证唯一解；达不到目标就保留当前唯一解盘面。 */
    fun generate(difficulty: Int, rng: Random = Random.Default): Puzzle {
        val solution = generateSolution(rng)
        val puzzle = solution.copyOf()
        val target = when (difficulty) { 0 -> 42; 2 -> 27; else -> 34 }
        var givens = 81
        val order = (0 until 81).shuffled(rng)
        for (idx in order) {
            if (givens <= target) break
            val old = puzzle[idx]
            puzzle[idx] = 0
            if (countSolutions(puzzle, 2) != 1) puzzle[idx] = old else givens--
        }
        return Puzzle(BooleanArray(81) { puzzle[it] != 0 }, solution, puzzle)
    }

    private fun masks(grid: IntArray, rows: IntArray, cols: IntArray, boxes: IntArray): Boolean {
        for (i in 0..80) {
            val v = grid[i]
            if (v == 0) continue
            if (v !in 1..9) return false
            val r = i / 9; val c = i % 9; val b = (r / 3) * 3 + c / 3
            val bit = 1 shl (v - 1)
            if (rows[r] and bit != 0 || cols[c] and bit != 0 || boxes[b] and bit != 0) return false
            rows[r] = rows[r] or bit; cols[c] = cols[c] or bit; boxes[b] = boxes[b] or bit
        }
        return true
    }

    private fun candidates(work: IntArray, rows: IntArray, cols: IntArray, boxes: IntArray, idx: Int): Int {
        val r = idx / 9; val c = idx % 9; val b = (r / 3) * 3 + c / 3
        return (rows[r] or cols[c] or boxes[b]).inv() and 0x1FF
    }

    private fun solveInternal(grid: IntArray, limit: Int, timeMs: Long = 2500L): Pair<Int, IntArray?> {
        val work = grid.copyOf()
        val rows = IntArray(9); val cols = IntArray(9); val boxes = IntArray(9)
        if (!masks(work, rows, cols, boxes)) return 0 to null
        var count = 0
        var first: IntArray? = null
        val deadline = System.nanoTime() + timeMs * 1_000_000L
        var nodes = 0
        fun dfs() {
            if (count >= limit) return
            if ((++nodes and 1023) == 0 && System.nanoTime() > deadline) return
            var best = -1; var bestMask = 0; var bestCount = 10
            for (i in 0..80) {
                if (work[i] != 0) continue
                val m = candidates(work, rows, cols, boxes, i)
                val c = Integer.bitCount(m)
                if (c == 0) return
                if (c < bestCount) { bestCount = c; best = i; bestMask = m; if (c == 1) break }
            }
            if (best < 0) {
                count++
                if (first == null) first = work.copyOf()
                return
            }
            val r = best / 9; val c = best % 9; val b = (r / 3) * 3 + c / 3
            var m = bestMask
            while (m != 0 && count < limit) {
                val bit = m and -m
                val v = Integer.numberOfTrailingZeros(bit) + 1
                work[best] = v; rows[r] = rows[r] or bit; cols[c] = cols[c] or bit; boxes[b] = boxes[b] or bit
                dfs()
                work[best] = 0; rows[r] = rows[r] xor bit; cols[c] = cols[c] xor bit; boxes[b] = boxes[b] xor bit
                m = m xor bit
            }
        }
        dfs()
        return count to first
    }

    fun countSolutions(grid: IntArray, limit: Int = 2): Int = solveInternal(grid, limit, 2000L).first

    fun solve(grid: IntArray): IntArray? {
        if (grid.size != 81) return null
        return solveInternal(grid, 1, 2500L).second
    }

    /** 行/列/宫内重复数字的格子标记为冲突。 */
    fun conflicts(grid: IntArray): BooleanArray {
        val bad = BooleanArray(81)
        if (grid.size != 81) return bad
        fun markGroup(ids: IntArray) {
            val byVal = HashMap<Int, ArrayList<Int>>()
            for (i in ids) {
                val v = grid[i]
                if (v != 0) byVal.getOrPut(v) { ArrayList() }.add(i)
            }
            for (list in byVal.values) if (list.size > 1) for (i in list) bad[i] = true
        }
        for (r in 0..8) markGroup(IntArray(9) { r * 9 + it })
        for (c in 0..8) markGroup(IntArray(9) { it * 9 + c })
        for (b in 0..8) {
            val br = (b / 3) * 3; val bc = (b % 3) * 3
            markGroup(IntArray(9) { br * 9 + bc + (it / 3) * 9 + (it % 3) })
        }
        return bad
    }

    /** 计算某空格当前仍可填的数字位掩码（1..9 对应 bit0..8）；非空格返回 0。 */
    fun candidateMask(board: IntArray, idx: Int): Int {
        if (idx !in 0..80 || board[idx] != 0) return 0
        val r = idx / 9; val c = idx % 9
        val br = (r / 3) * 3; val bc = (c / 3) * 3
        var used = 0
        for (k in 0..8) {
            val vr = board[r * 9 + k]; if (vr in 1..9) used = used or (1 shl (vr - 1))
            val vc = board[k * 9 + c]; if (vc in 1..9) used = used or (1 shl (vc - 1))
            val vb = board[(br + k / 3) * 9 + bc + (k % 3)]; if (vb in 1..9) used = used or (1 shl (vb - 1))
        }
        return used.inv() and 0x1FF
    }

    fun candidateList(board: IntArray, idx: Int): List<Int> {
        val m = candidateMask(board, idx)
        val out = ArrayList<Int>(4)
        for (d in 1..9) if ((m and (1 shl (d - 1))) != 0) out.add(d)
        return out
    }

    /** 提示顺序：先指出填错格；再找唯一候选数（显性单数）；再找行/列/宫内的隐性单数；最后用答案提示候选最少的空格。 */
    fun logicHint(board: IntArray, given: BooleanArray, solution: IntArray): Hint? {
        if (board.size != 81 || solution.size != 81) return null
        for (i in 0..80) {
            val v = board[i]
            if (v != 0 && v != solution[i]) return Hint(i, solution[i], wrong = true)
        }
        val rows = IntArray(9); val cols = IntArray(9); val boxes = IntArray(9)
        for (i in 0..80) {
            val v = board[i]
            if (v in 1..9) {
                val r = i / 9; val c = i % 9; val b = (r / 3) * 3 + c / 3
                val bit = 1 shl (v - 1)
                rows[r] = rows[r] or bit; cols[c] = cols[c] or bit; boxes[b] = boxes[b] or bit
            }
        }
        fun candAt(i: Int): Int {
            val r = i / 9; val c = i % 9; val b = (r / 3) * 3 + c / 3
            return (rows[r] or cols[c] or boxes[b]).inv() and 0x1FF
        }
        // 1) 显性单数（唯一候选数）
        var fallback = -1
        var fallbackCount = 10
        for (i in 0..80) {
            if (board[i] != 0) continue
            val cand = candAt(i)
            val cnt = Integer.bitCount(cand)
            if (cnt == 1) return Hint(i, Integer.numberOfTrailingZeros(cand) + 1)
            if (cnt in 1 until fallbackCount) { fallbackCount = cnt; fallback = i }
        }
        // 2) 隐性单数：某行/列/宫里某个数字只有一个格子能放
        fun hiddenIn(cells: IntArray): Hint? {
            for (d in 1..9) {
                val bit = 1 shl (d - 1)
                // 该单位已有这个数字就跳过
                var present = false
                for (i in cells) if (board[i] == d) { present = true; break }
                if (present) continue
                var pos = -1; var count = 0
                for (i in cells) {
                    if (board[i] == 0 && (candAt(i) and bit) != 0) { pos = i; count++ }
                }
                if (count == 1) return Hint(pos, d)
            }
            return null
        }
        for (r in 0..8) hiddenIn(IntArray(9) { r * 9 + it })?.let { return it }
        for (c in 0..8) hiddenIn(IntArray(9) { it * 9 + c })?.let { return it }
        for (b in 0..8) {
            val br = (b / 3) * 3; val bc = (b % 3) * 3
            hiddenIn(IntArray(9) { br * 9 + bc + (it / 3) * 9 + (it % 3) })?.let { return it }
        }
        // 3) 兜底：给候选最少的空格标出答案
        if (fallback >= 0) return Hint(fallback, solution[fallback])
        return null
    }
}