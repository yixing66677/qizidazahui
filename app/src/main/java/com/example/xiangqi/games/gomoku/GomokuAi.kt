package com.example.xiangqi.games.gomoku

/**
 * 五子棋内置 AI（不依赖外部进程）。
 *
 * 本轮大幅升级：
 *  1. 全棋线棋型评估：扫描横/竖/两条斜线的完整棋线，精确识别成五、活四、冲四（含跳四）、
 *     活三（含跳三）、眠三、活二等，比旧版 5 格窗口更接近人类棋感；
 *  2. 候选点生成带“己方成五 / 对方成五”检测，强制应对杀棋与必挡点；
 *  3. 迭代加深 Alpha-Beta + Zobrist 置换表，默认搜索到 6~8 层（受 1.2 秒时间上限保护）；
 *  4. 落子排序综合进攻棋型 + 防守棋型 + 中心权重，兼顾连珠禁手回调过滤。
 */
object GomokuAi {

    private val DIRS = arrayOf(
        intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1)
    )

    private const val WIN_SCORE = 100_000_000L
    private const val EVAL_WIN = 20_000_000L
    private const val OPEN_FOUR = 1_500_000L
    private const val FOUR = 180_000L
    private const val OPEN_THREE = 32_000L
    private const val BROKEN_THREE = 8_500L
    private const val OPEN_TWO = 650L
    private const val SLEEP_TWO = 60L
    private const val ONE = 8L
    private const val INF = 1_000_000_000L

    /** 搜索时间上限，默认约 1.2 秒；单元测试可传更小值。 */
    const val DEFAULT_TIME_MS = 1200L
    private const val MAX_DEPTH = 8
    private const val VCF_DEPTH = 10
    private const val TT_SIZE = 1 shl 16
    private const val TT_MASK = TT_SIZE - 1

    private data class Line(val r0: Int, val c0: Int, val dr: Int, val dc: Int, val len: Int)

    private val lineCache = HashMap<Int, List<Line>>()

    private fun linesFor(n: Int): List<Line> = lineCache.getOrPut(n) {
        val out = ArrayList<Line>()
        for (r in 0 until n) out.add(Line(r, 0, 0, 1, n))
        for (c in 0 until n) out.add(Line(0, c, 1, 0, n))
        // 主对角线（左上到右下）
        for (c0 in 0..n - 5) out.add(Line(0, c0, 1, 1, n - c0))
        for (r0 in 1..n - 5) out.add(Line(r0, 0, 1, 1, n - r0))
        // 副对角线（右上到左下）
        for (c0 in 4 until n) out.add(Line(0, c0, 1, -1, c0 + 1))
        for (r0 in 1..n - 5) out.add(Line(r0, n - 1, 1, -1, n - r0))
        out
    }

    /**
     * 返回 AI 建议落点 (row,col)；无可行点返回 null。
     * @param forbidden 连珠禁手判断：返回 true 的点不会被选择，也不会被搜索。
     */
    fun bestMove(
        board: Array<CharArray>,
        aiSide: Char,
        timeMs: Long = DEFAULT_TIME_MS,
        forbidden: ((Int, Int) -> Boolean)? = null
    ): Pair<Int, Int>? {
        // 兼容旧回调：旧回调只描述“AI 当前这一方”的禁手，递归对手不应套用。
        return searchBest(board, aiSide, timeMs) { side, r, c ->
            side == aiSide && forbidden?.invoke(r, c) == true
        }
    }

    /**
     * 带阵营的禁手回调：黑方禁手只限制黑棋，白棋在连珠中不受禁手限制。
     * 供界面层在连珠规则下给双方正确判定禁手。
     */
    fun bestMoveWithForbidden(
        board: Array<CharArray>,
        aiSide: Char,
        timeMs: Long = DEFAULT_TIME_MS,
        forbiddenBySide: (Char, Int, Int) -> Boolean
    ): Pair<Int, Int>? {
        return searchBest(board, aiSide, timeMs) { side, r, c -> forbiddenBySide(side, r, c) }
    }

    private fun searchBest(
        board: Array<CharArray>,
        aiSide: Char,
        timeMs: Long,
        banned: (Char, Int, Int) -> Boolean
    ): Pair<Int, Int>? {
        val n = board.size
        val opp = GomokuRule.opponent(aiSide)

        var stones = 0
        var fallback: Pair<Int, Int>? = null
        for (r in 0 until n) for (c in 0 until n) {
            if (board[r][c] != GomokuRule.EMPTY) stones++
            else if (fallback == null && !banned(aiSide, r, c)) fallback = r to c
        }
        if (stones == 0) {
            if (!banned(aiSide, n / 2, n / 2)) return n / 2 to n / 2
            return fallback
        }
        if (fallback == null) return null

        // 1. 己方一步成五，直接走。
        val myWin = findImmediateWins(board, aiSide, banned)
        if (myWin.isNotEmpty()) return centerMost(myWin, n)

        val deadline = System.nanoTime() + timeMs.coerceAtLeast(10L) * 1_000_000L
        val searcher = Searcher(board, aiSide, banned, deadline)

        // 2. 对方一步成五：必须封堵；若有两个成五点只能尽量选择更好的一个。
        val oppWin = findImmediateWins(board, opp, banned)
        val root: List<Pair<Int, Int>> = if (oppWin.isNotEmpty()) {
            oppWin.sortedByDescending { p ->
                searcher.staticPointScore(p.first, p.second, aiSide) + searcher.staticPointScore(p.first, p.second, opp)
            }
        } else {
            searcher.rootCandidates(limit = 18)
        }
        if (root.isEmpty()) return fallback
        // 3. 连续冲四算杀（VCF）：在不违反禁手的前提下，用死亡四/活四连将强制成五。
        if (oppWin.isEmpty()) {
            searcher.findVcfWin()?.let { return it }
        }
        return searcher.searchRoot(root, fallback)
    }

    private fun centerMost(list: List<Pair<Int, Int>>, n: Int): Pair<Int, Int> {
        val mid = (n - 1) / 2.0
        return list.minByOrNull { (r, c) ->
            val dr = r - mid
            val dc = c - mid
            dr * dr + dc * dc
        } ?: list.first()
    }

    private fun findImmediateWins(
        board: Array<CharArray>,
        side: Char,
        banned: (Char, Int, Int) -> Boolean
    ): List<Pair<Int, Int>> {
        val n = board.size
        val out = ArrayList<Pair<Int, Int>>()
        for (r in 0 until n) for (c in 0 until n) {
            if (board[r][c] != GomokuRule.EMPTY || banned(side, r, c)) continue
            if (!hasSideNeighbor(board, r, c, side, 2)) continue
            board[r][c] = side
            val win = checkFive(board, r, c, side)
            board[r][c] = GomokuRule.EMPTY
            if (win) out.add(r to c)
        }
        return out
    }

    private fun hasNeighbor(board: Array<CharArray>, r: Int, c: Int, radius: Int): Boolean {
        val n = board.size
        for (dr in -radius..radius) for (dc in -radius..radius) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr; val cc = c + dc
            if (rr in 0 until n && cc in 0 until n && board[rr][cc] != GomokuRule.EMPTY) return true
        }
        return false
    }

    private fun hasSideNeighbor(board: Array<CharArray>, r: Int, c: Int, side: Char, radius: Int): Boolean {
        val n = board.size
        for (dr in -radius..radius) for (dc in -radius..radius) {
            if (dr == 0 && dc == 0) continue
            val rr = r + dr; val cc = c + dc
            if (rr in 0 until n && cc in 0 until n && board[rr][cc] == side) return true
        }
        return false
    }

    private fun checkFive(board: Array<CharArray>, r: Int, c: Int, side: Char): Boolean {
        for ((dr, dc) in DIRS) {
            var cnt = 1
            var rr = r + dr; var cc = c + dc
            while (GomokuRule.inBoard(board, rr, cc) && board[rr][cc] == side) { cnt++; rr += dr; cc += dc }
            rr = r - dr; cc = c - dc
            while (GomokuRule.inBoard(board, rr, cc) && board[rr][cc] == side) { cnt++; rr -= dr; cc -= dc }
            if (cnt >= 5) return true
        }
        return false
    }

    /**
     * 单个棋子线型打分：输入带两端哨兵 '2' 的字符数组，'1'=己方，'0'=空，'2'=对方/边界。
     * 这是整个评估函数的核心：滑动 5 格窗口统计成五/成四点，再用 6 格棋型识别活三、跳三、
     * 活二与眠二；比旧版只看 5 格窗口能更早发现跳四、双三这类杀棋。
     */
    private fun scorePattern(c: CharArray, total: Int): Long {
        // 成五 / 成四点（每个 5 格窗口里 4 己 1 空且无阻挡）
        var winMask = 0
        var fourThreats = 0
        val last5 = total - 5
        for (st in 0..last5) {
            var ones = 0
            var zeros = 0
            var emptyPos = -1
            var blocked = false
            for (k in 0 until 5) {
                when (c[st + k]) {
                    '1' -> ones++
                    '0' -> { zeros++; emptyPos = st + k }
                    else -> { blocked = true; break }
                }
            }
            if (blocked) continue
            if (ones == 5) return EVAL_WIN
            if (ones == 4 && zeros == 1) {
                fourThreats++
                winMask = winMask or (1 shl (emptyPos and 31))
            }
        }
        var score = 0L
        if (fourThreats > 0) {
            score += if (Integer.bitCount(winMask) >= 2) OPEN_FOUR else FOUR
        }

        // 6 格棋型
        val last6 = total - 6
        if (last6 >= 0) {
            for (st in 0..last6) {
                val a = c[st]; val b = c[st + 1]; val d = c[st + 2]
                val e = c[st + 3]; val f = c[st + 4]; val g = c[st + 5]
                // 活三：两端都能做成活四
                if ((a == '0' && b == '1' && d == '1' && e == '1' && f == '0' && g == '0') ||
                    (a == '0' && b == '0' && d == '1' && e == '1' && f == '1' && g == '0') ||
                    (a == '0' && b == '1' && d == '1' && e == '0' && f == '1' && g == '0') ||
                    (a == '0' && b == '1' && d == '0' && e == '1' && f == '1' && g == '0')
                ) {
                    score += OPEN_THREE
                    continue
                }
                // 跳三/眠三（一端被堵但仍有四威胁）
                if ((a == '2' && b == '1' && d == '1' && e == '1' && f == '0' && g == '0') ||
                    (a == '0' && b == '0' && d == '1' && e == '1' && f == '1' && g == '2') ||
                    (a == '2' && b == '1' && d == '1' && e == '0' && f == '1' && g == '0') ||
                    (a == '0' && b == '1' && d == '0' && e == '1' && f == '1' && g == '2') ||
                    (a == '2' && b == '1' && d == '0' && e == '1' && f == '1' && g == '0') ||
                    (a == '0' && b == '1' && d == '1' && e == '0' && f == '1' && g == '2') ||
                    (a == '0' && b == '1' && d == '0' && e == '1' && f == '0' && g == '1')
                ) {
                    score += BROKEN_THREE
                    continue
                }
                // 活二
                if ((a == '0' && b == '0' && d == '1' && e == '1' && f == '0' && g == '0') ||
                    (a == '0' && b == '1' && d == '1' && e == '0' && f == '0' && g == '0') ||
                    (a == '0' && b == '0' && d == '0' && e == '1' && f == '1' && g == '0') ||
                    (a == '0' && b == '1' && d == '0' && e == '1' && f == '0' && g == '0') ||
                    (a == '0' && b == '0' && d == '1' && e == '0' && f == '1' && g == '0')
                ) {
                    score += OPEN_TWO
                } else if ((a == '2' && b == '1' && d == '1' && e == '0' && f == '0' && g == '0') ||
                    (a == '0' && b == '0' && d == '0' && e == '1' && f == '1' && g == '2') ||
                    (a == '0' && b == '1' && d == '0' && e == '1' && f == '0' && g == '0')
                ) {
                    score += SLEEP_TWO
                }
            }
        }
        // 单子价值（避免只数大棋型导致开局偏好畸形）
        for (i in 0 until total) if (c[i] == '1') score += ONE
        return score
    }

    private class Searcher(
        val board: Array<CharArray>,
        val aiSide: Char,
        val banned: (Char, Int, Int) -> Boolean,
        val deadline: Long
    ) {
        val n = board.size
        val oppSide = GomokuRule.opponent(aiSide)
        val lines = linesFor(n)
        val scratch = CharArray(13)
        val evalBuf = CharArray(n + 2)
        var nodes = 0
        val killer = Array(64) { IntArray(2) { -1 } }
        val hist = IntArray(n * n)
        var vcfNodes = 0
        var vcfDeadlineNs = 0L

        lateinit var zPiece: Array<Array<LongArray>>
        var zSideKey = 0L
        var hash = 0L
        init {
            initZobrist()
            hash = computeHash()
        }

        private fun initZobrist() {
            zPiece = Array(n) { Array(n) { LongArray(2) } }
            var s = 0x9E3779B97F4A7C15UL.toLong()
            for (r in 0 until n) for (c in 0 until n) for (k in 0..1) {
                s = s * 6364136223846793005L + 1442695040888963407L
                zPiece[r][c][k] = s
            }
            s = s * 6364136223846793005L + 1442695040888963407L
            zSideKey = s
        }

        private fun sideIdx(p: Char): Int = if (p == aiSide) 0 else 1

        private fun computeHash(): Long {
            var h = 0L
            for (r in 0 until n) for (c in 0 until n) {
                val p = board[r][c]
                if (p == aiSide || p == oppSide) h = h xor zPiece[r][c][sideIdx(p)]
            }
            return h
        }

        fun staticPointScore(r: Int, c: Int, side: Char): Long {
            var total = 0L
            for ((dr, dc) in DIRS) total += lineThrough(r, c, dr, dc, side)
            return total
        }

        private fun lineThrough(r: Int, c: Int, dr: Int, dc: Int, side: Char): Long {
            // scratch 共 13 格：索引 0 与 12 为边界哨兵，真实线为 -5..5
            scratch[0] = '2'; scratch[12] = '2'
            var idx = 1
            for (k in -5..5) {
                val rr = r + dr * k; val cc = c + dc * k
                scratch[idx++] = when {
                    k == 0 -> '1'
                    rr !in 0 until n || cc !in 0 until n -> '2'
                    board[rr][cc] == side -> '1'
                    board[rr][cc] == GomokuRule.EMPTY -> '0'
                    else -> '2'
                }
            }
            return scorePattern(scratch, 13)
        }

        private fun place(r: Int, c: Int, side: Char) {
            board[r][c] = side
            hash = hash xor zPiece[r][c][sideIdx(side)]
        }

        private fun unplace(r: Int, c: Int) {
            val side = board[r][c]
            hash = hash xor zPiece[r][c][sideIdx(side)]
            board[r][c] = GomokuRule.EMPTY
        }

        private fun winsAt(r: Int, c: Int, side: Char): Boolean = checkFive(board, r, c, side)

        private fun tick() {
            nodes++
            if ((nodes and 511) == 0 && System.nanoTime() > deadline) throw SearchAbort()
        }

        /** 根节点候选：按落子后进攻 + 防守棋型排序。 */
        fun rootCandidates(limit: Int): List<Pair<Int, Int>> {
            val center = (n - 1) / 2f
            val scored = ArrayList<Pair<Pair<Int, Int>, Long>>()
            var anyNeighbor = false
            for (r in 0 until n) for (c in 0 until n) {
                if (board[r][c] != GomokuRule.EMPTY || banned(aiSide, r, c)) continue
                if (!hasNeighbor(board, r, c, 2)) continue
                anyNeighbor = true
                val attack = staticPointScore(r, c, aiSide)
                val defend = if (banned(oppSide, r, c)) 0L else staticPointScore(r, c, oppSide)
                val bias = (n - 1 - (kotlin.math.abs(r - center) + kotlin.math.abs(c - center))).toLong()
                val score = attack + defend * 11 / 10 + bias * 2
                scored.add((r to c) to score)
            }
            if (!anyNeighbor) {
                val r = n / 2; val c = n / 2
                if (board[r][c] == GomokuRule.EMPTY && !banned(aiSide, r, c)) return listOf(r to c)
                return emptyList()
            }
            scored.sortWith(
                compareByDescending<Pair<Pair<Int, Int>, Long>> { it.second }.thenBy { (rc, _) ->
                    val dr = rc.first - center; val dc = rc.second - center
                    dr * dr + dc * dc
                }
            )
            return scored.take(limit).map { it.first }
        }

        /**
         * 搜索用候选生成：扫描邻域空点；若己方有一步成五则直接返回 null（调用方判胜）；
         * 若对方有一步成五则只返回封堵点（强制着法剪枝）。
         */
        private fun generateMoves(side: Char, limit: Int, ttCode: Int, ply: Int): List<Pair<Int, Int>>? {
            val opp = GomokuRule.opponent(side)
            val center = (n - 1) / 2f
            val scored = ArrayList<Pair<Pair<Int, Int>, Long>>()
            val oppWins = ArrayList<Pair<Int, Int>>()
            var anyNeighbor = false
            val k1 = if (ply in 0 until 64) killer[ply][0] else -1
            val k2 = if (ply in 0 until 64) killer[ply][1] else -1
            for (r in 0 until n) for (c in 0 until n) {
                if (board[r][c] != GomokuRule.EMPTY || banned(side, r, c)) continue
                if (!hasNeighbor(board, r, c, 2)) continue
                anyNeighbor = true
                val attack = staticPointScore(r, c, side)
                if (attack >= EVAL_WIN) return null
                val defend = if (banned(opp, r, c)) 0L else staticPointScore(r, c, opp)
                if (defend >= EVAL_WIN) oppWins.add(r to c)
                val bias = (n - 1 - (kotlin.math.abs(r - center) + kotlin.math.abs(c - center))).toLong()
                val code = r * n + c
                var sc = attack + defend * 11 / 10 + bias * 2
                if (code == ttCode) sc += 50_000_000L
                else if (code == k1) sc += 5_000_000L
                else if (code == k2) sc += 2_000_000L
                sc += hist[code].toLong()
                scored.add((r to c) to sc)
            }
            if (oppWins.isNotEmpty()) {
                if (oppWins.size == 1) return oppWins
                // 对方有两个成五点：只能堵一个，优先堵攻防价值高的
                return oppWins.sortedByDescending { p ->
                    staticPointScore(p.first, p.second, side) + staticPointScore(p.first, p.second, opp) +
                        (if (p.first * n + p.second == ttCode) 50_000_000L else 0L)
                }.take(limit)
            }
            if (!anyNeighbor) return emptyList()
            scored.sortWith(
                compareByDescending<Pair<Pair<Int, Int>, Long>> { it.second }.thenBy { (rc, _) ->
                    val dr = rc.first - center; val dc = rc.second - center
                    dr * dr + dc * dc
                }
            )
            return scored.take(limit).map { it.first }
        }

        private fun tickVcf() {
            vcfNodes++
            if (System.nanoTime() > vcfDeadlineNs) throw SearchAbort()
        }

        /** 落在 (r,c) 后，下一步己方立即成五的点（只可能位于经过 (r,c) 的四条线上）。 */
        private fun winPointsAfter(r: Int, c: Int, side: Char): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>(4)
            val seen = BooleanArray(n * n)
            for ((dr, dc) in DIRS) {
                for (k in -4..4) {
                    if (k == 0) continue
                    val rr = r + dr * k; val cc = c + dc * k
                    if (rr !in 0 until n || cc !in 0 until n) continue
                    if (board[rr][cc] != GomokuRule.EMPTY || banned(side, rr, cc)) continue
                    val key = rr * n + cc
                    if (seen[key]) continue
                    place(rr, cc, side)
                    val win = winsAt(rr, cc, side)
                    unplace(rr, cc)
                    if (win) { seen[key] = true; out.add(rr to cc) }
                }
            }
            return out
        }

        /** 生成所有“走完能形成冲四/活四”的候选，按威胁数与棋型排序。 */
        private fun collectFourMoves(side: Char): List<Pair<Int, Int>> {
            val scored = ArrayList<Pair<Pair<Int, Int>, Long>>()
            for (r in 0 until n) for (c in 0 until n) {
                if (board[r][c] != GomokuRule.EMPTY || banned(side, r, c)) continue
                if (!hasSideNeighbor(board, r, c, side, 2)) continue
                place(r, c, side)
                val next = winPointsAfter(r, c, side)
                unplace(r, c)
                if (next.isEmpty()) continue
                val attack = staticPointScore(r, c, side)
                val score = next.size * 1_000_000L + attack + (if (next.size >= 2) 30_000_000L else 0L)
                scored.add((r to c) to score)
            }
            scored.sortByDescending { it.second }
            return scored.map { it.first }
        }

        /**
         * 连续冲四算杀（VCF）：己方每一步都必须形成四（或直接成五），对手只能挡唯一成五点；
         * 若一手形成两个成五点（活四/双四）对手无法同时封堵即胜。被对手反成五、或对手封堵点本身被禁手，
         * 也按真实规则判断。
         */
        private fun vcf(side: Char, depth: Int): Boolean {
            tickVcf()
            if (findImmediateWins(board, side, banned).isNotEmpty()) return true
            if (depth <= 0) return false
            val opp = GomokuRule.opponent(side)
            val fours = collectFourMoves(side)
            for ((r, c) in fours) {
                tickVcf()
                place(r, c, side)
                val success = try {
                    if (winsAt(r, c, side)) true
                    else if (findImmediateWins(board, opp, banned).isNotEmpty()) false
                    else {
                        val next = winPointsAfter(r, c, side)
                        when {
                            next.size >= 2 -> true
                            next.size == 1 -> {
                                val (br, bc) = next[0]
                                if (banned(opp, br, bc)) true
                                else {
                                    place(br, bc, opp)
                                    try {
                                        if (winsAt(br, bc, opp)) false
                                        else vcf(side, depth - 1)
                                    } finally { unplace(br, bc) }
                                }
                            }
                            else -> false
                        }
                    }
                } finally {
                    unplace(r, c)
                }
                if (success) return true
            }
            return false
        }

        /** 根节点 VCF：返回一条能强制成五的起手；找不到或在预算内未算完返回 null。 */
        fun findVcfWin(): Pair<Int, Int>? {
            val now = System.nanoTime()
            if (now >= deadline) return null
            val remain = (deadline - now).coerceAtLeast(1L)
            vcfDeadlineNs = now + minOf(400_000_000L, remain * 2 / 5)
            if (vcfDeadlineNs > deadline) vcfDeadlineNs = deadline
            vcfNodes = 0
            try {
                val opp = oppSide
                val fours = collectFourMoves(aiSide)
                for ((r, c) in fours) {
                    tickVcf()
                    place(r, c, aiSide)
                    val win = try {
                        if (winsAt(r, c, aiSide)) true
                        else if (findImmediateWins(board, opp, banned).isNotEmpty()) false
                        else {
                            val next = winPointsAfter(r, c, aiSide)
                            when {
                                next.size >= 2 -> true
                                next.size == 1 -> {
                                    val (br, bc) = next[0]
                                    if (banned(opp, br, bc)) true
                                    else {
                                        place(br, bc, opp)
                                        try {
                                            if (winsAt(br, bc, opp)) false
                                            else vcf(aiSide, VCF_DEPTH - 1)
                                        } finally { unplace(br, bc) }
                                    }
                                }
                                else -> false
                            }
                        }
                    } finally {
                        unplace(r, c)
                    }
                    if (win) return r to c
                }
            } catch (_: SearchAbort) {
                return null
            }
            return null
        }

        fun searchRoot(rootCandidates: List<Pair<Int, Int>>, fallback: Pair<Int, Int>): Pair<Int, Int> {
            var best = rootCandidates.first()
            var bestScore = -INF
            var completedDepth = 0
            for (depth in 1..MAX_DEPTH) {
                var iterBest = best
                var iterScore = -INF
                var alpha = -INF
                var aborted = false
                val ordered = if (depth == 1) rootCandidates else
                    listOf(best) + rootCandidates.filter { it != best }
                for ((r, c) in ordered) {
                    if (System.nanoTime() > deadline && depth > 1) { aborted = true; break }
                    place(r, c, aiSide)
                    val score: Long
                    try {
                        score = if (winsAt(r, c, aiSide)) WIN_SCORE - 1
                        else -negamax(oppSide, depth - 1, -INF, -alpha, 1)
                    } catch (_: SearchAbort) {
                        unplace(r, c)
                        aborted = true
                        break
                    }
                    unplace(r, c)
                    if (score > iterScore) { iterScore = score; iterBest = r to c }
                    if (score > alpha) alpha = score
                    if (iterScore >= WIN_SCORE - 1000) break
                }
                if (!aborted && iterScore > -INF) {
                    best = iterBest
                    bestScore = iterScore
                    completedDepth = depth
                }
                if (aborted) break
                if (bestScore >= WIN_SCORE - 1000) break
                if (depth >= MAX_DEPTH) break
                if (completedDepth >= 1 && System.nanoTime() >= deadline) break
            }
            return if (best in rootCandidates) best else fallback
        }

        private fun negamax(side: Char, depth: Int, alpha0: Long, beta0: Long, ply: Int): Long {
            tick()
            if (depth <= 0) return evaluate(side)
            val opp = GomokuRule.opponent(side)
            val key = hash xor (if (side == aiSide) 0L else zSideKey)
            val idx = ((key xor (key ushr 32)).toInt()) and TT_MASK
            var alpha = alpha0
            var beta = beta0
            val alphaOrig = alpha
            var ttMoveR = -1
            var ttMoveC = -1
            if (ttKey[idx] == key && ttDepth[idx] >= 0) {
                val s = adjustFromTT(ttScore[idx], ply)
                when (ttFlag[idx]) {
                    0 -> return s
                    1 -> if (s > alpha) alpha = s
                    2 -> if (s < beta) beta = s
                }
                if (alpha >= beta) return s
                val mv = ttMove[idx]
                if (mv >= 0) { ttMoveR = mv / n; ttMoveC = mv % n }
            }

            val limit = if (depth >= 4) 10 else if (depth >= 2) 8 else 6
            val ttCode = if (ttMoveR >= 0) ttMoveR * n + ttMoveC else -1
            val rawMoves = generateMoves(side, limit, ttCode, ply) ?: return WIN_SCORE - (ply + 1)
            if (rawMoves.isEmpty()) return evaluate(side)
            val moves: List<Pair<Int, Int>> = if (ttMoveR >= 0 && rawMoves.any { it.first == ttMoveR && it.second == ttMoveC }) {
                listOf(ttMoveR to ttMoveC) + rawMoves.filter { !(it.first == ttMoveR && it.second == ttMoveC) }
            } else rawMoves

            var bestScore = -INF
            var bestMove: Pair<Int, Int>? = null
            var cutoff = false
            for ((r, c) in moves) {
                place(r, c, side)
                val score: Long = if (winsAt(r, c, side)) WIN_SCORE - (ply + 1)
                else -negamax(opp, depth - 1, -beta, -alpha, ply + 1)
                unplace(r, c)
                if (score > bestScore) { bestScore = score; bestMove = r to c }
                if (score > alpha) alpha = score
                if (alpha >= beta) {
                    cutoff = true
                    val code = r * n + c
                    if (ply in 0 until 64) {
                        val k = killer[ply]
                        if (k[0] != code) { k[1] = k[0]; k[0] = code }
                    }
                    hist[code] = (hist[code] + depth * depth).coerceAtMost(1_000_000)
                    break
                }
                if (alpha >= WIN_SCORE - 1000) break
            }
            if (bestMove != null && (!cutoff || bestScore >= beta0)) {
                val oldDepth = ttDepth[idx]
                if (ttKey[idx] != key || oldDepth <= depth) {
                    ttKey[idx] = key
                    ttDepth[idx] = depth
                    ttScore[idx] = adjustToTT(bestScore, ply)
                    ttFlag[idx] = when {
                        bestScore <= alphaOrig -> 2
                        bestScore >= beta0 -> 1
                        else -> 0
                    }
                    ttMove[idx] = bestMove.first * n + bestMove.second
                }
            }
            return bestScore
        }

        private fun adjustToTT(score: Long, ply: Int): Long = when {
            score >= WIN_SCORE - 10_000 -> score + ply
            score <= -WIN_SCORE + 10_000 -> score - ply
            else -> score
        }

        private fun adjustFromTT(score: Long, ply: Int): Long = when {
            score >= WIN_SCORE - 10_000 -> score - ply
            score <= -WIN_SCORE + 10_000 -> score + ply
            else -> score
        }

        /** 全盘评估：扫描所有完整棋线，比较双方棋型总分（当前走子方视角）。 */
        private fun evaluate(side: Char): Long {
            val opp = GomokuRule.opponent(side)
            var score = 0L
            for (line in lines) {
                evalBuf[0] = '2'
                var idx = 1
                var r = line.r0; var c = line.c0
                for (i in 0 until line.len) {
                    val p = board[r][c]
                    evalBuf[idx++] = when {
                        p == side -> '1'
                        p == GomokuRule.EMPTY -> '0'
                        else -> '2'
                    }
                    r += line.dr; c += line.dc
                }
                evalBuf[idx] = '2'
                val my = scorePattern(evalBuf, line.len + 2)
                // 同一棋线反向统计对方：把 '1'/'2' 的含义对调后重算
                evalBuf[0] = '2'
                idx = 1
                r = line.r0; c = line.c0
                for (i in 0 until line.len) {
                    val p = board[r][c]
                    evalBuf[idx++] = when {
                        p == opp -> '1'
                        p == GomokuRule.EMPTY -> '0'
                        else -> '2'
                    }
                    r += line.dr; c += line.dc
                }
                evalBuf[idx] = '2'
                val his = scorePattern(evalBuf, line.len + 2)
                score += my - his
            }
            return score
        }

        // 置换表
        private val ttKey = LongArray(TT_SIZE)
        private val ttDepth = IntArray(TT_SIZE) { -1 }
        private val ttScore = LongArray(TT_SIZE)
        private val ttFlag = IntArray(TT_SIZE)
        private val ttMove = IntArray(TT_SIZE) { -1 }
    }

    private class SearchAbort : RuntimeException(null, null, false, false)
}