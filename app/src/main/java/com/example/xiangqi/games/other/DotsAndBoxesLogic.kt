package com.example.xiangqi.games.other

import kotlin.random.Random

/** 点格棋 Dots and Boxes：5×5 个点、4×4 个格子；完成一格的边得 1 分并可继续走。 */
object DotsBoxesRules {
    const val DOTS = 5
    const val BOX = 4
    const val H_COUNT = 20 // 横边 r*4+c：连 (r,c)-(r,c+1)
    const val V_COUNT = 20 // 竖边 20+r*5+c：连 (r,c)-(r+1,c)
    const val EDGES = 40
    const val BOXES = 16

    fun hEdge(r: Int, c: Int) = r * 4 + c
    fun vEdge(r: Int, c: Int) = 20 + r * 5 + c

    /** 边的两个端点（点的坐标 (行,列) 各在 0..4）。 */
    fun edgeDots(edge: Int): IntArray = if (edge < H_COUNT) {
        val r = edge / 4; val c = edge % 4
        intArrayOf(r, c, r, c + 1)
    } else {
        val x = edge - H_COUNT; val r = x / 5; val c = x % 5
        intArrayOf(r, c, r + 1, c)
    }

    /** 一个格子的四条边：上、下、左、右。 */
    fun boxEdges(box: Int): IntArray {
        val r = box / 4; val c = box % 4
        return intArrayOf(hEdge(r, c), hEdge(r + 1, c), vEdge(r, c), vEdge(r, c + 1))
    }

    /** 与某条边相邻的格子编号（0~2 个）。 */
    fun adjacentBoxes(edge: Int): IntArray {
        if (edge < H_COUNT) {
            val r = edge / 4; val c = edge % 4
            return when {
                r == 0 -> intArrayOf(c)
                r == 4 -> intArrayOf(3 * 4 + c)
                else -> intArrayOf((r - 1) * 4 + c, r * 4 + c)
            }
        } else {
            val x = edge - H_COUNT; val r = x / 5; val c = x % 5
            return when {
                c == 0 -> intArrayOf(r * 4)
                c == 4 -> intArrayOf(r * 4 + 3)
                else -> intArrayOf(r * 4 + (c - 1), r * 4 + c)
            }
        }
    }

    private fun filledCount(edges: BooleanArray, box: Int): Int {
        val be = boxEdges(box)
        var n = 0
        for (e in be) if (edges[e]) n++
        return n
    }

    /** 在 edges 上补一条边，返回本次完成的格子数，并把归属写入 owners（1/2）；不修改原数组。 */
    fun applyEdge(edges: BooleanArray, owners: IntArray, edge: Int, side: Int): Int {
        edges[edge] = true
        var gained = 0
        for (b in adjacentBoxes(edge)) {
            if (owners[b] == 0 && filledCount(edges, b) == 4) {
                owners[b] = side
                gained++
            }
        }
        return gained
    }

    /** 如果现在把 edge 补上，会完成几个格（不改棋盘）。 */
    fun boxesGainedBy(edges: BooleanArray, owners: IntArray, edge: Int): Int {
        edges[edge] = true
        var n = 0
        for (b in adjacentBoxes(edge)) if (owners[b] == 0 && filledCount(edges, b) == 4) n++
        edges[edge] = false
        return n
    }

    fun countBoxes(owners: IntArray, side: Int): Int = owners.count { it == side }
    fun availableEdges(edges: BooleanArray): List<Int> = edges.indices.filter { !edges[it] }

    fun winner(owners: IntArray): Int {
        val a = countBoxes(owners, 1); val b = countBoxes(owners, 2)
        return if (a > b) 1 else if (b > a) 2 else 0
    }
}

object DotsBoxesAi {
    private class Abort : RuntimeException(null, null, false, false)
    private class EndgameAbort : RuntimeException(null, null, false, false)

    private val BOX_MASKS = LongArray(DotsBoxesRules.BOXES) { b ->
        var m = 0L
        for (e in DotsBoxesRules.boxEdges(b)) m = m or (1L shl e)
        m
    }
    private val ADJ = Array(DotsBoxesRules.EDGES) { DotsBoxesRules.adjacentBoxes(it) }
    private const val FULL_MASK = (1L shl DotsBoxesRules.EDGES) - 1L

    private class ChainOutcome(val mask: Long, val owners: IntArray, val gained: Int)

    private class SearchCtx(val deadlineNs: Long) {
        var nodes = 0
        fun tick() {
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() > deadlineNs) throw Abort()
        }
        fun timeUp(): Boolean = System.nanoTime() > deadlineNs
    }

    private fun toMask(edges: BooleanArray): Long {
        var m = 0L
        for (e in 0 until DotsBoxesRules.EDGES) if (edges[e]) m = m or (1L shl e)
        return m
    }

    private fun boxDiff(owners: IntArray, rootSide: Int): Int {
        val a = DotsBoxesRules.countBoxes(owners, rootSide)
        val b = DotsBoxesRules.countBoxes(owners, 3 - rootSide)
        return a - b
    }

    private fun gainedBy(mask: Long, owners: IntArray, e: Int): Int {
        if ((mask and (1L shl e)) != 0L) return 0
        val nm = mask or (1L shl e)
        var g = 0
        for (b in ADJ[e]) {
            if (owners[b] == 0 && (nm and BOX_MASKS[b]) == BOX_MASKS[b]) g++
        }
        return g
    }

    /** 判断落这条边是否不会给对手留下三边格。调用前提：当前没有立即补盒的边。 */
    private fun isSafe(mask: Long, owners: IntArray, e: Int): Boolean {
        if ((mask and (1L shl e)) != 0L) return false
        for (b in ADJ[e]) {
            if (owners[b] != 0) continue
            val cnt = java.lang.Long.bitCount(mask and BOX_MASKS[b])
            if (cnt == 2) return false // 落子后变成三边格，白送对手
        }
        return true
    }

    private fun safeEdges(mask: Long, owners: IntArray): IntArray {
        var arr = IntArray(8)
        var n = 0
        for (e in 0 until DotsBoxesRules.EDGES) {
            if ((mask and (1L shl e)) != 0L) continue
            if (gainedBy(mask, owners, e) > 0) continue
            if (!isSafe(mask, owners, e)) continue
            if (n == arr.size) arr = arr.copyOf(n * 2)
            arr[n++] = e
        }
        return arr.copyOf(n)
    }

    private fun createdDegree3(mask: Long, owners: IntArray, e: Int): Int {
        var c = 0
        for (b in ADJ[e]) {
            if (owners[b] != 0) continue
            val cnt = java.lang.Long.bitCount(mask and BOX_MASKS[b])
            if (cnt == 2) c++
        }
        return c
    }

    /** 从 firstEdge 开始吃盒，并贪心连续吃掉所有能立刻补完的盒；会复制 owners，不修改输入。 */
    private fun simulateChainFast(maskIn: Long, ownersIn: IntArray, side: Int, firstEdge: Int): ChainOutcome {
        val owners = ownersIn.copyOf()
        var mask = maskIn
        var total = 0
        var edge = firstEdge
        while (true) {
            val nm = mask or (1L shl edge)
            var g = 0
            for (b in ADJ[edge]) {
                if (owners[b] == 0 && (nm and BOX_MASKS[b]) == BOX_MASKS[b]) {
                    owners[b] = side
                    g++
                }
            }
            if (g <= 0) break
            mask = nm
            total += g
            var next = -1
            var bestGain = 0
            for (e in 0 until DotsBoxesRules.EDGES) {
                if ((mask and (1L shl e)) != 0L) continue
                val g2 = gainedBy(mask, owners, e)
                if (g2 > bestGain) {
                    bestGain = g2
                    next = e
                    if (g2 >= 2) break
                }
            }
            if (next < 0 || bestGain <= 0) break
            edge = next
        }
        return ChainOutcome(mask, owners, total)
    }

    private fun bestCaptureChain(mask: Long, owners: IntArray, side: Int): ChainOutcome? {
        var best: ChainOutcome? = null
        for (e in 0 until DotsBoxesRules.EDGES) {
            if ((mask and (1L shl e)) != 0L) continue
            if (gainedBy(mask, owners, e) <= 0) continue
            val oc = simulateChainFast(mask, owners, side, e)
            if (best == null || oc.gained > best.gained) best = oc
        }
        return best
    }

    // ---------- 残局精确求解：剩余边 ≤16 时用位掩码记忆化极小极大算出最优着法 ----------
    private fun endgameBestEdge(
        edgesIn: BooleanArray, side: Int, availCount: Int, level: Int, budgetMs: Long
    ): Int {
        val threshold = when (level) { 0 -> 10; 2 -> 16; else -> 13 }
        if (availCount > threshold) return -1
        val startMask = toMask(edgesIn)
        val memo = HashMap<Long, Int>(1 shl 15)
        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(80L) * 1_000_000L
        var nodes = 0
        val other = 3 - side
        fun solve(mask: Long, turn: Int): Int {
            nodes++
            if ((nodes and 1023) == 0 && System.nanoTime() > deadline) throw EndgameAbort()
            val key = mask or (turn.toLong() shl 40)
            memo[key]?.let { return it }
            if (mask == FULL_MASK) {
                memo[key] = 0
                return 0
            }
            var best = if (turn == side) -1000 else 1000
            for (e in 0 until DotsBoxesRules.EDGES) {
                if ((mask and (1L shl e)) != 0L) continue
                val nm = mask or (1L shl e)
                var g = 0
                for (b in ADJ[e]) {
                    if ((nm and BOX_MASKS[b]) == BOX_MASKS[b]) g++
                }
                val gain = if (turn == side) g else -g
                val sc = gain + solve(nm, if (g > 0) turn else 3 - turn)
                if (turn == side) { if (sc > best) best = sc } else { if (sc < best) best = sc }
            }
            memo[key] = best
            return best
        }
        return try {
            var bestEdge = -1
            var bestScore = Int.MIN_VALUE
            for (e in 0 until DotsBoxesRules.EDGES) {
                if ((startMask and (1L shl e)) != 0L) continue
                val nm = startMask or (1L shl e)
                var g = 0
                for (b in ADJ[e]) if ((nm and BOX_MASKS[b]) == BOX_MASKS[b]) g++
                val sc = g + solve(nm, if (g > 0) side else other)
                if (sc > bestScore) { bestScore = sc; bestEdge = e }
            }
            bestEdge
        } catch (_: EndgameAbort) {
            -1
        }
    }

    // ---------- 中局：安全边奇偶控制 + 连吃链 + 被迫送盒递归评估 ----------
    private fun safeLeaf(mask: Long, owners: IntArray, safeCount: Int, turn: Int, rootSide: Int): Int {
        var sc = boxDiff(owners, rootSide) * 100
        // 奇数条安全边时轮到的一方拿到最后一条安全边，把先送盒的苦差事丢给对手。
        val adv = if ((safeCount and 1) == 1) 320 else -320
        sc += if (turn == rootSide) adv else -adv
        return sc
    }

    private fun orderSafeEdges(mask: Long, owners: IntArray, safe: IntArray): IntArray {
        return safe.sortedByDescending { e ->
            val nm = mask or (1L shl e)
            val left = safeEdges(nm, owners).size
            // 走完这条安全边后把偶数条安全边留给对手更有利；创造的二边格作为次级参考。
            var sc = if ((left and 1) == 0) 1000 else 0
            sc += createdDegree2Count(nm, owners) * 2
            sc - e
        }.toIntArray()
    }

    private fun createdDegree2Count(mask: Long, owners: IntArray): Int {
        var c = 0
        for (b in 0 until DotsBoxesRules.BOXES) {
            if (owners[b] != 0) continue
            if (java.lang.Long.bitCount(mask and BOX_MASKS[b]) == 2) c++
        }
        return c
    }

    /** 无安全边时，当前方必须送盒：评估送哪条边、对手连吃后局面的净收益（rootSide 视角）。 */
    private fun valueMustOpen(
        mask: Long, owners: IntArray, turn: Int, rootSide: Int, depth: Int, ctx: SearchCtx
    ): Int {
        ctx.tick()
        val opp = 3 - turn
        var best = if (turn == rootSide) Int.MIN_VALUE else Int.MAX_VALUE
        val candidates = ArrayList<Int>(DotsBoxesRules.EDGES)
        val scored = ArrayList<Pair<Int, Int>>(DotsBoxesRules.EDGES)
        for (e in 0 until DotsBoxesRules.EDGES) {
            if ((mask and (1L shl e)) != 0L) continue
            // 无立即补盒边，落子不会得分，只会制造三边格；优先尝试送盒最少的选择。
            scored.add(e to createdDegree3(mask, owners, e))
        }
        scored.sortWith(compareBy<Pair<Int, Int>> { it.second }.thenBy { it.first })
        if (depth <= 1) {
            for ((e, _) in scored.take(8)) candidates.add(e)
        } else {
            for ((e, _) in scored) candidates.add(e)
        }
        for (e in candidates) {
            if (ctx.timeUp()) throw Abort()
            val nm = mask or (1L shl e)
            val chain = bestCaptureChain(nm, owners, opp)
            val afterMask = chain?.mask ?: nm
            val afterOwners = chain?.owners ?: owners
            val sc = if (depth <= 1) {
                boxDiff(afterOwners, rootSide) * 100
            } else {
                // 对手连吃后仍是对手行动；若其没有后续可吃边，递归处理下一段安全边/再送盒。
                valueState(afterMask, afterOwners, opp, rootSide, depth - 1, ctx)
            }
            if (turn == rootSide) { if (sc > best) best = sc } else { if (sc < best) best = sc }
        }
        if (best == Int.MIN_VALUE || best == Int.MAX_VALUE) return boxDiff(owners, rootSide) * 100
        return best
    }

    private fun valueState(
        mask: Long, owners: IntArray, turn: Int, rootSide: Int, depth: Int, ctx: SearchCtx
    ): Int {
        ctx.tick()
        if (mask == FULL_MASK) return boxDiff(owners, rootSide) * 100

        // 1. 有能立刻补盒的边：先算最优连吃链，吃完仍由当前方行动。
        val chain = bestCaptureChain(mask, owners, turn)
        if (chain != null && chain.gained > 0) {
            if (depth <= 0) return boxDiff(chain.owners, rootSide) * 100
            return valueState(chain.mask, chain.owners, turn, rootSide, depth - 1, ctx)
        }

        // 2. 有安全边：极小化极大选择安全边，叶节点用安全边奇偶性评估。
        val safe = safeEdges(mask, owners)
        if (safe.isNotEmpty()) {
            if (depth <= 0) return safeLeaf(mask, owners, safe.size, turn, rootSide)
            val ordered = orderSafeEdges(mask, owners, safe)
            val limit = if (depth >= 2) 6 else 5
            val take = minOf(limit, ordered.size)
            var best = if (turn == rootSide) Int.MIN_VALUE else Int.MAX_VALUE
            for (i in 0 until take) {
                val e = ordered[i]
                val nm = mask or (1L shl e)
                val sc = valueState(nm, owners, 3 - turn, rootSide, depth - 1, ctx)
                if (turn == rootSide) { if (sc > best) best = sc } else { if (sc < best) best = sc }
            }
            return if (best == Int.MIN_VALUE || best == Int.MAX_VALUE) boxDiff(owners, rootSide) * 100 else best
        }

        // 3. 既无安全边又无立即得分边：必须送盒，给对手开连吃链。
        return valueMustOpen(mask, owners, turn, rootSide, depth.coerceAtLeast(1), ctx)
    }

    private fun evalSacrificeAtRoot(
        mask: Long, owners: IntArray, rootSide: Int, edge: Int, depth: Int, ctx: SearchCtx
    ): Int {
        val opp = 3 - rootSide
        val nm = mask or (1L shl edge)
        val chain = bestCaptureChain(nm, owners, opp)
        val afterMask = chain?.mask ?: nm
        val afterOwners = chain?.owners ?: owners
        if (depth <= 1) return boxDiff(afterOwners, rootSide) * 100
        return valueState(afterMask, afterOwners, opp, rootSide, depth - 1, ctx)
    }

    fun bestEdge(
        edgesIn: BooleanArray, ownersIn: IntArray, side: Int, level: Int,
        budgetMs: Long = 500L, rng: Random = Random.Default
    ): Int {
        val avail = DotsBoxesRules.availableEdges(edgesIn)
        if (avail.isEmpty()) return -1
        val lv = level.coerceIn(0, 2)

        // 残局阶段：直接精确求解
        val exact = endgameBestEdge(edgesIn, side, avail.size, lv, budgetMs)
        if (exact >= 0) return exact

        val mask = toMask(edgesIn)
        val owners = ownersIn.copyOf()

        // 有可立即补盒的边：在能连吃的候选里挑吃最多的
        var bestImmediate = -1
        var bestImmediateGain = 0
        for (e in avail) {
            if (gainedBy(mask, owners, e) <= 0) continue
            val oc = simulateChainFast(mask, owners, side, e)
            if (oc.gained > bestImmediateGain) {
                bestImmediateGain = oc.gained
                bestImmediate = e
            }
        }
        if (bestImmediate >= 0) return bestImmediate

        val safe = safeEdges(mask, owners)
        if (safe.isNotEmpty()) {
            if (lv == 0) return safe[rng.nextInt(safe.size)]
            val ordered = orderSafeEdges(mask, owners, safe)
            val ctx = SearchCtx(System.nanoTime() + budgetMs.coerceIn(80L, 1500L) * 1_000_000L)
            val rootLimit = if (lv >= 2) 24 else 18
            val maxDepth = if (lv >= 2) 2 else 1
            var best = ordered[0]
            var bestScore = Int.MIN_VALUE
            try {
                for (e in ordered) {
                    if (ctx.timeUp()) break
                    // 安全边不会形成三边格/不会立即得分，owners 不变。
                    val nm = mask or (1L shl e)
                    val sc = valueState(nm, owners, 3 - side, side, maxDepth, ctx)
                    if (sc > bestScore) { bestScore = sc; best = e }
                }
            } catch (_: Abort) {
                // 保留已算完的最优安全边
            }
            return best
        }

        // 没有安全边：只能送盒，挑损失最小/后续最有利的边
        if (lv == 0) {
            var best = avail[0]
            var bestDiff = Int.MIN_VALUE
            for (e in avail) {
                val nm = mask or (1L shl e)
                val chain = bestCaptureChain(nm, owners, 3 - side)
                val diff = boxDiff(chain?.owners ?: owners, side)
                if (diff > bestDiff) { bestDiff = diff; best = e }
            }
            return best
        }
        val ctx = SearchCtx(System.nanoTime() + budgetMs.coerceIn(80L, 1500L) * 1_000_000L)
        val depth = if (lv >= 2) 2 else 1
        val scored = ArrayList<Pair<Int, Int>>(avail.size)
        for (e in avail) scored.add(e to createdDegree3(mask, owners, e))
        scored.sortWith(compareBy<Pair<Int, Int>> { it.second }.thenBy { it.first })
        var best = scored[0].first
        var bestScore = Int.MIN_VALUE
        try {
            for ((e, _) in scored) {
                if (ctx.timeUp()) break
                val sc = evalSacrificeAtRoot(mask, owners, side, e, depth, ctx)
                if (sc > bestScore) { bestScore = sc; best = e }
            }
        } catch (_: Abort) {
            // 保留已评估的最好牺牲边
        }
        return best
    }
}