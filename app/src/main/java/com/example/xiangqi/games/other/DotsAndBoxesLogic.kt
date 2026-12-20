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
    private class EndgameAbort : RuntimeException(null, null, false, false)

    private fun cloneEdges(e: BooleanArray) = e.copyOf()
    private fun cloneOwners(o: IntArray) = o.copyOf()

    /** 贪心连吃：先落 firstEdge，只要还能补盒就继续吃，返回总共吃到的盒数（会修改传入的副本）。 */
    private fun simulateChain(edges: BooleanArray, owners: IntArray, side: Int, firstEdge: Int): Int {
        var gained = DotsBoxesRules.applyEdge(edges, owners, firstEdge, side)
        while (true) {
            var next = -1; var bestGain = 0
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (edges[e]) continue
                val g = DotsBoxesRules.boxesGainedBy(edges, owners, e)
                if (g > bestGain) { bestGain = g; next = e; if (g >= 2) break }
            }
            if (next < 0 || bestGain <= 0) break
            gained += DotsBoxesRules.applyEdge(edges, owners, next, side)
        }
        return gained
    }

    /** 某方在当前局面下能通过“立即补盒 + 连吃”拿到的最大盒数（只读，不修改原数组）。 */
    private fun bestChain(edges: BooleanArray, owners: IntArray, side: Int): Int {
        var best = 0
        for (e in 0 until DotsBoxesRules.EDGES) {
            if (edges[e]) continue
            if (DotsBoxesRules.boxesGainedBy(edges, owners, e) <= 0) continue
            val ec = cloneEdges(edges); val oc = cloneOwners(owners)
            val g = simulateChain(ec, oc, side, e)
            if (g > best) best = g
        }
        return best
    }

    /** 统计当前还剩多少条“安全边”（补上后不会白送对手一个 3 边格）。 */
    private fun safeEdgeCount(edges: BooleanArray, owners: IntArray): Int {
        var cnt = 0
        for (e in 0 until DotsBoxesRules.EDGES) {
            if (edges[e]) continue
            if (isSafe(edges, owners, e)) cnt++
        }
        return cnt
    }

    private fun isSafe(edges: BooleanArray, owners: IntArray, e: Int): Boolean {
        edges[e] = true
        var safe = true
        for (b in DotsBoxesRules.adjacentBoxes(e)) {
            if (owners[b] != 0) continue
            val be = DotsBoxesRules.boxEdges(b)
            var filled = 0; for (x in be) if (edges[x]) filled++
            if (filled == 3) { safe = false; break }
        }
        edges[e] = false
        return safe
    }

    private fun boxDiff(owners: IntArray, rootSide: Int): Int {
        val a = DotsBoxesRules.countBoxes(owners, rootSide)
        val b = DotsBoxesRules.countBoxes(owners, 3 - rootSide)
        return a - b
    }

    /**
     * 从当前局面出发、轮到 turn 走的后续净收益（rootSide 视角的盒数差）。
     * plies 表示还要向后看几轮“对方/己方连吃链”。
     */
    private fun lineValue(edges: BooleanArray, owners: IntArray, turn: Int, rootSide: Int, plies: Int): Int {
        if (DotsBoxesRules.availableEdges(edges).isEmpty()) return boxDiff(owners, rootSide)
        if (plies <= 0) return boxDiff(owners, rootSide)
        // 找 turn 的最佳连吃链（若没有立即补盒的边，则视为轮到对方，连吃收益 0）
        var bestGain = 0; var bestE = -1; var bestEdges: BooleanArray? = null; var bestOwners: IntArray? = null
        for (e in 0 until DotsBoxesRules.EDGES) {
            if (edges[e]) continue
            if (DotsBoxesRules.boxesGainedBy(edges, owners, e) <= 0) continue
            val ec = cloneEdges(edges); val oc = cloneOwners(owners)
            val g = simulateChain(ec, oc, turn, e)
            if (g > bestGain) { bestGain = g; bestE = e; bestEdges = ec; bestOwners = oc }
        }
        if (bestE < 0) return boxDiff(owners, rootSide)
        return lineValue(bestEdges!!, bestOwners!!, 3 - turn, rootSide, plies - 1)
    }

    // ---------- 残局精确求解：剩余边 ≤15 时用记忆化极小化极大算出最优着法 ----------
    private fun completedBy(edges: BooleanArray, e: Int): Int {
        var g = 0
        for (b in DotsBoxesRules.adjacentBoxes(e)) {
            var full = true
            for (x in DotsBoxesRules.boxEdges(b)) if (!edges[x]) { full = false; break }
            if (full) g++
        }
        return g
    }

    private fun endgameBestEdge(
        edgesIn: BooleanArray, side: Int, availCount: Int, level: Int, budgetMs: Long
    ): Int {
        val threshold = when (level) { 0 -> 10; 2 -> 15; else -> 13 }
        if (availCount > threshold) return -1
        val edges = edgesIn.copyOf()
        val memo = HashMap<Long, Int>(1 shl 15)
        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(60L) * 1_000_000L
        var nodes = 0
        fun maskOf(): Long {
            var m = 0L
            for (e in 0 until DotsBoxesRules.EDGES) if (edges[e]) m = m or (1L shl e)
            return m
        }
        fun solve(turn: Int): Int {
            nodes++
            if ((nodes and 1023) == 0 && System.nanoTime() > deadline) throw EndgameAbort()
            val key = maskOf() or (turn.toLong() shl 40)
            memo[key]?.let { return it }
            var any = false
            var best = if (turn == side) -1000 else 1000
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (edges[e]) continue
                any = true
                edges[e] = true
                val g = completedBy(edges, e)
                val gain = if (turn == side) g else -g
                val sc = gain + (if (g > 0) solve(turn) else solve(3 - turn))
                edges[e] = false
                if (turn == side) { if (sc > best) best = sc } else { if (sc < best) best = sc }
            }
            if (!any) best = 0
            memo[key] = best
            return best
        }
        return try {
            var bestEdge = -1; var bestScore = Int.MIN_VALUE
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (edges[e]) continue
                edges[e] = true
                val g = completedBy(edges, e)
                val sc = g + (if (g > 0) solve(side) else solve(3 - side))
                edges[e] = false
                if (sc > bestScore) { bestScore = sc; bestEdge = e }
            }
            bestEdge
        } catch (_: EndgameAbort) {
            -1
        }
    }

    // ---------- 中局安全边：用安全边奇偶性 + 浅层博弈挑选控制权 ----------
    private fun safeEdgeList(edges: BooleanArray, owners: IntArray, limit: Int = Int.MAX_VALUE): IntArray {
        var arr = IntArray(8)
        var n = 0
        for (e in 0 until DotsBoxesRules.EDGES) {
            if (edges[e]) continue
            if (!isSafe(edges, owners, e)) continue
            if (n == arr.size) arr = arr.copyOf(n * 2)
            arr[n++] = e
            if (n >= limit) break
        }
        return arr.copyOf(n)
    }

    /** 叶子评估：轮到 turn 走、还剩 safeCount 条安全边时，turn 是否掌握“最后一条安全边”的控制权。 */
    private fun safeLeaf(safeCount: Int, turn: Int, rootSide: Int): Int {
        // 只剩两条安全边时，最后一条会把控制权交给对方；数量为奇数对当前走子方有利，0 条则被迫先送盒
        val adv = if ((safeCount and 1) == 1) 800 else -800
        return if (turn == rootSide) adv else -adv
    }

    private fun safeLookahead(edges: BooleanArray, owners: IntArray, turn: Int, rootSide: Int, depth: Int): Int {
        val safe = safeEdgeList(edges, owners)
        if (safe.isEmpty()) return if (turn == rootSide) -900 else 900
        if (depth <= 0) return safeLeaf(safe.size, turn, rootSide)
        var best = if (turn == rootSide) Int.MIN_VALUE else Int.MAX_VALUE
        for (e in safe) {
            edges[e] = true
            val sc = safeLookahead(edges, owners, 3 - turn, rootSide, depth - 1)
            edges[e] = false
            if (turn == rootSide) { if (sc > best) best = sc } else { if (sc < best) best = sc }
        }
        return best
    }

    fun bestEdge(
        edgesIn: BooleanArray, ownersIn: IntArray, side: Int, level: Int,
        budgetMs: Long = 500L, rng: Random = Random.Default
    ): Int {
        val avail = DotsBoxesRules.availableEdges(edgesIn)
        if (avail.isEmpty()) return -1
        // 残局阶段：直接精确求解
        val exact = endgameBestEdge(edgesIn, side, avail.size, level, budgetMs)
        if (exact >= 0) return exact

        // 有可立即补盒的边：在能连吃的候选里挑吃最多的
        var bestImmediate = -1; var bestImmediateGain = 0
        for (e in avail) {
            if (DotsBoxesRules.boxesGainedBy(edgesIn, ownersIn, e) <= 0) continue
            val ec = cloneEdges(edgesIn); val oc = cloneOwners(ownersIn)
            val g = simulateChain(ec, oc, side, e)
            if (g > bestImmediateGain) { bestImmediateGain = g; bestImmediate = e }
        }
        if (bestImmediate >= 0) return bestImmediate

        // 没有立即得分：找安全边
        val safe = safeEdgeList(edgesIn, ownersIn)
        if (level <= 0) {
            if (safe.isNotEmpty()) return safe[rng.nextInt(safe.size)]
            // 只能牺牲：选对手连吃收益最小的边
            var best = avail[0]; var minOpp = Int.MAX_VALUE
            for (e in avail) {
                val ec = cloneEdges(edgesIn); val oc = cloneOwners(ownersIn)
                DotsBoxesRules.applyEdge(ec, oc, e, side)
                val oppGain = bestChain(ec, oc, 3 - side)
                if (oppGain < minOpp) { minOpp = oppGain; best = e }
            }
            return best
        }
        if (safe.isNotEmpty()) {
            // 进阶/大师：安全边阶段用安全边奇偶性与浅层博弈挑出能逼对手先送盒的一步
            val deadline = System.nanoTime() + budgetMs.coerceIn(80L, 1200L) * 1_000_000L
            val lookDepth = if (level >= 2) 1 else 0
            val ec = edgesIn.copyOf()
            var best = safe[0]; var bestScore = Int.MIN_VALUE
            for (e in safe) {
                ec[e] = true
                val sc = safeLookahead(ec, ownersIn, 3 - side, side, lookDepth)
                ec[e] = false
                val jitter = rng.nextInt(3)
                if (sc + jitter > bestScore) { bestScore = sc + jitter; best = e }
                if (System.nanoTime() > deadline) break
            }
            return best
        }
        // 没有安全边：只能牺牲，用连吃链评估挑损失最小的边
        val deadline = System.nanoTime() + budgetMs.coerceIn(80L, 1200L) * 1_000_000L
        val plies = if (level >= 2) 3 else 1
        var best = avail[0]; var bestScore = Int.MIN_VALUE
        for (e in avail) {
            val ec = cloneEdges(edgesIn); val oc = cloneOwners(ownersIn)
            DotsBoxesRules.applyEdge(ec, oc, e, side)
            val score = lineValue(ec, oc, 3 - side, side, plies) + rng.nextInt(3)
            if (score > bestScore) { bestScore = score; best = e }
            if (System.nanoTime() > deadline && avail.size > 1) break
        }
        return best
    }
}