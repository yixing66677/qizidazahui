package com.example.xiangqi.games.connect4

/**
 * 四子棋内置 AI（纯 Kotlin，不依赖外部引擎）。
 *
 * 本轮重写为 64 位位棋盘版本：
 *  - 每列 7 bit（6 格 + 1 哨兵位），落子/判胜/生成可下点全部位运算，速度比二维数组版快一个量级；
 *  - 迭代加深 Negamax + Alpha-Beta + 置换表，默认时间 0.9 秒，中后盘能搜到十几层甚至直接算穿残局；
 *  - 强制着法剪枝：己方一步成四立即走；对方一步成四时只搜封堵列；其余招法绝不可能更好；
 *  - 评估覆盖全部 69 个四格窗口（活三、冲三、活二等）并奖励中列控制。
 */
object Connect4Ai {

    const val COLS = 7
    const val ROWS = 6

    private val CENTER_ORDER = intArrayOf(3, 2, 4, 1, 5, 0, 6)
    private const val WIN_SCORE = 10_000_000L
    private const val INF = 1_000_000_000L
    private const val TT_SIZE = 1 shl 19
    private const val TT_MASK = TT_SIZE - 1
    private val LINE_WEIGHT = longArrayOf(0L, 1L, 14L, 160L, 25_000L)

    private val COL_MASK = LongArray(COLS) { 0x3FL shl (it * 7) }
    private val BOTTOM_MASK: Long = run {
        var m = 0L
        for (c in 0 until COLS) m = m or (1L shl (c * 7))
        m
    }
    private val BOARD_MASK: Long = run {
        var m = 0L
        for (c in 0 until COLS) m = m or COL_MASK[c]
        m
    }

    /** 所有横、竖、斜四格窗口的位掩码（69 个）。 */
    private val WIN_LINES: LongArray = run {
        val dirs = arrayOf(intArrayOf(0, 1), intArrayOf(1, 0), intArrayOf(1, 1), intArrayOf(1, -1))
        val out = ArrayList<Long>()
        for (r in 0 until ROWS) for (c in 0 until COLS) for (d in dirs) {
            val er = r + d[0] * 3
            val ec = c + d[1] * 3
            if (er !in 0 until ROWS || ec !in 0 until COLS) continue
            var m = 0L
            for (k in 0 until 4) {
                val rr = r + d[0] * k
                val cc = c + d[1] * k
                m = m or (1L shl (cc * 7 + (5 - rr)))
            }
            out.add(m)
        }
        out.toLongArray()
    }

    // 置换表（跨回合复用，带 generation 标记，避免每步清空大数组）
    private val ttGen = IntArray(TT_SIZE)
    private var ttCurrent = 0
    private val ttKey = LongArray(TT_SIZE)
    private val ttDepth = IntArray(TT_SIZE)
    private val ttScore = LongArray(TT_SIZE)
    private val ttFlag = IntArray(TT_SIZE) // 0=精确 1=下界 2=上界
    private val ttMove = IntArray(TT_SIZE) { -1 }
    private var nodes = 0

    /** 选择最佳落列；无合法列返回 -1。board[行][列]，行 0 为最上方。 */
    @Synchronized
    fun bestColumn(
        board: Array<IntArray>,
        side: Int,
        timeMs: Long = 900L,
        maxDepth: Int = 24
    ): Int {
        val legalCols = (0 until COLS).filter { board[0][it] == Connect4GameManager.EMPTY }
        if (legalCols.isEmpty()) return -1
        // 空棋盘固定走中列，既符合标准开局也避免短时限下搜索波动导致开局乱走。
        if (board.all { row -> row.all { it == Connect4GameManager.EMPTY } } && legalCols.contains(3)) return 3

        var pos = 0L
        var mask = 0L
        for (r in 0 until ROWS) for (c in 0 until COLS) {
            val v = board[r][c]
            if (v == Connect4GameManager.EMPTY) continue
            val bit = 1L shl (c * 7 + (5 - r))
            mask = mask or bit
            if (v == side) pos = pos or bit
        }
        val oppPos = mask xor pos
        val possible = (mask + BOTTOM_MASK) and BOARD_MASK
        if (possible == 0L) return -1

        // 1. 己方一步成四直接赢（按中列优先）。
        for (c in CENTER_ORDER) {
            val move = possible and COL_MASK[c]
            if (move != 0L && aligned(pos or move)) return c
        }
        // 2. 对方下一步能成四的列：只考虑封堵（若多个封堵点交给搜索比较）。
        val oppWins = ArrayList<Int>()
        for (c in CENTER_ORDER) {
            val move = possible and COL_MASK[c]
            if (move != 0L && aligned(oppPos or move)) oppWins.add(c)
        }
        val rootCols: List<Int> = if (oppWins.isNotEmpty()) oppWins else
            CENTER_ORDER.filter { possible and COL_MASK[it] != 0L }

        val deadline = System.nanoTime() + timeMs.coerceAtLeast(15L) * 1_000_000L
        ttCurrent++
        if (ttCurrent == Int.MAX_VALUE) {
            java.util.Arrays.fill(ttGen, 0)
            ttCurrent = 1
        }
        nodes = 0

        var best = rootCols.first()
        var bestScore = -INF
        var completedDepth = 0
        val depthCap = maxDepth.coerceIn(1, 42)
        for (depth in 1..depthCap) {
            var iterBest = best
            var iterScore = -INF
            var alpha = -INF
            var aborted = false
            val ordered = if (depth == 1) rootCols.toList() else
                listOf(best) + rootCols.filter { it != best }
            for (c in ordered) {
                if (depth > 1 && System.nanoTime() > deadline) { aborted = true; break }
                val move = possible and COL_MASK[c]
                if (move == 0L) continue
                val newMask = mask or move
                val score: Long = try {
                    when {
                        aligned(pos or move) -> WIN_SCORE - 1
                        newMask == BOARD_MASK -> 0L
                        else -> -negamax(oppPos, newMask, depth - 1, -INF, -alpha, 1, deadline)
                    }
                } catch (_: TimeUp) {
                    aborted = true
                    break
                }
                if (score > iterScore) { iterScore = score; iterBest = c }
                if (score > alpha) alpha = score
                if (iterScore >= WIN_SCORE - 100) break
            }
            if (!aborted && iterScore > -INF) {
                best = iterBest
                bestScore = iterScore
                completedDepth = depth
            }
            if (aborted) break
            if (bestScore >= WIN_SCORE - 100) break
            if (bestScore <= -WIN_SCORE + 100) break
            if (completedDepth > 0 && System.nanoTime() >= deadline) break
        }
        return best
    }

    private fun aligned(pos: Long): Boolean {
        // 竖向（shift 1）
        var m = pos and (pos ushr 1)
        if (m and (m ushr 2) != 0L) return true
        // 横向（shift 7）
        m = pos and (pos ushr 7)
        if (m and (m ushr 14) != 0L) return true
        // 主对角（shift 6）
        m = pos and (pos ushr 6)
        if (m and (m ushr 12) != 0L) return true
        // 副对角（shift 8）
        m = pos and (pos ushr 8)
        if (m and (m ushr 16) != 0L) return true
        return false
    }

    private fun ttIndex(key: Long): Int = ((key xor (key ushr 32)).toInt()) and TT_MASK

    private fun negamax(
        pos: Long,
        mask: Long,
        depth: Int,
        alpha0: Long,
        beta0: Long,
        ply: Int,
        deadline: Long
    ): Long {
        nodes++
        if ((nodes and 4095) == 0 && System.nanoTime() > deadline) throw TimeUp()
        val possible = (mask + BOTTOM_MASK) and BOARD_MASK
        if (possible == 0L) return 0L
        val oppPos = mask xor pos

        // 己方一步成四（必查，否则深度 0 的静态评估无法识别立即胜）。
        for (c in CENTER_ORDER) {
            val move = possible and COL_MASK[c]
            if (move != 0L && aligned(pos or move)) return WIN_SCORE - ply
        }

        if (depth <= 0) return evaluate(pos, mask)

        val key = pos + mask + BOTTOM_MASK
        val idx = ttIndex(key)
        var alpha = alpha0
        var beta = beta0
        val alphaOrig = alpha
        var ttCol = -1
        if (ttGen[idx] == ttCurrent && ttKey[idx] == key) {
            if (ttDepth[idx] >= depth) {
                val s = ttScore[idx]
                when (ttFlag[idx]) {
                    0 -> return s
                    1 -> if (s > alpha) alpha = s
                    2 -> if (s < beta) beta = s
                }
                if (alpha >= beta) return s
            }
            ttCol = ttMove[idx]
        }

        // 对方下一步的立即胜列 → 当前必须封堵，否则下一手直接输。
        val mustBlock = ArrayList<Int>(2)
        for (c in CENTER_ORDER) {
            val move = possible and COL_MASK[c]
            if (move != 0L && aligned(oppPos or move)) mustBlock.add(c)
        }
        val cols: List<Int> = if (mustBlock.isNotEmpty()) {
            if (ttCol >= 0 && ttCol in mustBlock) listOf(ttCol) + mustBlock.filter { it != ttCol }
            else mustBlock
        } else if (ttCol >= 0 && possible and COL_MASK[ttCol] != 0L) {
            listOf(ttCol) + CENTER_ORDER.filter { it != ttCol }
        } else {
            CENTER_ORDER.toList()
        }

        var bestScore = -INF
        var bestCol = -1
        for (c in cols) {
            val move = possible and COL_MASK[c]
            if (move == 0L) continue
            val newMask = mask or move
            val score: Long = if (newMask == BOARD_MASK) 0L
            else -negamax(oppPos, newMask, depth - 1, -beta, -alpha, ply + 1, deadline)
            if (score > bestScore) { bestScore = score; bestCol = c }
            if (score > alpha) alpha = score
            if (alpha >= beta) break
        }
        if (bestCol >= 0) {
            if (ttGen[idx] != ttCurrent || ttKey[idx] != key || ttDepth[idx] <= depth) {
                ttGen[idx] = ttCurrent
                ttKey[idx] = key
                ttDepth[idx] = depth
                ttScore[idx] = bestScore
                ttFlag[idx] = when {
                    bestScore <= alphaOrig -> 2
                    bestScore >= beta -> 1
                    else -> 0
                }
                ttMove[idx] = bestCol
            }
        }
        return bestScore
    }

    /** 69 个四格窗口评分 + 中列控制（当前走子方视角）。 */
    private fun evaluate(pos: Long, mask: Long): Long {
        val opp = mask xor pos
        var score = 0L
        for (line in WIN_LINES) {
            val my = java.lang.Long.bitCount(line and pos)
            val his = java.lang.Long.bitCount(line and opp)
            if (his == 0) score += LINE_WEIGHT[my]
            if (my == 0) score -= LINE_WEIGHT[his]
        }
        score += (java.lang.Long.bitCount(pos and COL_MASK[3]) -
            java.lang.Long.bitCount(opp and COL_MASK[3])) * 6L
        return score
    }

    private class TimeUp : RuntimeException(null, null, false, false)
}