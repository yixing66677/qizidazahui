package com.example.xiangqi.games.other

import java.util.Random

/**
 * 翻棋内置本地 AI v2。
 *
 * 普通模式不读取暗格里的真实棋子：只根据公开信息推导剩余暗子池，再用确定性采样种子填入暗格，
 * 生成若干“采样世界”（同一候选共用同一批世界，降低比较噪声，且不会偷看底牌）。
 * 上帝版则按当前 pool 的剩余棋子填入其他暗格来评估；翻子时按落点安全性与可吃性选子。
 *
 * 搜索：迭代加深 + Alpha-Beta + 叶节点吃子 Quiescence（不会漏掉连续吃子/白送子），
 * 评估：子力、位置、机动性、明子数、双方当前可吃目标与受威胁子力（带行动方节奏权重）。
 */
object BanqiAi {

    private val VALUES = intArrayOf(0, 45, 95, 110, 160, 110, 120, 220)
    private val DIRS = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
    private const val WIN = 1_000_000.0
    private const val INF = 1e30
    private const val GOLDEN = -7046029254386353131L
    private class Abort : RuntimeException(null, null, false, false)

    fun pieceValue(type: Int): Int = if (type in VALUES.indices) VALUES[type] else 0

    private class SearchContext(val nodeLimit: Int, val deadlineNs: Long) {
        var nodes = 0
        var checkTime = true
        fun tick() {
            nodes++
            if (checkTime) {
                if (nodes >= nodeLimit) throw Abort()
                if ((nodes and 127) == 0 && System.nanoTime() > deadlineNs) throw Abort()
            }
        }
        fun timeUp(): Boolean = checkTime && System.nanoTime() > deadlineNs
    }

    fun chooseMove(state0: BanqiState, seat: Int, level: Int): BanqiMove? {
        val base = BanqiRules.legalMoves(state0, seat)
        if (base.isEmpty()) return null
        val lv = level.coerceIn(0, 2)
        val seed = publicSeed(state0, seat, lv)

        // 首翻定色前只能翻子：优先选靠中间的位置
        if (state0.sideOf[seat] == 0) {
            val flips = base.filter { it.isFlip }
            if (flips.isEmpty()) return null
            val center = intArrayOf(17, 18, 13, 14, 9, 10, 5, 6, 21, 22, 25, 26, 0, 3, 28, 31)
            val hiddenSet = flips.map { it.from }.toSet()
            val cell = center.firstOrNull { it in hiddenSet } ?: flips[Random(seed).nextInt(flips.size)].from
            val code = if (state0.isGod) bestGodReveal(state0, seat) else 0
            if (state0.isGod && code == 0) return null
            return BanqiMove(from = cell, isFlip = true, revealCode = code)
        }

        // 上帝版：每个翻子候选单独决定翻什么（优先己方子，同时避开会被立即吃掉的位置）
        val prepared = base.mapNotNull { mv ->
            if (state0.isGod && mv.isFlip) {
                val code = godRevealForCell(state0, seat, mv.from)
                if (code == 0) null else mv.copy(revealCode = code)
            } else mv
        }
        if (prepared.isEmpty()) return null

        val candidateLimit = when (lv) { 0 -> 24; 1 -> 36; else -> 48 }
        var candidates = pickRootCandidates(state0, seat, prepared, candidateLimit)
        if (candidates.isEmpty()) return candidates0(prepared)

        val samples = when (lv) { 0 -> 1; 1 -> 2; else -> 3 }
        val baseWorlds = buildWorlds(state0, samples, -1, 0, seed)
        var worldSets: List<List<BanqiState>> = candidates.map { m ->
            if (state0.isGod && m.isFlip) buildWorlds(state0, samples, m.from, m.revealCode, seed)
            else baseWorlds
        }

        val maxDepth = when (lv) { 0 -> 0; 1 -> 6; else -> 10 }
        val nodeLimit = when (lv) { 0 -> 8_000; 1 -> 28_000; else -> 180_000 }
        val budgetMs = when (lv) { 0 -> 400L; 1 -> 1200L; else -> 2400L }
        val ctx = SearchContext(nodeLimit, System.nanoTime() + budgetMs * 1_000_000L)
        val keepRoot = when (lv) { 0 -> 24; 1 -> 20; else -> 28 }

        var bestMove = candidates[0]
        var bestScore = -INF
        ctx.checkTime = false
        try {
            for (depth in 0..maxDepth) {
                ctx.checkTime = depth > 0
                if (depth > 0 && (ctx.nodes >= nodeLimit || ctx.timeUp())) break
                val activeCount = candidates.size
                val iterScores = DoubleArray(activeCount)
                var iterBest = candidates[0]
                var iterScore = -INF
                var aborted = false
                for (ci in 0 until activeCount) {
                    if (depth > 0 && (ctx.nodes >= nodeLimit || ctx.timeUp())) { aborted = true; break }
                    val cand = candidates[ci]
                    val worlds = worldSets[ci]
                    var total = 0.0
                    var used = 0
                    for (world in worlds) {
                        val after = world.copy()
                        if (!BanqiRules.applyMove(after, cand, validate = false)) {
                            total += -WIN * 10
                            used++
                            continue
                        }
                        val value = if (after.winner != -1) {
                            terminalValue(after, seat)
                        } else {
                            alphaBeta(after, 1 - seat, depth, -INF, INF, seat, ctx)
                        }
                        total += value
                        used++
                    }
                    val avg = if (used > 0) total / used else -WIN * 10
                    iterScores[ci] = avg
                    if (avg > iterScore) { iterScore = avg; iterBest = cand }
                }
                if (aborted) break
                bestScore = iterScore
                bestMove = iterBest
                // 第 0 层全部候选静态/吃子评估完后，只保留有希望的候选继续加深，换取更深搜索
                if (depth == 0 && candidates.size > keepRoot) {
                    val idxs = candidates.indices.sortedByDescending { iterScores[it] }.take(keepRoot)
                    candidates = idxs.map { candidates[it] }
                    worldSets = idxs.map { worldSets[it] }
                }
                if (bestScore >= WIN / 2) break
            }
        } catch (_: Abort) {
            // 保留上一层完整迭代结果
        }
        val legal = base.any {
            it.isFlip == bestMove.isFlip && it.from == bestMove.from && it.to == bestMove.to &&
                (!state0.isGod || !bestMove.isFlip || state0.pool.contains(bestMove.revealCode))
        }
        return if (legal) bestMove else prepared[0]
    }

    private fun candidates0(prepared: List<BanqiMove>) = prepared.first()

    /** 只用公开信息生成种子，隐藏格里的真实身份发生变化不会改变采样结果。 */
    private fun publicSeed(state: BanqiState, seat: Int, lv: Int): Long {
        var h = GOLDEN
        fun mix(v: Long) {
            h = h xor (v + GOLDEN + (h shl 6) + (h ushr 2))
        }
        mix(state.turn.toLong()); mix(seat.toLong()); mix(lv.toLong())
        mix(state.quietPlies.toLong())
        mix((state.sideOf[0].toLong() shl 4) or state.sideOf[1].toLong())
        mix(if (state.isGod) 1L else 0L)
        var hiddenMask = 0L
        for (i in 0 until BanqiRules.CELLS) {
            if (state.hidden[i]) {
                hiddenMask = hiddenMask or (1L shl i)
            } else {
                mix(i * 1000003L + state.piece[i])
            }
        }
        mix(hiddenMask)
        mix(state.capturedRed.size.toLong() * 131L + state.capturedBlack.size.toLong())
        return h
    }

    private fun buildWorlds(
        state: BanqiState, samples: Int, fixedCell: Int, fixedCode: Int, seed: Long
    ): List<BanqiState> {
        val out = ArrayList<BanqiState>(samples)
        for (si in 0 until samples) {
            val rng = Random(seed + si * GOLDEN + 0x5A17L)
            out.add(sampleWorld(state, rng, fixedCell, fixedCode))
        }
        return out
    }

    /** 只生成吃子着法（用于叶节点 Quiescence 与威胁评估）。 */
    private fun captureMoves(state: BanqiState, seat: Int): List<BanqiMove> {
        if (state.winner != -1) return emptyList()
        val mySide = state.sideOf[seat]
        if (mySide == 0) return emptyList()
        val out = ArrayList<BanqiMove>(8)
        for (i in 0 until BanqiRules.CELLS) {
            if (state.hidden[i] || state.piece[i] <= 0) continue
            val myCode = state.piece[i]
            if (BanqiRules.side(myCode) != mySide) continue
            val r = BanqiRules.row(i)
            val c = BanqiRules.col(i)
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                val j = nr * BanqiRules.COLS + nc
                if (state.hidden[j]) continue
                val target = state.piece[j]
                if (target > 0 && BanqiRules.side(target) != mySide &&
                    BanqiRules.canCapture(myCode, target)
                ) out.add(BanqiMove(from = i, to = j))
            }
            if (BanqiRules.type(myCode) == BanqiRules.CANNON) {
                for (d in DIRS) {
                    var nr = r + d[0]
                    var nc = c + d[1]
                    var screenFound = false
                    while (nr in 0 until BanqiRules.ROWS && nc in 0 until BanqiRules.COLS) {
                        val j = nr * BanqiRules.COLS + nc
                        val occupied = state.hidden[j] || state.piece[j] != 0
                        if (occupied) {
                            if (!screenFound) {
                                screenFound = true
                            } else {
                                if (!state.hidden[j] && state.piece[j] != 0 &&
                                    BanqiRules.side(state.piece[j]) != mySide
                                ) out.add(BanqiMove(from = i, to = j))
                                break
                            }
                        }
                        nr += d[0]
                        nc += d[1]
                    }
                }
            }
        }
        return out
    }

    /** 叶节点吃子搜索：只延伸吃子，避免看漏连续交换或白送大子。 */
    private fun quiescence(
        state: BanqiState, turn: Int, alpha0: Double, beta0: Double,
        rootSeat: Int, ctx: SearchContext, qdepth: Int
    ): Double {
        ctx.tick()
        if (state.winner != -1) return terminalValue(state, rootSeat)
        val stand = evaluateWorld(state, rootSeat)
        if (qdepth <= 0) return stand
        val caps = captureMoves(state, turn)
            .sortedByDescending { pieceValue(BanqiRules.type(state.piece[it.to])) }
        if (caps.isEmpty()) return stand
        var alpha = alpha0
        var beta = beta0
        if (turn == rootSeat) {
            if (stand >= beta) return stand
            var best = stand
            if (best > alpha) alpha = best
            for (mv in caps) {
                val child = state.copy()
                if (!BanqiRules.applyMove(child, mv, validate = false)) continue
                val sc = quiescence(child, 1 - turn, alpha, beta, rootSeat, ctx, qdepth - 1)
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }
            return best
        } else {
            if (stand <= alpha) return stand
            var best = stand
            if (best < beta) beta = best
            for (mv in caps) {
                val child = state.copy()
                if (!BanqiRules.applyMove(child, mv, validate = false)) continue
                val sc = quiescence(child, 1 - turn, alpha, beta, rootSeat, ctx, qdepth - 1)
                if (sc < best) best = sc
                if (best < beta) beta = best
                if (alpha >= beta) break
            }
            return best
        }
    }

    private fun alphaBeta(
        state: BanqiState, turn: Int, depth: Int,
        alpha0: Double, beta0: Double, rootSeat: Int, ctx: SearchContext
    ): Double {
        ctx.tick()
        if (state.winner != -1) return terminalValue(state, rootSeat)
        if (depth <= 0) return quiescence(state, turn, alpha0, beta0, rootSeat, ctx, 4)
        val limit = when {
            depth >= 4 -> 10
            depth == 3 -> 11
            depth == 2 -> 13
            else -> 16
        }
        val moves = orderedMoves(state, turn, limit)
        if (moves.isEmpty()) return evaluateWorld(state, rootSeat)
        var alpha = alpha0
        var beta = beta0
        if (turn == rootSeat) {
            var best = -INF
            for (mv in moves) {
                val child = state.copy()
                if (!BanqiRules.applyMove(child, mv, validate = false)) continue
                val sc = alphaBeta(child, 1 - turn, depth - 1, alpha, beta, rootSeat, ctx)
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }
            return if (best <= -INF / 2) evaluateWorld(state, rootSeat) else best
        } else {
            var best = INF
            for (mv in moves) {
                val child = state.copy()
                if (!BanqiRules.applyMove(child, mv, validate = false)) continue
                val sc = alphaBeta(child, 1 - turn, depth - 1, alpha, beta, rootSeat, ctx)
                if (sc < best) best = sc
                if (best < beta) beta = best
                if (alpha >= beta) break
            }
            return if (best >= INF / 2) evaluateWorld(state, rootSeat) else best
        }
    }

    /** 相邻的已翻开敌子中是否有能直接吃 target 的（含将/兵克制；不含炮隔子）。 */
    private fun adjacentThreatened(state: BanqiState, cell: Int, targetCode: Int, bySide: Int): Boolean {
        val r = BanqiRules.row(cell)
        val c = BanqiRules.col(cell)
        for (d in DIRS) {
            val nr = r + d[0]
            val nc = c + d[1]
            if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
            val j = nr * BanqiRules.COLS + nc
            if (state.hidden[j] || state.piece[j] <= 0) continue
            val e = state.piece[j]
            if (BanqiRules.side(e) == bySide && BanqiRules.type(e) != BanqiRules.CANNON &&
                BanqiRules.canCapture(e, targetCode)
            ) return true
        }
        return false
    }

    private fun orderedMoves(state: BanqiState, turn: Int, limit: Int): List<BanqiMove> {
        val all = BanqiRules.legalMoves(state, turn)
        if (all.isEmpty()) return all
        if (all.size <= 2) return all
        val mySide = state.sideOf[turn]
        val oppSide = if (mySide == 0) 0 else 3 - mySide
        val scored = ArrayList<Pair<BanqiMove, Double>>(all.size)
        for (mv in all) {
            var sc: Double
            if (!mv.isFlip) {
                val from = state.piece[mv.from]
                val target = state.piece[mv.to]
                val fromVal = pieceValue(BanqiRules.type(from))
                sc = 3.0
                if (target > 0) {
                    val tgtVal = pieceValue(BanqiRules.type(target))
                    sc += tgtVal * 4.2 - fromVal * 0.15
                    if (oppSide != 0 && adjacentThreatened(state, mv.to, from, oppSide)) sc -= fromVal * 0.5
                } else {
                    if (oppSide != 0 && adjacentThreatened(state, mv.from, from, oppSide)) sc += fromVal * 0.45
                    if (oppSide != 0 && adjacentThreatened(state, mv.to, from, oppSide)) sc -= fromVal * 0.55
                }
                sc += positionBonus(mv.to) * 0.22 - positionBonus(mv.from) * 0.06
            } else {
                // 采样世界里的暗子已填入身份，可用于本世界内的走法排序
                val code = state.piece[mv.from]
                sc = 1.2 + positionBonus(mv.from) * 0.45
                if (code > 0) sc += pieceValue(BanqiRules.type(code)) * 0.25
                val r = BanqiRules.row(mv.from)
                val c = BanqiRules.col(mv.from)
                for (d in DIRS) {
                    val nr = r + d[0]
                    val nc = c + d[1]
                    if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                    val j = nr * BanqiRules.COLS + nc
                    if (!state.hidden[j] && state.piece[j] > 0 && BanqiRules.side(state.piece[j]) != mySide) {
                        sc += 0.8
                    }
                }
            }
            scored.add(mv to sc)
        }
        scored.sortByDescending { it.second }
        return scored.take(minOf(limit, scored.size)).map { it.first }
    }

    private fun pickRootCandidates(
        state: BanqiState, seat: Int, base: List<BanqiMove>, limit: Int
    ): List<BanqiMove> {
        if (base.size <= limit) return base
        val mySide = state.sideOf[seat]
        val scored = ArrayList<Pair<BanqiMove, Double>>(base.size)
        for (mv in base) {
            var sc: Double
            if (!mv.isFlip) {
                val from = state.piece[mv.from]
                val target = state.piece[mv.to]
                val fromVal = pieceValue(BanqiRules.type(from))
                sc = 4.0
                if (target > 0) {
                    sc += pieceValue(BanqiRules.type(target)) * 4.0 - fromVal * 0.35
                } else {
                    if (adjacentThreatened(state, mv.from, from, 3 - mySide)) sc += fromVal * 0.5
                }
                sc += positionBonus(mv.to) * 0.3
            } else {
                sc = 2.0 + positionBonus(mv.from) * 0.6
                if (state.isGod && mv.revealCode > 0) {
                    val t = BanqiRules.type(mv.revealCode)
                    val sd = BanqiRules.side(mv.revealCode)
                    if (sd == mySide) {
                        sc += pieceValue(t) * 1.1
                        if (adjacentThreatened(state, mv.from, mv.revealCode, 3 - mySide)) {
                            sc -= pieceValue(t) * 0.6
                        }
                    } else {
                        sc -= pieceValue(t) * 0.15
                    }
                }
                val r = BanqiRules.row(mv.from)
                val c = BanqiRules.col(mv.from)
                for (d in DIRS) {
                    val nr = r + d[0]
                    val nc = c + d[1]
                    if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                    val j = nr * BanqiRules.COLS + nc
                    if (!state.hidden[j] && state.piece[j] > 0 && BanqiRules.side(state.piece[j]) != mySide) {
                        sc += 1.0
                    }
                }
            }
            scored.add(mv to sc)
        }
        scored.sortByDescending { it.second }
        return scored.take(limit).map { it.first }
    }

    private fun positionBonus(cell: Int): Double {
        val r = BanqiRules.row(cell)
        val c = BanqiRules.col(cell)
        var b = 0.0
        if (c == 1 || c == 2) b += 2.0
        if (r in 3..4) b += 2.0 else if (r == 2 || r == 5) b += 0.7
        return b
    }

    /** 上帝版首翻（尚未定色）自选：沿用池顺序取最大子，翻出红方强子定色。 */
    private fun bestGodReveal(state: BanqiState, seat: Int): Int {
        if (state.pool.isEmpty()) return 0
        val mySide = state.sideOf[seat]
        if (mySide == 0) {
            return state.pool.maxByOrNull { pieceValue(BanqiRules.type(it)) }!!
        }
        val own = state.pool.filter { BanqiRules.side(it) == mySide }
        if (own.isNotEmpty()) return own.maxByOrNull { pieceValue(BanqiRules.type(it)) }!!
        return state.pool.minByOrNull { pieceValue(BanqiRules.type(it)) }!!
    }

    /**
     * 上帝版中给指定暗格选择翻开的棋子：
     * - 有己方子：优先翻价值高的己方子，但避开会被相邻明敌立即吃掉的落点；
     * - 没有己方子：翻对方最弱的子，优先给它一个会被己方下一步吃掉的位置。
     */
    private fun godRevealForCell(state: BanqiState, seat: Int, cell: Int): Int {
        val mySide = state.sideOf[seat]
        if (mySide == 0) return bestGodReveal(state, seat)
        if (state.pool.isEmpty()) return 0
        val own = state.pool.filter { BanqiRules.side(it) == mySide }
        if (own.isNotEmpty()) {
            return own.maxByOrNull { code ->
                val v = pieceValue(BanqiRules.type(code)).toDouble()
                var sc = v * 2.0 + positionBonus(cell) * 0.3
                if (adjacentThreatened(state, cell, code, 3 - mySide)) sc -= v * 0.85
                sc
            }!!
        }
        return state.pool.minByOrNull { code ->
            val v = pieceValue(BanqiRules.type(code)).toDouble()
            var sc = v * 2.0
            val r = BanqiRules.row(cell)
            val c = BanqiRules.col(cell)
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                val j = nr * BanqiRules.COLS + nc
                if (!state.hidden[j] && state.piece[j] > 0 &&
                    BanqiRules.side(state.piece[j]) == mySide &&
                    BanqiRules.canCapture(state.piece[j], code)
                ) {
                    sc -= v * 1.2
                    break
                }
            }
            sc
        }!!
    }

    /** 构造一个不偷看底牌的采样局面：把公开可推导的剩余池随机分配给暗格。 */
    private fun sampleWorld(state: BanqiState, rng: Random, fixedCell: Int, fixedCode: Int): BanqiState {
        val w = state.copy()
        w.isGod = false
        w.pool.clear()
        val pool = BanqiRules.unseenCodes(state).toMutableList()
        if (fixedCell in 0 until BanqiRules.CELLS && fixedCode > 0 && w.hidden[fixedCell]) {
            val idx = pool.indexOf(fixedCode)
            if (idx >= 0) pool.removeAt(idx)
            w.piece[fixedCell] = fixedCode
            pool.shuffle(rng)
            var k = 0
            for (i in 0 until BanqiRules.CELLS) {
                if (w.hidden[i] && i != fixedCell) {
                    w.piece[i] = if (k < pool.size) pool[k++] else 0
                }
            }
        } else {
            pool.shuffle(rng)
            var k = 0
            for (i in 0 until BanqiRules.CELLS) {
                if (w.hidden[i]) {
                    w.piece[i] = if (k < pool.size) pool[k++] else 0
                }
            }
        }
        return w
    }

    private fun terminalValue(state: BanqiState, seat: Int): Double {
        return when (state.winner) {
            seat -> WIN
            2 -> 0.0
            else -> -WIN
        }
    }

    /** 在采样局面（所有暗格已填入身份）上评估 seat 的分数。 */
    private fun evaluateWorld(state: BanqiState, seat: Int): Double {
        if (state.winner != -1) return terminalValue(state, seat)
        val mySide = state.sideOf[seat]
        if (mySide == 0) return 0.0

        var score = 0.0
        var myRevealed = 0
        var oppRevealed = 0
        for (i in 0 until BanqiRules.CELLS) {
            val code = state.piece[i]
            if (code <= 0) continue
            val sd = BanqiRules.side(code)
            val t = BanqiRules.type(code)
            var v = pieceValue(t).toDouble()
            if (!state.hidden[i]) {
                v += positionBonus(i) * 1.4
                if (sd == mySide) myRevealed++ else oppRevealed++
            }
            score += if (sd == mySide) v else -v
        }

        // 当前双方可吃目标（带行动方节奏权重）：能立刻吃到的更有价值，被对手威胁的更危险
        val myCaps = captureMoves(state, seat)
        val opCaps = captureMoves(state, 1 - seat)
        var myTargetMask = 0L
        for (m in myCaps) myTargetMask = myTargetMask or (1L shl m.to)
        var opTargetMask = 0L
        for (m in opCaps) opTargetMask = opTargetMask or (1L shl m.to)
        var myGain = 0.0
        var t = myTargetMask
        while (t != 0L) {
            val cell = java.lang.Long.numberOfTrailingZeros(t)
            t = t and (t - 1)
            myGain += pieceValue(BanqiRules.type(state.piece[cell]))
        }
        var oppGain = 0.0
        t = opTargetMask
        while (t != 0L) {
            val cell = java.lang.Long.numberOfTrailingZeros(t)
            t = t and (t - 1)
            oppGain += pieceValue(BanqiRules.type(state.piece[cell]))
        }
        val myTurn = state.turn == seat
        if (myTurn) {
            score += myGain * 0.34 - oppGain * 0.16
        } else {
            score += myGain * 0.16 - oppGain * 0.34
        }

        // 明子活动空间
        var myMob = 0
        var oppMob = 0
        for (i in 0 until BanqiRules.CELLS) {
            if (state.hidden[i] || state.piece[i] <= 0) continue
            val code = state.piece[i]
            val r = BanqiRules.row(i)
            val c = BanqiRules.col(i)
            var moves = 0
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                val j = nr * BanqiRules.COLS + nc
                if (!state.hidden[j] && state.piece[j] == 0) moves++
                else if (!state.hidden[j] && state.piece[j] > 0 &&
                    BanqiRules.side(state.piece[j]) != BanqiRules.side(code) &&
                    BanqiRules.canCapture(code, state.piece[j])
                ) moves++
            }
            if (BanqiRules.side(code) == mySide) myMob += moves else oppMob += moves
        }
        score += (myMob - oppMob) * 0.9
        if (myRevealed > oppRevealed) score += (myRevealed - oppRevealed) * 1.5
        return score
    }
}