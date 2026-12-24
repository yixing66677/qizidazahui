package com.example.xiangqi.games.other

import kotlin.random.Random
import kotlin.math.ln
import kotlin.math.sqrt

/** Havannah（六边形连线棋）：边长 5（61 格），连两角、三条边或成环包围格子获胜，内置 MCTS 本机 AI。 */
object HavannahRules {
    const val R = 4
    const val CELL_COUNT = 61

    data class Cell(val q: Int, val r: Int)

    val CELLS: List<Cell> = buildList {
        for (r in -R..R) {
            val qLo = maxOf(-R, -r - R)
            val qHi = minOf(R, -r + R)
            for (q in qLo..qHi) add(Cell(q, r))
        }
    }
    private val INDEX = HashMap<Int, Int>(128).apply {
        for (i in CELLS.indices) put(((CELLS[i].q + 8) shl 4) or (CELLS[i].r + 8), i)
    }
    fun indexOf(q: Int, r: Int): Int = INDEX[((q + 8) shl 4) or (r + 8)] ?: -1

    private val DQ = intArrayOf(1, 0, -1, -1, 0, 1)
    private val DR = intArrayOf(0, 1, 1, 0, -1, -1)
    val NEIGHBORS: Array<IntArray> = Array(CELL_COUNT) { i ->
        val c = CELLS[i]
        val out = ArrayList<Int>(6)
        for (d in 0 until 6) {
            val j = indexOf(c.q + DQ[d], c.r + DR[d])
            if (j >= 0) out.add(j)
        }
        out.toIntArray()
    }

    /** 每格贴着的边（6 条边的位掩码）；角格同时贴两条边。 */
    val EDGE_MASK: IntArray = IntArray(CELL_COUNT) { i ->
        val c = CELLS[i]; var m = 0
        if (c.q == R) m = m or (1 shl 0)
        if (c.r == -R) m = m or (1 shl 1)
        if (c.q + c.r == -R) m = m or (1 shl 2)
        if (c.q == -R) m = m or (1 shl 3)
        if (c.r == R) m = m or (1 shl 4)
        if (c.q + c.r == R) m = m or (1 shl 5)
        m
    }

    /** 六个角的格子位掩码（每个角一个 bit）。 */
    val CORNER_MASK: IntArray = IntArray(CELL_COUNT) { i ->
        val c = CELLS[i]; var m = 0
        if (c.q == R && c.r == 0) m = m or (1 shl 0)
        if (c.q == R && c.r == -R) m = m or (1 shl 1)
        if (c.q == 0 && c.r == -R) m = m or (1 shl 2)
        if (c.q == -R && c.r == 0) m = m or (1 shl 3)
        if (c.q == -R && c.r == R) m = m or (1 shl 4)
        if (c.q == 0 && c.r == R) m = m or (1 shl 5)
        m
    }

    val CORNERS: IntArray = intArrayOf(
        indexOf(R, 0), indexOf(R, -R), indexOf(0, -R),
        indexOf(-R, 0), indexOf(-R, R), indexOf(0, R)
    )
    val CENTER: Int = indexOf(0, 0)

    private val ALL_MASK: Long = (1L shl CELL_COUNT) - 1L
    private val NEIGHBOR_MASK: LongArray = LongArray(CELL_COUNT) { i ->
        var m = 0L
        for (j in NEIGHBORS[i]) m = m or (1L shl j)
        m
    }
    private val BOUNDARY_MASK: Long = run {
        var m = 0L
        for (i in 0 until CELL_COUNT) if (EDGE_MASK[i] != 0) m = m or (1L shl i)
        m
    }

    fun isEmptyBoard(board: IntArray): Boolean = board.none { it != 0 }
    fun isEmpty(board: IntArray, idx: Int): Boolean = board[idx] == 0
    fun legalMoves(board: IntArray): List<Int> = board.indices.filter { board[it] == 0 }

    private fun flood(seed: Long, passable: Long): Long {
        var reached = seed
        var frontier = seed
        while (frontier != 0L) {
            var expand = 0L
            var f = frontier
            while (f != 0L) {
                val i = java.lang.Long.numberOfTrailingZeros(f)
                f = f and (f - 1)
                expand = expand or NEIGHBOR_MASK[i]
            }
            val next = expand and passable and reached.inv()
            if (next == 0L) break
            reached = reached or next
            frontier = next
        }
        return reached
    }

    /** 单个连通块是否获胜：连两角、连三边，或成环（围住至少一个不在该连通块里的格子）。 */
    private fun componentWins(comp: Long): Boolean {
        var edges = 0
        var corners = 0
        var t = comp
        while (t != 0L) {
            val i = java.lang.Long.numberOfTrailingZeros(t)
            t = t and (t - 1)
            edges = edges or EDGE_MASK[i]
            corners = corners or CORNER_MASK[i]
        }
        if (Integer.bitCount(edges) >= 3) return true
        if (Integer.bitCount(corners) >= 2) return true
        // 成环至少要 6 颗子（3 子三角形、4 子菱形都围不住任何格子）
        if (java.lang.Long.bitCount(comp) < 6) return false
        val free = ALL_MASK and comp.inv()
        if (free == 0L) return false
        // 从棋盘边界上的非本方格子出发做洪水填充；填不到的非本方格子就是被环围住的格子
        val reached = flood(free and BOUNDARY_MASK, free)
        return (free and reached.inv()) != 0L
    }

    /** 某方是否已连成两角、三条边或一个环（位棋盘 + 连通块判定）。 */
    fun hasWon(board: IntArray, side: Int): Boolean {
        var own = 0L
        for (i in 0 until CELL_COUNT) if (board[i] == side) own = own or (1L shl i)
        if (own == 0L) return false
        var rem = own
        while (rem != 0L) {
            val seed = rem and (-rem)
            val comp = flood(seed, own)
            rem = rem and comp.inv()
            if (componentWins(comp)) return true
        }
        return false
    }

    fun winner(board: IntArray): Int {
        val w1 = hasWon(board, 1); val w2 = hasWon(board, 2)
        return when {
            w1 && !w2 -> 1
            w2 && !w1 -> 2
            w1 && w2 -> 1
            else -> 0
        }
    }
}

object HavannahAi {
    private class Node(
        val move: Int, val parent: Node?, val toMove: Int,
        val untried: IntArray, var nextUntried: Int
    ) {
        val children = ArrayList<Node>(8)
        var visits = 0
        var winsRoot = 0.0
        var terminalWinner = 0 // 0 未终局；非 0 为终局胜者；3 表示满盘平局
        var prior = 0.0
    }

    /** 局部先验：贴近己方棋群/形成厚势、靠近中心优先，减少 MCTS 早期乱走。 */
    private fun localPrior(board: IntArray, m: Int, side: Int): Double {
        val opp = 3 - side
        var own = 0
        var oppN = 0
        for (nb in HavannahRules.NEIGHBORS[m]) {
            val v = board[nb]
            if (v == side) own++ else if (v == opp) oppN++
        }
        val c = HavannahRules.CELLS[m]
        val dist = kotlin.math.abs(c.q) + kotlin.math.abs(c.r)
        val center = (4 - dist).coerceAtLeast(0) / 4.0
        var p = own * 1.05 + own * own * 0.45 - oppN * 0.16 + center * 0.35
        if (own + oppN > 0) p += 0.40
        return (p / 7.0).coerceIn(0.0, 1.0)
    }

    /** 找一个同时制造两个不同一步制胜点的落点；对手无立即胜点时等于锁定下一回合胜局。 */
    private fun findDoubleThreat(board: IntArray, side: Int, empties: List<Int>): Int {
        val work = board.copyOf()
        for (m in empties) {
            if (work[m] != 0) continue
            work[m] = side
            var wins = 0
            for (e in empties) {
                if (work[e] != 0) continue
                work[e] = side
                if (HavannahRules.hasWon(work, side)) wins++
                work[e] = 0
                if (wins >= 2) { work[m] = 0; return m }
            }
            work[m] = 0
        }
        return -1
    }

    private const val C_UCT = 1.15
    private val EMPTY_INTS = IntArray(0)

    private fun shuffledEmpties(board: IntArray, rng: Random): IntArray {
        var n = 0
        for (i in 0 until HavannahRules.CELL_COUNT) if (board[i] == 0) n++
        val arr = IntArray(n)
        var k = 0
        for (i in 0 until HavannahRules.CELL_COUNT) if (board[i] == 0) arr[k++] = i
        for (i in n - 1 downTo 1) {
            val j = rng.nextInt(i + 1)
            val t = arr[i]; arr[i] = arr[j]; arr[j] = t
        }
        return arr
    }

    fun bestMove(
        board: IntArray, side: Int, level: Int, budgetMs: Long = 700L,
        rng: Random = Random.Default
    ): Int {
        val empties = HavannahRules.legalMoves(board)
        if (empties.isEmpty()) return -1
        // 立即获胜
        for (mv in empties) {
            board[mv] = side
            val win = HavannahRules.hasWon(board, side)
            board[mv] = 0
            if (win) return mv
        }
        // 先堵对手的立即获胜点
        for (mv in empties) {
            board[mv] = 3 - side
            val oppWin = HavannahRules.hasWon(board, 3 - side)
            board[mv] = 0
            if (oppWin) return mv
        }
        if (HavannahRules.isEmptyBoard(board)) return HavannahRules.CENTER
        if (empties.size == 1) return empties[0]
        if (level >= 1) {
            val doubleThreat = findDoubleThreat(board, side, empties)
            if (doubleThreat >= 0) return doubleThreat
        }
        if (level <= 0) {
            // 入门：优先贴着已有棋子、其次靠中心
            var best = empties[0]; var bestScore = -1e9f
            for (mv in empties) {
                val c = HavannahRules.CELLS[mv]
                var sc = -(c.q * c.q + c.r * c.r) * 0.1f
                for (nb in HavannahRules.NEIGHBORS[mv]) {
                    if (board[nb] == side) sc += 3f
                    else if (board[nb] != 0) sc += 2f
                }
                if (sc > bestScore) { bestScore = sc; best = mv }
            }
            return best
        }
        val budget = when (level) {
            2 -> budgetMs.coerceIn(400L, 1600L)
            else -> budgetMs.coerceIn(200L, 650L)
        }
        val deadline = System.nanoTime() + budget * 1_000_000L
        // 按先验升序排列，nextUntried 从尾部弹出，优先展开高先验落点。
        val rootOrder = empties.shuffled(rng).sortedBy { localPrior(board, it, side) }.toIntArray()
        val root = Node(-1, null, side, rootOrder, rootOrder.size - 1)
        var sim = 0
        while (true) {
            runSimulation(board, root, side, rng)
            sim++
            if (sim >= 24 && System.nanoTime() >= deadline) break
            if (sim >= 14000) break
        }
        var best = empties[0]; var bestVisits = -1; var bestRate = -1.0
        for (c in root.children) {
            val rate = if (c.visits > 0) c.winsRoot / c.visits else 0.0
            if (c.visits > bestVisits || (c.visits == bestVisits && rate > bestRate)) {
                bestVisits = c.visits; bestRate = rate; best = c.move
            }
        }
        if (bestVisits < 0) {
            best = root.untried.getOrNull(root.nextUntried) ?: empties[0]
        }
        return best
    }

    private fun runSimulation(rootBoard: IntArray, root: Node, rootSide: Int, rng: Random) {
        val b = rootBoard.copyOf()
        var node = root
        // 1. 选择
        while (node.terminalWinner == 0 && node.nextUntried < 0 && node.children.isNotEmpty()) {
            var bestChild: Node? = null
            val logN = ln(node.visits.coerceAtLeast(1).toDouble())
            val maximize = node.toMove == rootSide
            var bestScore = if (maximize) -1e18 else 1e18
            for (c in node.children) {
                val v = c.visits.coerceAtLeast(1)
                val exploit = c.winsRoot / v
                val explore = C_UCT * sqrt(logN / v)
                val score = exploit + explore + (if (maximize) 0.30 * c.prior else -0.30 * c.prior)
                if ((maximize && score > bestScore) || (!maximize && score < bestScore)) {
                    bestScore = score; bestChild = c
                }
            }
            if (bestChild == null) break
            node = bestChild
            b[node.move] = 3 - node.toMove
        }
        var winner: Int
        if (node.terminalWinner != 0) {
            winner = if (node.terminalWinner == 3) 0 else node.terminalWinner
        } else if (node.nextUntried >= 0) {
            // 2. 扩展
            val mv = node.untried[node.nextUntried--]
            val mover = node.toMove
            val prior = localPrior(b, mv, mover)
            b[mv] = mover
            val win = HavannahRules.hasWon(b, mover)
            val full = !win && b.none { it == 0 }
            val child = if (win || full) {
                Node(mv, node, 3 - mover, EMPTY_INTS, -1)
            } else {
                val order = shuffledEmpties(b, rng)
                Node(mv, node, 3 - mover, order, order.size - 1)
            }
            child.prior = prior
            node.children.add(child)
            node = child
            if (win) {
                child.terminalWinner = mover; winner = mover
            } else if (full) {
                child.terminalWinner = 3; winner = 0
            } else {
                // 3. 启发式快速走子
                winner = rollout(b, 3 - mover, rng)
            }
        } else {
            winner = rollout(b, node.toMove, rng)
        }
        // 4. 回传（按根玩家视角计分）
        var p: Node? = node
        while (p != null) {
            p.visits++
            p.winsRoot += if (winner == 0) 0.5 else if (winner == rootSide) 1.0 else 0.0
            p = p.parent
        }
    }

    /**
     * 启发式随机走子：只在已有棋子周边一格内选点，并偏向“自己邻居多、对手邻居少”的格子，
     * 比纯随机把棋子撒满棋盘更接近真实对局；每步只调用一次快速位棋盘胜负判断。
     */
    private fun rollout(b0: IntArray, startTurn: Int, rng: Random): Int {
        val n = HavannahRules.CELL_COUNT
        val b = b0.copyOf()
        var turn = startTurn
        val cand = IntArray(n)
        val weights = IntArray(n)
        while (true) {
            var cnt = 0
            var totalW = 0
            for (i in 0 until n) {
                if (b[i] != 0) continue
                var own = 0; var opp = 0
                for (nb in HavannahRules.NEIGHBORS[i]) {
                    val v = b[nb]
                    if (v == turn) own++ else if (v != 0) opp++
                }
                if (own + opp == 0) continue
                val c = HavannahRules.CELLS[i]
                val centerBonus = (4 - (kotlin.math.abs(c.q) + kotlin.math.abs(c.r))).coerceAtLeast(0) / 2
                val w = 1 + own * 4 + own * own * 2 + opp * 2 + centerBonus
                cand[cnt] = i
                weights[i] = w
                totalW += w
                cnt++
            }
            val pick: Int
            if (cnt == 0) {
                var fallback = -1
                for (i in 0 until n) if (b[i] == 0) { fallback = i; if (rng.nextInt(3) == 0) break }
                if (fallback < 0) return 0
                pick = fallback
            } else {
                var r = rng.nextInt(totalW)
                var chosen = cand[cnt - 1]
                for (k in 0 until cnt) {
                    r -= weights[cand[k]]
                    if (r < 0) { chosen = cand[k]; break }
                }
                pick = chosen
            }
            b[pick] = turn
            if (HavannahRules.hasWon(b, turn)) return turn
            var hasEmpty = false
            for (i in 0 until n) if (b[i] == 0) { hasEmpty = true; break }
            if (!hasEmpty) return 0
            turn = 3 - turn
        }
    }
}