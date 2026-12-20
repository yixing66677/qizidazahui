package com.example.xiangqi.games.other

/** Pentago（旋转五子棋）：6×6、四个 3×3 象限；每回合落一子后必须把某个象限顺/逆时针转 90°，先连成五子者胜。 */
object PentagoRules {
    const val N = 6
    const val CELLS = 36

    data class Move(val cell: Int, val quadrant: Int, val clockwise: Boolean)

    fun quadrantOf(cell: Int): Int {
        val r = cell / N; val c = cell % N
        return (r / 3) * 2 + (c / 3)
    }

    /** 把象限 quadrant 旋转 90°（clockwise=true 顺时针），返回新棋盘。 */
    fun rotate(src: IntArray, quadrant: Int, clockwise: Boolean): IntArray {
        val out = src.copyOf()
        val br = (quadrant / 2) * 3; val bc = (quadrant % 2) * 3
        for (lr in 0 until 3) for (lc in 0 until 3) {
            val nr: Int; val nc: Int
            if (clockwise) { nr = lc; nc = 2 - lr } else { nr = 2 - lc; nc = lr }
            out[(br + nr) * N + (bc + nc)] = src[(br + lr) * N + (bc + lc)]
        }
        return out
    }

    /** 落子 + 旋转后的新棋盘（不修改原数组）。 */
    fun applyMove(src: IntArray, side: Int, m: Move): IntArray {
        val b = src.copyOf()
        b[m.cell] = side
        return rotate(b, m.quadrant, m.clockwise)
    }

    private val LINES: List<IntArray> = buildList {
        val dirs = arrayOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        for (r in 0 until N) for (c in 0 until N) for ((dr, dc) in dirs) {
            val er = r + 4 * dr; val ec = c + 4 * dc
            if (er !in 0 until N || ec !in 0 until N) continue
            add(IntArray(5) { k -> (r + k * dr) * N + (c + k * dc) })
        }
    }

    /** 所有连续 5 格窗口（共 32 条）。 */
    val WINDOWS: List<IntArray> get() = LINES

    fun hasFive(board: IntArray, side: Int): Boolean {
        for (line in LINES) {
            var ok = true
            for (i in 0 until 5) if (board[line[i]] != side) { ok = false; break }
            if (ok) return true
        }
        return false
    }

    /** 落子方走完一步后的胜者：先判落子方，再判对手（对手被转出五连算对手胜），都无则 0。 */
    fun winnerAfter(boardAfter: IntArray, mover: Int): Int {
        if (hasFive(boardAfter, mover)) return mover
        if (hasFive(boardAfter, 3 - mover)) return 3 - mover
        return 0
    }

    fun emptyCells(board: IntArray): List<Int> = board.indices.filter { board[it] == 0 }
}

object PentagoAi {
    private const val WIN = 1_000_000
    private const val BIG = 10_000_000
    private const val WIN_W = 1_000_000
    private class Abort : RuntimeException(null, null, false, false)

    /** 每次搜索独立计时/节点上下文，避免提示与电脑同时计算互相踩状态。 */
    private class Search(val deadlineNs: Long) {
        var nodes = 0
        fun tick() {
            nodes++
            if ((nodes and 63) == 0 && System.nanoTime() > deadlineNs) throw Abort()
        }
    }

    private fun scoreFor(board: IntArray, side: Int): Int {
        if (PentagoRules.hasFive(board, side)) return WIN
        if (PentagoRules.hasFive(board, 3 - side)) return -WIN
        val opp = 3 - side
        var sc = 0
        for (line in PentagoRules.WINDOWS) {
            var my = 0; var op = 0
            for (i in 0 until 5) {
                val v = board[line[i]]
                if (v == side) my++ else if (v == opp) op++
            }
            if (op == 0 && my > 0) sc += when (my) { 1 -> 2; 2 -> 14; 3 -> 110; 4 -> 6500; else -> WIN_W }
            if (my == 0 && op > 0) sc -= when (op) { 1 -> 2; 2 -> 16; 3 -> 125; 4 -> 7000; else -> WIN_W }
        }
        // 中心 4 格与内圈略加分，鼓励抢占要害
        for (i in board.indices) {
            if (board[i] != side) continue
            val r = i / 6; val c = i % 6
            if (r in 1..4 && c in 1..4) sc += 3
            if (r in 2..3 && c in 2..3) sc += 4
        }
        return sc
    }

    private fun generateMoves(board: IntArray, side: Int, limit: Int): List<Pair<PentagoRules.Move, Int>> {
        val opp = 3 - side
        val scored = ArrayList<Pair<PentagoRules.Move, Int>>()
        for (cell in PentagoRules.emptyCells(board)) {
            for (q in 0 until 4) for (cw in booleanArrayOf(true, false)) {
                val m = PentagoRules.Move(cell, q, cw)
                val nb = PentagoRules.applyMove(board, side, m)
                val sc = when {
                    PentagoRules.hasFive(nb, side) -> WIN_W
                    PentagoRules.hasFive(nb, opp) -> -WIN_W
                    else -> scoreFor(nb, side)
                }
                scored.add(m to sc)
            }
        }
        scored.sortByDescending { it.second }
        return if (scored.size > limit) scored.subList(0, limit) else scored
    }

    private fun search(board: IntArray, turn: Int, depth: Int, alpha0: Int, beta0: Int, rootSide: Int, ctx: Search): Int {
        ctx.tick()
        val oppRoot = 3 - rootSide
        if (PentagoRules.hasFive(board, rootSide)) return WIN
        if (PentagoRules.hasFive(board, oppRoot)) return -WIN
        if (depth <= 0) return scoreFor(board, rootSide)
        val limit = if (depth >= 2) 10 else 20
        val moves = generateMoves(board, turn, limit)
        if (moves.isEmpty()) return scoreFor(board, rootSide)
        var alpha = alpha0; var beta = beta0
        if (turn == rootSide) {
            var best = -BIG
            for ((m, _) in moves) {
                val nb = PentagoRules.applyMove(board, turn, m)
                val sc = when {
                    PentagoRules.hasFive(nb, turn) -> WIN
                    PentagoRules.hasFive(nb, 3 - turn) -> -WIN
                    else -> search(nb, 3 - turn, depth - 1, alpha, beta, rootSide, ctx)
                }
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
                if (best >= WIN - 10) break
            }
            return best
        } else {
            var best = BIG
            for ((m, _) in moves) {
                val nb = PentagoRules.applyMove(board, turn, m)
                val sc = when {
                    PentagoRules.hasFive(nb, turn) -> -WIN
                    PentagoRules.hasFive(nb, 3 - turn) -> WIN
                    else -> search(nb, 3 - turn, depth - 1, alpha, beta, rootSide, ctx)
                }
                if (sc < best) best = sc
                if (best < beta) beta = best
                if (alpha >= beta) break
                if (best <= -WIN + 10) break
            }
            return best
        }
    }

    fun bestMove(board: IntArray, side: Int, level: Int, budgetMs: Long = 700L): PentagoRules.Move? {
        if (PentagoRules.emptyCells(board).isEmpty()) return null
        val opp = 3 - side
        // 1. 立即五连
        for (cell in PentagoRules.emptyCells(board)) for (q in 0 until 4) for (cw in booleanArrayOf(true, false)) {
            val m = PentagoRules.Move(cell, q, cw)
            val nb = PentagoRules.applyMove(board, side, m)
            if (PentagoRules.hasFive(nb, side)) return m
        }
        val budget = when (level) { 0 -> 180L; 2 -> budgetMs.coerceIn(500L, 1600L); else -> budgetMs.coerceIn(200L, 750L) }
        val deadlineNs = System.nanoTime() + budget * 1_000_000L
        val ctx = Search(deadlineNs)
        val maxDepth = when (level) { 0 -> 1; 2 -> 3; else -> 2 }
        val rootLimit = when (level) { 0 -> 16; 2 -> 40; else -> 28 }
        val rootMoves = generateMoves(board, side, rootLimit)
        if (rootMoves.isEmpty()) return null
        var best: PentagoRules.Move = rootMoves[0].first
        var bestScore = -BIG
        // 第一层直接用静态分定保底；
        try {
            for (depth in 1..maxDepth) {
                var iterBest = rootMoves[0].first
                var iterScore = -BIG
                var alpha = -BIG
                for ((m, _) in rootMoves) {
                    if (System.nanoTime() > deadlineNs && depth > 1) throw Abort()
                    val nb = PentagoRules.applyMove(board, side, m)
                    val sc = when {
                        PentagoRules.hasFive(nb, side) -> WIN
                        PentagoRules.hasFive(nb, opp) -> -WIN
                        depth == 1 -> scoreFor(nb, side)
                        else -> search(nb, opp, depth - 1, alpha, BIG, side, ctx)
                    }
                    if (sc > iterScore) { iterScore = sc; iterBest = m }
                    if (sc > alpha) alpha = sc
                }
                best = iterBest; bestScore = iterScore
                if (bestScore >= WIN - 100) break
                if (System.nanoTime() > deadlineNs) break
            }
        } catch (_: Abort) {
            // 保留上一层完整迭代结果
        }
        return best
    }
}