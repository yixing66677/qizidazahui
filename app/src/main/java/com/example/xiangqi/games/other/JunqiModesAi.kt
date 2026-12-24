package com.example.xiangqi.games.other

import kotlin.math.abs
import kotlin.random.Random

/** 军棋各模式共用的子力基础价值。 */
private val JQ_BASE_VALUE = intArrayOf(
    0, 90, 70, 110, 160, 220, 300, 450, 700, 900, 190, 135, 0
)

private const val JQ_MATE = 1_000_000
private const val JQ_INF = 2_000_000
private const val JQ_TT_SIZE = 1 shl 15
private const val JQ_TT_MASK = JQ_TT_SIZE - 1

private class JqAbort : RuntimeException(null, null, false, false)

private fun jqPieceValueAt(code: Int, i: Int): Int {
    val t = abs(code)
    var v = JQ_BASE_VALUE[t]
    if (t == JunqiRules.FLAG || t == JunqiRules.MINE) return v
    val r = i / JunqiRules.COLS
    val adv = if (code > 0) JunqiRules.ROWS - 1 - r else r
    v += adv * when (t) {
        JunqiRules.ENGINEER -> 6
        JunqiRules.PLATOON, JunqiRules.COMPANY -> 3
        JunqiRules.BOMB -> 3
        else -> 4
    }
    if (JunqiRules.isCamp(i)) v += 18 + if (t >= JunqiRules.BRIGADE) 14 else 0
    if (JunqiRules.isHQ(i)) v -= 35
    return v
}

/** 采样后的具体盘面评估（暗棋：只有已知的敌军旗位置才作为进攻目标）。 */
private fun jqEvalConcrete(board: IntArray, side: Int, enemyFlagPos: Int): Int {
    val enemy = -side
    var score = 0
    var ownFlag = -1
    for (i in board.indices) {
        val code = board[i]
        if (code == 0) continue
        val s = JunqiRules.side(code)
        val t = abs(code)
        if (s == side) {
            if (t == JunqiRules.FLAG) ownFlag = i else score += jqPieceValueAt(code, i)
        } else if (s == enemy) {
            if (t != JunqiRules.FLAG) score -= jqPieceValueAt(code, i)
        }
    }
    if (enemyFlagPos >= 0 && enemyFlagPos < board.size &&
        JunqiRules.side(board[enemyFlagPos]) == enemy && abs(board[enemyFlagPos]) == JunqiRules.FLAG
    ) {
        val flagOpen = !JunqiRules.hasMine(board, enemy)
        for (i in board.indices) {
            val code = board[i]
            if (JunqiRules.side(code) != side) continue
            val t = abs(code)
            if (t == JunqiRules.FLAG || t == JunqiRules.MINE) continue
            val dist = abs(i / JunqiRules.COLS - enemyFlagPos / JunqiRules.COLS) +
                abs(i % JunqiRules.COLS - enemyFlagPos % JunqiRules.COLS)
            val w = if (flagOpen) 4 else 2
            score += (9 - dist).coerceAtLeast(0) * w
            if (flagOpen && dist == 1) score += 55
        }
    }
    if (ownFlag >= 0) {
        var guards = 0
        for (i in board.indices) {
            val code = board[i]
            if (JunqiRules.side(code) != side) continue
            val t = abs(code)
            if (t == JunqiRules.FLAG) continue
            val dist = abs(i / JunqiRules.COLS - ownFlag / JunqiRules.COLS) +
                abs(i % JunqiRules.COLS - ownFlag % JunqiRules.COLS)
            if (dist <= 2) guards++
        }
        score += guards * 6
        if (guards == 0) score -= 60
    }
    return score + 4
}

/** 翻棋评估只看已翻开棋子；暗子身份不参与（保持信息隔离）。 */
private fun jqEvalShown(board: IntArray, shown: BooleanArray, side: Int): Int {
    val enemy = -side
    var score = 0
    var enemyFlag = -1
    var ownFlag = -1
    for (i in board.indices) {
        if (!shown[i]) continue
        val code = board[i]
        if (code == 0) continue
        val s = JunqiRules.side(code)
        val t = abs(code)
        if (t == JunqiRules.FLAG) {
            if (s == side) ownFlag = i else enemyFlag = i
            continue
        }
        val v = jqPieceValueAt(code, i)
        if (s == side) score += v else score -= v
    }
    val enemyFlagOpen = enemyFlag >= 0 && !JunqiRules.hasMine(board, enemy)
    if (enemyFlag >= 0) {
        for (i in board.indices) {
            if (!shown[i]) continue
            val code = board[i]
            if (JunqiRules.side(code) != side) continue
            val t = abs(code)
            if (t == JunqiRules.FLAG || t == JunqiRules.MINE) continue
            val dist = abs(i / JunqiRules.COLS - enemyFlag / JunqiRules.COLS) +
                abs(i % JunqiRules.COLS - enemyFlag % JunqiRules.COLS)
            val w = if (enemyFlagOpen) 4 else 2
            score += (9 - dist).coerceAtLeast(0) * w
            if (enemyFlagOpen && dist == 1) score += 55
        }
    }
    if (ownFlag >= 0) {
        var guards = 0
        for (i in board.indices) {
            if (!shown[i]) continue
            val code = board[i]
            if (JunqiRules.side(code) != side) continue
            if (abs(code) == JunqiRules.FLAG) continue
            val dist = abs(i / JunqiRules.COLS - ownFlag / JunqiRules.COLS) +
                abs(i % JunqiRules.COLS - ownFlag % JunqiRules.COLS)
            if (dist <= 2) guards++
        }
        score += guards * 6
        if (guards == 0) score -= 50
    }
    return score + 4
}

private fun jqQuickMoveScore(board: IntArray, m: JunqiRules.Move): Int {
    val a = board[m.from]
    val d = board[m.to]
    if (a == 0) return -200_000
    val ra = abs(a)
    val rd = abs(d)
    var sc = 0
    if (d != 0) {
        if (rd == JunqiRules.FLAG) return 300_000
        val av = JQ_BASE_VALUE[ra]
        val dv = JQ_BASE_VALUE[rd]
        sc += when {
            ra == JunqiRules.BOMB || rd == JunqiRules.BOMB -> dv * 2 - av * 2
            rd == JunqiRules.MINE -> if (ra == JunqiRules.ENGINEER) dv * 4 - av / 16 else -av * 4
            ra > rd -> dv * 4 - av / 16
            ra < rd -> -av * 3
            else -> -20
        }
    }
    val s = JunqiRules.side(a)
    val r1 = m.from / JunqiRules.COLS
    val r2 = m.to / JunqiRules.COLS
    sc += if (s == 1) (r1 - r2) * 3 else (r2 - r1) * 3
    if (JunqiRules.isCamp(m.to)) sc += 18
    if (JunqiRules.isCamp(m.from)) sc -= 4
    return sc
}

private fun jqHashBoard(board: IntArray, turn: Int): Long {
    var h = -3750763034362895579L xor (turn.toLong() * -7046029254386353131L)
    for (v in board) {
        h = (h xor (v.toLong() + -7046029254386353131L)) * 1099511628211L
    }
    return h xor (h ushr 32)
}

private fun jqHashFlip(board: IntArray, shown: BooleanArray, turn: Int): Long {
    var h = -3750763034362895579L xor (turn.toLong() * -7046029254386353131L)
    for (i in board.indices) {
        h = (h xor (board[i].toLong() - 7046029254386353131L)) * 1099511628211L
        if (shown[i]) h = (h xor (0x517CC1B727220A95L + i.toLong())) * 1099511628211L
    }
    return h xor (h ushr 32)
}

private fun jqShownAfterMove(
    shown: BooleanArray, m: JunqiRules.Move, nb: IntArray, mover: Int
): BooleanArray {
    val ns = shown.copyOf()
    ns[m.from] = false
    val dest = nb[m.to]
    ns[m.to] = dest != 0 && (JunqiRules.side(dest) == mover || shown[m.to])
    return ns
}

/**
 * 暗棋 AI（不偷看未探明的对方棋子）：
 *  - 只从公共信息（己方棋子、已探明敌子、棋盘占点）维护每个未知敌子的可能兵种分布；
 *  - 用固定公共种子的“采样世界”把未知敌子补齐成若干合法假想局面；
 *  - 所有采样世界共用同一个带置换表、迭代加深、杀手/历史启发与吃子 Quiescence 的搜索器，
 *    在时间预算内逐层加深，未完成层丢弃，保留上一层完整/部分完成的期望最优结果。
 */
object JunqiHiddenAi {

    private fun buildPublic(board: IntArray, side: Int, enemyKnown: BooleanArray): IntArray {
        val enemy = -side
        val pub = board.copyOf()
        for (i in pub.indices) {
            val code = pub[i]
            if (JunqiRules.side(code) == enemy && !enemyKnown[i]) {
                pub[i] = enemy * JunqiRules.PLATOON
            }
        }
        return pub
    }

    private fun knownEnemyFlag(board: IntArray, side: Int, enemyKnown: BooleanArray): Int {
        val enemy = -side
        for (i in board.indices) {
            if (enemyKnown[i] && JunqiRules.side(board[i]) == enemy &&
                abs(board[i]) == JunqiRules.FLAG
            ) return i
        }
        return -1
    }

    private fun sampleWorlds(
        board: IntArray, side: Int, enemyKnown: BooleanArray, count: Int
    ): List<IntArray> {
        val enemy = -side
        val pub = buildPublic(board, side, enemyKnown)
        val unknown = ArrayList<Int>()
        val knownCounts = IntArray(13)
        for (i in board.indices) {
            val code = board[i]
            if (JunqiRules.side(code) == enemy && enemyKnown[i]) {
                val t = abs(code)
                if (t != JunqiRules.FLAG) knownCounts[t]++
            }
        }
        for (i in pub.indices) {
            if (JunqiRules.side(pub[i]) == enemy && !enemyKnown[i]) unknown.add(i)
        }
        val pool = IntArray(13)
        var total = 0
        for (t in 1..11) {
            pool[t] = (JunqiRules.FULL_COUNTS[t] - knownCounts[t]).coerceAtLeast(0)
            total += pool[t]
        }
        // 未探明军旗时，未知敌子中混着军旗；用一个随机分布的“排长代理”占位，
        // 避免军旗总是落在未知列表最后一个格子造成位置偏差（不读取任何真实暗子身份）。
        val knownFlagKnown = knownEnemyFlag(board, side, enemyKnown) >= 0
        if (!knownFlagKnown) {
            pool[JunqiRules.PLATOON]++
            total++
        }
        // 只依赖公共信息的种子：相同局面 + 相同已知掩码 => 相同采样，保证可复现且不偷看
        val seed = 31L * pub.contentHashCode() + 17L * enemyKnown.contentHashCode() + side
        val rng = Random(seed)
        val out = ArrayList<IntArray>(count)
        repeat(count) {
            val b = pub.copyOf()
            val rem = pool.copyOf()
            var left = total
            for (pos in unknown) {
                var t = JunqiRules.PLATOON
                if (left > 0) {
                    var r = rng.nextInt(left)
                    for (k in 1..11) {
                        if (rem[k] <= 0) continue
                        if (r < rem[k]) { t = k; break }
                        r -= rem[k]
                    }
                    rem[t]--
                    left--
                }
                b[pos] = enemy * t
            }
            out.add(b)
        }
        return out
    }

    private class HiddenSearch(val rootSide: Int, val deadline: Long, val enemyFlagPos: Int) {
        var nodes = 0
        private val ttKey = LongArray(JQ_TT_SIZE)
        private val ttScore = IntArray(JQ_TT_SIZE)
        private val ttDepth = ByteArray(JQ_TT_SIZE)
        private val ttFlag = ByteArray(JQ_TT_SIZE) // 0空 1精确 2下界 3上界
        private val ttMove = IntArray(JQ_TT_SIZE) { -1 }
        private val killers = IntArray(128) { -1 }
        private val history = IntArray(JunqiRules.N * JunqiRules.N)

        private fun tick() {
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() > deadline) throw JqAbort()
        }

        private fun evalTurn(board: IntArray, turn: Int): Int {
            val v = jqEvalConcrete(board, rootSide, enemyFlagPos)
            return if (turn == rootSide) v else -v
        }

        private fun orderMoves(
            board: IntArray, raw: List<JunqiRules.Move>, ttBest: Int, ply: Int, limit: Int
        ): List<JunqiRules.Move> {
            if (raw.size <= 1) return raw
            val k1 = killers[ply * 2]
            val k2 = killers[ply * 2 + 1]
            val n = JunqiRules.N
            val scored = ArrayList<Pair<JunqiRules.Move, Int>>(raw.size)
            for (m in raw) {
                val code = m.from * n + m.to
                var sc = jqQuickMoveScore(board, m)
                sc += when (code) {
                    ttBest -> 1_000_000
                    k1 -> 8_000
                    k2 -> 6_000
                    else -> 0
                }
                if (board[m.to] == 0) sc += (history[code] / 8).coerceAtMost(5_000)
                scored.add(m to sc)
            }
            scored.sortByDescending { it.second }
            return if (scored.size > limit) {
                scored.take(limit).map { it.first }
            } else scored.map { it.first }
        }

        private fun quiescence(
            board: IntArray, turn: Int, alphaIn: Int, betaIn: Int, ply: Int, qdepth: Int
        ): Int {
            tick()
            val stand = evalTurn(board, turn)
            if (qdepth <= 0) return stand
            val raw = JunqiRules.legalMoves(board, turn)
            if (raw.isEmpty()) {
                val hasAny = board.any { it != 0 }
                return if (hasAny) -JQ_MATE + ply else stand
            }
            val capsRaw = raw.filter { board[it.to] != 0 }
            if (capsRaw.isEmpty()) return stand
            if (stand >= betaIn) return stand
            val caps = if (capsRaw.size > 1) capsRaw.sortedByDescending { jqQuickMoveScore(board, it) } else capsRaw
            var alpha = alphaIn
            var beta = betaIn
            var best = stand
            if (best > alpha) alpha = best
            for (m in caps) {
                val nb = board.copyOf()
                val res = JunqiRules.applyMove(nb, m)
                if (res.illegal) continue
                val sc = if (res.capturedFlag) JQ_MATE - ply
                else -quiescence(nb, -turn, -beta, -alpha, ply + 1, qdepth - 1)
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }
            return best
        }

        fun negamax(
            board: IntArray, turn: Int, depth: Int, alphaIn: Int, betaIn: Int, ply: Int
        ): Int {
            tick()
            if (depth <= 0) return quiescence(board, turn, alphaIn, betaIn, ply, 4)
            val key = jqHashBoard(board, turn)
            val slot = ((key xor (key ushr 32)).toInt()) and JQ_TT_MASK
            var ttBest = -1
            if (ttFlag[slot].toInt() != 0 && ttKey[slot] == key) {
                ttBest = ttMove[slot]
                if (ttDepth[slot].toInt() >= depth) {
                    val ts = ttScore[slot]
                    when (ttFlag[slot].toInt()) {
                        1 -> return ts
                        2 -> if (ts >= betaIn) return ts
                        3 -> if (ts <= alphaIn) return ts
                    }
                }
            }
            val raw = JunqiRules.legalMoves(board, turn)
            if (raw.isEmpty()) return -JQ_MATE + ply
            val limit = when {
                depth >= 4 -> 10
                depth == 3 -> 12
                depth == 2 -> 14
                else -> 18
            }
            val moves = orderMoves(board, raw, ttBest, ply, limit)
            if (moves.isEmpty()) return -JQ_MATE + ply
            val origAlpha = alphaIn
            val origBeta = betaIn
            var alpha = alphaIn
            var beta = betaIn
            var best = -JQ_INF
            var bestCode = -1
            val n = JunqiRules.N
            for (m in moves) {
                val code = m.from * n + m.to
                val nb = board.copyOf()
                val res = JunqiRules.applyMove(nb, m)
                if (res.illegal) continue
                val sc = if (res.capturedFlag) JQ_MATE - ply
                else -negamax(nb, -turn, depth - 1, -beta, -alpha, ply + 1)
                if (sc > best) {
                    best = sc
                    bestCode = code
                }
                if (best > alpha) alpha = best
                if (alpha >= beta) {
                    if (board[m.to] == 0) {
                        killers[ply * 2 + 1] = killers[ply * 2]
                        killers[ply * 2] = code
                        history[code] = (history[code] + depth * depth * 12).coerceAtMost(30_000)
                    }
                    break
                }
            }
            if (best > -JQ_INF) {
                ttKey[slot] = key
                ttScore[slot] = best
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttFlag[slot] = when {
                    best <= origAlpha -> 3
                    best >= origBeta -> 2
                    else -> 1
                }.toByte()
                ttMove[slot] = bestCode
            }
            return best
        }
    }

    fun bestMove(
        board: IntArray,
        side: Int,
        enemyKnown: BooleanArray,
        timeMs: Long = 600L
    ): JunqiRules.Move? {
        val actualMoves = JunqiRules.legalMoves(board, side)
        if (actualMoves.isEmpty()) return null
        val budget = timeMs.coerceAtLeast(60L)
        val deadline = System.nanoTime() + budget * 1_000_000L
        val pub = buildPublic(board, side, enemyKnown)
        val flagPos = knownEnemyFlag(board, side, enemyKnown)
        val sampleCount = when {
            budget < 200L -> 2
            budget < 600L -> 4
            budget < 1400L -> 5
            else -> 6
        }
        val worlds = sampleWorlds(board, side, enemyKnown, sampleCount)
        val ordered = actualMoves.sortedByDescending { jqQuickMoveScore(pub, it) }
            .take(36).toMutableList()
        if (worlds.isEmpty() || ordered.isEmpty()) {
            return actualMoves.maxByOrNull { jqQuickMoveScore(pub, it) }
        }
        val maxAfter = when {
            budget < 200L -> 1
            budget < 600L -> 2
            budget < 1200L -> 3
            else -> 4
        }
        val searcher = HiddenSearch(side, deadline, flagPos)
        var best = ordered[0]
        var bestScore = Double.NEGATIVE_INFINITY
        try {
            for (d in 1..maxAfter) {
                var iterBest = best
                var iterScore = Double.NEGATIVE_INFINITY
                var completed = 0
                var aborted = false
                for (m in ordered) {
                    if (completed > 0 && System.nanoTime() > deadline) { aborted = true; break }
                    var sum = 0.0
                    var localAbort = false
                    for (w in worlds) {
                        val nb = w.copyOf()
                        val res = JunqiRules.applyMove(nb, m)
                        if (res.illegal) {
                            sum += -JQ_MATE.toDouble()
                            continue
                        }
                        val sc = if (res.capturedFlag) JQ_MATE.toDouble()
                        else try {
                            -searcher.negamax(nb, -side, d, -JQ_INF, JQ_INF, 1).toDouble()
                        } catch (_: JqAbort) {
                            localAbort = true
                            break
                        }
                        sum += sc
                    }
                    if (localAbort) { aborted = true; break }
                    val avg = sum / worlds.size
                    completed++
                    if (avg > iterScore) {
                        iterScore = avg
                        iterBest = m
                    }
                }
                if (completed > 0 && iterScore > bestScore) {
                    bestScore = iterScore
                    best = iterBest
                }
                val idx = ordered.indexOf(iterBest)
                if (idx > 0) {
                    ordered.removeAt(idx)
                    ordered.add(0, iterBest)
                }
                if (aborted) break
                if (bestScore >= JQ_MATE - 1000) break
            }
        } catch (_: JqAbort) {
            // 搜索器在深层超时：保留上一轮已完成结果
        }
        return best
    }
}

/**
 * 翻棋 AI（严格信息隔离：只读取已翻开棋子与占点，不读取任何暗子的真实身份）：
 *  - 用公共信息采样若干“暗子可能身份”局面；
 *  - 候选动作同时包含移动已翻开的己方明子与翻开一枚暗子，统一做期望搜索；
 *  - 各采样世界共用带置换表（局面键包含翻开状态）、迭代加深、杀手/历史与吃子 Quiescence 的搜索器；
 *  - 超时中断时保留上一层完整结果，所有着法均保证合法。
 */
object JunqiFlipAi {
    sealed class FlipAction {
        data class Flip(val pos: Int) : FlipAction()
        data class Move(val move: JunqiRules.Move) : FlipAction()
    }

    private fun buildPublic(board: IntArray, shown: BooleanArray): IntArray {
        val pub = board.copyOf()
        for (i in pub.indices) {
            if (pub[i] != 0 && !shown[i]) pub[i] = 99 // 中性占位，不泄露暗子的阵营与兵种
        }
        return pub
    }

    private fun sampleWorlds(
        board: IntArray, shown: BooleanArray, side: Int, count: Int
    ): List<IntArray> {
        val pub = buildPublic(board, shown)
        val unknown = ArrayList<Int>()
        val used = IntArray(24)
        for (i in board.indices) {
            val code = board[i]
            if (code == 0) continue
            if (shown[i]) {
                val t = abs(code).coerceIn(1, 12) - 1
                val idx = if (code > 0) t else 12 + t
                used[idx]++
            } else unknown.add(i)
        }
        val pool = IntArray(24)
        var total = 0
        for (t in 1..12) {
            pool[t - 1] = (JunqiRules.FULL_COUNTS[t] - used[t - 1]).coerceAtLeast(0)
            pool[12 + t - 1] = (JunqiRules.FULL_COUNTS[t] - used[12 + t - 1]).coerceAtLeast(0)
            total += pool[t - 1] + pool[12 + t - 1]
        }
        val seed = 41L * pub.contentHashCode() + 23L * shown.contentHashCode() + side
        val rng = Random(seed)
        val out = ArrayList<IntArray>(count)
        repeat(count) {
            val b = pub.copyOf()
            val rem = pool.copyOf()
            var left = total
            for (pos in unknown) {
                var code = -JunqiRules.PLATOON
                if (left > 0) {
                    var r = rng.nextInt(left)
                    var bucket = -1
                    for (k in 0 until 24) {
                        if (rem[k] <= 0) continue
                        if (r < rem[k]) { bucket = k; break }
                        r -= rem[k]
                    }
                    if (bucket >= 0) {
                        rem[bucket]--
                        left--
                        code = if (bucket < 12) bucket + 1 else -(bucket - 12 + 1)
                    }
                }
                b[pos] = code
            }
            out.add(b)
        }
        return out
    }

    private fun flipSpotScore(board: IntArray, shown: BooleanArray, pos: Int, side: Int): Int {
        val r = pos / JunqiRules.COLS
        val c = pos % JunqiRules.COLS
        var sc = if (JunqiRules.isCamp(pos)) 18 else 0
        sc += if (side == 1) r * 2 else (JunqiRules.ROWS - 1 - r) * 2
        if (JunqiRules.isHQ(pos)) sc -= 8
        for (nb in JunqiRules.roadNeighbors(r, c)) {
            if (nb !in board.indices) continue
            if (board[nb] == 0 || !shown[nb]) continue
            val code = board[nb]
            val v = JQ_BASE_VALUE[abs(code)]
            if (JunqiRules.side(code) == side) sc += v / 18
            else sc -= v / 12
        }
        // 附近还有暗子时可获得新信息，但也更接近未知冲突
        var hiddenNear = 0
        for (nb in JunqiRules.roadNeighbors(r, c)) {
            if (nb in board.indices && board[nb] != 0 && !shown[nb]) hiddenNear++
        }
        sc += hiddenNear
        return sc
    }

    private class FlipSearch(val rootSide: Int, val deadline: Long) {
        var nodes = 0
        private val ttKey = LongArray(JQ_TT_SIZE)
        private val ttScore = IntArray(JQ_TT_SIZE)
        private val ttDepth = ByteArray(JQ_TT_SIZE)
        private val ttFlag = ByteArray(JQ_TT_SIZE)
        private val ttMove = IntArray(JQ_TT_SIZE) { -1 }
        private val killers = IntArray(128) { -1 }
        private val history = IntArray(JunqiRules.N * JunqiRules.N)
        private val flipHistory = IntArray(JunqiRules.N)

        private fun tick() {
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() > deadline) throw JqAbort()
        }

        private fun evalTurn(board: IntArray, shown: BooleanArray, turn: Int): Int {
            val v = jqEvalShown(board, shown, rootSide)
            return if (turn == rootSide) v else -v
        }

        /** 编码：0..N-1 表示翻开该位置；N + from*N + to 表示移动/吃子。 */
        private fun buildActions(
            board: IntArray, shown: BooleanArray, turn: Int, depth: Int, ply: Int, ttBest: Int
        ): IntArray {
            val n = JunqiRules.N
            val rawMoves = JunqiRules.legalMoves(board, turn, shown, flipMode = true)
            val maxMoves = when {
                depth >= 3 -> 10
                depth == 2 -> 12
                else -> 18
            }
            val maxFlips = when {
                depth >= 3 -> 4
                depth == 2 -> 5
                else -> 8
            }
            val k1 = killers[ply * 2]
            val k2 = killers[ply * 2 + 1]
            val moveScored = ArrayList<Pair<Int, Int>>(rawMoves.size)
            for (m in rawMoves) {
                val mvCode = m.from * n + m.to
                val code = n + mvCode
                var sc = jqQuickMoveScore(board, m)
                sc += when (code) {
                    ttBest -> 1_000_000
                    k1 -> 8_000
                    k2 -> 6_000
                    else -> 0
                }
                if (board[m.to] == 0) sc += (history[mvCode] / 8).coerceAtMost(5_000)
                moveScored.add(code to sc)
            }
            val flipScored = ArrayList<Pair<Int, Int>>()
            for (pos in 0 until n) {
                if (board[pos] == 0 || shown[pos]) continue
                var sc = flipSpotScore(board, shown, pos, turn) * 12
                if (pos == ttBest) sc += 1_000_000
                if (pos == k1) sc += 6_000 else if (pos == k2) sc += 4_000
                sc += flipHistory[pos].coerceAtMost(4_000)
                flipScored.add(pos to sc)
            }
            moveScored.sortByDescending { it.second }
            flipScored.sortByDescending { it.second }
            val out = IntArray(minOf(maxMoves, moveScored.size) + minOf(maxFlips, flipScored.size))
            var k = 0
            for (i in 0 until minOf(maxMoves, moveScored.size)) out[k++] = moveScored[i].first
            for (i in 0 until minOf(maxFlips, flipScored.size)) out[k++] = flipScored[i].first
            return out
        }

        private fun quiescence(
            board: IntArray, shown: BooleanArray, turn: Int,
            alphaIn: Int, betaIn: Int, ply: Int, qdepth: Int
        ): Int {
            tick()
            val stand = evalTurn(board, shown, turn)
            if (qdepth <= 0) return stand
            val rawMoves = JunqiRules.legalMoves(board, turn, shown, flipMode = true)
            val hasHidden = (0 until JunqiRules.N).any { board[it] != 0 && !shown[it] }
            if (rawMoves.isEmpty() && !hasHidden) return -JQ_MATE + ply
            val capsRaw = rawMoves.filter { board[it.to] != 0 }
            if (capsRaw.isEmpty()) return stand
            if (stand >= betaIn) return stand
            val caps = if (capsRaw.size > 1)
                capsRaw.sortedByDescending { jqQuickMoveScore(board, it) } else capsRaw
            var alpha = alphaIn
            var beta = betaIn
            var best = stand
            if (best > alpha) alpha = best
            for (m in caps) {
                val nb = board.copyOf()
                val res = JunqiRules.applyMove(nb, m, minesMustBeCleared = true)
                if (res.illegal) continue
                val ns = jqShownAfterMove(shown, m, nb, turn)
                val sc = if (res.capturedFlag) JQ_MATE - ply
                else -quiescence(nb, ns, -turn, -beta, -alpha, ply + 1, qdepth - 1)
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }
            return best
        }

        fun negamax(
            board: IntArray, shown: BooleanArray, turn: Int, depth: Int,
            alphaIn: Int, betaIn: Int, ply: Int
        ): Int {
            tick()
            if (depth <= 0) return quiescence(board, shown, turn, alphaIn, betaIn, ply, 4)
            val key = jqHashFlip(board, shown, turn)
            val slot = ((key xor (key ushr 32)).toInt()) and JQ_TT_MASK
            var ttBest = -1
            if (ttFlag[slot].toInt() != 0 && ttKey[slot] == key) {
                ttBest = ttMove[slot]
                if (ttDepth[slot].toInt() >= depth) {
                    val ts = ttScore[slot]
                    when (ttFlag[slot].toInt()) {
                        1 -> return ts
                        2 -> if (ts >= betaIn) return ts
                        3 -> if (ts <= alphaIn) return ts
                    }
                }
            }
            val actions = buildActions(board, shown, turn, depth, ply, ttBest)
            if (actions.isEmpty()) return -JQ_MATE + ply
            val origAlpha = alphaIn
            val origBeta = betaIn
            var alpha = alphaIn
            var beta = betaIn
            var best = -JQ_INF
            var bestAction = -1
            val n = JunqiRules.N
            for (code in actions) {
                val sc: Int
                if (code < n) {
                    val pos = code
                    val ns = shown.copyOf()
                    ns[pos] = true
                    sc = -negamax(board, ns, -turn, depth - 1, -beta, -alpha, ply + 1)
                } else {
                    val mvCode = code - n
                    val m = JunqiRules.Move(mvCode / n, mvCode % n)
                    val nb = board.copyOf()
                    val res = JunqiRules.applyMove(nb, m, minesMustBeCleared = true)
                    if (res.illegal) continue
                    if (res.capturedFlag) {
                        sc = JQ_MATE - ply
                    } else {
                        val ns = jqShownAfterMove(shown, m, nb, turn)
                        sc = -negamax(nb, ns, -turn, depth - 1, -beta, -alpha, ply + 1)
                    }
                }
                if (sc > best) {
                    best = sc
                    bestAction = code
                }
                if (best > alpha) alpha = best
                if (alpha >= beta) {
                    if (code < n) {
                        flipHistory[code] = (flipHistory[code] + depth * depth * 10).coerceAtMost(20_000)
                    } else {
                        killers[ply * 2 + 1] = killers[ply * 2]
                        killers[ply * 2] = code
                        history[code - n] = (history[code - n] + depth * depth * 12).coerceAtMost(30_000)
                    }
                    break
                }
            }
            if (best > -JQ_INF) {
                ttKey[slot] = key
                ttScore[slot] = best
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttFlag[slot] = when {
                    best <= origAlpha -> 3
                    best >= origBeta -> 2
                    else -> 1
                }.toByte()
                ttMove[slot] = bestAction
            }
            return best
        }
    }

    fun bestAction(
        board: IntArray,
        shown: BooleanArray,
        side: Int,
        rng: Random = Random.Default,
        timeMs: Long = 500L
    ): FlipAction? {
        val hidden = ArrayList<Int>()
        for (i in 0 until JunqiRules.N) if (board[i] != 0 && !shown[i]) hidden.add(i)
        val actualMoves = JunqiRules.legalMoves(board, side, shown, flipMode = true)
        if (actualMoves.isEmpty() && hidden.isEmpty()) return null
        val budget = timeMs.coerceAtLeast(60L)
        val deadline = System.nanoTime() + budget * 1_000_000L
        val pub = buildPublic(board, shown)
        val sampleCount = when {
            budget < 200L -> 2
            budget < 600L -> 4
            budget < 1400L -> 5
            else -> 6
        }
        val worlds = sampleWorlds(board, shown, side, sampleCount)
        val maxAfter = when {
            budget < 200L -> 1
            budget < 600L -> 2
            budget < 1200L -> 3
            else -> 4
        }
        val n = JunqiRules.N

        val candidates = ArrayList<Int>()
        val orderedMoves = actualMoves.sortedByDescending { jqQuickMoveScore(pub, it) }.take(28)
        for (m in orderedMoves) candidates.add(n + m.from * n + m.to)
        val flipCandidates = hidden.sortedByDescending { flipSpotScore(pub, shown, it, side) }.take(18)
        for (pos in flipCandidates) candidates.add(pos)

        fun toAction(code: Int): FlipAction = if (code < n) {
            FlipAction.Flip(code)
        } else {
            val x = code - n
            FlipAction.Move(JunqiRules.Move(x / n, x % n))
        }
        if (candidates.isEmpty() || worlds.isEmpty()) {
            return when {
                hidden.isNotEmpty() -> FlipAction.Flip(
                    hidden.maxByOrNull { flipSpotScore(pub, shown, it, side) } ?: hidden[0]
                )
                actualMoves.isNotEmpty() -> FlipAction.Move(actualMoves[0])
                else -> null
            }
        }

        val searcher = FlipSearch(side, deadline)
        var best = candidates[0]
        var bestScore = Double.NEGATIVE_INFINITY
        try {
            for (d in 1..maxAfter) {
                var iterBest = best
                var iterScore = Double.NEGATIVE_INFINITY
                var completed = 0
                var aborted = false
                for (code in candidates) {
                    if (completed > 0 && System.nanoTime() > deadline) { aborted = true; break }
                    var sum = 0.0
                    var localAbort = false
                    for (w in worlds) {
                        if (code < n) {
                            val ns = shown.copyOf()
                            ns[code] = true
                            val sc = try {
                                -searcher.negamax(w, ns, -side, d, -JQ_INF, JQ_INF, 1).toDouble()
                            } catch (_: JqAbort) {
                                localAbort = true
                                break
                            }
                            sum += sc
                        } else {
                            val x = code - n
                            val m = JunqiRules.Move(x / n, x % n)
                            val nb = w.copyOf()
                            val res = JunqiRules.applyMove(nb, m, minesMustBeCleared = true)
                            if (res.illegal) {
                                sum += -JQ_MATE.toDouble()
                                continue
                            }
                            val sc = if (res.capturedFlag) JQ_MATE.toDouble()
                            else try {
                                val ns = jqShownAfterMove(shown, m, nb, side)
                                -searcher.negamax(nb, ns, -side, d, -JQ_INF, JQ_INF, 1).toDouble()
                            } catch (_: JqAbort) {
                                localAbort = true
                                break
                            }
                            sum += sc
                        }
                    }
                    if (localAbort) { aborted = true; break }
                    val avg = sum / worlds.size
                    completed++
                    if (avg > iterScore) {
                        iterScore = avg
                        iterBest = code
                    }
                }
                if (completed > 0 && iterScore > bestScore) {
                    bestScore = iterScore
                    best = iterBest
                }
                val idx = candidates.indexOf(iterBest)
                if (idx > 0) {
                    candidates.removeAt(idx)
                    candidates.add(0, iterBest)
                }
                if (aborted) break
                if (bestScore >= JQ_MATE - 1000) break
            }
        } catch (_: JqAbort) {
            // 超时则保留上一层完整结果
        }
        return toAction(best)
    }
}