package com.example.xiangqi.games.other

import kotlin.math.abs

/**
 * 中国跳棋内置 AI。
 *
 * 迭代加深 Alpha-Beta 搜索：
 *  - 候选着法先按“位置推进 + 进营 + 连跳/接应潜力”排序，内层每枚棋子只保留最有价值的前几个落点；
 *  - 置换表（Zobrist 哈希）避免重复搜索同一局面；
 *  - 评估兼顾目标营深度、落后棋子惩罚与同队棋子相邻接应（连跳潜力）；
 *  - 带时间上限，搜索超时自动保留上一层完整迭代的结果，且全程不修改传入 cells。
 * 玩家 1（红）目标为下方 CR>=13；玩家 2（蓝）目标为上方 CR<=3。
 */
object ChineseCheckersAi {
    data class Move(val from: Int, val to: Int)

    private const val EDGE = 121
    private const val WIN = 10_000_000
    private const val SHIFT = 15
    private const val TT_MASK = (1 shl SHIFT) - 1

    private class Abort : RuntimeException(null, null, false, false)

    private val NEIGHBORS: Array<IntArray> = Array(EDGE) { i ->
        ChineseCheckersRules.neighbors(i).toIntArray()
    }

    private val Z_AND_TURN: Pair<Array<LongArray>, LongArray> = run {
        var s = 0x61c8864680b583ebL
        fun nxt(): Long {
            s = s * 6364136223846793005L + 1442695040888963407L
            return s
        }
        val z = Array(3) { LongArray(EDGE) { nxt() } }
        val turn = LongArray(3) { nxt() }
        z to turn
    }
    private val Z: Array<LongArray> = Z_AND_TURN.first
    private val TURN_Z: LongArray = Z_AND_TURN.second

    private class Board(cellsIn: IntArray) {
        val cells = cellsIn.copyOf()
        val goal = IntArray(3)
        var hash = 0L

        init {
            for (i in 0 until EDGE) {
                val p = cells[i]
                if (p != 0) {
                    hash = hash xor Z[p][i]
                    if (ChineseCheckersRules.inGoal(i, p)) goal[p]++
                }
            }
        }

        fun apply(from: Int, to: Int, player: Int) {
            cells[from] = 0
            cells[to] = player
            hash = hash xor Z[player][from] xor Z[player][to]
            if (ChineseCheckersRules.inGoal(from, player)) goal[player]--
            if (ChineseCheckersRules.inGoal(to, player)) goal[player]++
        }

        fun undo(from: Int, to: Int, player: Int) {
            cells[to] = 0
            cells[from] = player
            hash = hash xor Z[player][from] xor Z[player][to]
            if (ChineseCheckersRules.inGoal(to, player)) goal[player]--
            if (ChineseCheckersRules.inGoal(from, player)) goal[player]++
        }
    }

    private class Searcher(
        val board: Board, val rootPlayer: Int, val deadlineNs: Long
    ) {
        var nodes = 0
        var aborted = false
        val ttKey = LongArray(1 shl SHIFT)
        val ttScore = IntArray(1 shl SHIFT)
        val ttDepth = ByteArray(1 shl SHIFT)
        val ttFlag = ByteArray(1 shl SHIFT) // 0空 1精确 2下界 3上界
        val ttMove = IntArray(1 shl SHIFT) { -1 }

        private fun tick() {
            nodes++
            if ((nodes and 31) == 0 && System.nanoTime() > deadlineNs) {
                aborted = true
                throw Abort()
            }
        }

        private fun evalSide(side: Int): Int {
            val opp = 3 - side
            if (board.goal[side] >= 10) return WIN
            if (board.goal[opp] >= 10) return -WIN
            return myScore(board.cells, side) - myScore(board.cells, opp) +
                (board.goal[side] - board.goal[opp]) * 40
        }

        /** 只从公共静态信息排序，不复制棋盘。 */
        private fun moveOrderScore(m: Move, player: Int): Int {
            var sc = pieceScore(m.to, player) - pieceScore(m.from, player)
            if (ChineseCheckersRules.inGoal(m.to, player)) sc += 45
            if (ChineseCheckersRules.inGoal(m.from, player)) sc -= 30
            var friends = 0
            for (nb in NEIGHBORS[m.to]) if (board.cells[nb] == player) friends++
            sc += minOf(friends, 3) * 4
            return sc
        }

        private fun generateOrdered(
            player: Int, perPiece: Int = 2, maxMoves: Int = 14, ttBest: Int = -1
        ): List<Move> {
            val out = ArrayList<Pair<Move, Int>>(40)
            for (i in 0 until EDGE) {
                if (board.cells[i] != player) continue
                val tos = ChineseCheckersRules.reachableFrom(board.cells, i)
                if (tos.isEmpty()) continue
                val ranked = ArrayList<Pair<Int, Int>>(tos.size)
                for (to in tos) ranked.add(to to moveOrderScore(Move(i, to), player))
                ranked.sortByDescending { it.second }
                val take = minOf(perPiece, ranked.size)
                for (k in 0 until take) {
                    val m = Move(i, ranked[k].first)
                    out.add(m to ranked[k].second)
                }
            }
            out.sortByDescending { it.second }
            val moves = out.mapTo(ArrayList<Move>(out.size)) { it.first }
            if (ttBest >= 0) {
                val from = ttBest / EDGE
                val to = ttBest % EDGE
                if (from in 0 until EDGE && to in 0 until EDGE &&
                    board.cells[from] == player && board.cells[to] == 0 &&
                    to in ChineseCheckersRules.reachableFrom(board.cells, from)
                ) {
                    val idx = moves.indexOfFirst { it.from == from && it.to == to }
                    if (idx > 0) {
                        val m = moves.removeAt(idx)
                        moves.add(0, m)
                    } else if (idx < 0) moves.add(0, Move(from, to))
                }
            }
            return if (moves.size > maxMoves) moves.subList(0, maxMoves) else moves
        }

        fun negamax(depth: Int, alpha0: Int, beta0: Int, turn: Int): Int {
            tick()
            val opp = 3 - turn
            if (board.goal[turn] >= 10) return WIN
            if (board.goal[opp] >= 10) return -WIN
            if (depth <= 0) return evalSide(turn)

            val key = board.hash xor TURN_Z[turn]
            val slot = (key xor (key ushr 32)).toInt() and TT_MASK
            var alpha = alpha0
            var beta = beta0
            var ttBest = -1
            if (ttKey[slot] == key && ttKey[slot] != 0L) {
                ttBest = ttMove[slot]
                if (ttDepth[slot].toInt() >= depth) {
                    val sc = ttScore[slot]
                    when (ttFlag[slot].toInt()) {
                        1 -> return sc
                        2 -> if (sc > alpha) alpha = sc
                        3 -> if (sc < beta) beta = sc
                    }
                    if (alpha >= beta) return sc
                }
            }

            val maxMoves = when {
                depth >= 4 -> 9
                depth == 3 -> 11
                depth == 2 -> 13
                else -> 16
            }
            val moves = generateOrdered(turn, perPiece = if (depth >= 3) 2 else 3, maxMoves = maxMoves, ttBest = ttBest)
            if (moves.isEmpty()) return -WIN + 50

            val alphaOrig = alpha
            var best = -WIN - 1
            var bestMove = -1
            for (m in moves) {
                board.apply(m.from, m.to, turn)
                val sc = try {
                    if (board.goal[turn] >= 10) WIN
                    else -negamax(depth - 1, -beta, -alpha, opp)
                } finally {
                    board.undo(m.from, m.to, turn)
                }
                if (sc > best) {
                    best = sc
                    bestMove = m.from * EDGE + m.to
                }
                if (best > alpha) alpha = best
                if (alpha >= beta) break
            }

            if (ttKey[slot] != key || ttKey[slot] == 0L || ttDepth[slot].toInt() <= depth) {
                ttKey[slot] = key
                ttScore[slot] = best
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttFlag[slot] = when {
                    best <= alphaOrig -> 3
                    best >= beta0 -> 2
                    else -> 1
                }.toByte()
                ttMove[slot] = bestMove
            }
            return best
        }

        /** 根节点：对候选着法逐个做 Alpha-Beta，返回 (最佳着法, 分数)。 */
        fun searchRoot(candidates: List<Move>, depth: Int): Pair<Move?, Int> {
            var best: Move? = null
            var bestScore = -WIN - 1
            var alpha = -WIN - 1
            for (m in candidates) {
                tick()
                board.apply(m.from, m.to, rootPlayer)
                val sc = try {
                    if (board.goal[rootPlayer] >= 10) WIN
                    else -negamax(depth - 1, -WIN - 1, -alpha, 3 - rootPlayer)
                } finally {
                    board.undo(m.from, m.to, rootPlayer)
                }
                if (sc > bestScore) {
                    bestScore = sc
                    best = m
                }
                if (sc > alpha) alpha = sc
            }
            return best to bestScore
        }
    }

    /**
     * @param level 0 入门（一步静态前三随机）、1 进阶（默认，迭代加深至 4 层）、2 大师（迭代加深至 6 层）。
     */
    fun bestMove(cells: IntArray, player: Int, level: Int = 1): Move? {
        if (player !in 1..2) return null
        val allMoves = generateMoves(cells, player)
        if (allMoves.isEmpty()) return null

        val ranked = allMoves.sortedByDescending { m -> staticMoveScore(cells, player, m) }
        if (level <= 0) {
            val pool = minOf(ranked.size, 3)
            return ranked[kotlin.random.Random.nextInt(pool)]
        }
        val board = Board(cells)
        val rootCandidates = ranked.take(if (level >= 2) 24 else 18)
        if (rootCandidates.size == 1) return rootCandidates[0]

        val budgetMs = if (level >= 2) 800L else 450L
        val deadline = System.nanoTime() + budgetMs * 1_000_000L
        val searcher = Searcher(board, player, deadline)
        val maxDepth = if (level >= 2) 6 else 4
        var best = rootCandidates[0]
        var bestScore = staticMoveScore(cells, player, best)
        var completedDepth = 0
        try {
            for (d in 1..maxDepth) {
                if (System.nanoTime() > deadline) break
                val (m, sc) = searcher.searchRoot(rootCandidates, d)
                if (m != null) {
                    best = m
                    bestScore = sc
                    completedDepth = d
                }
                // 找到必胜分数后不必再搜
                if (bestScore >= WIN - 1000) break
                if (d >= 2 && d >= maxDepth) break
            }
        } catch (_: Abort) {
            // 保留上一层完整迭代结果
        }
        // 防止极端超时下 best 未搜索过：至少保证返回静态最优候选且合法
        if (completedDepth == 0 && rootCandidates.isEmpty()) return null
        return best
    }

    private fun staticMoveScore(cells: IntArray, player: Int, m: Move): Int {
        var sc = pieceScore(m.to, player) - pieceScore(m.from, player)
        if (ChineseCheckersRules.inGoal(m.to, player)) sc += 45
        if (ChineseCheckersRules.inGoal(m.from, player)) sc -= 30
        var friends = 0
        for (nb in NEIGHBORS[m.to]) if (cells[nb] == player) friends++
        sc += minOf(friends, 3) * 4
        return sc
    }

    private fun generateMoves(cells: IntArray, player: Int): List<Move> {
        val out = ArrayList<Move>()
        for (i in 0 until ChineseCheckersRules.N) {
            if (cells[i] != player) continue
            val tos = ChineseCheckersRules.reachableFrom(cells, i)
            for (to in tos) out.add(Move(i, to))
        }
        return out
    }

    /** 单子位置价值：进营高分 + 深度；营外按剩余步数做递增惩罚，落后棋子权重更高。 */
    private fun pieceScore(i: Int, player: Int): Int {
        val r = ChineseCheckersRules.CR[i]
        val x = abs(ChineseCheckersRules.CX[i])
        if (ChineseCheckersRules.inGoal(i, player)) {
            val depth = if (player == 1) (r - 13) else (3 - r)
            return 560 + depth * 32 - x * 3
        }
        val steps = if (player == 1) (13 - r).coerceAtLeast(0) else (r - 3).coerceAtLeast(0)
        var s = -(steps * 14 + steps * steps * 4 / 5)
        s += (4 - x).coerceAtLeast(0) * 2
        return s
    }

    /** 从某方视角评估棋盘：目标营内棋子权重最高，营外按到目标的进度与落后程度综合计分。 */
    fun myScore(cells: IntArray, player: Int): Int {
        var score = 0
        for (i in 0 until ChineseCheckersRules.N) {
            if (cells[i] != player) continue
            score += pieceScore(i, player)
            // 同队棋子相邻可互相借力连跳，营外接应价值更高
            if (!ChineseCheckersRules.inGoal(i, player)) {
                var friends = 0
                for (nb in NEIGHBORS[i]) if (cells[nb] == player) friends++
                score += minOf(friends, 3) * 3
            }
        }
        return score
    }

    /** 供测试/提示使用：返回某方一步着法后的局面评估（较高者更好）。 */
    fun evaluateMove(cells: IntArray, player: Int, move: Move): Int {
        val cp = cells.copyOf()
        val piece = cp[move.from]
        cp[move.from] = 0
        cp[move.to] = piece
        return myScore(cp, player) - myScore(cp, 3 - player)
    }
}