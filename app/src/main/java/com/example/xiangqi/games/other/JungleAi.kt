package com.example.xiangqi.games.other

/**
 * 斗兽棋（Jungle）内置 AI：
 *  - 迭代加深 Alpha-Beta + Zobrist 置换表 + 杀手着法 + 历史启发，默认 0.75 秒 / 6 层；
 *  - 静态搜索必查“一步入穴”与吃子；叶子评估加入鼠象克制、兽穴逼近、守穴、陷阱归属、
 *    水域机动与对方吃子威胁；
 *  - 着法排序综合入穴/吃子、上一轮最佳、杀手着法、历史分数，显著减少无效搜索。
 * 棋盘扁平化为 63 格（9 行 × 7 列），规则与本包 [JungleActivity] 完全一致。
 */
object JungleAi {
    const val ROWS = 9
    const val COLS = 7
    const val N = ROWS * COLS
    private const val MATE = 1_000_000
    private const val INF = 2_000_000
    private const val MAX_QDEPTH = 4
    private const val TT_SIZE = 1 shl 15
    private const val TT_MASK = TT_SIZE - 1
    private const val FLAG_EXACT = 0
    private const val FLAG_LOWER = 1
    private const val FLAG_UPPER = 2
    private val BLACK_DEN = 3          // (0,3)
    private val RED_DEN = 8 * COLS + 3 // (8,3)

    private class SearchAbort : RuntimeException(null, null, false, false)

    // 子力价值：鼠虽小但能吃象且能入水，价值略高；象最强。
    private val VALUES = intArrayOf(0, 82, 72, 96, 128, 172, 248, 288, 336)
    private val DIRS = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))

    private val zPiece = Array(N) { LongArray(17) }
    private val zSide: Long
    init {
        val rng = java.util.Random(0x4A554E474C45L)
        for (i in 0 until N) for (p in 1..16) zPiece[i][p] = rng.nextLong()
        zSide = rng.nextLong()
    }

    private fun hashOf(board: IntArray, side: Int): Long {
        var h = 0L
        for (i in 0 until N) {
            val p = board[i]
            if (p != 0) h = h xor zPiece[i][p + 8]
        }
        if (side == 1) h = h xor zSide
        return h
    }

    private val ttGen = IntArray(TT_SIZE)
    private var ttCurrent = 0
    private val ttKey = LongArray(TT_SIZE)
    private val ttDepth = IntArray(TT_SIZE)
    private val ttScore = IntArray(TT_SIZE)
    private val ttFlag = IntArray(TT_SIZE)
    private val ttMove = IntArray(TT_SIZE) { -1 }
    private val killers = Array(2) { Array(64) { IntArray(2) { -1 } } }
    private val history = Array(2) { IntArray(N * N) }

    private var deadlineNs = 0L
    private var nodes = 0

    private fun tick() {
        nodes++
        if ((nodes and 511) == 0 && System.nanoTime() > deadlineNs) throw SearchAbort()
    }

    fun owner(p: Int): Int = if (p > 0) 1 else if (p < 0) -1 else 0
    private fun rank(p: Int): Int = kotlin.math.abs(p)

    fun isWater(r: Int, c: Int): Boolean = r in 3..5 && (c == 1 || c == 2 || c == 4 || c == 5)
    fun isDen(r: Int, c: Int): Boolean = (r == 0 && c == 3) || (r == 8 && c == 3)
    fun isTrap(r: Int, c: Int): Boolean =
        (r == 0 && (c == 2 || c == 4)) || (r == 1 && c == 3) ||
            (r == 8 && (c == 2 || c == 4)) || (r == 7 && c == 3)
    private fun trapOwner(r: Int, c: Int): Int = if (r <= 1) -1 else 1

    private fun inBoard(r: Int, c: Int) = r in 0 until ROWS && c in 0 until COLS

    private fun canCapture(att: Int, def: Int, tr: Int, tc: Int): Boolean {
        val a = rank(att)
        val d = if (isTrap(tr, tc) && owner(att) == trapOwner(tr, tc)) 0 else rank(def)
        if (a == 1 && d == 8) return true
        if (a == 8 && d == 1) return false
        return a >= d
    }

    /** 某方全部合法单步（from/to 均为 0..62 扁平下标）。 */
    fun legalMoves(board: IntArray, side: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (i in 0 until N) {
            val p = board[i]
            if (owner(p) != side) continue
            val r = i / COLS; val c = i % COLS
            val rk = rank(p)
            for (d in DIRS) {
                val nr = r + d[0]; val nc = c + d[1]
                if (!inBoard(nr, nc)) continue
                if ((rk == 6 || rk == 7) && isWater(nr, nc)) {
                    var jr = nr; var jc = nc; var rat = false
                    while (inBoard(jr, jc) && isWater(jr, jc)) {
                        if (rank(board[jr * COLS + jc]) == 1) rat = true
                        jr += d[0]; jc += d[1]
                    }
                    if (!rat && inBoard(jr, jc)) {
                        val q = board[jr * COLS + jc]
                        if (q == 0 || (owner(q) != side && canCapture(p, q, jr, jc))) {
                            out.add(i to (jr * COLS + jc))
                        }
                    }
                    continue
                }
                if (isWater(nr, nc) && rk != 1) continue
                if (isDen(nr, nc) && ((nr == 0 && side == -1) || (nr == 8 && side == 1))) continue
                val q = board[nr * COLS + nc]
                if (q == 0) {
                    out.add(i to (nr * COLS + nc))
                } else if (owner(q) == -side) {
                    if (rk == 1 && isWater(r, c) && !isWater(nr, nc)) continue
                    if (rk == 1 && !isWater(r, c) && isWater(nr, nc)) continue
                    if (canCapture(p, q, nr, nc)) out.add(i to (nr * COLS + nc))
                }
            }
        }
        return out
    }

    /** 各兵种在空盘上的静态机动性（只依赖公开棋子与棋盘，不随局面变化）。 */
    private val MOB = Array(9) { Array(N) { 0 } }
    init {
        for (rk in 1..8) {
            for (pos in 0 until N) {
                val probe = IntArray(N)
                probe[pos] = rk // 红方为 +1..+8，仅用于计算无子阻挡时的可达格数
                MOB[rk][pos] = legalMoves(probe, 1).size.coerceAtMost(8)
            }
        }
    }

    fun apply(board: IntArray, from: Int, to: Int): IntArray {
        val nb = board.copyOf()
        nb[to] = nb[from]
        nb[from] = 0
        return nb
    }

    private fun nearOwnDen(side: Int, pos: Int): Boolean {
        val den = if (side == 1) RED_DEN else BLACK_DEN
        val dist = kotlin.math.abs(pos / COLS - den / COLS) + kotlin.math.abs(pos % COLS - den % COLS)
        return dist <= 2
    }

    private fun isWinningMove(side: Int, from: Int, to: Int): Boolean =
        to == (if (side == 1) BLACK_DEN else RED_DEN)

    private fun hasAnyPiece(board: IntArray, side: Int): Boolean {
        for (p in board) if (owner(p) == side) return true
        return false
    }

    private fun moveScore(board: IntArray, from: Int, to: Int, side: Int): Int {
        val p = board[from]
        val q = board[to]
        if (isWinningMove(side, from, to)) return 900_000
        if (q != 0) return 100_000 + VALUES[rank(q)] * 5 - VALUES[rank(p)]
        val tr = to / COLS; val tc = to % COLS
        val adv = if (side == -1) tr else (ROWS - 1 - tr)
        var sc = adv * 3
        if (isWater(tr, tc) && rank(p) == 1) sc += 14
        if (isTrap(tr, tc) && trapOwner(tr, tc) != side) sc -= 30
        // 靠近对方兽穴的机动棋更值得优先计算。
        val den = if (side == -1) RED_DEN else BLACK_DEN
        val dist = kotlin.math.abs(to / COLS - den / COLS) + kotlin.math.abs(to % COLS - den % COLS)
        sc += (8 - dist).coerceAtLeast(0) * (if (rank(p) >= 5) 3 else 2)
        return sc
    }

    private fun enc(from: Int, to: Int): Int = from * N + to

    private fun orderMoves(
        board: IntArray, moves: List<Pair<Int, Int>>, side: Int,
        ttMv: Int, ply: Int
    ): List<Pair<Int, Int>> {
        if (moves.size <= 1) return moves
        val si = if (side == 1) 1 else 0
        val k1 = if (ply < 64) killers[si][ply][0] else -1
        val k2 = if (ply < 64) killers[si][ply][1] else -1
        return moves.sortedByDescending { m ->
            val code = enc(m.first, m.second)
            var sc = moveScore(board, m.first, m.second, side)
            if (code == ttMv) sc += 5_000_000
            else if (code == k1) sc += 400_000
            else if (code == k2) sc += 350_000
            val q = board[m.second]
            if (q == 0 || owner(q) == side) sc += history[si][code].coerceAtMost(90_000)
            sc
        }
    }

    fun bestMove(board: IntArray, side: Int, depth: Int = 6, timeMs: Long = 750L): Pair<Int, Int>? {
        val moves = legalMoves(board, side)
        if (moves.isEmpty()) return null
        val orderedRoot = orderMoves(board, moves, side, -1, 0)
        var best = orderedRoot[0]
        var bestScore = -INF
        deadlineNs = System.nanoTime() + timeMs.coerceAtLeast(20L) * 1_000_000L
        nodes = 0
        ttCurrent++
        if (ttCurrent == Int.MAX_VALUE) {
            java.util.Arrays.fill(ttGen, 0)
            ttCurrent = 1
        }
        for (s in 0 until 2) {
            for (k in killers[s]) { k[0] = -1; k[1] = -1 }
            java.util.Arrays.fill(history[s], 0)
        }
        val maxDepth = depth.coerceIn(1, 12)
        try {
            for (d in 1..maxDepth) {
                var alpha = -INF
                var iterBest: Pair<Int, Int>? = null
                var iterScore = -INF
                val ordered = if (d == 1) orderedRoot else {
                    val prev = best
                    listOf(prev) + orderedRoot.filter { it != prev }
                }
                for (m in ordered) {
                    if (System.nanoTime() > deadlineNs && d > 1) throw SearchAbort()
                    val win = isWinningMove(side, m.first, m.second)
                    val nb = apply(board, m.first, m.second)
                    val sc = if (win || !hasAnyPiece(nb, -side)) MATE - 1
                    else -negamax(nb, -side, d - 1, 1, -INF, -alpha)
                    if (sc > iterScore) { iterScore = sc; iterBest = m }
                    if (sc > alpha) alpha = sc
                }
                if (iterBest != null) { best = iterBest; bestScore = iterScore }
                if (bestScore >= MATE - 100) break
                if (System.nanoTime() > deadlineNs) break
            }
        } catch (_: SearchAbort) {
            // 保留上一层完整搜索结果
        }
        return best
    }

    private fun negamax(board: IntArray, side: Int, depth: Int, ply: Int, alpha0: Int, beta0: Int): Int {
        tick()
        if (!hasAnyPiece(board, side)) return -(MATE - ply)
        // 对方棋子站到己方兽穴：己方已败（正常搜索会在走子时立即判胜，这里是保险）。
        if (board[if (side == 1) RED_DEN else BLACK_DEN] * side < 0) return -(MATE - ply)
        val moves = legalMoves(board, side)
        if (moves.isEmpty()) return -(MATE - ply)
        if (depth <= 0) return quiesce(board, side, ply, alpha0, beta0, MAX_QDEPTH, moves)

        val hash = hashOf(board, side)
        val idx = ((hash xor (hash ushr 32)).toInt()) and TT_MASK
        var alpha = alpha0
        var beta = beta0
        val alphaOrig = alpha
        var ttMv = -1
        if (ttGen[idx] == ttCurrent && ttKey[idx] == hash) {
            val s = adjustFromTT(ttScore[idx], ply)
            if (ttDepth[idx] >= depth) {
                when (ttFlag[idx]) {
                    FLAG_EXACT -> return s
                    FLAG_LOWER -> if (s > alpha) alpha = s
                    FLAG_UPPER -> if (s < beta) beta = s
                }
                if (alpha >= beta) return s
            }
            ttMv = ttMove[idx]
        }

        val ordered = orderMoves(board, moves, side, ttMv, ply)
        var bestScore = -INF
        var bestMv = -1
        var cutoff = false
        val si = if (side == 1) 1 else 0
        for ((moveIdx, m) in ordered.withIndex()) {
            val win = isWinningMove(side, m.first, m.second)
            val nb = apply(board, m.first, m.second)
            val code = enc(m.first, m.second)
            val killerHit = ply < 64 && (code == killers[si][ply][0] || code == killers[si][ply][1])
            val tactical = win || board[m.second] != 0 || code == ttMv || killerHit ||
                nearOwnDen(side, m.first) || nearOwnDen(side, m.second)
            val sc = if (win || !hasAnyPiece(nb, -side)) MATE - (ply + 1)
            else if (depth >= 4 && ply >= 3 && moveIdx >= 5 && !tactical) {
                // 保守 LMR：深层的靠后安静着法先减一层，若超过 alpha 再全深度重搜。
                var v = -negamax(nb, -side, depth - 2, ply + 1, -alpha - 1, -alpha)
                if (v > alpha) v = -negamax(nb, -side, depth - 1, ply + 1, -beta, -alpha)
                v
            } else {
                -negamax(nb, -side, depth - 1, ply + 1, -beta, -alpha)
            }
            if (sc > bestScore) { bestScore = sc; bestMv = code }
            if (sc > alpha) alpha = sc
            if (alpha >= beta) {
                cutoff = true
                if (ply < 64) {
                    val k = killers[si][ply]
                    if (k[0] != code) { k[1] = k[0]; k[0] = code }
                }
                if (board[m.second] == 0) {
                    history[si][code] = (history[si][code] + depth * depth * 20).coerceAtMost(90_000)
                }
                break
            }
        }
        if (bestMv >= 0) {
            if (ttGen[idx] != ttCurrent || ttKey[idx] != hash || ttDepth[idx] <= depth) {
                ttGen[idx] = ttCurrent
                ttKey[idx] = hash
                ttDepth[idx] = depth
                ttScore[idx] = adjustToTT(bestScore, ply)
                ttFlag[idx] = when {
                    cutoff || bestScore >= beta -> FLAG_LOWER
                    bestScore <= alphaOrig -> FLAG_UPPER
                    else -> FLAG_EXACT
                }
                ttMove[idx] = bestMv
            }
        }
        return bestScore
    }

    private fun quiesce(board: IntArray, side: Int, ply: Int, alpha0: Int, beta0: Int, qdepth: Int, preMoves: List<Pair<Int, Int>>?): Int {
        tick()
        if (!hasAnyPiece(board, side)) return -(MATE - ply)
        val all = preMoves ?: legalMoves(board, side)
        if (all.isEmpty()) return -(MATE - ply)
        // 一步入穴必须优先检查，低层搜索也不能漏杀。
        for ((from, to) in all) {
            if (isWinningMove(side, from, to)) return MATE - (ply + 1)
        }
        var alpha = alpha0
        var beta = beta0
        val stand = evaluate(board, side)
        if (stand >= beta) return beta
        if (stand > alpha) alpha = stand
        if (qdepth <= 0) return alpha
        val caps = all.filter { board[it.second] != 0 }
        if (caps.isEmpty()) return alpha
        for (m in orderMoves(board, caps, side, -1, ply)) {
            val nb = apply(board, m.first, m.second)
            val sc = if (!hasAnyPiece(nb, -side)) MATE - (ply + 1)
            else -quiesce(nb, -side, ply + 1, -beta, -alpha, qdepth - 1, null)
            if (sc >= beta) return beta
            if (sc > alpha) alpha = sc
        }
        return alpha
    }

    fun evaluate(board: IntArray, side: Int): Int {
        var own = 0
        var opp = 0
        var ownRats = 0
        var oppRats = 0
        var ownElephants = 0
        var oppElephants = 0
        for (i in 0 until N) {
            val p = board[i]
            if (p == 0) continue
            if (rank(p) == 1) { if (owner(p) == side) ownRats++ else oppRats++ }
            if (rank(p) == 8) { if (owner(p) == side) ownElephants++ else oppElephants++ }
        }
        for (i in 0 until N) {
            val p = board[i]
            if (p == 0) continue
            val s = owner(p)
            val rk = rank(p)
            val r = i / COLS; val c = i % COLS
            var v = VALUES[rk]
            // 鼠克象：对方还有象时鼠的价值上升，己方象面对对方鼠则略降。
            if (rk == 1) v += if (s == side && oppElephants > 0) 22 else if (s != side && ownElephants > 0) 22 else 0
            if (rk == 8) v -= if (s == side && oppRats > 0) 12 else if (s != side && ownRats > 0) 12 else 0
            // 推进：红方向上（row 减小），黑方向下（row 增大）。
            val adv = if (s == -1) r else (ROWS - 1 - r)
            v += adv * (1 + rk / 2)
            // 静态机动性：中心与可跳河/可入水的棋子更灵活，狮虎加权。
            v += MOB[rk][i] * (if (rk == 6 || rk == 7) 2 else 1)
            if (rk == 1 && isWater(r, c)) v += 14
            // 陷阱归属：己方棋子踩在对方陷阱里极危险；对方踩在己方陷阱里随时可被白吃。
            if (isTrap(r, c)) {
                val to = trapOwner(r, c)
                if (to != s) v -= VALUES[rk] / 3 else v += 10
            }
            // 逼近对方兽穴：越近越有威胁（守方也会因此重点防守）。
            val enemyDen = if (s == -1) RED_DEN else BLACK_DEN
            val distDen = kotlin.math.abs(r - enemyDen / COLS) + kotlin.math.abs(c - enemyDen % COLS)
            v += (8 - distDen).coerceAtLeast(0) * (if (rk >= 6) 5 else 3)
            if (distDen == 1) v += if (rk >= 5) 18 else 8
            // 守家：贴住己方兽穴的棋子价值更高，次近一圈只给小加成。
            val ownDen = if (s == -1) BLACK_DEN else RED_DEN
            val ownDist = kotlin.math.abs(r - ownDen / COLS) + kotlin.math.abs(c - ownDen % COLS)
            if (ownDist == 1) v += 16 + rk * 2 else if (ownDist == 2) v += 6
            if (s == side) own += v else opp += v
        }
        var score = own - opp

        // 威胁处理：对方下一步能白吃的己方棋子按损失扣分（每枚棋子只取最便宜的攻击者）。
        val oppMoves = legalMoves(board, 1 - side)
        if (oppMoves.isNotEmpty()) {
            val minAtt = IntArray(N) { Int.MAX_VALUE }
            for ((from, to) in oppMoves) {
                if (owner(board[to]) != side) continue
                val cost = VALUES[rank(board[from])]
                if (cost < minAtt[to]) minAtt[to] = cost
            }
            for (i in 0 until N) {
                if (owner(board[i]) != side || minAtt[i] == Int.MAX_VALUE) continue
                val r = i / COLS; val c = i % COLS
                val inEnemyTrap = isTrap(r, c) && trapOwner(r, c) != side
                val victim = VALUES[rank(board[i])]
                // 站在对方陷阱里的棋子防守被清零，几乎等于白送，不能按“换子”低估损失。
                val loss = if (inEnemyTrap) victim else victim - minAtt[i]
                if (loss > 0) score -= loss * 3 / 4
            }
        }
        // 轮到走棋的微小先手分。
        score += 4
        return score
    }

    private fun adjustToTT(score: Int, ply: Int): Int = when {
        score >= MATE - 1000 -> score + ply
        score <= -MATE + 1000 -> score - ply
        else -> score
    }

    private fun adjustFromTT(score: Int, ply: Int): Int = when {
        score >= MATE - 1000 -> score - ply
        score <= -MATE + 1000 -> score + ply
        else -> score
    }
}