package com.example.xiangqi.games.other

import kotlin.random.Random

/**
 * 昆虫棋 AI：
 * - 轻量局面复制/落子，搜索内部不维护重复局面历史表以提速
 * - 迭代加深 Negamax + Alpha-Beta + PVS + 杀手着法 + 置换表（存最佳着法）
 * - 搜索专用 positionKey 替代：order-independent 快速指纹
 * - 叶节点蜂后告急（4/5 邻格）有限延伸，避免搜索边界漏算一步围杀
 * - 评估强化蜂后包围、甲虫压后/压子、昆虫贴近/围攻蜂后、己方蜂后脱困
 */
object HiveAi {
    private const val INF = 1_000_000
    private const val MATE_CUTOFF = INF - 100
    private const val TT_SIZE = 1 shl 15
    private const val TT_MASK = TT_SIZE - 1
    private const val MAX_PLY = 48
    private const val MAX_EXT = 2

    private class OrderContext(
        val myQ: Hex?,
        val oppQ: Hex?,
        val mySur: Int,
        val oppSur: Int,
        val oppLastEmpty: Hex?
    )

    private class Searcher(private val deadline: Long, private val pvs: Boolean) {
        var aborted = false
        var nodes = 0
        private val ttKey = LongArray(TT_SIZE)
        private val ttDepth = ByteArray(TT_SIZE)
        private val ttScore = IntArray(TT_SIZE)
        private val ttFlag = ByteArray(TT_SIZE)
        private val ttMove = arrayOfNulls<HiveMove>(TT_SIZE)
        private val killer1 = arrayOfNulls<HiveMove>(MAX_PLY)
        private val killer2 = arrayOfNulls<HiveMove>(MAX_PLY)

        fun negamax(s: HiveState, depth: Int, alphaIn: Int, betaIn: Int, ply: Int = 0, extLeft: Int = MAX_EXT): Int {
            if (s.over) return when {
                s.winner == -1 -> 0
                s.winner == s.turn -> INF + depth
                else -> -INF - depth
            }
            if (depth <= 0) {
                val tension = queenTension(s)
                val extend = extLeft > 0 && (tension >= 5 || (tension >= 4 && extLeft >= 2))
                if (!extend) return evalFor(s, s.turn)
                return resolveLeafTension(s, alphaIn, betaIn, ply, extLeft)
            }
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() >= deadline) {
                aborted = true
                return 0
            }

            val key = HiveRules.searchKey(s)
            val slot = ((key xor (key ushr 32)).toInt()) and TT_MASK
            var ttBest: HiveMove? = null
            if (ttFlag[slot] != 0.toByte() && ttKey[slot] == key) {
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

            val raw = HiveRules.legalMoves(s)
            if (raw.isEmpty()) return -INF - depth
            val ctx = buildContext(s, s.turn)
            val moves = orderMoves(s, raw, ttBest, ply, ctx)
            var alpha = alphaIn
            var beta = betaIn
            val origAlpha = alpha
            val origBeta = beta
            var best = -INF - 100
            var bestMove: HiveMove? = null
            var first = true
            for (m in moves) {
                val n = copyFast(s)
                applyFast(n, m)
                val sc: Int
                if (!pvs || first) {
                    sc = -negamax(n, depth - 1, -beta, -alpha, ply + 1, extLeft)
                } else {
                    val probe = -negamax(n, depth - 1, -alpha - 1, -alpha, ply + 1, extLeft)
                    if (aborted) return 0
                    sc = if (probe > alpha && probe < beta) {
                        -negamax(n, depth - 1, -beta, -alpha, ply + 1, extLeft)
                    } else {
                        probe
                    }
                }
                if (aborted) return 0
                first = false
                if (sc > best) {
                    best = sc
                    bestMove = m
                }
                if (best > alpha) alpha = best
                if (alpha >= beta) {
                    if (bestMove != null && ply in 0 until MAX_PLY) {
                        val k1 = killer1[ply]
                        if (k1 != bestMove) {
                            killer2[ply] = k1
                            killer1[ply] = bestMove
                        }
                    }
                    break
                }
            }
            if (!aborted) {
                val flag = when {
                    best <= origAlpha -> 3
                    best >= origBeta -> 2
                    else -> 1
                }
                ttKey[slot] = key
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttScore[slot] = best
                ttFlag[slot] = flag.toByte()
                ttMove[slot] = bestMove
            }
            return best
        }

        /** 叶节点蜂后告急时的有限延伸：不读写置换表，最多延伸 MAX_EXT 层。 */
        private fun resolveLeafTension(s: HiveState, alphaIn: Int, betaIn: Int, ply: Int, extLeft: Int): Int {
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() >= deadline) {
                aborted = true
                return 0
            }
            val raw = HiveRules.legalMoves(s)
            if (raw.isEmpty()) return -INF - 1
            val ctx = buildContext(s, s.turn)
            val moves = orderMoves(s, raw, null, ply, ctx)
            var alpha = alphaIn
            var beta = betaIn
            var best = -INF - 100
            for (m in moves) {
                val n = copyFast(s)
                applyFast(n, m)
                val sc = -negamax(n, 0, -beta, -alpha, ply + 1, extLeft - 1)
                if (aborted) return 0
                if (sc > best) best = sc
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }
            return best
        }

        private fun orderMoves(s: HiveState, raw: List<HiveMove>, ttBest: HiveMove?, ply: Int, ctx: OrderContext): List<HiveMove> {
            if (raw.size <= 1) return raw
            val seat = s.turn
            val k1 = if (ply in 0 until MAX_PLY) killer1[ply] else null
            val k2 = if (ply in 0 until MAX_PLY) killer2[ply] else null
            val scores = IntArray(raw.size) { i ->
                val m = raw[i]
                var sc = quickOrder(s, m, seat, ctx)
                if (ttBest != null && m == ttBest) sc += 1_000_000
                else if (k1 != null && m == k1) sc += 50_000
                else if (k2 != null && m == k2) sc += 30_000
                sc
            }
            val idx = raw.indices.sortedByDescending { scores[it] }
            val out = ArrayList<HiveMove>(raw.size)
            for (i in idx) out.add(raw[i])
            return out
        }
    }

    /** 为当前行动方挑一步；没棋可走返回 null。level: 0入门 1中级 2高级。 */
    fun bestMove(state: HiveState, level: Int, rng: Random, budgetMs: Long = 800L): HiveMove? {
        if (state.over) return null
        val seat = state.turn
        val moves = HiveRules.legalMoves(state)
        if (moves.isEmpty()) return null
        if (moves.size == 1) return moves[0]

        // 1) 一步围死对方蜂后或让对手无子可走直接走；
        // 2) 排除自己送死、以及走完后对手一步就能围死我方蜂后的着法（搜索预算再短也不会立刻送杀）
        val nonSuicidal = ArrayList<HiveMove>()
        val safe = ArrayList<HiveMove>()
        for (m in moves) {
            val n = state.copy()
            HiveRules.makeMove(n, m)
            if (n.over) {
                if (n.winner == seat) return m
                continue
            }
            val oppMoves = HiveRules.legalMoves(n)
            if (oppMoves.isEmpty()) return m
            nonSuicidal.add(m)
            if (!opponentCanSurroundNext(n, oppMoves, seat)) safe.add(m)
        }
        val pool = when {
            safe.isNotEmpty() -> safe
            nonSuicidal.isNotEmpty() -> nonSuicidal
            else -> moves
        }

        if (level <= 0) {
            var best = pool[0]
            var bestSc = Int.MIN_VALUE
            for (m in pool) {
                val n = copyFast(state)
                applyFast(n, m)
                val sc = evalFor(n, seat) + rng.nextInt(31) - 15
                if (sc > bestSc) {
                    bestSc = sc
                    best = m
                }
            }
            return best
        }

        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(80L) * 1_000_000L
        val searcher = Searcher(deadline, level >= 2)
        val maxDepth = if (level >= 2) 6 else 3
        val ctx = buildContext(state, seat)
        val tmp = pool.toMutableList()
        // 中级档在排序前打乱同分/近分着法，增加开局与中局变化；高级档保持确定性
        if (level == 1) tmp.shuffle(rng)
        val scores = IntArray(tmp.size) { quickOrder(state, tmp[it], seat, ctx) }
        val orderIdx = tmp.indices.sortedByDescending { scores[it] }
        val ordered = ArrayList<HiveMove>(tmp.size)
        for (i in orderIdx) ordered.add(tmp[i])

        var best = ordered[0]
        for (depth in 1..maxDepth) {
            var localBest = ordered[0]
            var alphaBest = -INF - 1000
            var evaluated = 0
            var aborted = false
            for (m in ordered) {
                if (System.nanoTime() >= deadline) {
                    aborted = true
                    break
                }
                val n = copyFast(state)
                applyFast(n, m)
                val sc = -searcher.negamax(n, depth - 1, -INF - 1000, -alphaBest, 1, MAX_EXT)
                if (searcher.aborted) {
                    aborted = true
                    break
                }
                evaluated++
                if (sc > alphaBest) {
                    alphaBest = sc
                    localBest = m
                }
                if (alphaBest > MATE_CUTOFF) break
            }
            if (!aborted && evaluated > 0) {
                best = localBest
                val idx = ordered.indexOf(localBest)
                if (idx > 0) {
                    ordered.removeAt(idx)
                    ordered.add(0, localBest)
                }
            }
            if (aborted) break
            if (alphaBest > MATE_CUTOFF) break
            if (System.nanoTime() >= deadline) break
        }
        return best
    }

    /** 对手是否能用一步棋（已生成 oppMoves）立刻补上我方蜂后最后一个空邻格。 */
    private fun opponentCanSurroundNext(n: HiveState, oppMoves: List<HiveMove>, mySeat: Int): Boolean {
        val myQ = n.pos[HiveRules.queenId(mySeat)] ?: return false
        var occ = 0
        var empty: Hex? = null
        for (d in Hex.DIRS) {
            val c = myQ + d
            if (n.isOccupied(c)) occ++ else empty = c
        }
        if (occ != 5 || empty == null) return false
        for (om in oppMoves) {
            if (om.to != empty) continue
            if (!om.place) {
                val from = om.from ?: n.pos[om.pieceId] ?: continue
                // 从蜂后单子邻格挪到另一个邻格，占用数仍是 5，不会围死；
                // 若邻格是叠子，移走顶层后底层仍占着该格，补空位仍会围死
                if (Hex.dist(from, myQ) == 1) {
                    val st = n.cellAt(from)
                    if (st == null || st.size <= 1) continue
                }
            }
            return true
        }
        return false
    }

    private fun surroundCount(s: HiveState, p: Hex): Int {
        var n = 0
        for (d in Hex.DIRS) if (s.isOccupied(p + d)) n++
        return n
    }

    /** 双方蜂后当前最高被围邻格数，用于决定叶节点是否延伸。 */
    private fun queenTension(s: HiveState): Int {
        var max = 0
        val q0 = s.pos[HiveRules.queenId(0)]
        if (q0 != null) {
            val c = surroundCount(s, q0)
            if (c > max) max = c
        }
        val q1 = s.pos[HiveRules.queenId(1)]
        if (q1 != null) {
            val c = surroundCount(s, q1)
            if (c > max) max = c
        }
        return max
    }

    private fun surroundValue(n: Int, own: Boolean): Int = if (own) when (n) {
        0 -> 0
        1 -> 5
        2 -> 13
        3 -> 34
        4 -> 150
        5 -> 2600
        else -> 80000
    } else when (n) {
        0 -> 0
        1 -> 4
        2 -> 11
        3 -> 30
        4 -> 135
        5 -> 2350
        else -> 80000
    }

    private fun buildContext(s: HiveState, seat: Int): OrderContext {
        val opp = 1 - seat
        val myQ = s.pos[HiveRules.queenId(seat)]
        val oppQ = s.pos[HiveRules.queenId(opp)]
        val mySur = if (myQ != null) surroundCount(s, myQ) else 0
        val oppSur = if (oppQ != null) surroundCount(s, oppQ) else 0
        var oppLastEmpty: Hex? = null
        if (oppQ != null && oppSur == 5) {
            for (d in Hex.DIRS) {
                val c = oppQ + d
                if (!s.isOccupied(c)) {
                    oppLastEmpty = c
                    break
                }
            }
        }
        return OrderContext(myQ, oppQ, mySur, oppSur, oppLastEmpty)
    }

    private fun quickOrder(s: HiveState, m: HiveMove, seat: Int, ctx: OrderContext): Int {
        val type = HiveRules.typeOf(m.pieceId)
        var sc = 0
        if (m.place) {
            sc += 10
            if (m.pieceId == HiveRules.queenId(seat)) {
                sc += if (s.placedCount[seat] >= 2) 100 else -30
            } else if (!HiveRules.queenOnBoard(s, seat) && s.placedCount[seat] >= 2) {
                sc -= 90
            }
            if (ctx.oppQ != null) {
                val d = Hex.dist(m.to, ctx.oppQ)
                sc += (6 - d) * 6
                if (d == 1) {
                    sc += 40
                    if (ctx.oppSur >= 4) sc += 50
                }
            }
            if (ctx.myQ != null && Hex.dist(m.to, ctx.myQ) == 1) {
                sc -= if (ctx.mySur >= 4) 400 else 50
            }
        } else {
            sc += 6
            when (type) {
                HiveRules.Q -> sc += if (ctx.mySur >= 4) 120 else -25
                HiveRules.A -> sc += 8
                HiveRules.B -> sc += 5
                HiveRules.S -> sc += 4
                else -> sc += 3
            }
            val from = m.from ?: s.pos[m.pieceId]
            val oq = ctx.oppQ
            if (oq != null) {
                val d = Hex.dist(m.to, oq)
                if (d == 1) {
                    sc += 55
                    if (ctx.oppSur >= 4) sc += 40
                }
                if (m.to == oq && type == HiveRules.B) sc += 600
                if (from != null && Hex.dist(from, oq) <= 1 && d > 1) {
                    sc -= if (type == HiveRules.B && from == oq) 450 else 25
                }
                val lastEmpty = ctx.oppLastEmpty
                if (lastEmpty != null && m.to == lastEmpty) {
                    val freesNeighbor = from != null && Hex.dist(from, oq) == 1 &&
                        (s.cellAt(from)?.size ?: 0) <= 1
                    if (!freesNeighbor) sc += 30000
                }
            }
            if (ctx.myQ != null) {
                val fromAdjMy = from != null && Hex.dist(from, ctx.myQ) == 1
                val toD = Hex.dist(m.to, ctx.myQ)
                if (fromAdjMy && toD > 1) sc += if (ctx.mySur >= 5) 500 else 55
                if (toD == 1 && type != HiveRules.Q) {
                    sc -= if (ctx.mySur >= 5) 50000 else 60
                }
            }
        }
        return sc
    }

    fun evalFor(s: HiveState, seat: Int): Int {
        if (s.over) return when {
            s.winner == -1 -> 0
            s.winner == seat -> INF
            else -> -INF
        }
        val opp = 1 - seat
        var score = 0
        val myQ = s.pos[HiveRules.queenId(seat)]
        val opQ = s.pos[HiveRules.queenId(opp)]

        if (myQ != null) {
            score -= surroundValue(surroundCount(s, myQ), true)
        } else {
            score -= s.placedCount[seat] * 7
        }
        if (opQ != null) {
            score += surroundValue(surroundCount(s, opQ), false)
            for (id in seat * HiveRules.PER_PLAYER until (seat + 1) * HiveRules.PER_PLAYER) {
                val p = s.pos[id] ?: continue
                val dist = Hex.dist(p, opQ)
                score += when (HiveRules.typeOf(id)) {
                    HiveRules.B -> when (dist) { 1 -> 13; 2 -> 3; else -> 0 }
                    HiveRules.A -> when (dist) { 1 -> 11; 2 -> 7; 3 -> 2; else -> 0 }
                    HiveRules.S -> when (dist) { 1 -> 6; 2 -> 2; else -> 0 }
                    HiveRules.G -> if (dist == 1) 5 else if (dist == 2) 1 else 0
                    else -> if (dist == 1) 2 else 0
                }
            }
        } else {
            score += s.placedCount[opp] * 7
        }

        // 对方棋子贴身威胁我方蜂后（包围计数之外再按兵种加权）
        if (myQ != null) {
            for (id in opp * HiveRules.PER_PLAYER until (opp + 1) * HiveRules.PER_PLAYER) {
                val p = s.pos[id] ?: continue
                val dist = Hex.dist(p, myQ)
                score -= when (HiveRules.typeOf(id)) {
                    HiveRules.B -> if (dist == 1) 10 else if (dist == 2) 3 else 0
                    HiveRules.A -> if (dist <= 2) 6 else 0
                    HiveRules.S -> if (dist == 1) 4 else 0
                    HiveRules.G -> if (dist == 1) 3 else 0
                    else -> if (dist == 1) 1 else 0
                }
            }
        }

        // 甲虫压住蜂后：蜂后被钉死不能移动且持续少一个邻格，价值极高
        if (opQ != null) {
            val top = s.topAt(opQ)
            if (top != null && HiveRules.ownerOf(top) == seat && HiveRules.typeOf(top) == HiveRules.B) score += 1050
        }
        if (myQ != null) {
            val top = s.topAt(myQ)
            if (top != null && HiveRules.ownerOf(top) == opp && HiveRules.typeOf(top) == HiveRules.B) score -= 1150
        }

        // 被敌方叠子压住的非蜂后棋子失去机动性：按兵种价值给压制方奖励/被压方惩罚
        for (stack in s.cells.values) {
            if (stack.size < 2) continue
            val top = stack[stack.size - 1]
            val under = stack[stack.size - 2]
            val topOwner = HiveRules.ownerOf(top)
            val underOwner = HiveRules.ownerOf(under)
            if (topOwner == underOwner) continue
            val underType = HiveRules.typeOf(under)
            if (underType == HiveRules.Q) continue
            val v = when (underType) {
                HiveRules.A -> 36
                HiveRules.B -> 30
                HiveRules.S -> 24
                HiveRules.G -> 18
                else -> 0
            }
            if (topOwner == seat) score += v else score -= v
        }

        score += (s.placedCount[seat] - s.placedCount[opp]) * 3
        // 先手行动权微弱加分，保持双方评估零和对称
        score += if (s.turn == seat) 4 else -4
        return score
    }

    /** 搜索专用轻量复制：不复制重复局面历史表，避免 makeMove 内的排序哈希开销。 */
    private fun copyFast(s: HiveState): HiveState {
        val n = HiveState()
        for ((k, v) in s.cells) n.cells[k] = ArrayList(v)
        for (i in 0 until 22) n.pos[i] = s.pos[i]
        n.turn = s.turn
        n.over = s.over
        n.winner = s.winner
        n.placedCount[0] = s.placedCount[0]
        n.placedCount[1] = s.placedCount[1]
        return n
    }

    /** 搜索专用落子：保留围死蜂后胜负判定，不做重复局面记录。 */
    private fun applyFast(s: HiveState, m: HiveMove) {
        if (s.over) return
        val seat = s.turn
        if (m.place) {
            if (s.pos[m.pieceId] != null) return
            val k = Hex.key(m.to.q, m.to.r)
            s.cells.getOrPut(k) { ArrayList() }.add(m.pieceId)
            s.pos[m.pieceId] = m.to
            s.placedCount[seat]++
        } else {
            val from = m.from ?: s.pos[m.pieceId] ?: return
            val fk = Hex.key(from.q, from.r)
            val fs = s.cells[fk] ?: return
            if (fs.isEmpty() || fs.last() != m.pieceId) return
            fs.removeAt(fs.size - 1)
            if (fs.isEmpty()) s.cells.remove(fk)
            val tk = Hex.key(m.to.q, m.to.r)
            s.cells.getOrPut(tk) { ArrayList() }.add(m.pieceId)
            s.pos[m.pieceId] = m.to
        }
        val opp = 1 - seat
        val oppQ = HiveRules.queenId(opp)
        val myQ = HiveRules.queenId(seat)
        if (s.pos[oppQ] != null && HiveRules.isQueenSurrounded(s, opp)) {
            s.over = true
            s.winner = seat
        } else if (s.pos[myQ] != null && HiveRules.isQueenSurrounded(s, seat)) {
            s.over = true
            s.winner = opp
        }
        s.turn = opp
    }
}