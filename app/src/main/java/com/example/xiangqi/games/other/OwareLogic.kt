package com.example.xiangqi.games.other

/** 播棋 Oware / Awale：12 个坑每坑 4 子；逆时针播种，落点落在对方半区且为 2/3 子时连吃。 */
object OwareRules {
    const val PITS = 12
    const val HALF = 6
    const val TOTAL_SEEDS = 48
    const val WIN_SEEDS = 25

    fun initial(): IntArray = IntArray(PITS) { 4 }
    fun sideOfPit(pit: Int): Int = if (pit < HALF) 1 else 2
    fun pitStart(side: Int): Int = if (side == 1) 0 else HALF

    fun seedsOf(board: IntArray, side: Int): Int {
        val s = pitStart(side)
        var sum = 0
        for (i in 0 until HALF) sum += board[s + i]
        return sum
    }

    /**
     * 一次播种：从 pit 拿起全部种子逆时针（编号递增 mod 12）每坑放 1 粒，返回最后落点。
     * 标准规则：手里超过 11 粒（绕回起点）时，起手的坑要跳过不放，保证走完后原点为空。
     */
    fun sow(board: IntArray, pit: Int): Int {
        var seeds = board[pit]
        board[pit] = 0
        var last = pit
        while (seeds > 0) {
            last = (last + 1) % PITS
            if (last == pit) continue // 绕回起手坑时跳过
            board[last]++
            seeds--
        }
        return last
    }

    data class MoveResult(val board: IntArray, val gain: Int)

    /**
     * 走一步：pit 属于 side 且有子。
     * 若对方半区为空（对方无子），必须优先选能把至少一粒种子播到对方半区的坑；没有这种坑时才允许任意坑。
     */
    fun legalMoves(board: IntArray, side: Int): List<Int> {
        val start = pitStart(side)
        val candidates = (start until start + HALF).filter { board[it] > 0 }
        if (candidates.isEmpty()) return emptyList()
        val oppSide = 3 - side
        if (seedsOf(board, oppSide) > 0) return candidates
        // 对方半区为空：挑播种途中能落到对方半区的坑
        val feeding = candidates.filter { feeds(board, it, oppSide) }
        return if (feeding.isNotEmpty()) feeding else candidates
    }

    private fun feeds(board: IntArray, pit: Int, oppSide: Int): Boolean {
        val seeds = board[pit]
        val oppStart = pitStart(oppSide)
        for (i in 1..seeds) {
            val p = (pit + i) % PITS
            if (p in oppStart until oppStart + HALF) return true
        }
        return false
    }

    /** 执行走子并结算吃子（含连吃与“不能吃光对方全部种子”的保护）；非法返回 null。 */
    fun applyMove(board: IntArray, pit: Int, side: Int): MoveResult? {
        if (side !in 1..2 || sideOfPit(pit) != side || board[pit] <= 0) return null
        if (pit !in legalMoves(board, side)) return null
        val nb = board.copyOf()
        val last = sow(nb, pit)
        var gain = 0
        if (sideOfPit(last) == 3 - side && (nb[last] == 2 || nb[last] == 3)) {
            // 先计算会吃到哪些坑
            val capturedPits = ArrayList<Int>(6)
            var cur = last
            while (sideOfPit(cur) == 3 - side && (nb[cur] == 2 || nb[cur] == 3)) {
                capturedPits.add(cur)
                cur = (cur - 1 + PITS) % PITS
            }
            val oppRemaining = seedsOf(nb, 3 - side) - capturedPits.sumOf { nb[it] }
            // 不能把对方吃光（Grand Slam 保护）：本次不吃
            if (oppRemaining > 0) {
                for (p in capturedPits) { gain += nb[p]; nb[p] = 0 }
            }
        }
        return MoveResult(nb, gain)
    }

    /** 终局/中途双方总分：已吃子 + 己方半区坑内剩余子。 */
    fun totalScore(board: IntArray, cap1: Int, cap2: Int): IntArray =
        intArrayOf(cap1 + seedsOf(board, 1), cap2 + seedsOf(board, 2))

    /** 抢先吃满 25 粒的一方立刻获胜；未达到返回 0。 */
    fun captureWinner(cap1: Int, cap2: Int): Int = when {
        cap1 >= WIN_SEEDS -> 1
        cap2 >= WIN_SEEDS -> 2
        else -> 0
    }
}

object OwareAi {
    private const val INF = 1_000_000
    private class Abort : RuntimeException(null, null, false, false)
    private data class Key(val lo: Long, val hi: Long)
    private class Entry(val depth: Int, val score: Int, val flag: Int, val bestPit: Int)

    private fun makeKey(board: IntArray, cap1: Int, cap2: Int, turn: Int): Key {
        var lo = 0L
        var hi = 0L
        for (i in 0 until OwareRules.PITS) {
            val v = board[i].coerceIn(0, 63).toLong()
            if (i < 10) lo = lo or (v shl (i * 6)) else hi = hi or (v shl ((i - 10) * 6))
        }
        hi = hi or (cap1.coerceIn(0, 31).toLong() shl 12)
        hi = hi or (cap2.coerceIn(0, 31).toLong() shl 17)
        hi = hi or (turn.toLong() shl 22)
        return Key(lo, hi)
    }

    /** 每次搜索独立上下文，避免提示与电脑同时搜索时共用 deadline/nodes/TT。 */
    private class Search(val deadlineNs: Long) {
        var nodes = 0
        val table = HashMap<Key, Entry>(1 shl 13)

        private fun tick() {
            nodes++
            if ((nodes and 63) == 0 && System.nanoTime() > deadlineNs) throw Abort()
        }

        private fun evalFor(board: IntArray, cap1: Int, cap2: Int, rootSide: Int): Int {
            val t = OwareRules.totalScore(board, cap1, cap2)
            var sc = if (rootSide == 1) (t[0] - t[1]) * 100 else (t[1] - t[0]) * 100
            val oppStart = OwareRules.pitStart(3 - rootSide)
            val myStart = OwareRules.pitStart(rootSide)
            var oppTargets = 0
            var myVuln = 0
            var myMoves = 0
            var oppMoves = 0
            var oppHungry = 0
            var myHungry = 0
            for (i in 0 until OwareRules.HALF) {
                val ov = board[oppStart + i]
                if (ov == 2 || ov == 3) oppTargets++
                if (ov > 0) oppMoves++
                if (ov == 1) oppHungry++
                val mv = board[myStart + i]
                if (mv == 2 || mv == 3) myVuln++
                if (mv > 0) myMoves++
                if (mv == 1) myHungry++
            }
            sc += (oppTargets - myVuln) * 18
            sc += (myMoves - oppMoves) * 4
            sc += (oppHungry - myHungry) * 3
            // 对手半区大量种子但无法立即吃时，布局更分散的一方更灵活
            return sc
        }

        fun search(
            board: IntArray, cap1: Int, cap2: Int, turn: Int, depth: Int,
            alpha0: Int, beta0: Int, rootSide: Int
        ): Int {
            tick()
            if (cap1 >= OwareRules.WIN_SEEDS) return if (rootSide == 1) INF else -INF
            if (cap2 >= OwareRules.WIN_SEEDS) return if (rootSide == 2) INF else -INF
            val legal = OwareRules.legalMoves(board, turn)
            if (legal.isEmpty()) {
                val t = OwareRules.totalScore(board, cap1, cap2)
                return if (rootSide == 1) (t[0] - t[1]) * 100 else (t[1] - t[0]) * 100
            }
            if (depth <= 0) return evalFor(board, cap1, cap2, rootSide)

            val key = makeKey(board, cap1, cap2, turn)
            val alpha = alpha0
            var beta = beta0
            val cached = table[key]
            var ttMove = -1
            if (cached != null) {
                ttMove = cached.bestPit
                if (cached.depth >= depth) {
                    when (cached.flag) {
                        0 -> return cached.score
                        1 -> if (cached.score >= beta) return cached.score
                        -1 -> if (cached.score <= alpha) return cached.score
                    }
                }
            }

            val moves = ArrayList<Pair<Int, OwareRules.MoveResult>>(legal.size)
            for (pit in legal) {
                val r = OwareRules.applyMove(board, pit, turn) ?: continue
                moves.add(pit to r)
            }
            if (moves.isEmpty()) return evalFor(board, cap1, cap2, rootSide)
            moves.sortWith(compareByDescending<Pair<Int, OwareRules.MoveResult>> {
                if (it.first == ttMove) 1_000_000 + it.second.gain else it.second.gain
            })

            var alphaCur = alpha
            var betaCur = beta
            var bestPit = moves[0].first
            var best: Int
            val origAlpha = alphaCur
            val origBeta = betaCur
            if (turn == rootSide) {
                best = -INF
                for ((pit, r) in moves) {
                    val nc1 = cap1 + if (turn == 1) r.gain else 0
                    val nc2 = cap2 + if (turn == 2) r.gain else 0
                    val sc = search(r.board, nc1, nc2, 3 - turn, depth - 1, alphaCur, betaCur, rootSide)
                    if (sc > best) { best = sc; bestPit = pit }
                    if (best > alphaCur) alphaCur = best
                    if (alphaCur >= betaCur) break
                }
            } else {
                best = INF
                for ((pit, r) in moves) {
                    val nc1 = cap1 + if (turn == 1) r.gain else 0
                    val nc2 = cap2 + if (turn == 2) r.gain else 0
                    val sc = search(r.board, nc1, nc2, 3 - turn, depth - 1, alphaCur, betaCur, rootSide)
                    if (sc < best) { best = sc; bestPit = pit }
                    if (best < betaCur) betaCur = best
                    if (alphaCur >= betaCur) break
                }
            }
            val flag = when {
                best <= origAlpha -> -1   // upper bound
                best >= beta0 -> 1        // lower bound
                else -> 0                 // exact
            }
            if (table.size < 300_000) table[key] = Entry(depth, best, flag, bestPit)
            return best
        }
    }

    fun bestMove(
        board: IntArray, cap1: Int, cap2: Int, side: Int, level: Int, budgetMs: Long = 700L
    ): Int {
        val legal = OwareRules.legalMoves(board, side)
        if (legal.isEmpty()) return -1
        val deadline = System.nanoTime() + budgetMs.coerceIn(80L, 1600L) * 1_000_000L
        val ctx = Search(deadline)
        val maxDepth = when (level) { 0 -> 4; 2 -> 12; else -> 8 }
        var best = legal[0]
        try {
            for (depth in 1..maxDepth) {
                var iterBest = best
                var iterScore = -INF
                var alpha = -INF
                val starts = ArrayList<Pair<Int, OwareRules.MoveResult>>(legal.size)
                for (pit in legal) {
                    val r = OwareRules.applyMove(board, pit, side) ?: continue
                    starts.add(pit to r)
                }
                starts.sortWith(compareByDescending<Pair<Int, OwareRules.MoveResult>> {
                    if (it.first == best) 1_000_000 + it.second.gain else it.second.gain
                })
                for ((pit, r) in starts) {
                    val nc1 = cap1 + if (side == 1) r.gain else 0
                    val nc2 = cap2 + if (side == 2) r.gain else 0
                    val sc = ctx.search(r.board, nc1, nc2, 3 - side, depth - 1, alpha, INF, side)
                    if (sc > iterScore) { iterScore = sc; iterBest = pit }
                    if (sc > alpha) alpha = sc
                }
                best = iterBest
                if (System.nanoTime() >= deadline) break
                if (iterScore >= INF - 10) break
            }
        } catch (_: Abort) {
            // 保留上一层完整迭代结果
        }
        return best
    }
}