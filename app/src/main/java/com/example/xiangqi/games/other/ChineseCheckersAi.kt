package com.example.xiangqi.games.other

/**
 * 中国跳棋内置 AI。
 *
 * 旧版只看走完一步后的静态分（1 层贪心），容易被对手下一手反跳/堵路。
 * 新版：
 *  1. 改进局面评估：目标营内按深浅、列位置计分；营外按“距目标营步数”做线性 + 平方惩罚，
 *     越落后的棋子权重越高（避免只顾领先棋子、后方棋子掉队）；双方评估对称；
 *  2. 候选着法先按静态收益排序取前 10，再对每个候选模拟“对手最佳应手”（二层极小极大），
 *     把局面分 60% + 对手应手后最差局面分 40% 作为最终评分；
 *  3. 带 350ms 时间保护，棋盘大、可跳点极多时也能及时返回，且全程不修改传入 cells。
 * 玩家 1（红）目标为下方 CR>=13；玩家 2（蓝）目标为上方 CR<=3。
 */
object ChineseCheckersAi {
    data class Move(val from: Int, val to: Int)

    /**
     * @param level 0 入门（一步静态前三随机）、1 进阶（默认，原二层 10 候选）、2 大师（二层扩大到 18 候选）。
     */
    fun bestMove(cells: IntArray, player: Int, level: Int = 1): Move? {
        val allMoves = generateMoves(cells, player)
        if (allMoves.isEmpty()) return null
        val opp = 3 - player

        // 先按一步静态收益排序，取前 N 个候选做二层搜索（对手最佳应手）。
        val before = evalFor(cells, player)
        val ranked = ArrayList<Pair<Move, Long>>()
        for (m in allMoves) {
            val piece = cells[m.from]
            cells[m.from] = 0; cells[m.to] = piece
            val after = evalFor(cells, player)
            cells[m.to] = 0; cells[m.from] = piece
            val immediateProgress = if (player == 2) (ChineseCheckersRules.CR[m.from] - ChineseCheckersRules.CR[m.to])
            else (ChineseCheckersRules.CR[m.to] - ChineseCheckersRules.CR[m.from])
            ranked.add(m to ((after - before) * 4 + immediateProgress * 2))
        }
        ranked.sortByDescending { it.second }
        if (level == 0) {
            val pool = minOf(ranked.size, 3)
            return ranked[kotlin.random.Random.nextInt(pool)].first
        }
        val candidates = ranked.take(if (level >= 2) 18 else 10).map { it.first }
        if (candidates.size == 1) return candidates[0]

        val deadline = System.nanoTime() + 350_000_000L
        var best = candidates[0]
        var bestScore = Long.MIN_VALUE
        for (m in candidates) {
            if (System.nanoTime() > deadline) break
            val piece = cells[m.from]
            cells[m.from] = 0; cells[m.to] = piece
            var score = Long.MIN_VALUE
            try {
                val afterMe = evalFor(cells, player)
                val oppMoves = generateMoves(cells, opp)
                if (oppMoves.isEmpty()) {
                    // 对手无子可动，基本等同于我方胜势（跳棋常见于对手全被堵死）。
                    score = afterMe + 200_000L
                } else {
                    var worstForMe = Long.MAX_VALUE
                    for (om in oppMoves) {
                        val op = cells[om.from]
                        cells[om.from] = 0; cells[om.to] = op
                        val v = evalFor(cells, player)
                        cells[om.to] = 0; cells[om.from] = op
                        if (v < worstForMe) worstForMe = v
                    }
                    // 60% 我走完后的局面 + 40% 对手最优应手后的最差局面。
                    score = afterMe * 3 / 5 + worstForMe * 2 / 5
                }
            } finally {
                cells[m.to] = 0; cells[m.from] = piece
            }
            if (score > bestScore) { bestScore = score; best = m }
        }
        return best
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
        val x = kotlin.math.abs(ChineseCheckersRules.CX[i])
        if (ChineseCheckersRules.inGoal(i, player)) {
            val depth = if (player == 1) (r - 13) else (3 - r)
            return 560 + depth * 32 - x * 3
        }
        val steps = if (player == 1) (13 - r).coerceAtLeast(0) else (r - 3).coerceAtLeast(0)
        // 线性 + 平方惩罚：迫使 AI 兼顾最后方的棋子，而不是只推动已经接近终点的棋子。
        var s = -(steps * 14 + steps * steps * 4 / 5)
        // 靠中路略好（更容易连跳），边路略差。
        s += (4 - x).coerceAtLeast(0) * 2
        return s
    }

    private fun evalFor(cells: IntArray, player: Int): Long {
        val my = myScore(cells, player).toLong()
        val opp = myScore(cells, 3 - player).toLong()
        var score = my - opp * 95 / 100
        // 终局：10 枚全进营直接给极大分。
        var myDone = 0; var oppDone = 0
        for (i in 0 until ChineseCheckersRules.N) {
            if (cells[i] == player && ChineseCheckersRules.inGoal(i, player)) myDone++
            else if (cells[i] == 3 - player && ChineseCheckersRules.inGoal(i, 3 - player)) oppDone++
        }
        if (myDone >= 10) score += 100_000L
        if (oppDone >= 10) score -= 100_000L
        return score
    }

    private fun scoreAfter(cells: IntArray, m: Move, player: Int): Int {
        val piece = cells[m.from]
        cells[m.from] = 0; cells[m.to] = piece
        return try {
            evalFor(cells, player).toInt()
        } finally {
            cells[m.to] = 0; cells[m.from] = piece
        }
    }

    /** 从某方视角评估棋盘：目标营内棋子权重最高，营外按到目标的进度与落后程度综合计分。 */
    fun myScore(cells: IntArray, player: Int): Int {
        var score = 0
        for (i in 0 until ChineseCheckersRules.N) {
            if (cells[i] == player) score += pieceScore(i, player)
        }
        return score
    }

    /** 供测试/提示使用：返回某方一步着法后的局面评估（较高者更好）。 */
    fun evaluateMove(cells: IntArray, player: Int, move: Move): Int = scoreAfter(cells, move, player)
}