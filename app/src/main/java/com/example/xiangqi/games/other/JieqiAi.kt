package com.example.xiangqi.games.other

/**
 * 揭棋内置 AI：严格不偷看暗子身份。
 *
 * 在 [sanitize] 后的公开信息局面上搜索，绝不读取任何暗子的真实兵种：
 *  - 暗子只按公开的“原点兵种”先验行动与估值，落地翻开后才按真实兵种计算；
 *  - 迭代加深 Alpha-Beta + Zobrist 置换表 + 杀手/历史排序 + 静态搜索（Quiescence）；
 *  - 保守 LMR（安静着法、深层且排序靠后时减层，超 alpha 立刻全深度重搜）；
 *  - 评估含公开子力、翻子信息收益、兵推进、车炮马中心与将帅安危；
 *  - 搜索带时间上限，超时丢弃未完成层，保留上一层完整结果。
 */
object JieqiAi {
    const val UNKNOWN_VALUE = 55
    private val TYPE_VALUE = intArrayOf(0, 100000, 400, 220, 200, 80, 80, 40)
    private const val MATE = 500_000
    private const val INF = 2_000_000
    private const val MAX_DEPTH = 8
    private const val QDEPTH = 4
    private const val TT_SIZE = 1 shl 14
    private const val TT_MASK = TT_SIZE - 1
    private const val HIST_MAX = 40_000

    private const val FLAG_EXACT = 0
    private const val FLAG_LOWER = 1
    private const val FLAG_UPPER = 2

    private class SearchAbort : RuntimeException(null, null, false, false)

    // 固定 Zobrist 随机数：同一公开局面得到同一哈希，不影响“未知暗子不偷看”的约束。
    private val zPiece: Array<LongArray>
    private val zReveal: LongArray
    private val zSide: LongArray

    init {
        var seed = 0x9E3779B97F4A7C15UL.toLong()
        fun next(): Long {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            return seed
        }
        zPiece = Array(JieqiRules.N) { LongArray(18) }
        for (i in 0 until JieqiRules.N) {
            for (c in 1..17) zPiece[i][c] = next()
        }
        zReveal = LongArray(JieqiRules.N) { next() }
        zSide = LongArray(3) { next() }
    }

    fun sanitize(state: JieqiRules.State): JieqiRules.State {
        val b = state.board.copyOf()
        val rev = state.revealed.copyOf()
        for (i in 0 until JieqiRules.N) {
            val code = b[i]
            if (code != 0 && !rev[i]) {
                b[i] = if (JieqiRules.side(code) == 1) 7 else 17
            }
        }
        // origin 仍需保留，暗子的第一步按原点位兵种行动。
        return JieqiRules.State(b, rev, state.origin.copyOf())
    }

    private fun knownValue(code: Int, revealed: Boolean, originType: Int): Int {
        if (revealed) return TYPE_VALUE[JieqiRules.type(code)]
        // 暗子不知道真实兵种：只看公开的原点位做少量先验，绝不读取 code 中的真实类型。
        val prior = when (originType) {
            JieqiRules.ROOK -> 26
            JieqiRules.CANNON -> 20
            JieqiRules.HORSE -> 18
            JieqiRules.KING -> 0
            else -> 8
        }
        return UNKNOWN_VALUE + prior
    }

    private fun centerBonus(r: Int, c: Int): Int =
        (4 - kotlin.math.abs(r - 4) - kotlin.math.abs(c - 4)).coerceAtLeast(0) * 2

    private fun hashKey(st: JieqiRules.State, side: Int): Long {
        var h = 0L
        for (i in 0 until JieqiRules.N) {
            val code = st.board[i]
            if (code != 0) {
                h = h xor zPiece[i][code]
                if (st.revealed[i]) h = h xor zReveal[i]
            }
        }
        h = h xor zSide[side]
        return h
    }

    fun bestMove(state: JieqiRules.State, side: Int = 2): Pair<Int, Int>? = bestMove(state, side, 600L)

    fun bestMove(state: JieqiRules.State, side: Int, timeMs: Long): Pair<Int, Int>? {
        val shadow = sanitize(state)
        val deadline = System.nanoTime() + timeMs.coerceAtLeast(20L) * 1_000_000L
        val searcher = Searcher(deadline)
        val rootMoves = searcher.legalMoves(shadow, side)
        if (rootMoves.isEmpty()) return null
        val orderedRoot = searcher.orderMoves(shadow, rootMoves, side, -1, 0)
        var best = orderedRoot[0]
        try {
            for (depth in 1..MAX_DEPTH) {
                var alpha = -INF
                var iterBest: Pair<Int, Int>? = null
                var iterScore = -INF
                val ordered = if (depth == 1) orderedRoot else listOf(best) + orderedRoot.filter { it != best }
                for (m in ordered) {
                    if (depth > 1 && System.nanoTime() > deadline) throw SearchAbort()
                    val saved = searcher.apply(shadow, m.first, m.second)
                    val sc = try {
                        if (searcher.capturedKing(saved.captured, side)) MATE - 1
                        else -searcher.negamax(shadow, 3 - side, depth - 1, 1, -INF, -alpha)
                    } finally {
                        searcher.undo(shadow, m.first, m.second, saved)
                    }
                    if (sc > iterScore) { iterScore = sc; iterBest = m }
                    if (sc > alpha) alpha = sc
                }
                if (iterBest != null) best = iterBest
                if (System.nanoTime() > deadline) break
                if (depth >= MAX_DEPTH) break
            }
        } catch (_: SearchAbort) {
            // 丢弃未完成的一层，保留上一层完整结果
        }
        return best
    }

    private class Saved(
        val from: Int, val to: Int,
        val fromCode: Int, val fromRev: Boolean,
        val toCode: Int, val toRev: Boolean,
        val captured: Int
    )

    private class Searcher(val deadline: Long) {
        var nodes = 0

        // 每次搜索独立建表，避免提示/对弈并发调用时互相污染，也保证同一局面结果确定。
        private val ttKey = LongArray(TT_SIZE)
        private val ttDepth = IntArray(TT_SIZE) { -1 }
        private val ttScore = IntArray(TT_SIZE)
        private val ttFlag = IntArray(TT_SIZE)
        private val ttMove = IntArray(TT_SIZE) { -1 }
        private val killers = Array(2) { Array(64) { IntArray(2) { -1 } } }
        private val history = Array(2) { IntArray(JieqiRules.N * JieqiRules.N) }

        fun tick() {
            nodes++
            if ((nodes and 127) == 0 && System.nanoTime() > deadline) throw SearchAbort()
        }

        fun capturedKing(captured: Int, bySide: Int): Boolean =
            captured != 0 && JieqiRules.type(captured) == JieqiRules.KING && JieqiRules.side(captured) != bySide

        /**
         * 在公开信息局面上落子：若原棋子是暗子，则翻开的假设兵种取其公开原点兵种；
         * 返回落子前信息，供 undo 完整恢复（不修改真实棋盘）。
         */
        fun apply(st: JieqiRules.State, from: Int, to: Int): Saved {
            val code = st.board[from]
            val hidden = !st.revealed[from]
            val saved = Saved(from, to, code, st.revealed[from], st.board[to], st.revealed[to], st.board[to])
            st.board[from] = 0
            st.revealed[from] = false
            val placed = if (hidden) {
                val side = JieqiRules.side(code)
                if (side == 1) st.origin[from] else 10 + st.origin[from]
            } else code
            st.board[to] = placed
            st.revealed[to] = true
            return saved
        }

        fun undo(st: JieqiRules.State, from: Int, to: Int, saved: Saved) {
            st.board[from] = saved.fromCode
            st.revealed[from] = saved.fromRev
            st.board[to] = saved.toCode
            st.revealed[to] = saved.toRev
        }

        /** 只做一次原地试走再恢复，避免合法着法过滤时产生大量临时对象。 */
        private fun legalAfter(st: JieqiRules.State, from: Int, to: Int, side: Int): Boolean {
            val fromCode = st.board[from]
            val fromRev = st.revealed[from]
            val toCode = st.board[to]
            val toRev = st.revealed[to]
            val placed = if (fromRev) fromCode else {
                val side = JieqiRules.side(fromCode)
                if (side == 1) st.origin[from] else 10 + st.origin[from]
            }
            st.board[from] = 0
            st.revealed[from] = false
            st.board[to] = placed
            st.revealed[to] = true
            val ok = !JieqiRules.inCheck(st, side)
            st.board[from] = fromCode
            st.revealed[from] = fromRev
            st.board[to] = toCode
            st.revealed[to] = toRev
            return ok
        }

        /** 合法着法：用原位/公开假设棋子走法生成，并过滤送将；吃对方将帅直接合法。 */
        fun legalMoves(st: JieqiRules.State, side: Int): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            val enemyKing = if (side == 1) 10 + JieqiRules.KING else JieqiRules.KING
            for (from in 0 until JieqiRules.N) {
                val code = st.board[from]
                if (code == 0 || JieqiRules.side(code) != side) continue
                val targets = JieqiRules.pieceTargets(st, from)
                for (to in targets) {
                    if (st.board[to] == enemyKing) { out.add(from to to); continue }
                    if (legalAfter(st, from, to, side)) out.add(from to to)
                }
            }
            return out
        }

        fun orderMoves(
            st: JieqiRules.State,
            moves: List<Pair<Int, Int>>,
            side: Int,
            ttMove: Int = -1,
            ply: Int = 0
        ): List<Pair<Int, Int>> {
            if (moves.size <= 1) return moves
            val si = side - 1
            val k0 = if (ply in 0 until 64) killers[si][ply][0] else -1
            val k1 = if (ply in 0 until 64) killers[si][ply][1] else -1
            return moves.sortedByDescending { (from, to) ->
                val code = from * JieqiRules.N + to
                val target = st.board[to]
                val mover = st.board[from]
                var sc = quickMoveScore(st, from, to, side)
                if (code == ttMove) sc += 2_500_000
                if (target != 0) {
                    if (JieqiRules.type(target) == JieqiRules.KING && JieqiRules.side(target) != side) {
                        sc += 2_000_000
                    } else {
                        val tv = knownValue(target, st.revealed[to], st.origin[to])
                        val mv = knownValue(mover, st.revealed[from], st.origin[from])
                        sc += tv * 4 - mv
                    }
                } else {
                    if (code == k0) sc += 2_000
                    else if (code == k1) sc += 1_000
                    sc += history[si][code] / 3
                }
                if (!st.revealed[from]) sc += 30 // 翻暗子获得信息，优先一点
                sc
            }
        }

        private fun quickMoveScore(st: JieqiRules.State, from: Int, to: Int, side: Int): Int {
            val mover = st.board[from]
            val hidden = !st.revealed[from]
            val mt = if (hidden) st.origin[from] else JieqiRules.type(mover)
            val tr = to / JieqiRules.COLS
            val tc = to % JieqiRules.COLS
            var sc = 0
            if (mt == JieqiRules.PAWN) {
                val adv = if (side == 2) tr else (JieqiRules.ROWS - 1 - tr)
                sc += adv * 4
                if (adv >= 5) sc += 14
            } else if (mt == JieqiRules.ROOK || mt == JieqiRules.CANNON || mt == JieqiRules.HORSE) {
                sc += centerBonus(tr, tc) * 2
            }
            sc += centerBonus(tr, tc) / 2
            return sc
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

        fun negamax(st: JieqiRules.State, side: Int, depth: Int, ply: Int, alpha0: Int, beta0: Int): Int {
            tick()
            if (JieqiRules.findKing(st, side) < 0) return -(MATE - ply)
            val key = hashKey(st, side)
            val idx = ((key xor (key ushr 32)).toInt()) and TT_MASK
            var alpha = alpha0
            var beta = beta0
            val alphaOrig = alpha0
            val betaOrig = beta0
            var ttMv = -1
            if (ttDepth[idx] >= 0 && ttKey[idx] == key) {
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
            val moves = legalMoves(st, side)
            if (moves.isEmpty()) return -(MATE - ply)
            if (depth <= 0) return quiesce(st, side, ply, alpha0, beta0, QDEPTH, moves)

            val ordered = orderMoves(st, moves, side, ttMv, ply)
            var bestScore = -INF
            var bestMv = -1
            var cutoff = false
            val si = side - 1
            for ((moveIdx, m) in ordered.withIndex()) {
                val (from, to) = m
                val saved = apply(st, from, to)
                val code = from * JieqiRules.N + to
                val sc = try {
                    if (capturedKing(saved.captured, side)) {
                        MATE - (ply + 1)
                    } else {
                        val isKiller = ply in 0 until 64 && (code == killers[si][ply][0] || code == killers[si][ply][1])
                        val tactical = saved.captured != 0 || code == ttMv || isKiller ||
                            JieqiRules.inCheck(st, 3 - side)
                        if (depth >= 3 && ply >= 3 && moveIdx >= 4 && !tactical) {
                            val red = if (depth >= 6 && moveIdx >= 10) 2 else 1
                            val nd = (depth - 1 - red).coerceAtLeast(1)
                            var v = -negamax(st, 3 - side, nd, ply + 1, -alpha - 1, -alpha)
                            if (v > alpha) v = -negamax(st, 3 - side, depth - 1, ply + 1, -beta, -alpha)
                            v
                        } else {
                            -negamax(st, 3 - side, depth - 1, ply + 1, -beta, -alpha)
                        }
                    }
                } finally {
                    undo(st, from, to, saved)
                }
                if (sc > bestScore) { bestScore = sc; bestMv = code }
                if (sc > alpha) alpha = sc
                if (alpha >= beta) {
                    cutoff = true
                    if (saved.captured == 0 && ply < 64) {
                        val k = killers[si][ply]
                        if (k[0] != bestMv) { k[1] = k[0]; k[0] = bestMv }
                        history[si][bestMv] = (history[si][bestMv] + depth * depth * 2).coerceAtMost(HIST_MAX)
                    }
                    break
                }
            }
            if (bestMv >= 0 && (!cutoff || bestScore >= betaOrig)) {
                if (ttDepth[idx] < 0 || ttKey[idx] != key || ttDepth[idx] <= depth) {
                    ttKey[idx] = key
                    ttDepth[idx] = depth
                    ttScore[idx] = adjustToTT(bestScore, ply)
                    ttFlag[idx] = when {
                        bestScore <= alphaOrig -> FLAG_UPPER
                        bestScore >= betaOrig -> FLAG_LOWER
                        else -> FLAG_EXACT
                    }
                    ttMove[idx] = bestMv
                }
            }
            return bestScore
        }

        /**
         * 静态搜索：不在评估函数里直接截断吃子/应将，避免“浅层看不到反吃”的明显漏算；
         * 被将军时必须搜索全部应将着法，绝不用不动的静态估值代替。
         */
        private fun quiesce(
            st: JieqiRules.State,
            side: Int,
            ply: Int,
            alpha0: Int,
            beta0: Int,
            qdepth: Int,
            preMoves: List<Pair<Int, Int>>?
        ): Int {
            tick()
            if (JieqiRules.findKing(st, side) < 0) return -(MATE - ply)
            val moves = preMoves ?: legalMoves(st, side)
            if (moves.isEmpty()) return -(MATE - ply)
            val enemyKing = if (side == 1) 10 + JieqiRules.KING else JieqiRules.KING
            val inCheck = JieqiRules.inCheck(st, side)
            var alpha = alpha0
            if (!inCheck) {
                val stand = evaluate(st, side)
                if (stand >= beta0) return beta0
                if (stand > alpha) alpha = stand
            }
            if (qdepth <= 0) return if (inCheck) evaluate(st, side) else alpha

            val candidates: List<Pair<Int, Int>>
            if (inCheck) {
                candidates = moves
            } else {
                val caps = ArrayList<Pair<Int, Int>>()
                for (m in moves) {
                    val target = st.board[m.second]
                    if (target == enemyKing) return MATE - (ply + 1)
                    if (target != 0) caps.add(m)
                }
                if (caps.isEmpty()) return alpha
                candidates = caps
            }
            val ordered = orderMoves(st, candidates, side, -1, ply)
            for ((from, to) in ordered) {
                val saved = apply(st, from, to)
                val sc = try {
                    if (capturedKing(saved.captured, side)) MATE - (ply + 1)
                    else -quiesce(st, 3 - side, ply + 1, -beta0, -alpha, qdepth - 1, null)
                } finally {
                    undo(st, from, to, saved)
                }
                if (sc >= beta0) return beta0
                if (sc > alpha) alpha = sc
            }
            return alpha
        }

        /** 公开信息局面评估（side 视角）：不读取任何暗子的真实身份。 */
        private fun evaluate(st: JieqiRules.State, side: Int): Int {
            var score = 0
            val opp = 3 - side
            for (i in 0 until JieqiRules.N) {
                val code = st.board[i]
                if (code == 0) continue
                val s = JieqiRules.side(code)
                val revealed = st.revealed[i]
                val originType = st.origin[i]
                var v = knownValue(code, revealed, originType)
                val r = i / JieqiRules.COLS
                val c = i % JieqiRules.COLS
                if (revealed) {
                    val t = JieqiRules.type(code)
                    when (t) {
                        JieqiRules.PAWN -> {
                            val adv = if (s == 2) r else (JieqiRules.ROWS - 1 - r)
                            v += adv * 4
                            if (adv >= 5) v += 14
                            if (adv >= 7) v += 8
                        }
                        JieqiRules.ROOK, JieqiRules.CANNON, JieqiRules.HORSE -> {
                            val adv = if (s == 2) r else (JieqiRules.ROWS - 1 - r)
                            v += centerBonus(r, c) * 2 + adv.coerceAtLeast(0)
                        }
                        JieqiRules.KING -> {
                            // 将帅留在九宫且靠中间略安全
                            v += if (c == 4) 12 else if (c in 3..5) 4 else -8
                        }
                        else -> v += centerBonus(r, c) / 3
                    }
                } else {
                    // 暗子只看公开原点：兵种未明时给很小的中心/推进倾向
                    if (originType == JieqiRules.PAWN) {
                        val adv = if (s == 2) r else (JieqiRules.ROWS - 1 - r)
                        v += adv * 2
                    } else {
                        v += centerBonus(r, c) / 3
                    }
                }
                score += if (s == side) v else -v
            }
            // 己方将帅是否被将军（仅作轻量风险提示；终局由无合法着法/吃将判断）。
            if (JieqiRules.inCheck(st, side)) score -= 55
            if (JieqiRules.inCheck(st, opp)) score += 35
            // 轮到我方走棋的微小先手分。
            score += 4
            return score
        }
    }
}