package com.example.xiangqi.games.connect6

/**
 * 六子棋内置 AI（不依赖外部进程）。
 *
 * 六子棋每回合下两子，真正的胜负手不是单点贪心，而是“这一对子落完能不能直接连六 /
 * 能不能挡住对手下一回合两子连六 / 能不能造出对手两子堵不完的多重威胁”。
 * 本轮重写为组合战术搜索：
 *  1. 单子立即成六 → 直接赢；对手单子成六点 → 两子全堵（多个则堵最优的两个）；
 *  2. 枚举高价值候选点两两组合（含双方 4 子 + 2 空的必争点），逐对模拟；
 *  3. 落完两子若已连六直接返回；否则统计己方成六点、4+2 杀窗，并检查对手是否还留有
 *     下一回合“两子连六”的窗口；综合全盘六格窗口棋型评分选最优组合；
 *  4. 全盘评估预计算全部 6 格线窗口，比旧版单点评分更能识别跨回合的潜在杀棋。
 */
object Connect6Ai {

    const val SIZE = Connect6GameManager.SIZE
    private val DIRS = arrayOf(intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1))
    private const val WIN = 50_000_000L
    private const val FIVE = 1_600_000L    // 6 格窗口里已有 5 子，下一手成六
    private const val FOUR = 16_000L
    private const val THREE = 1_100L
    private const val TWO = 80L
    private const val ONE = 5L
    private const val INF = 1_000_000_000L

    /** 预计算所有长度 6 的连续窗口（横、竖、两条斜线），共 700+ 个。 */
    private val WINDOWS: Array<IntArray> = run {
        val list = ArrayList<IntArray>()
        fun addWindow(r0: Int, c0: Int, dr: Int, dc: Int) {
            val w = IntArray(6)
            for (k in 0 until 6) w[k] = (r0 + dr * k) * SIZE + (c0 + dc * k)
            list.add(w)
        }
        for (r in 0 until SIZE) for (c in 0..SIZE - 6) addWindow(r, c, 0, 1)
        for (c in 0 until SIZE) for (r in 0..SIZE - 6) addWindow(r, c, 1, 0)
        for (r in 0..SIZE - 6) for (c in 0..SIZE - 6) addWindow(r, c, 1, 1)
        for (r in 0..SIZE - 6) for (c in 5 until SIZE) addWindow(r, c, 1, -1)
        list.toTypedArray()
    }

    private val LINE_WEIGHT = longArrayOf(0L, ONE, TWO, THREE, FOUR, FIVE, WIN / 2)

    /**
     * 返回本回合应下的 1~2 手（按顺序）。board 为 CharArray，'X' 黑、'O' 白、' ' 空。
     * 不修改传入的 board。
     * @param remaining 本回合还需下几子（黑棋首手为 1，其余为 2）。
     */
    fun bestMoves(
        board: Array<CharArray>,
        side: Char,
        remaining: Int
    ): List<Pair<Int, Int>> {
        if (remaining <= 0) return emptyList()
        val left = remaining.coerceAtMost(2)
        val opp = if (side == Connect6GameManager.BLACK) Connect6GameManager.WHITE else Connect6GameManager.BLACK
        var stones = 0
        for (row in board) for (ch in row) if (ch != Connect6GameManager.EMPTY) stones++
        if (stones == 0) return listOf((SIZE / 2) to (SIZE / 2)).take(left)

        val work = Array(SIZE) { board[it].clone() }

        // 1. 己方一步成六：直接下（若只剩一手或只有一个成六点，下一手即胜，无需再补第二子）。
        val myWins = winningPoints(work, side)
        if (myWins.isNotEmpty()) {
            return if (left >= 2 && myWins.size >= 2) myWins.take(2) else listOf(myWins.first())
        }

        // 2. 对方一步成六：必须用本回合的棋子封堵。
        val oppWins = winningPoints(work, opp)
        if (oppWins.isNotEmpty()) {
            if (left == 1) return listOf(oppWins.first())
            if (oppWins.size >= 2) return oppWins.take(2)
            val block = oppWins.first()
            work[block.first][block.second] = side
            val second = chooseBestSingle(work, side, opp) ?: firstEmpty(work)
            return if (second != null) listOf(block, second) else listOf(block)
        }

        // 3. 黑棋首手或只剩一手：单点搜索；正常两子回合：组合战术搜索。
        if (left == 1) {
            val one = chooseBestSingle(work, side, opp) ?: firstEmpty(work) ?: return emptyList()
            return listOf(one)
        }
        val pair = chooseBestPair(work, side, opp) ?: run {
            val a = firstEmpty(work) ?: return emptyList()
            work[a.first][a.second] = side
            val b = firstEmpty(work) ?: a
            listOf(a, b)
        }
        return pair
    }

    /** 兼容旧单步兜底调用：返回本回合第一手。 */
    fun bestMove(board: Array<CharArray>, side: Char, remaining: Int = 2): Pair<Int, Int>? =
        bestMoves(board, side, remaining).firstOrNull()

    /**
     * 单子选择（首手 / 封堵后只剩一子 / 兼容接口）：对前 20 个候选模拟落子，
     * 检查己方下一回合成六潜力与是否给对手留下两子杀窗。
     */
    private fun chooseBestSingle(board: Array<CharArray>, side: Char, opp: Char): Pair<Int, Int>? {
        val cands = candidatePoints(board, side, opp, limit = 20, extra = null)
        if (cands.isEmpty()) return firstEmpty(board)
        var best = cands.first().first
        var bestScore = Long.MIN_VALUE
        for ((p, base) in cands) {
            board[p.first][p.second] = side
            val myWins = countWinningPoints(board, side, 2)
            val myF42 = countFourTwoWindows(board, side, 2)
            val oppF42 = countFourTwoWindows(board, opp, 0)
            val oppWins = countWinningPoints(board, opp, 1)
            var score = base * 2 + evaluate(board, side)
            score += myWins * (FIVE * 2) + myF42 * (FIVE / 2)
            if (oppWins > 0) score -= WIN / 2
            if (oppF42 > 0) score -= WIN / 2
            board[p.first][p.second] = Connect6GameManager.EMPTY
            if (score > bestScore) { bestScore = score; best = p }
        }
        return best
    }

    /**
     * 两子组合搜索：候选点两两配对模拟。核心判定优先级：
     *  落完直接连六 > 对手仍有下一回合两子连六窗口（必须避免）> 己方多重成六威胁 > 静态棋型。
     */
    private fun chooseBestPair(board: Array<CharArray>, side: Char, opp: Char): List<Pair<Int, Int>>? {
        // 必争点：双方 4 子 + 2 空的窗口，这些格子即使静态分不高也必须进入候选。
        val tactical = ArrayList<Pair<Int, Int>>()
        collectFourTwoCells(board, opp, tactical) // 对手下一回合能连六的窗口：必须拆
        collectFourTwoCells(board, side, tactical) // 己方正准备连六的窗口：可补
        val cands = candidatePoints(board, side, opp, limit = 16, extra = tactical)
        if (cands.isEmpty()) return null
        if (cands.size == 1) {
            val a = cands.first().first
            board[a.first][a.second] = side
            val second = chooseBestSingle(board, side, opp) ?: firstEmpty(board)
            board[a.first][a.second] = Connect6GameManager.EMPTY
            return if (second != null && second != a) listOf(a, second) else listOf(a)
        }

        var bestPair: List<Pair<Int, Int>>? = null
        var bestScore = Long.MIN_VALUE
        val m = cands.size
        for (i in 0 until m) {
            val a = cands[i].first
            val ar = a.first; val ac = a.second
            board[ar][ac] = side
            for (j in i + 1 until m) {
                val b = cands[j].first
                val br = b.first; val bc = b.second
                if (board[br][bc] != Connect6GameManager.EMPTY) continue
                board[br][bc] = side

                // 落完直接连六（包括 4+2 窗口两子补全）——本回合直接获胜。
                if (hasSixAt(board, ar, ac, side) || hasSixAt(board, br, bc, side)) {
                    board[br][bc] = Connect6GameManager.EMPTY
                    board[ar][ac] = Connect6GameManager.EMPTY
                    return listOf(a, b)
                }

                val myWins = countWinningPoints(board, side, 4)
                val myF42 = countFourTwoWindows(board, side, 4)
                val oppWins = countWinningPoints(board, opp, 2)
                val oppF42 = countFourTwoWindows(board, opp, 3)

                var score = evaluate(board, side)
                score += (cands[i].second + cands[j].second) / 3
                // 己方多威胁：对手只有两子，3 个以上独立威胁基本无解。
                val threats = (myWins + myF42).coerceAtMost(4)
                score += when (threats) {
                    4 -> WIN * 3 / 4
                    3 -> WIN / 2
                    2 -> WIN / 6
                    1 -> FIVE / 2
                    else -> 0L
                }
                // 对手仍有立即成六点或“两子连六窗口”：下回合会被直接带走，重罚。
                if (oppWins > 0) score -= WIN / 2 * oppWins
                if (oppF42 > 0) score -= WIN * 2 / 5 * oppF42

                board[br][bc] = Connect6GameManager.EMPTY
                if (score > bestScore) {
                    bestScore = score
                    bestPair = listOf(a, b)
                }
            }
            board[ar][ac] = Connect6GameManager.EMPTY
        }
        return bestPair
    }

    /** 收集候选点：静态进攻+防守前 limit 名，再合并 tactical 必争点。 */
    private fun candidatePoints(
        board: Array<CharArray>,
        side: Char,
        opp: Char,
        limit: Int,
        extra: List<Pair<Int, Int>>?
    ): List<Pair<Pair<Int, Int>, Long>> {
        val center = (SIZE - 1) / 2f
        val seen = HashSet<Int>()
        val cands = ArrayList<Pair<Pair<Int, Int>, Long>>()
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            if (board[r][c] != Connect6GameManager.EMPTY) continue
            if (!hasNeighbor(board, r, c, 2)) continue
            val attack = pointScore(board, r, c, side)
            val defend = pointScore(board, r, c, opp)
            val bias = ((SIZE - 1) - (kotlin.math.abs(r - center) + kotlin.math.abs(c - center))).toLong()
            val sc = attack + defend * 11 / 10 + bias
            seen.add(r * SIZE + c)
            cands.add((r to c) to sc)
        }
        if (cands.isEmpty()) return emptyList()
        cands.sortByDescending { it.second }
        val out = ArrayList<Pair<Pair<Int, Int>, Long>>()
        out.addAll(cands.take(limit))
        if (extra != null) {
            for (p in extra) {
                if (out.size >= limit + 10) break
                if (board[p.first][p.second] != Connect6GameManager.EMPTY) continue
                val key = p.first * SIZE + p.second
                if (!seen.add(key)) continue
                val attack = pointScore(board, p.first, p.second, side)
                val defend = pointScore(board, p.first, p.second, opp)
                out.add(p to (attack + defend * 11 / 10))
            }
        }
        return out
    }

    private fun firstEmpty(board: Array<CharArray>): Pair<Int, Int>? {
        val mid = SIZE / 2
        if (board[mid][mid] == Connect6GameManager.EMPTY) return mid to mid
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            if (board[r][c] == Connect6GameManager.EMPTY) return r to c
        }
        return null
    }

    private fun winningPoints(board: Array<CharArray>, side: Char): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            if (board[r][c] != Connect6GameManager.EMPTY) continue
            if (!hasNeighbor(board, r, c, 2)) continue
            board[r][c] = side
            val win = hasSixAt(board, r, c, side)
            board[r][c] = Connect6GameManager.EMPTY
            if (win) out.add(r to c)
        }
        out.sortByDescending { pointScore(board, it.first, it.second, side) }
        return out
    }

    private fun countWinningPoints(board: Array<CharArray>, side: Char, cap: Int): Int {
        var count = 0
        for (r in 0 until SIZE) for (c in 0 until SIZE) {
            if (board[r][c] != Connect6GameManager.EMPTY) continue
            // 快速过滤：四邻域完全没有同色棋子不可能成六
            if (!hasNeighborOf(board, r, c, side, 3)) continue
            board[r][c] = side
            val win = hasSixAt(board, r, c, side)
            board[r][c] = Connect6GameManager.EMPTY
            if (win) {
                count++
                if (cap > 0 && count >= cap) return count
            }
        }
        return count
    }

    /** 统计“4 子 + 2 空”的 6 格窗口数量（下回合两子可直接连六）。cap<=0 表示不限。 */
    private fun countFourTwoWindows(board: Array<CharArray>, side: Char, cap: Int): Int {
        var count = 0
        for (w in WINDOWS) {
            var own = 0
            var empty = 0
            var blocked = false
            for (idx in w) {
                val ch = board[idx / SIZE][idx % SIZE]
                when (ch) {
                    side -> own++
                    Connect6GameManager.EMPTY -> empty++
                    else -> { blocked = true; break }
                }
            }
            if (!blocked && own == 4 && empty == 2) {
                count++
                if (cap > 0 && count >= cap) return count
            }
        }
        return count
    }

    private fun collectFourTwoCells(board: Array<CharArray>, side: Char, out: MutableList<Pair<Int, Int>>) {
        for (w in WINDOWS) {
            var own = 0
            var empty = 0
            var blocked = false
            for (idx in w) {
                val ch = board[idx / SIZE][idx % SIZE]
                when (ch) {
                    side -> own++
                    Connect6GameManager.EMPTY -> empty++
                    else -> { blocked = true; break }
                }
            }
            if (!blocked && own == 4 && empty == 2) {
                for (idx in w) {
                    if (board[idx / SIZE][idx % SIZE] == Connect6GameManager.EMPTY) {
                        out.add((idx / SIZE) to (idx % SIZE))
                    }
                }
            }
        }
    }

    private fun hasNeighbor(board: Array<CharArray>, r: Int, c: Int, radius: Int): Boolean {
        for (dr in -radius..radius) for (dc in -radius..radius) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr; val cc = c + dc
            if (rr in 0 until SIZE && cc in 0 until SIZE && board[rr][cc] != Connect6GameManager.EMPTY) return true
        }
        return false
    }

    private fun hasNeighborOf(board: Array<CharArray>, r: Int, c: Int, side: Char, radius: Int): Boolean {
        for (dr in -radius..radius) for (dc in -radius..radius) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr; val cc = c + dc
            if (rr in 0 until SIZE && cc in 0 until SIZE && board[rr][cc] == side) return true
        }
        return false
    }

    private fun hasSixAt(board: Array<CharArray>, r: Int, c: Int, side: Char): Boolean {
        for ((dr, dc) in DIRS) {
            var n = 1
            var rr = r + dr; var cc = c + dc
            while (rr in 0 until SIZE && cc in 0 until SIZE && board[rr][cc] == side) { n++; rr += dr; cc += dc }
            rr = r - dr; cc = c - dc
            while (rr in 0 until SIZE && cc in 0 until SIZE && board[rr][cc] == side) { n++; rr -= dr; cc -= dc }
            if (n >= 6) return true
        }
        return false
    }

    /** 全盘评估：预计算的 6 格连续窗口，己方无阻挡窗口加分、对方无阻挡窗口扣分。 */
    private fun evaluate(board: Array<CharArray>, side: Char): Long {
        val opp = if (side == Connect6GameManager.BLACK) Connect6GameManager.WHITE else Connect6GameManager.BLACK
        var score = 0L
        for (w in WINDOWS) {
            var my = 0
            var his = 0
            for (idx in w) {
                val ch = board[idx / SIZE][idx % SIZE]
                if (ch == side) my++ else if (ch == opp) his++
            }
            if (his == 0 && my > 0) score += LINE_WEIGHT[my]
            else if (my == 0 && his > 0) score -= LINE_WEIGHT[his] * 115 / 100
        }
        return score
    }

    /** 临时在 (r,c) 落 side，按 4 个方向、所有“覆盖落点的 6 格窗口”计算棋型分。 */
    private fun pointScore(board: Array<CharArray>, r: Int, c: Int, side: Char): Long {
        board[r][c] = side
        var total = 0L
        for ((dr, dc) in DIRS) {
            val chars = CharArray(11)
            for (k in -5..5) {
                val rr = r + dr * k; val cc = c + dc * k
                chars[k + 5] = when {
                    rr !in 0 until SIZE || cc !in 0 until SIZE -> '#'
                    board[rr][cc] == side -> '1'
                    board[rr][cc] == Connect6GameManager.EMPTY -> '0'
                    else -> '#'
                }
            }
            var run = 1
            var i = 4
            while (i >= 0 && chars[i] == '1') { run++; i-- }
            i = 6
            while (i <= 10 && chars[i] == '1') { run++; i++ }
            if (run >= 6) { total += WIN; continue }
            for (st in 0..5) {
                var own = 0; var blocked = false
                for (k in 0 until 6) {
                    val ch = chars[st + k]
                    if (ch == '#') { blocked = true; break }
                    if (ch == '1') own++
                }
                if (blocked) continue
                total += LINE_WEIGHT[own]
            }
        }
        board[r][c] = Connect6GameManager.EMPTY
        return total
    }
}