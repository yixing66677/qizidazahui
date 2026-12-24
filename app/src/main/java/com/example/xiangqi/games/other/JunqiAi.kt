package com.example.xiangqi.games.other

/**
 * 军棋（二人陆战棋）内置 AI：
 *  - 迭代加深 Alpha-Beta + Zobrist 置换表 + 杀手着法 + 历史启发 + 吃子静态搜索；
 *  - 明棋对局评估增强：动态子力（工兵对雷、炸弹对大子）、推进、行营安全/强子占营、
 *    大本营困子惩罚、军旗附近防守与逼近对方军旗的进攻压力；
 *  - 位置评估补充：静态机动性、邻近己方棋子支援、工兵靠近敌雷、炸弹贴近敌方大子；
 *  - 深层搜索使用保守的后期着法缩减（LMR），不缩减吃子/置换表/杀手着法，提高有效搜索深度；
 *  - 着法排序结合碰子收益、TT 最佳着法、杀手与历史分，搜索效率明显提升。
 */
object JunqiAi {
    private const val MATE = 1_000_000
    private const val INF = 2_000_000
    private const val MAX_QDEPTH = 5
    private const val TT_SIZE = 1 shl 16
    private const val TT_MASK = TT_SIZE - 1
    private const val FLAG_EXACT = 0
    private const val FLAG_LOWER = 1
    private const val FLAG_UPPER = 2

    private class SearchAbort : RuntimeException(null, null, false, false)

    private val BASE = IntArray(13).also {
        it[JunqiRules.ENGINEER] = 90
        it[JunqiRules.PLATOON] = 70
        it[JunqiRules.COMPANY] = 110
        it[JunqiRules.BATTALION] = 160
        it[JunqiRules.REGIMENT] = 220
        it[JunqiRules.BRIGADE] = 300
        it[JunqiRules.DIVISION] = 450
        it[JunqiRules.ARMY] = 700
        it[JunqiRules.COMMANDER] = 900
        it[JunqiRules.BOMB] = 190
        it[JunqiRules.MINE] = 135
        it[JunqiRules.FLAG] = 0
    }

    /** 预计算每个点的公路邻接点，避免评估热点里反复分配列表。 */
    private val ROAD_NBS: Array<IntArray> = Array(JunqiRules.N) { i ->
        JunqiRules.roadNeighbors(i / JunqiRules.COLS, i % JunqiRules.COLS).toIntArray()
    }

    /** 空棋盘上的静态可达点数，用于衡量棋子所在位置的机动性。 */
    private fun staticMobility(pos: Int, type: Int): Int {
        val probe = IntArray(JunqiRules.N)
        probe[pos] = type
        return JunqiRules.legalMoves(probe, 1).size
    }

    private val MOB_ENGINEER = IntArray(JunqiRules.N) { staticMobility(it, JunqiRules.ENGINEER) }
    private val MOB_NORMAL = IntArray(JunqiRules.N) { staticMobility(it, JunqiRules.COMMANDER) }

    private val zPiece = Array(JunqiRules.N) { LongArray(25) }
    private val zSide: Long
    init {
        val rng = java.util.Random(0x4A554E5149L)
        for (i in 0 until JunqiRules.N) for (p in 1..24) zPiece[i][p] = rng.nextLong()
        zSide = rng.nextLong()
    }

    private fun hashOf(board: IntArray, side: Int): Long {
        var h = 0L
        for (i in board.indices) {
            val p = board[i]
            if (p != 0) h = h xor zPiece[i][p + 12]
        }
        if (side == -1) h = h xor zSide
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
    private val history = Array(2) { IntArray(JunqiRules.N * JunqiRules.N) }

    private var deadlineNs = 0L
    private var nodes = 0

    private fun sideIdx(s: Int) = if (s == 1) 0 else 1

    private fun tick() {
        nodes++
        if ((nodes and 511) == 0 && System.nanoTime() > deadlineNs) throw SearchAbort()
    }

    fun baseValue(type: Int): Int = if (type in BASE.indices) BASE[type] else 0

    private fun effectiveValue(type: Int, board: IntArray, ownerSide: Int): Int {
        var v = baseValue(type)
        val enemy = -ownerSide
        when (type) {
            JunqiRules.ENGINEER -> {
                var mines = 0
                for (i in board.indices) if (JunqiRules.side(board[i]) == enemy && JunqiRules.abs(board[i]) == JunqiRules.MINE) mines++
                if (mines > 0) v += 55 + mines * 12
            }
            JunqiRules.BOMB -> {
                for (i in board.indices) {
                    val c = board[i]
                    if (JunqiRules.side(c) == enemy) {
                        val t = JunqiRules.abs(c)
                        if (t == JunqiRules.COMMANDER || t == JunqiRules.ARMY) { v += 65; break }
                        if (t == JunqiRules.DIVISION || t == JunqiRules.BRIGADE) { v += 30; break }
                    }
                }
            }
            JunqiRules.MINE -> {
                var eng = 0
                for (i in board.indices) if (JunqiRules.side(board[i]) == enemy && JunqiRules.abs(board[i]) == JunqiRules.ENGINEER) eng++
                if (eng == 0) v += 70
            }
        }
        return v
    }

    private fun evaluate(board: IntArray, side: Int): Int {
        var mines1 = 0; var mines2 = 0; var eng1 = 0; var eng2 = 0
        var high1 = 0; var high2 = 0; var mid1 = 0; var mid2 = 0
        var flag1 = -1; var flag2 = -1
        for (i in board.indices) {
            val code = board[i]
            if (code == 0) continue
            val s = JunqiRules.side(code)
            val t = JunqiRules.abs(code)
            when (t) {
                JunqiRules.MINE -> if (s == 1) mines1++ else mines2++
                JunqiRules.ENGINEER -> if (s == 1) eng1++ else eng2++
                JunqiRules.COMMANDER, JunqiRules.ARMY -> if (s == 1) high1++ else high2++
                JunqiRules.BRIGADE, JunqiRules.DIVISION -> if (s == 1) mid1++ else mid2++
                JunqiRules.FLAG -> if (s == 1) flag1 = i else flag2 = i
            }
        }
        val myFlag = if (side == 1) flag1 else flag2
        val oppFlag = if (side == 1) flag2 else flag1
        var score = 0
        for (i in board.indices) {
            val code = board[i]
            if (code == 0) continue
            val s = JunqiRules.side(code)
            val t = JunqiRules.abs(code)
            var v = BASE[t]
            val enemyMines = if (s == 1) mines2 else mines1
            val enemyEng = if (s == 1) eng2 else eng1
            val enemyHigh = if (s == 1) high2 else high1
            val enemyMid = if (s == 1) mid2 else mid1
            when (t) {
                JunqiRules.ENGINEER -> if (enemyMines > 0) {
                    v += 55 + enemyMines * 12
                    // 工兵越靠近敌方地雷，越容易尽早排雷、打开对方军旗防线。
                    var nearest = 99
                    for (j in board.indices) {
                        if (JunqiRules.side(board[j]) == -s && JunqiRules.abs(board[j]) == JunqiRules.MINE) {
                            val dist = kotlin.math.abs(i / JunqiRules.COLS - j / JunqiRules.COLS) +
                                kotlin.math.abs(i % JunqiRules.COLS - j % JunqiRules.COLS)
                            if (dist < nearest) nearest = dist
                        }
                    }
                    if (nearest < 99) v += (8 - nearest).coerceAtLeast(0) * 2
                }
                JunqiRules.BOMB -> when {
                    enemyHigh > 0 -> {
                        v += 65
                        // 炸弹贴近敌方司令/军长时威慑更大。
                        var nearest = 99
                        for (j in board.indices) {
                            val ec = board[j]
                            if (JunqiRules.side(ec) != -s) continue
                            val et = JunqiRules.abs(ec)
                            if (et == JunqiRules.COMMANDER || et == JunqiRules.ARMY) {
                                val dist = kotlin.math.abs(i / JunqiRules.COLS - j / JunqiRules.COLS) +
                                    kotlin.math.abs(i % JunqiRules.COLS - j % JunqiRules.COLS)
                                if (dist < nearest) nearest = dist
                            }
                        }
                        if (nearest < 99) v += (5 - nearest).coerceAtLeast(0) * 4
                    }
                    enemyMid > 0 -> v += 30
                    else -> {}
                }
                JunqiRules.MINE -> {
                    if (enemyEng == 0) v += 70
                    // 地雷靠近己方军旗/大本营，防守价值更高
                    val ownFlagIdx = if (s == 1) flag1 else flag2
                    if (ownFlagIdx >= 0) {
                        val dist = kotlin.math.abs(i / JunqiRules.COLS - ownFlagIdx / JunqiRules.COLS) +
                            kotlin.math.abs(i % JunqiRules.COLS - ownFlagIdx % JunqiRules.COLS)
                        if (dist <= 2) v += 18
                    }
                }
                JunqiRules.FLAG -> {}
                else -> {}
            }
            // 邻近己方棋子的互相接应，避免单子深入被白吃。
            var adjOwn = 0
            for (nb in ROAD_NBS[i]) if (JunqiRules.side(board[nb]) == s) adjOwn++
            v += minOf(adjOwn, 3) * 2
            if (t != JunqiRules.FLAG && t != JunqiRules.MINE) {
                val r = i / JunqiRules.COLS
                val adv = if (s == 1) (JunqiRules.ROWS - 1 - r) else r
                val w = when (t) {
                    JunqiRules.ENGINEER -> 6
                    JunqiRules.PLATOON, JunqiRules.COMPANY -> 3
                    JunqiRules.BOMB -> 3
                    else -> 4
                }
                v += adv * w
                // 静态机动性：铁路枢纽、交叉口的棋子价值更高；行营/大本营按规则自然降低。
                val mob = if (t == JunqiRules.ENGINEER) MOB_ENGINEER[i] else MOB_NORMAL[i]
                v += minOf(mob, 12) * 2
                if (JunqiRules.isCamp(i)) {
                    // 行营不可被攻击，强子占营价值更高。
                    v += 18 + if (t >= JunqiRules.BRIGADE) 14 else 0
                }
                // 大本营里的棋子不能移动，非军旗棋子被困是浪费。
                if (JunqiRules.isHQ(i)) v -= 35
                // 深入敌阵却没有任何己方接应，容易被围吃。
                if (adv >= 4 && adjOwn == 0) v -= 10
                // 逼近对方军旗：给能威胁军旗的棋子额外进攻压力。
                val ef = if (s == 1) flag2 else flag1
                if (ef >= 0) {
                    val dist = kotlin.math.abs(r - ef / JunqiRules.COLS) +
                        kotlin.math.abs(i % JunqiRules.COLS - ef % JunqiRules.COLS)
                    v += (9 - dist).coerceAtLeast(0) * (if (t == JunqiRules.ENGINEER) 1 else 2)
                }
                // 守在己方军旗旁边的棋子加分（防被偷袭）。
                val of = if (s == 1) flag1 else flag2
                if (of >= 0) {
                    val dist = kotlin.math.abs(r - of / JunqiRules.COLS) +
                        kotlin.math.abs(i % JunqiRules.COLS - of % JunqiRules.COLS)
                    if (dist <= 2) v += 12
                }
            }
            score += if (s == side) v else -v
        }
        // 军旗附近完全无子保护时加一点危险惩罚（实际被吃会由搜索发现）。
        if (myFlag >= 0) {
            var guards = 0
            val ownS = side
            for (i in board.indices) {
                if (JunqiRules.side(board[i]) != ownS) continue
                val t = JunqiRules.abs(board[i])
                if (t == JunqiRules.FLAG) continue
                val dist = kotlin.math.abs(i / JunqiRules.COLS - myFlag / JunqiRules.COLS) +
                    kotlin.math.abs(i % JunqiRules.COLS - myFlag % JunqiRules.COLS)
                if (dist <= 2) guards++
            }
            if (guards == 0) score -= 130
            if (oppFlag >= 0) {
                // 对方军旗孤立（守子少）时，我方优势更大。
                var oppGuards = 0
                val oppS = -ownS
                for (i in board.indices) {
                    if (JunqiRules.side(board[i]) != oppS) continue
                    val t = JunqiRules.abs(board[i])
                    if (t == JunqiRules.FLAG) continue
                    val dist = kotlin.math.abs(i / JunqiRules.COLS - oppFlag / JunqiRules.COLS) +
                        kotlin.math.abs(i % JunqiRules.COLS - oppFlag % JunqiRules.COLS)
                    if (dist <= 2) oppGuards++
                }
                if (oppGuards == 0) score += 60
            }
        }
        score += 4
        return score
    }

    /** 简化碰子收益（用于着法排序和轻量静态搜索，精确结果由 applyMove 给出）。 */
    private fun captureGain(board: IntArray, m: JunqiRules.Move, side: Int): Int {
        val att = board[m.from]
        val def = board[m.to]
        if (JunqiRules.side(def) != -side) return -1_000_000
        val ta = JunqiRules.abs(att)
        val td = JunqiRules.abs(def)
        if (td == JunqiRules.FLAG) return 1_000_000
        val va = effectiveValue(ta, board, side)
        val vd = effectiveValue(td, board, -side)
        return when {
            ta == JunqiRules.BOMB || td == JunqiRules.BOMB -> vd - va
            td == JunqiRules.MINE -> if (ta == JunqiRules.ENGINEER) vd + 120 else -va - 50
            ta > td -> vd
            ta == td -> 0
            else -> -va - 40
        }
    }

    private fun enc(m: JunqiRules.Move): Int = m.from * JunqiRules.N + m.to

    private fun orderMoves(
        board: IntArray, moves: List<JunqiRules.Move>, side: Int,
        ttMv: Int, ply: Int
    ): List<JunqiRules.Move> {
        if (moves.size <= 1) return moves
        val si = sideIdx(side)
        val k1 = if (ply < 64) killers[si][ply][0] else -1
        val k2 = if (ply < 64) killers[si][ply][1] else -1
        return moves.sortedByDescending { m ->
            val code = enc(m)
            val target = board[m.to]
            var sc = if (target != 0) 100_000 + captureGain(board, m, side)
            else {
                val r = m.to / JunqiRules.COLS
                val adv = if (side == 1) (JunqiRules.ROWS - 1 - r) else r
                var s = adv * 3
                if (JunqiRules.isCamp(m.to)) s += 14
                if (JunqiRules.isHQ(m.to)) s -= 20
                if (JunqiRules.abs(board[m.from]) == JunqiRules.ENGINEER) s += 4
                s
            }
            if (code == ttMv) sc += 5_000_000
            else if (code == k1) sc += 400_000
            else if (code == k2) sc += 350_000
            if (target == 0) sc += history[si][code].coerceAtMost(90_000)
            sc
        }
    }

    fun bestMove(board: IntArray, side: Int, depth: Int = 6, timeMs: Long = 750L): JunqiRules.Move? {
        val moves = JunqiRules.legalMoves(board, side)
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
                var iterBest: JunqiRules.Move? = null
                var iterScore = -INF
                val ordered = if (d == 1) orderedRoot else {
                    val prev = best
                    listOf(prev) + orderedRoot.filter { it != prev }
                }
                for (m in ordered) {
                    if (System.nanoTime() > deadlineNs && d > 1) throw SearchAbort()
                    val nb = board.copyOf()
                    val res = JunqiRules.applyMove(nb, m)
                    val sc = if (res.capturedFlag) MATE - 1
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
        val moves = JunqiRules.legalMoves(board, side)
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
        val k1 = if (ply < 64) killers[sideIdx(side)][ply][0] else -1
        val k2 = if (ply < 64) killers[sideIdx(side)][ply][1] else -1
        var bestScore = -INF
        var bestMv = -1
        var cutoff = false
        var moveIdx = 0
        for (m in ordered) {
            val target = board[m.to]
            val code = enc(m)
            val quiet = target == 0
            val tactical = !quiet || code == ttMv || code == k1 || code == k2
            val nb = board.copyOf()
            val res = JunqiRules.applyMove(nb, m)
            val sc = if (res.capturedFlag) MATE - (ply + 1)
            else {
                val nextDepth = depth - 1
                // 保守 LMR：只对离根较远、排序靠后的安静着法减 1 层；若减层后超过 alpha 立刻全深度重搜。
                var reduction = 0
                if (depth >= 3 && ply >= 3 && moveIdx >= 4 && !tactical) {
                    reduction = if (depth >= 5 && moveIdx >= 12) 2 else 1
                }
                if (reduction == 0) {
                    -negamax(nb, -side, nextDepth, ply + 1, -beta, -alpha)
                } else {
                    val reduced = -negamax(nb, -side, nextDepth - reduction, ply + 1, -beta, -alpha)
                    if (reduced > alpha) -negamax(nb, -side, nextDepth, ply + 1, -beta, -alpha) else reduced
                }
            }
            moveIdx++
            if (sc > bestScore) { bestScore = sc; bestMv = code }
            if (sc > alpha) alpha = sc
            if (alpha >= beta) {
                cutoff = true
                val si = sideIdx(side)
                if (ply < 64) {
                    val k = killers[si][ply]
                    if (k[0] != code) { k[1] = k[0]; k[0] = code }
                }
                if (target == 0) {
                    history[si][code] = (history[si][code] + depth * depth * 25).coerceAtMost(90_000)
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

    private fun quiesce(
        board: IntArray, side: Int, ply: Int, alpha0: Int, beta0: Int,
        qdepth: Int, preMoves: List<JunqiRules.Move>?
    ): Int {
        tick()
        // 无将死以外的强制吃子；但若当前方已无子可动按规则判负。
        val all = preMoves ?: JunqiRules.legalMoves(board, side)
        if (all.isEmpty()) return -(MATE - ply)
        // 一步扛旗直接获胜，静态搜索必须检查。
        for (m in all) {
            if (JunqiRules.abs(board[m.to]) == JunqiRules.FLAG) return MATE - (ply + 1)
        }
        val stand = evaluate(board, side)
        if (stand >= beta0) return beta0
        var alpha = if (stand > alpha0) stand else alpha0
        val beta = beta0
        if (qdepth <= 0) return alpha
        val caps = all.filter { board[it.to] != 0 }
        if (caps.isEmpty()) return alpha
        for (m in orderMoves(board, caps, side, -1, ply)) {
            val nb = board.copyOf()
            val res = JunqiRules.applyMove(nb, m)
            val sc = if (res.capturedFlag) MATE - (ply + 1)
            else -quiesce(nb, -side, ply + 1, -beta, -alpha, qdepth - 1, null)
            if (sc >= beta) return beta
            if (sc > alpha) alpha = sc
        }
        return alpha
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