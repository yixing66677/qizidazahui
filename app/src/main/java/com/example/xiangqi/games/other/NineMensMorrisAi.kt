package com.example.xiangqi.games.other

/**
 * 九子棋（Nine Men's Morris）内置 AI。
 *
 * 本轮升级：
 *  - 迭代加深 Alpha-Beta + Zobrist 置换表 + 杀手着法 + 历史启发，默认 0.8 秒 / 8 层；
 *  - 成三后的吃子选择改为按移除后的局面分排序，优先拆掉对手的三连、双二连与高机动棋子；
 *  - 评估增强：子力、子数差、成三/潜在成三、**同一点双二连（双杀点）**、堵对方二连、
 *    机动性、三子飞行阶段全盘机动、困毙绝杀分；
 *  - 修正旧版根节点每层不按上一层最佳着法排序的问题。
 * 规则常量与 [NineMensMorrisActivity] 保持一致；1 = 玩家（黑，先手），2 = 电脑（白）。
 */
object NineMensMorrisAi {
    private const val MATE = 1_000_000
    private const val INF = 2_000_000
    private const val TT_SIZE = 1 shl 16
    private const val TT_MASK = TT_SIZE - 1
    private const val FLAG_EXACT = 0
    private const val FLAG_LOWER = 1
    private const val FLAG_UPPER = 2

    data class MorrisMove(val from: Int, val to: Int, val remove: Int = -1)

    private class SearchAbort : RuntimeException(null, null, false, false)

    private var deadlineNs = 0L
    private var nodes = 0

    private val zBoard = Array(24) { LongArray(3) }
    private val zHand = Array(2) { LongArray(12) }
    private val zTurn: Long

    init {
        val rng = java.util.Random(0x4D4F52524953L)
        for (i in 0 until 24) for (p in 1..2) zBoard[i][p] = rng.nextLong()
        for (k in 0 until 2) for (n in 0..9) zHand[k][n] = rng.nextLong()
        zTurn = rng.nextLong()
    }

    private fun hashOf(board: IntArray, hand: IntArray, turn: Int): Long {
        var h = 0L
        for (i in 0 until 24) {
            val p = board[i]
            if (p != 0) h = h xor zBoard[i][p]
        }
        h = h xor zHand[0][hand[0].coerceIn(0, 9)] xor zHand[1][hand[1].coerceIn(0, 9)]
        if (turn == 2) h = h xor zTurn
        return h
    }

    // 置换表（按完整局面键校验）
    private val ttGen = IntArray(TT_SIZE)
    private var ttCurrent = 0
    private val ttKey = LongArray(TT_SIZE)
    private val ttDepth = IntArray(TT_SIZE)
    private val ttScore = IntArray(TT_SIZE)
    private val ttFlag = IntArray(TT_SIZE)
    private val ttMove = IntArray(TT_SIZE) { -1 }

    // 杀手着法 & 历史启发
    private val killers = Array(2) { Array(64) { IntArray(2) { -1 } } }
    private val history = Array(2) { IntArray(24 * 24) }

    private fun tick() {
        nodes++
        if ((nodes and 511) == 0 && System.nanoTime() > deadlineNs) throw SearchAbort()
    }

    private fun inMill(board: IntArray, i: Int, p: Int) = NineMensMorrisRules.inMill(board, i, p)
    private fun formsMill(board: IntArray, i: Int, p: Int) = NineMensMorrisRules.inMill(board, i, p)
    fun removable(board: IntArray, p: Int): List<Int> = NineMensMorrisRules.removable(board, p)
    private fun total(board: IntArray, hand: IntArray, p: Int) = NineMensMorrisRules.total(board, hand, p)
    private data class Base(val from: Int, val to: Int)
    private fun movingPhase(hand: IntArray) = NineMensMorrisRules.movingPhase(hand)
    private fun canMoveFrom(board: IntArray, hand: IntArray, i: Int) = NineMensMorrisRules.canMoveFrom(board, hand, i)

    private fun encBase(from: Int, to: Int): Int = (from + 1) * 25 + (to + 1)
    private fun encMove(m: MorrisMove): Int =
        ((m.from + 1) * 25 + (m.to + 1)) * 25 + (m.remove + 1)

    private fun decodeMove(v: Int): MorrisMove? {
        if (v < 0) return null
        val rem = v % 25 - 1
        val q = v / 25
        val to = q % 25 - 1
        val from = q / 25 - 1
        return MorrisMove(from, to, rem)
    }

    private fun baseMoves(board: IntArray, hand: IntArray, turn: Int): List<Base> {
        val out = ArrayList<Base>()
        if (hand[turn - 1] > 0) {
            for (i in 0..23) if (board[i] == 0) out.add(Base(-1, i))
        } else {
            for (i in 0..23) if (board[i] == turn) {
                for (t in canMoveFrom(board, hand, i)) out.add(Base(i, t))
            }
        }
        return out
    }

    private fun hasAnyMove(board: IntArray, hand: IntArray, p: Int) = NineMensMorrisRules.hasAnyMove(board, hand, p)

    private fun applyBase(board: IntArray, hand: IntArray, turn: Int, b: Base): Pair<IntArray, IntArray> {
        val nb = board.copyOf()
        val nh = hand.copyOf()
        if (b.from >= 0) nb[b.from] = 0
        nb[b.to] = turn
        if (hand[turn - 1] > 0) nh[turn - 1]--
        return nb to nh
    }

    /** 单步（不含成三吃子）的静态排序分。 */
    private fun baseOrderScore(board: IntArray, hand: IntArray, turn: Int, b: Base): Int {
        val opp = 3 - turn
        val nb = board.copyOf()
        if (b.from >= 0) nb[b.from] = 0
        nb[b.to] = turn
        var sc = 0
        if (formsMill(nb, b.to, turn) && removable(nb, opp).isNotEmpty()) sc += 12_000
        var ownThreat = 0
        var oppRemoved = 0
        for (line in NineMensMorrisRules.LINES) {
            var enemy = 0; var empty = 0; var emptyIdx = -1
            for (i in line) {
                when (nb[i]) { turn -> {}; opp -> enemy++; 0 -> { empty++; if (emptyIdx < 0) emptyIdx = i } }
            }
            // 走完后对手只剩一个空位成的二连：占住它或形成自己的二连都加分。
            if (enemy == 2 && empty == 1) {
                if (emptyIdx == b.to) sc += 520 else oppRemoved++
            }
            var own2 = 0; var empty2 = 0
            for (i in line) {
                if (nb[i] == turn) own2++ else if (nb[i] == 0) empty2++
            }
            if (own2 == 2 && empty2 == 1) { ownThreat++; sc += 70 }
            if (own2 == 3) sc += 110
            // 双杀点：同一个空位同时补成两条线的三连。
            if (own2 == 2 && empty2 == 1) {
                val emptyPos = line.first { nb[it] == 0 }
                var cnt = 0
                for (l2 in NineMensMorrisRules.LINES) {
                    if (emptyPos !in l2) continue
                    var c2 = 0
                    var bad = false
                    for (j in l2) {
                        if (nb[j] == turn) c2++
                        else if (nb[j] != 0) { bad = true; break }
                    }
                    if (!bad && c2 == 2) cnt++
                }
                if (cnt >= 2) sc += 160
            }
        }
        // 移动前若能从对手二连线上撤走棋子不算好事（避免自己拆自己防守），保留对手二连总数惩罚。
        sc -= oppRemoved * 20
        // 邻接度与中心优先。
        sc += NineMensMorrisRules.ADJ[b.to].count { nb[it] == turn } * 5
        if (hand[turn - 1] > 0) sc += NineMensMorrisRules.ADJ[b.to].size * 6
        val deg = NineMensMorrisRules.ADJ[b.to].size + NineMensMorrisRules.ADJ[b.from.coerceAtLeast(0)].size
        sc += deg
        return sc
    }

    private fun orderBases(
        board: IntArray, hand: IntArray, turn: Int, moves: List<Base>,
        ttBase: Int, ply: Int
    ): List<Base> {
        if (moves.size <= 1) return moves
        val sideIdx = turn - 1
        val k1 = if (ply < 64) killers[sideIdx][ply][0] else -1
        val k2 = if (ply < 64) killers[sideIdx][ply][1] else -1
        return moves.sortedByDescending { b ->
            val code = encBase(b.from, b.to)
            var sc = baseOrderScore(board, hand, turn, b)
            if (ttBase >= 0 && code == ttBase) sc += 4_000_000
            else if (code == k1) sc += 300_000
            else if (code == k2) sc += 250_000
            if (b.from >= 0) {
                sc += history[sideIdx][b.from * 24 + b.to].coerceAtMost(120_000)
            }
            sc
        }
    }

    /** 成三后吃子的排序：优先移除对手高价值位置（参与二连/高连接度/堵我方的点）。 */
    private fun orderRemovals(board: IntArray, hand: IntArray, turn: Int, candidates: List<Int>, ttRem: Int): List<Int> {
        if (candidates.size <= 1) return candidates
        val opp = 3 - turn
        return candidates.sortedByDescending { rem ->
            var sc = 0
            if (rem == ttRem) sc += 2_000_000
            // 对手若只剩 4~5 子，拆掉其机动性最强的点最增值。
            sc += NineMensMorrisRules.ADJ[rem].size * 30
            for (line in NineMensMorrisRules.LINES) {
                if (rem !in line) continue
                var o = 0; var empty = 0
                for (i in line) {
                    if (board[i] == opp) o++
                    else if (board[i] == 0) empty++
                }
                if (o == 2 && empty == 1) sc += 120 // 拆掉对手二连
                var mine = 0
                for (i in line) if (board[i] == turn) mine++
                if (mine == 2 && o == 1) sc += 100 // 拆掉堵我二连的对手子
            }
            sc
        }
    }

    fun evaluate(board: IntArray, hand: IntArray, side: Int): Int {
        val opp = 3 - side
        var score = (total(board, hand, side) - total(board, hand, opp)) * 120
        val ownOn = board.count { it == side }
        val oppOn = board.count { it == opp }
        score += (ownOn - oppOn) * 12

        var ownMills = 0; var oppMills = 0
        var ownPot = 0; var oppPot = 0
        var ownBlocked = 0; var oppBlocked = 0
        val ownThreatAt = IntArray(24)
        val oppThreatAt = IntArray(24)
        for (line in NineMensMorrisRules.LINES) {
            var o = 0; var e = 0; var m = 0
            var emptyIdx = -1
            for (i in line) {
                when (board[i]) {
                    side -> o++
                    opp -> e++
                    else -> { m++; emptyIdx = i }
                }
            }
            if (o == 3) ownMills++
            if (e == 3) oppMills++
            if (o == 2 && m == 1) { ownPot++; ownThreatAt[emptyIdx]++ }
            if (e == 2 && m == 1) { oppPot++; oppThreatAt[emptyIdx]++ }
            if (e == 2 && o == 1) ownBlocked++
            if (o == 2 && e == 1) oppBlocked++
        }
        score += (ownMills - oppMills) * 46
        score += (ownPot - oppPot) * 18
        score += (ownBlocked - oppBlocked) * 28
        // 双杀点（同一点补成两条三连）额外奖励。
        for (i in 0 until 24) {
            if (ownThreatAt[i] >= 2) score += 42
            if (oppThreatAt[i] >= 2) score -= 42
        }

        // 机动性：摆子阶段也计算已落子的可走空格；飞行阶段按全盘空位计。
        val flyOwn = hand[0] == 0 && hand[1] == 0 && ownOn == 3
        val flyOpp = hand[0] == 0 && hand[1] == 0 && oppOn == 3
        val empties = board.count { it == 0 }
        var mobOwn = 0; var mobOpp = 0
        if (flyOwn) mobOwn = ownOn * empties
        else for (i in 0..23) if (board[i] == side) {
            mobOwn += NineMensMorrisRules.ADJ[i].count { board[it] == 0 }
            if (NineMensMorrisRules.ADJ[i].size >= 4) mobOwn += 1
        }
        if (flyOpp) mobOpp = oppOn * empties
        else for (i in 0..23) if (board[i] == opp) {
            mobOpp += NineMensMorrisRules.ADJ[i].count { board[it] == 0 }
            if (NineMensMorrisRules.ADJ[i].size >= 4) mobOpp += 1
        }
        score += (mobOwn - mobOpp) * 4

        // 困毙：若对手无子可走搜索会直接判胜，这里再加一层静态提示。
        if (hand[side - 1] == 0 && !hasAnyMove(board, hand, side)) score -= 900
        if (hand[opp - 1] == 0 && !hasAnyMove(board, hand, opp)) score += 900
        return score
    }

    fun bestMove(board: IntArray, hand: IntArray, aiSide: Int = 2, depth: Int = 8, timeMs: Long = 800L): MorrisMove? {
        val moves = baseMoves(board, hand, aiSide)
        if (moves.isEmpty()) return null
        val rootOrdered = orderBases(board, hand, aiSide, moves, -1, 0)
        var best: MorrisMove? = null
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
        val maxDepth = depth.coerceIn(1, 16)
        val opp = 3 - aiSide
        try {
            for (d in 1..maxDepth) {
                var alpha = -INF
                var iterBest: MorrisMove? = null
                var iterScore = -INF
                val ordered = if (d == 1 || best == null) rootOrdered else {
                    val prev = best!!
                    // 上一轮最佳 base 放最前
                    rootOrdered.sortedByDescending {
                        if (it.from == prev.from && it.to == prev.to) 1 else 0
                    }
                }
                for (base in ordered) {
                    if (System.nanoTime() > deadlineNs && d > 1) throw SearchAbort()
                    val (nb, nh) = applyBase(board, hand, aiSide, base)
                    val mill = formsMill(nb, base.to, aiSide)
                    val rems = if (mill && removable(nb, opp).isNotEmpty()) removable(nb, opp) else emptyList()
                    if (rems.isEmpty()) {
                        val sc = if (total(nb, nh, opp) < 3) MATE - 1
                        else -negamax(nb, nh, opp, d - 1, 1, -INF, -alpha)
                        if (sc > iterScore) { iterScore = sc; iterBest = MorrisMove(base.from, base.to, -1) }
                        if (sc > alpha) alpha = sc
                    } else {
                        val tRem = if (best != null && best!!.from == base.from && best!!.to == base.to) best!!.remove else -1
                        for (rem in orderRemovals(nb, nh, aiSide, rems, tRem)) {
                            val nb2 = nb.copyOf(); nb2[rem] = 0
                            val sc = if (total(nb2, nh, opp) < 3) MATE - 1
                            else -negamax(nb2, nh, opp, d - 1, 1, -INF, -alpha)
                            if (sc > iterScore) { iterScore = sc; iterBest = MorrisMove(base.from, base.to, rem) }
                            if (sc > alpha) alpha = sc
                        }
                    }
                }
                if (iterBest != null) { best = iterBest; bestScore = iterScore }
                if (bestScore >= MATE - 100) break
                if (System.nanoTime() > deadlineNs) break
            }
        } catch (_: SearchAbort) {
            // 保留上一层完整结果
        }
        if (best == null) {
            // 极端超时（连第 1 层都没跑完）时仍给出一个合法着法。
            val b = rootOrdered.first()
            val (nb, nh) = applyBase(board, hand, aiSide, b)
            val rems = if (formsMill(nb, b.to, aiSide)) removable(nb, opp) else emptyList()
            val rem = if (rems.isEmpty()) -1 else bestRemove(nb, nh, aiSide, rems)
            best = MorrisMove(b.from, b.to, rem)
        }
        return best
    }

    private fun negamax(board: IntArray, hand: IntArray, turn: Int, depth: Int, ply: Int,
                        alpha0: Int, beta0: Int): Int {
        tick()
        val opp = 3 - turn
        if (total(board, hand, turn) < 3) return -(MATE - ply)
        if (total(board, hand, opp) < 3) return MATE - ply
        val moves = baseMoves(board, hand, turn)
        if (moves.isEmpty()) return -(MATE - ply)
        if (depth <= 0) return evaluate(board, hand, turn)

        val hash = hashOf(board, hand, turn)
        val idx = ((hash xor (hash ushr 32)).toInt()) and TT_MASK
        var alpha = alpha0
        var beta = beta0
        val alphaOrig = alpha
        var ttBase = -1
        var ttRem = -1
        if (ttGen[idx] == ttCurrent && ttKey[idx] == hash) {
            val s = adjustFromTT(ttScore[idx], ply)
            val d = ttDepth[idx]
            if (d >= depth) {
                when (ttFlag[idx]) {
                    FLAG_EXACT -> return s
                    FLAG_LOWER -> if (s > alpha) alpha = s
                    FLAG_UPPER -> if (s < beta) beta = s
                }
                if (alpha >= beta) return s
            }
            val mv = decodeMove(ttMove[idx])
            if (mv != null) {
                ttBase = encBase(mv.from, mv.to)
                ttRem = mv.remove
            }
        }

        val ordered = orderBases(board, hand, turn, moves, ttBase, ply)
        var bestScore = -INF
        var bestMove: MorrisMove? = null
        var cutoff = false
        val sideIdx = turn - 1
        outer@ for (base in ordered) {
            val (nb, nh) = applyBase(board, hand, turn, base)
            val mill = formsMill(nb, base.to, turn)
            val rems = if (mill && removable(nb, opp).isNotEmpty()) removable(nb, opp) else emptyList()
            if (rems.isEmpty()) {
                val sc = if (total(nb, nh, opp) < 3) MATE - (ply + 1)
                else -negamax(nb, nh, opp, depth - 1, ply + 1, -beta, -alpha)
                if (sc > bestScore) { bestScore = sc; bestMove = MorrisMove(base.from, base.to, -1) }
                if (sc > alpha) alpha = sc
                if (alpha >= beta) {
                    cutoff = true
                    recordCutoff(sideIdx, ply, encBase(base.from, base.to), base)
                    break@outer
                }
            } else {
                val tRem = if (base.from == ttMoveBase(ttBase) && base.to == ttMoveTo(ttBase)) ttRem else -1
                for (rem in orderRemovals(nb, nh, turn, rems, tRem)) {
                    val nb2 = nb.copyOf(); nb2[rem] = 0
                    val sc = if (total(nb2, nh, opp) < 3) MATE - (ply + 1)
                    else -negamax(nb2, nh, opp, depth - 1, ply + 1, -beta, -alpha)
                    if (sc > bestScore) { bestScore = sc; bestMove = MorrisMove(base.from, base.to, rem) }
                    if (sc > alpha) alpha = sc
                    if (alpha >= beta) {
                        cutoff = true
                        recordCutoff(sideIdx, ply, encBase(base.from, base.to), base)
                        break@outer
                    }
                }
            }
        }
        if (bestMove != null) {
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
                ttMove[idx] = encMove(bestMove)
            }
        }
        return bestScore
    }

    private fun ttMoveBase(ttBase: Int): Int = if (ttBase < 0) -2 else ttBase / 25 - 1
    private fun ttMoveTo(ttBase: Int): Int = if (ttBase < 0) -2 else ttBase % 25 - 1

    private fun recordCutoff(sideIdx: Int, ply: Int, code: Int, base: Base) {
        if (ply < 64) {
            val k = killers[sideIdx][ply]
            if (k[0] != code) { k[1] = k[0]; k[0] = code }
        }
        if (base.from >= 0) {
            val hi = base.from * 24 + base.to
            history[sideIdx][hi] = (history[sideIdx][hi] + 900).coerceAtMost(120_000)
        }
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

    /** 备用：已落子并形成三连后，从可移除列表里挑一个对 AI 最有利的对方棋子。 */
    fun bestRemove(board: IntArray, hand: IntArray, aiSide: Int, candidates: List<Int>): Int {
        if (candidates.isEmpty()) return -1
        var best = candidates[0]
        var bestScore = Int.MIN_VALUE
        val ordered = orderRemovals(board, hand, aiSide, candidates, -1)
        for (c in ordered) {
            val nb = board.copyOf()
            nb[c] = 0
            val sc = evaluate(nb, hand, aiSide)
            if (sc > bestScore) { bestScore = sc; best = c }
        }
        return best
    }
}