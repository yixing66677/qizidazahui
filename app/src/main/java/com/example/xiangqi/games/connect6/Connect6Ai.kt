package com.example.xiangqi.games.connect6

/**
 * 六子棋内置 AI（不依赖外部进程）。
 *
 * 六子棋每回合下两子，真正的胜负手不是单点贪心，而是“这一对子落完会不会直接连六 /
 * 会不会给对手留下下一回合直接连六或 4+2 必杀 / 能不能造出对手两子堵不完的多重威胁”。
 * 本版组合战术搜索：
 *  1. 单子立即成六 → 直接赢；对手单子成六点 → 优先封堵；
 *  2. 用一次全盘 6 格窗口扫描同时得到棋型分、成六点、4+2 杀窗；
 *  3. 枚举候选点两两组合，若对手下一回合有直接成六点或 4+2 窗（两子必杀）则标记为必败，
 *     只要存在安全组合就绝不选必败组合；
 *  4. 己方 3 个以上独立成六点判定为对手两子封不完的强制胜势，1~2 个成六点与 4+2 窗作为次级威胁。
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

    private class ScanResult(
        val eval: Long,
        val myWins: Int,
        val oppWins: Int,
        val myF42: Int,
        val oppF42: Int
    )

    /** 可复用的窗口扫描器：用时间戳去重成六点，避免每对候选都重新扫描一遍棋盘。 */
    private class BoardScanner {
        private var stamp = 0
        private val myMarks = IntArray(SIZE * SIZE)
        private val oppMarks = IntArray(SIZE * SIZE)

        fun scan(
            board: Array<CharArray>,
            side: Char,
            opp: Char,
            myWinCap: Int,
            oppWinCap: Int,
            myF42Cap: Int,
            oppF42Cap: Int
        ): ScanResult {
            stamp++
            var myWins = 0
            var oppWins = 0
            var myF42 = 0
            var oppF42 = 0
            var eval = 0L
            for (w in WINDOWS) {
                var my = 0
                var his = 0
                var empty = -1
                var emptyCount = 0
                for (idx in w) {
                    val ch = board[idx / SIZE][idx % SIZE]
                    when (ch) {
                        side -> my++
                        opp -> his++
                        else -> {
                            empty = idx
                            emptyCount++
                        }
                    }
                }
                if (his == 0 && my > 0) eval += LINE_WEIGHT[my]
                else if (my == 0 && his > 0) eval -= LINE_WEIGHT[his] * 115L / 100L

                if (my == 5 && his == 0 && emptyCount == 1) {
                    if (myWins < myWinCap && myMarks[empty] != stamp) {
                        myMarks[empty] = stamp
                        myWins++
                    }
                } else if (his == 5 && my == 0 && emptyCount == 1) {
                    if (oppWins < oppWinCap && oppMarks[empty] != stamp) {
                        oppMarks[empty] = stamp
                        oppWins++
                    }
                }
                if (my == 4 && his == 0 && emptyCount == 2) {
                    if (myF42 < myF42Cap) myF42++
                } else if (his == 4 && my == 0 && emptyCount == 2) {
                    if (oppF42 < oppF42Cap) oppF42++
                }
            }
            return ScanResult(eval, myWins, oppWins, myF42, oppF42)
        }
    }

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
            val second = chooseBestSingle(work, side, opp, leftAfterFirst = 1) ?: firstEmpty(work)
            return if (second != null) listOf(block, second) else listOf(block)
        }

        // 3. 黑棋首手或只剩一手：单点搜索；正常两子回合：组合战术搜索。
        if (left == 1) {
            val one = chooseBestSingle(work, side, opp, leftAfterFirst = 0) ?: firstEmpty(work) ?: return emptyList()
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
     * 单子选择（首手 / 封堵后只剩一子 / 兼容接口）：优先避免给对手留下下一回合必杀。
     */
    private fun chooseBestSingle(
        board: Array<CharArray>,
        side: Char,
        opp: Char,
        leftAfterFirst: Int
    ): Pair<Int, Int>? {
        val cands = candidatePoints(board, side, opp, limit = 22, extra = null)
        if (cands.isEmpty()) return firstEmpty(board)
        val scanner = BoardScanner()
        var best = cands.first().first
        var bestSafeScore = Long.MIN_VALUE
        var fallback = cands.first().first
        var fallbackScore = Long.MIN_VALUE

        for ((p, base) in cands) {
            if (board[p.first][p.second] != Connect6GameManager.EMPTY) continue
            board[p.first][p.second] = side
            val r = scanner.scan(board, side, opp, 4, 1, 4, 1)
            var score = base * 2 + r.eval
            if (r.myWins >= 3) score += WIN * 3 / 4
            else when (r.myWins) {
                2 -> score += WIN / 5
                1 -> score += FIVE / 2
            }
            score += r.myF42 * (FIVE / 5)
            if (leftAfterFirst > 0) {
                // 只下了一子时，剩余一子还会再补，因此这里评估的是“下一手落点”
                score += base
            }
            val opponentImmediate = r.oppWins > 0 || r.oppF42 > 0
            if (opponentImmediate) score -= WIN * 2
            board[p.first][p.second] = Connect6GameManager.EMPTY

            if (score > fallbackScore) { fallbackScore = score; fallback = p }
            if (!opponentImmediate && score > bestSafeScore) {
                bestSafeScore = score
                best = p
            }
        }
        return if (bestSafeScore > Long.MIN_VALUE) best else fallback
    }

    /**
     * 两子组合搜索：候选点两两配对模拟。核心判定优先级：
     *  落完直接连六 > 绝不给对手留下下一回合直接连六/4+2 必杀 > 己方 3+ 成六点强胜势 > 静态棋型。
     */
    private fun chooseBestPair(board: Array<CharArray>, side: Char, opp: Char): List<Pair<Int, Int>>? {
        // 必争点：双方 4 子 + 2 空的窗口，这些格子即使静态分不高也必须进入候选。
        val tactical = ArrayList<Pair<Int, Int>>()
        collectFourTwoCells(board, opp, tactical) // 对手下一回合能连六的窗口：必须拆
        collectFourTwoCells(board, side, tactical) // 己方正准备连六的窗口：可补
        val cands = candidatePoints(board, side, opp, limit = 18, extra = tactical)
        if (cands.isEmpty()) return null
        if (cands.size == 1) {
            val a = cands.first().first
            board[a.first][a.second] = side
            val second = chooseBestSingle(board, side, opp, 0) ?: firstEmpty(board)
            board[a.first][a.second] = Connect6GameManager.EMPTY
            return if (second != null && second != a) listOf(a, second) else listOf(a)
        }

        val scanner = BoardScanner()
        var bestSafePair: List<Pair<Int, Int>>? = null
        var bestSafeScore = Long.MIN_VALUE
        var fallbackPair: List<Pair<Int, Int>>? = null
        var fallbackScore = Long.MIN_VALUE
        val m = cands.size
        for (i in 0 until m) {
            val a = cands[i].first
            val ar = a.first; val ac = a.second
            if (board[ar][ac] != Connect6GameManager.EMPTY) continue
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

                val r = scanner.scan(board, side, opp, 4, 1, 4, 1)
                var score = r.eval + (cands[i].second + cands[j].second) / 3
                if (r.myWins >= 3) score += WIN * 3 / 4
                else when (r.myWins) {
                    2 -> score += WIN / 6
                    1 -> score += FIVE / 2
                }
                score += r.myF42 * (FIVE / 8)

                // 对手下一回合有单子成六点或 4+2 两子必杀 → 无论己方威胁多大，对手都会先赢。
                val opponentImmediate = r.oppWins > 0 || r.oppF42 > 0
                if (opponentImmediate) score -= WIN * 2

                board[br][bc] = Connect6GameManager.EMPTY

                if (score > fallbackScore) {
                    fallbackScore = score
                    fallbackPair = listOf(a, b)
                }
                if (!opponentImmediate && score > bestSafeScore) {
                    bestSafeScore = score
                    bestSafePair = listOf(a, b)
                }
            }
            board[ar][ac] = Connect6GameManager.EMPTY
        }
        return bestSafePair ?: fallbackPair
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
                if (out.size >= limit + 8) break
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

    /** 用全盘 6 格窗口找一步成六点（去重）。 */
    private fun winningPoints(board: Array<CharArray>, side: Char): List<Pair<Int, Int>> {
        val marks = BooleanArray(SIZE * SIZE)
        val out = ArrayList<Pair<Int, Int>>()
        for (w in WINDOWS) {
            var own = 0
            var other = 0
            var empty = -1
            var emptyCount = 0
            for (idx in w) {
                val ch = board[idx / SIZE][idx % SIZE]
                if (ch == side) own++
                else if (ch == Connect6GameManager.EMPTY) { empty = idx; emptyCount++ }
                else other++
            }
            if (other == 0 && own == 5 && emptyCount == 1 && empty >= 0 && !marks[empty]) {
                marks[empty] = true
                out.add((empty / SIZE) to (empty % SIZE))
            }
        }
        out.sortByDescending { pointScore(board, it.first, it.second, side) }
        return out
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