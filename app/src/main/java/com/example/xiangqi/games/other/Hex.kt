package com.example.xiangqi.games.other

import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/** 六角棋 Hex（9×9 菱形棋盘）：红方左→右、蓝方上→下；内置 MCTS 蒙特卡洛树搜索。 */
object HexRules {
    const val N = 9
    const val CELLS = N * N
    private val DIRS = arrayOf(
        intArrayOf(0, -1), intArrayOf(0, 1), intArrayOf(-1, 0),
        intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 0)
    )
    val NEIGHBORS: Array<IntArray> = Array(CELLS) { idx ->
        val r = idx / N; val c = idx % N
        val out = ArrayList<Int>(6)
        for (d in DIRS) {
            val nr = r + d[0]; val nc = c + d[1]
            if (nr in 0 until N && nc in 0 until N) out.add(nr * N + nc)
        }
        out.toIntArray()
    }

    // 81 格棋盘用两个 Long 做位棋盘洪水填充，比每次搜索分配布尔数组快很多。
    private val NB_LO = LongArray(CELLS) { i ->
        var m = 0L; for (j in NEIGHBORS[i]) if (j < 64) m = m or (1L shl j); m
    }
    private val NB_HI = LongArray(CELLS) { i ->
        var m = 0L; for (j in NEIGHBORS[i]) if (j >= 64) m = m or (1L shl (j - 64)); m
    }
    private val LEFT_MASK = run {
        var lo = 0L; var hi = 0L
        for (r in 0 until N) { val i = r * N; if (i < 64) lo = lo or (1L shl i) else hi = hi or (1L shl (i - 64)) }
        longArrayOf(lo, hi)
    }
    private val RIGHT_MASK = run {
        var lo = 0L; var hi = 0L
        for (r in 0 until N) { val i = r * N + N - 1; if (i < 64) lo = lo or (1L shl i) else hi = hi or (1L shl (i - 64)) }
        longArrayOf(lo, hi)
    }
    private val TOP_MASK = longArrayOf((1L shl N) - 1L, 0L)
    private val BOTTOM_MASK = run {
        var lo = 0L; var hi = 0L
        for (c in 0 until N) { val i = (N - 1) * N + c; if (i < 64) lo = lo or (1L shl i) else hi = hi or (1L shl (i - 64)) }
        longArrayOf(lo, hi)
    }

    fun hasWon(board: IntArray, side: Int): Boolean {
        var ownLo = 0L; var ownHi = 0L
        for (i in 0 until CELLS) {
            if (board[i] != side) continue
            if (i < 64) ownLo = ownLo or (1L shl i) else ownHi = ownHi or (1L shl (i - 64))
        }
        val seed = if (side == 1) LEFT_MASK else TOP_MASK
        val target = if (side == 1) RIGHT_MASK else BOTTOM_MASK
        var seenLo = seed[0] and ownLo; var seenHi = seed[1] and ownHi
        var frontLo = seenLo; var frontHi = seenHi
        while (frontLo != 0L || frontHi != 0L) {
            var expLo = 0L; var expHi = 0L
            var f = frontLo
            while (f != 0L) {
                val i = java.lang.Long.numberOfTrailingZeros(f); f = f and (f - 1)
                expLo = expLo or NB_LO[i]; expHi = expHi or NB_HI[i]
            }
            f = frontHi
            while (f != 0L) {
                val i = 64 + java.lang.Long.numberOfTrailingZeros(f); f = f and (f - 1)
                expLo = expLo or NB_LO[i]; expHi = expHi or NB_HI[i]
            }
            val nextLo = expLo and ownLo and seenLo.inv()
            val nextHi = expHi and ownHi and seenHi.inv()
            if (nextLo == 0L && nextHi == 0L) break
            seenLo = seenLo or nextLo; seenHi = seenHi or nextHi
            if ((seenLo and target[0]) != 0L || (seenHi and target[1]) != 0L) return true
            frontLo = nextLo; frontHi = nextHi
        }
        return (seenLo and target[0]) != 0L || (seenHi and target[1]) != 0L
    }

    fun winner(board: IntArray): Int = when {
        hasWon(board, 1) -> 1
        hasWon(board, 2) -> 2
        else -> 0
    }

    fun isEmptyBoard(board: IntArray): Boolean = board.all { it == 0 }

    fun isEmpty(board: IntArray, idx: Int): Boolean = idx in 0 until CELLS && board[idx] == 0
}

object HexAi {
    private class Node(
        val board: IntArray,
        val player: Int,
        val mover: Int,
        val move: Int,
        val parent: Node?
    ) {
        val children = ArrayList<Node>()
        var visits = 0
        var wins = 0
        var untried: MutableList<Int>? = null
        var isTerminal = false
        var terminalWinner = 0
        var prior = 0.0
    }

    /**
     * 局部先验（0..1）：贴近己方棋群、能形成厚实连接/桥点、靠近中心的落点优先，
     * 同时避开贴着对手但不构成自己连接的送子点。
     */
    private fun localPrior(board: IntArray, m: Int, side: Int): Double {
        val opp = 3 - side
        var own = 0
        var oppN = 0
        for (nb in HexRules.NEIGHBORS[m]) {
            val v = board[nb]
            if (v == side) own++ else if (v == opp) oppN++
        }
        // 己方多个相邻点互相连接更厚实；对角/侧翼的己方桥点也略加分。
        var bridges = 0
        val r = m / HexRules.N
        val c = m % HexRules.N
        val n = HexRules.N
        val endpointDeltas = intArrayOf(-1, 2, -2, 1, -1, -1, 1, -2, 2, -1, 1, 1)
        var k = 0
        while (k < endpointDeltas.size) {
            val nr = r + endpointDeltas[k]
            val nc = c + endpointDeltas[k + 1]
            k += 2
            if (nr !in 0 until n || nc !in 0 until n) continue
            val e = nr * n + nc
            if (board[e] != side) continue
            // 两个端点之间至少保留一个空/己方桥接点，避免给对手送断点。
            var openBridge = 0
            for (nb in HexRules.NEIGHBORS[m]) {
                if (board[nb] == 0 || board[nb] == side) {
                    for (nb2 in HexRules.NEIGHBORS[e]) {
                        if (nb2 == nb) { openBridge++; break }
                    }
                }
            }
            if (openBridge >= 1) bridges++
        }
        val centerDist = kotlin.math.abs(r - n / 2) + kotlin.math.abs(c - n / 2)
        val center = 1.0 - centerDist / 8.0
        var p = own * 1.05 + own * own * 0.42 + bridges * 0.85 - oppN * 0.16 + center * 0.32
        if (own + oppN > 0) p += 0.45
        return (p / 7.0).coerceIn(0.0, 1.0)
    }

    /** 找一个能同时制造两个不同一步制胜点的落点；对手无立即胜点时这是必杀先手。 */
    private fun findDoubleThreat(board: IntArray, side: Int, empties: List<Int>): Int {
        val work = board.copyOf()
        for (m in empties) {
            if (work[m] != 0) continue
            work[m] = side
            var wins = 0
            for (e in empties) {
                if (work[e] != 0) continue
                work[e] = side
                if (HexRules.hasWon(work, side)) wins++
                work[e] = 0
                if (wins >= 2) { work[m] = 0; return m }
            }
            work[m] = 0
        }
        return -1
    }

    /** level 0 入门 / 1 进阶 / 2 大师；时间到会返回当前访问次数最多的着法。 */
    fun bestMove(board: IntArray, side: Int, level: Int, budgetMs: Long = 900L, rng: Random = Random.Default): Int {
        val empties = (0 until HexRules.CELLS).filter { board[it] == 0 }
        if (empties.isEmpty()) return -1
        if (empties.size == 1) return empties[0]
        val opp = 3 - side
        // 1. 自己能一步连成 -> 直接赢
        for (m in empties) {
            val nb = board.copyOf(); nb[m] = side
            if (HexRules.hasWon(nb, side)) return m
        }
        // 2. 对手下一步能连成 -> 堵住
        val blocks = ArrayList<Int>()
        for (m in empties) {
            val nb = board.copyOf(); nb[m] = opp
            if (HexRules.hasWon(nb, opp)) blocks.add(m)
        }
        if (blocks.isNotEmpty()) return blocks[rng.nextInt(blocks.size)]
        // 3. 开局优先中心附近，减少随机性
        if (empties.size == HexRules.CELLS) return (HexRules.N / 2) * HexRules.N + HexRules.N / 2
        // 4. 进阶/大师：直接识别双杀点（下一回合两个不同点都能连成）
        if (level >= 1) {
            val doubleThreat = findDoubleThreat(board, side, empties)
            if (doubleThreat >= 0) return doubleThreat
        }

        val maxSims = when (level) { 0 -> 1400; 2 -> 18000; else -> 7000 }
        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(80L) * 1_000_000L
        val root = Node(board.copyOf(), side, 0, -1, null)
        // 小根先验放在列表尾部，MCTS 先展开更有希望的落点。
        root.untried = empties.shuffled(rng).sortedBy { localPrior(board, it, side) }.toMutableList()
        var sim = 0
        while (sim < maxSims) {
            if (sim >= 32 && (sim and 15) == 0 && System.nanoTime() > deadline) break
            var node = root
            // 选择
            while (!node.isTerminal && node.untried?.isEmpty() == true && node.children.isNotEmpty()) {
                var best = node.children[0]
                var bestVal = -1e9
                val logN = ln(node.visits.coerceAtLeast(1).toDouble())
                for (ch in node.children) {
                    val v = ch.visits.coerceAtLeast(1)
                    val valU = ch.wins.toDouble() / v + 1.15 * sqrt(logN / v) + 0.30 * ch.prior
                    if (valU > bestVal) { bestVal = valU; best = ch }
                }
                node = best
            }
            if (node.isTerminal) {
                backprop(node, node.terminalWinner)
                sim++
                continue
            }
            // 扩展
            val expanded: Node
            val untried = node.untried
            if (untried != null && untried.isNotEmpty()) {
                val m = untried.removeAt(untried.size - 1)
                val nb = node.board.copyOf()
                val mover = node.player
                val prior = localPrior(node.board, m, mover)
                nb[m] = mover
                val child = Node(nb, 3 - mover, mover, m, node)
                child.prior = prior
                val w = HexRules.winner(nb)
                if (w == 0 && nb.any { it == 0 }) child.untried = (0 until HexRules.CELLS).filter { nb[it] == 0 }.shuffled(rng).toMutableList()
                else { child.isTerminal = true; child.terminalWinner = w }
                node.children.add(child)
                expanded = child
                if (child.isTerminal) {
                    backprop(child, w)
                    sim++
                    continue
                }
            } else {
                expanded = node
            }
            // 启发式模拟
            val w = rollout(expanded, rng)
            backprop(expanded, w)
            sim++
        }
        if (root.children.isEmpty()) return empties[rng.nextInt(empties.size)]
        // 有访问量的优先，其次胜率；访问量相同时按先验打破随机平局。
        return root.children.maxWithOrNull(compareBy<Node> { it.visits }
            .thenBy { if (it.visits > 0) it.wins.toDouble() / it.visits else 0.0 }
            .thenBy { it.prior })?.move ?: empties[0]
    }

    private fun backprop(node: Node, winner: Int) {
        var cur: Node? = node
        while (cur != null) {
            cur.visits++
            if (winner != 0 && cur.mover == winner) cur.wins++
            cur = cur.parent
        }
    }

    /**
     * 启发式随机模拟：只考虑贴着已有棋子的空点，权重偏向“自己邻居多”的连点，
     * 每步落子后直接做位棋盘胜负判断；比把空位完全随机打乱更贴合 Hex 的连子逻辑。
     */
    private fun rollout(start: Node, rng: Random): Int {
        val total = HexRules.CELLS
        val b = start.board.copyOf()
        var p = start.player
        var occupied = 0
        for (i in 0 until total) if (b[i] != 0) occupied++
        val cand = IntArray(total)
        val weights = IntArray(total)
        while (occupied < total) {
            var cnt = 0
            var totalW = 0
            for (i in 0 until total) {
                if (b[i] != 0) continue
                var own = 0; var opp = 0
                for (nb in HexRules.NEIGHBORS[i]) {
                    val v = b[nb]
                    if (v == p) own++ else if (v != 0) opp++
                }
                if (own + opp == 0) continue
                val w = 1 + own * 3 + own * own + opp
                cand[cnt] = i; weights[i] = w; totalW += w; cnt++
            }
            val pick: Int
            if (cnt == 0) {
                var chosen = -1; var seen = 0
                for (i in 0 until total) if (b[i] == 0) {
                    seen++
                    if (rng.nextInt(seen) == 0) chosen = i
                }
                if (chosen < 0) return 0
                pick = chosen
            } else {
                var r = rng.nextInt(totalW)
                var chosen = cand[cnt - 1]
                for (k in 0 until cnt) {
                    r -= weights[cand[k]]
                    if (r < 0) { chosen = cand[k]; break }
                }
                pick = chosen
            }
            b[pick] = p
            occupied++
            var adjOwn = false
            for (nb in HexRules.NEIGHBORS[pick]) if (b[nb] == p) { adjOwn = true; break }
            if (adjOwn && HexRules.hasWon(b, p)) return p
            p = 3 - p
        }
        return 0
    }
}