package com.example.xiangqi.games.draughts

import kotlin.random.Random

enum class DraughtsVariant(val id: String, val title: String, val n: Int, val flyingKing: Boolean,
                           val menCaptureBack: Boolean, val maxCapture: Boolean, val losing: Boolean,
                           val killer: Boolean, val frisian: Boolean = false) {
    INTERNATIONAL("draughts100", "国际跳棋", 10, true, true, true, false, false),
    // 西洋跳棋/English Draughts（WCDF 官方规则）：兵只能向前走，也只能向前吃子；
// 王只有短跳；兵跳到底线王行即刻成王并结束本回合。
    ENGLISH("draughts64", "西洋跳棋", 8, false, false, false, false, false),
    RUSSIAN("russian_draughts", "俄罗斯跳棋", 8, true, true, false, false, false),
    BRAZILIAN("brazilian_draughts", "巴西跳棋", 8, true, true, true, false, false),
    FRISIAN("frisian_draughts", "弗里斯兰跳棋", 10, true, true, false, false, false, true),
    LOSING("losing_draughts", "反跳棋（Losing）", 10, true, true, false, true, false),
    KILLER("killer_draughts", "Killer 跳棋", 10, true, true, true, false, true)
}

data class DraughtsMove(val fr: Int, val fc: Int, val tr: Int, val tc: Int, val captures: List<Pair<Int, Int>>,
                        val promotedMid: Boolean = false)

class DraughtsRules(val variant: DraughtsVariant) {
    val n = variant.n

    /** 0 空；1 黑兵 2 黑王 3 白兵 4 白王。黑方（side 0）在底部先手，向上（r 减小）走，到 r=0 升王；白方向下走到 r=n-1 升王。 */
    fun initialBoard(): Array<IntArray> {
        val b = Array(n) { IntArray(n) }
        val rows = if (n == 10) 4 else 3
        for (r in 0 until rows) for (c in 0 until n) if ((r + c) % 2 == 0) b[r][c] = 3
        for (r in n - rows until n) for (c in 0 until n) if ((r + c) % 2 == 0) b[r][c] = 1
        return b
    }

    fun sideOf(p: Int): Int = if (p == 0) -1 else if (p <= 2) 0 else 1
    fun isKing(p: Int): Boolean = p == 2 || p == 4
    private fun kingOf(side: Int): Int = if (side == 0) 2 else 4
    private fun manOf(side: Int): Int = if (side == 0) 1 else 3
    private fun opp(piece: Int): Int = if (piece <= 2) piece + 2 else piece - 2

    fun legalMoves(board: Array<IntArray>, side: Int): List<DraughtsMove> {
        val caps = ArrayList<DraughtsMove>()
        for (r in 0 until n) for (c in 0 until n) {
            if (sideOf(board[r][c]) != side) continue
            collectCaptures(board, r, c, r, c, board[r][c], ArrayList(), caps, HashSet())
        }
        if (caps.isNotEmpty()) {
            if (variant.frisian) {
                // 弗里斯兰：按被吃棋子加权价值（1 王=1.5 兵，2 王=3.5，n 王=2n-0.5；用 ×10 整数表示），
                // 例如 1 王+1 兵(25) > 2 兵(20)，2 王(35) > 3 兵(30)，4 兵(40) > 2 王(35）。
                fun value(m: DraughtsMove): Int {
                    var men = 0; var kings = 0
                    for ((r, c) in m.captures) if (isKing(board[r][c])) kings++ else men++
                    return men * 10 + if (kings > 0) kings * 20 - 5 else 0
                }
                val mx = caps.maxOf { value(it) }
                val best = caps.filter { value(it) == mx }
                val kingCaps = best.filter { isKing(board[it.fr][it.fc]) }
                return if (kingCaps.isNotEmpty()) kingCaps else best
            }
            if (!variant.maxCapture) return caps
            val mx = caps.maxOf { it.captures.size }
            return caps.filter { it.captures.size == mx }
        }
        val moves = ArrayList<DraughtsMove>()
        for (r in 0 until n) for (c in 0 until n) {
            val p = board[r][c]
            if (sideOf(p) != side) continue
            val dirs: List<Pair<Int, Int>> = when {
                // 弗里斯兰：王普通移动只能沿对角线飞走（横竖移动只在吃子时允许）
                isKing(p) -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
                side == 0 -> listOf(-1 to -1, -1 to 1)
                else -> listOf(1 to -1, 1 to 1)
            }
            for ((dr, dc) in dirs) {
                if (isKing(p) && variant.flyingKing) {
                    var rr = r + dr; var cc = c + dc
                    while (rr in 0 until n && cc in 0 until n && board[rr][cc] == 0) {
                        moves.add(DraughtsMove(r, c, rr, cc, emptyList())); rr += dr; cc += dc
                    }
                } else {
                    val rr = r + dr; val cc = c + dc
                    if (rr in 0 until n && cc in 0 until n && board[rr][cc] == 0) moves.add(DraughtsMove(r, c, rr, cc, emptyList()))
                }
            }
        }
        return moves
    }

    private fun inside(r: Int, c: Int): Boolean = r in 0 until n && c in 0 until n

    private fun promotionRow(side: Int): Int = if (side == 0) 0 else n - 1

    /** 俄罗斯跳棋：兵在连跳途中经过底线立即升王并可继续按王吃子；其他规则只在终点升王。 */
    private fun midCapturePromote(piece: Int, side: Int, r: Int): Int {
        if (variant.id != "russian_draughts" || isKing(piece)) return piece
        return if (r == promotionRow(side)) kingOf(side) else piece
    }

    private fun captureDirections(piece: Int): List<Pair<Int, Int>> {
        val side = sideOf(piece)
        val king = isKing(piece)
        val diag = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        // 棋盘只使用同色格，因此横/竖方向的相邻可走格相隔 2 个坐标单位（如 (r,c) -> (r,c+2)）
        val ortho = listOf(-2 to 0, 2 to 0, 0 to -2, 0 to 2)
        return when {
            // 弗里斯兰：兵和王都可在 8 个方向吃子（横竖方向按同色格间距 2 计算）
            variant.frisian -> diag + ortho
            king -> diag
            variant.menCaptureBack -> diag
            side == 0 -> diag.filter { it.first == -1 }
            else -> diag.filter { it.first == 1 }
        }
    }

    private fun collectCaptures(board: Array<IntArray>, startR: Int, startC: Int, r: Int, c: Int, piece: Int, captured: MutableList<Pair<Int, Int>>,
                                out: MutableList<DraughtsMove>, seen: HashSet<Long>, promotedMid: Boolean = false) {
        val side = sideOf(piece)
        val king = isKing(piece)
        val flying = king && variant.flyingKing
        // 递归期间把当前棋子起点和被吃棋子临时清空，飞王连吃时才能正确越过已吃子、回到原起点
        board[r][c] = 0
        try {
            for ((dr, dc) in captureDirections(piece)) {
                if (flying) {
                    var rr = r + dr; var cc = c + dc
                    while (inside(rr, cc) && board[rr][cc] == 0) { rr += dr; cc += dc }
                    if (!inside(rr, cc)) continue
                    val victim = board[rr][cc]
                    if (victim == 0 || sideOf(victim) == side || captured.contains(rr to cc)) continue
                    val victimIsKing = isKing(victim)
                    var lr = rr + dr; var lc = cc + dc
                    while (inside(lr, lc) && board[lr][lc] == 0) {
                        val newCap = ArrayList(captured).also { it.add(rr to cc) }
                        val nextPiece = midCapturePromote(piece, side, lr)
                        val nowPromoted = promotedMid || nextPiece != piece
                        val before = out.size
                        // 官方规则：连吃过程中被吃棋子先留在棋盘上继续挡路（同一子不能跳两次），整步走完再统一移除
                        board[lr][lc] = nextPiece
                        collectCaptures(board, startR, startC, lr, lc, nextPiece, newCap, out, seen, nowPromoted)
                        board[lr][lc] = 0
                        if (out.size == before) {
                            val immediate = lr == rr + dr && lc == cc + dc
                            // Killer 规则：最后吃掉的若是王，飞王必须停在王正后方一格，不能继续飞远
                            val allowed = !(variant.killer && victimIsKing && !immediate)
                            if (allowed) out.add(DraughtsMove(startR, startC, lr, lc, newCap, nowPromoted))
                        }
                        lr += dr; lc += dc
                    }
                } else {
                    val mr = r + dr; val mc = c + dc
                    val lr = r + 2 * dr; val lc = c + 2 * dc
                    if (!inside(lr, lc)) continue
                    val victim = board[mr][mc]
                    if (victim == 0 || sideOf(victim) == side || captured.contains(mr to mc) || board[lr][lc] != 0) continue
                    val newCap = ArrayList(captured).also { it.add(mr to mc) }
                    val nextPiece = midCapturePromote(piece, side, lr)
                    val nowPromoted = promotedMid || nextPiece != piece
                    val before = out.size
                    // 连吃期间被吃棋子留在原位挡路，整步完成后再由 apply() 统一清除
                    board[lr][lc] = nextPiece
                    collectCaptures(board, startR, startC, lr, lc, nextPiece, newCap, out, seen, nowPromoted)
                    board[lr][lc] = 0
                    if (out.size == before) out.add(DraughtsMove(startR, startC, lr, lc, newCap, nowPromoted))
                }
            }
        } finally {
            board[r][c] = piece
        }
    }

    /** 应用着法（返回新棋盘），在路径终点升王。 */
    fun apply(board: Array<IntArray>, m: DraughtsMove): Array<IntArray> {
        val nb = Array(n) { board[it].clone() }
        val piece = nb[m.fr][m.fc]
        val side = sideOf(piece)
        nb[m.fr][m.fc] = 0
        for ((r, c) in m.captures) nb[r][c] = 0
        var np = piece
        if (!isKing(piece) && (m.promotedMid || (side == 0 && m.tr == 0) || (side == 1 && m.tr == n - 1))) np = kingOf(side)
        nb[m.tr][m.tc] = np
        return nb
    }

    fun countPieces(board: Array<IntArray>, side: Int): Int {
        var c = 0
        for (row in board) for (p in row) if (sideOf(p) == side) c++
        return c
    }
}

/** 跳棋 AI：迭代加深 Alpha-Beta + Zobrist 置换表 + 强制吃子静态搜索。 */
class DraughtsAi(private val rules: DraughtsRules) {
    private companion object {
        const val MATE = 1_000_000
        const val INF = 2_000_000
        const val TT_SIZE = 1 shl 17
        const val TT_MASK = TT_SIZE - 1
        const val FLAG_EXACT = 0
        const val FLAG_LOWER = 1
        const val FLAG_UPPER = 2
        const val MAX_QDEPTH = 8
    }

    private class SearchAbort : RuntimeException(null, null, false, false)

    private val n = rules.n
    private val zPiece = Array(n) { Array(n) { LongArray(5) } }
    private val zSide: Long

    init {
        val rng = java.util.Random(0x4452415547485453L)
        for (r in 0 until n) for (c in 0 until n) for (p in 0..4) zPiece[r][c][p] = rng.nextLong()
        zSide = rng.nextLong()
    }

    private fun zip(r: Int, c: Int, p: Int): Long = if (p == 0) 0L else zPiece[r][c][p]

    private fun hashOf(board: Array<IntArray>, side: Int): Long {
        var h = 0L
        for (r in 0 until n) for (c in 0 until n) {
            val p = board[r][c]
            if (p != 0) h = h xor zPiece[r][c][p]
        }
        if (side == 1) h = h xor zSide
        return h
    }

    private fun hashAfter(hash: Long, before: Array<IntArray>, after: Array<IntArray>, m: DraughtsMove): Long {
        var h = hash xor zip(m.fr, m.fc, before[m.fr][m.fc]) xor zip(m.tr, m.tc, after[m.tr][m.tc])
        for ((r, c) in m.captures) h = h xor zip(r, c, before[r][c])
        return h
    }

    private val ttKey = LongArray(TT_SIZE)
    private val ttDepth = IntArray(TT_SIZE) { -1 }
    private val ttScore = IntArray(TT_SIZE)
    private val ttFlag = IntArray(TT_SIZE)
    private val ttMove = IntArray(TT_SIZE) { -1 }
    private val killers = Array(2) { Array(64) { IntArray(2) { -1 } } }
    private val history = Array(2) { IntArray(1 shl 16) }

    private var deadlineNs = 0L
    private var nodes = 0

    private fun tick() {
        nodes++
        if ((nodes and 1023) == 0 && System.nanoTime() > deadlineNs) throw SearchAbort()
    }

    private fun fromToKey(m: DraughtsMove): Int = ((m.fr * 16 + m.fc) shl 8) or (m.tr * 16 + m.tc)

    private fun sameRoute(a: DraughtsMove, b: DraughtsMove): Boolean =
        a.fr == b.fr && a.fc == b.fc && a.tr == b.tr && a.tc == b.tc

    private fun orderMoves(board: Array<IntArray>, moves: List<DraughtsMove>, ttKeyFromTo: Int, side: Int, ply: Int = 0): List<DraughtsMove> {
        if (moves.size <= 1) return moves
        val promoRow = if (side == 0) 0 else n - 1
        val si = side.coerceIn(0, 1)
        val k1 = if (ply < 64) killers[si][ply][0] else -1
        val k2 = if (ply < 64) killers[si][ply][1] else -1
        return moves.sortedByDescending { m ->
            val piece = board[m.fr][m.fc]
            val promote = !rules.isKing(piece) && (m.promotedMid || m.tr == promoRow)
            val ft = fromToKey(m)
            when {
                ttKeyFromTo >= 0 && ft == ttKeyFromTo -> 1_000_000
                m.captures.isNotEmpty() -> 100_000 + m.captures.size * 1000 + if (promote) 50 else 0
                promote -> 50_000
                ft == k1 -> 40_000
                ft == k2 -> 35_000
                else -> history[si][ft].coerceAtMost(20_000)
            }
        }
    }

    private fun terminalScore(ply: Int): Int =
        if (rules.variant.losing) MATE - ply else -(MATE - ply)

    private fun adjustToTT(score: Int, ply: Int): Int = when {
        score >= MATE - 1000 -> score + ply
        score <= -MATE + 1000 -> score - ply
        else -> score
    }

    private fun adjustFromTT(score: Int, ply: Int): Int = when {
        score >= MATE - 1000 -> score - ply
        score <= -MATE + 1000 -> score + ply
        else -> score
    }

    fun bestMove(board: Array<IntArray>, side: Int, depth: Int = 6,
                 allowedMoves: List<DraughtsMove>? = null, timeMs: Long = 1200L): DraughtsMove? {
        val moves = allowedMoves ?: rules.legalMoves(board, side)
        if (moves.isEmpty()) return null
        val startHash = hashOf(board, side)
        val rootMoves = orderMoves(board, moves, -1, side, 0)
        var best: DraughtsMove = rootMoves[0]
        var bestScore = -INF
        deadlineNs = System.nanoTime() + timeMs.coerceAtLeast(20L) * 1_000_000L
        nodes = 0
        for (s in 0..1) {
            for (k in killers[s]) { k[0] = -1; k[1] = -1 }
            java.util.Arrays.fill(history[s], 0)
        }
        val maxDepth = depth.coerceIn(1, 18)
        try {
            for (d in 1..maxDepth) {
                var alpha = -INF
                var iterBest: DraughtsMove? = null
                var iterScore = -INF
                val ordered = if (d == 1) rootMoves else listOf(best) + rootMoves.filter { !sameRoute(it, best) }
                for (m in ordered) {
                    if (System.nanoTime() > deadlineNs && d > 1) throw SearchAbort()
                    val nb = rules.apply(board, m)
                    val nh = hashAfter(startHash, board, nb, m) xor zSide
                    val sc = -negamax(nb, 1 - side, d - 1, 1, -INF, -alpha, nh)
                    if (sc > iterScore) {
                        iterScore = sc; iterBest = m
                    }
                    if (sc > alpha) alpha = sc
                }
                if (iterBest != null) {
                    best = iterBest
                    bestScore = iterScore
                }
                if (bestScore >= MATE - 100 || bestScore <= -MATE + 100) break
                if (System.nanoTime() > deadlineNs) break
            }
        } catch (_: SearchAbort) {
            // 保留上一层完整搜索结果。
        }
        return best
    }

    private fun negamax(board: Array<IntArray>, side: Int, depth: Int, ply: Int,
                        alpha0: Int, beta: Int, hash: Long): Int {
        tick()
        val idx = ((hash xor (hash ushr 32)).toInt()) and TT_MASK
        var alpha = alpha0
        var b = beta
        var ttMvKey = -1
        if (ttKey[idx] == hash && ttDepth[idx] >= 0) {
            val s = adjustFromTT(ttScore[idx], ply)
            if (ttDepth[idx] >= depth) {
                when (ttFlag[idx]) {
                    FLAG_EXACT -> return s
                    FLAG_LOWER -> if (s > alpha) alpha = s
                    FLAG_UPPER -> if (s < b) b = s
                }
                if (alpha >= b) return s
            }
            ttMvKey = ttMove[idx]
        }

        val moves = rules.legalMoves(board, side)
        if (moves.isEmpty()) return terminalScore(ply)
        if (depth <= 0) return quiesce(board, side, ply, alpha, b, MAX_QDEPTH, hash, moves)

        val ordered = orderMoves(board, moves, ttMvKey, side, ply)
        var bestScore = -INF
        var bestMove: DraughtsMove? = null
        var cutoff = false
        for (m in ordered) {
            val nb = rules.apply(board, m)
            val nh = hashAfter(hash, board, nb, m) xor zSide
            val sc = -negamax(nb, 1 - side, depth - 1, ply + 1, -b, -alpha, nh)
            if (sc > bestScore) { bestScore = sc; bestMove = m }
            if (sc > alpha) alpha = sc
            if (alpha >= b) {
                cutoff = true
                val si = side.coerceIn(0, 1)
                val ft = fromToKey(m)
                if (ply < 64) {
                    val k = killers[si][ply]
                    if (k[0] != ft) { k[1] = k[0]; k[0] = ft }
                }
                if (m.captures.isEmpty()) {
                    history[si][ft] = (history[si][ft] + depth * depth * 30).coerceAtMost(20_000)
                }
                break
            }
        }

        if (bestMove != null && ttDepth[idx] <= depth) {
            ttKey[idx] = hash
            ttDepth[idx] = depth
            ttScore[idx] = adjustToTT(bestScore, ply)
            ttFlag[idx] = when {
                cutoff || bestScore >= b -> FLAG_LOWER
                bestScore <= alpha0 -> FLAG_UPPER
                else -> FLAG_EXACT
            }
            ttMove[idx] = fromToKey(bestMove)
        }
        return bestScore
    }

    private fun quiesce(board: Array<IntArray>, side: Int, ply: Int, alpha0: Int, beta: Int,
                        qdepth: Int, hash: Long, preMoves: List<DraughtsMove>? = null): Int {
        tick()
        val moves = preMoves ?: rules.legalMoves(board, side)
        if (moves.isEmpty()) return terminalScore(ply)
        // 跳棋有吃必吃：只要还存在吃子，就必须把强制吃子链搜完，不能直接静态评估。
        val hasCapture = moves.any { it.captures.isNotEmpty() }
        if (!hasCapture) return evaluate(board, side, rules)
        if (qdepth <= 0) return evaluate(board, side, rules)
        var alpha = alpha0
        for (m in orderMoves(board, moves, -1, side, ply)) {
            val nb = rules.apply(board, m)
            val nh = hashAfter(hash, board, nb, m) xor zSide
            val sc = -quiesce(nb, 1 - side, ply + 1, -beta, -alpha, qdepth - 1, nh)
            if (sc >= beta) return beta
            if (sc > alpha) alpha = sc
        }
        return alpha
    }

    private fun evaluate(board: Array<IntArray>, side: Int, rules: DraughtsRules): Int {
        val n = rules.n
        val promoRow = if (side == 0) 0 else n - 1
        var score = 0
        var mobOwn = 0
        var mobOpp = 0
        for (r in 0 until n) for (c in 0 until n) {
            val p = board[r][c]
            if (p == 0) continue
            val s = rules.sideOf(p)
            val king = rules.isKing(p)
            var v = if (king) 345 else 100
            if (!king) {
                // 推进度：越接近升王行价值越高；离升王一步、两步额外加分，避免把必升兵白送。
                val steps = if (s == 0) r else (n - 1 - r)
                val adv = (n - 1) - steps
                v += adv * (if (n == 10) 3 else 4)
                if (steps == 1) v += 30 else if (steps == 2) v += 14
                // 守底行兵（后排防线）。
                if ((s == 0 && r == n - 1) || (s == 1 && r == 0)) v += 13
            } else {
                // 王向中心靠拢更有控制力。
                val dr = kotlin.math.abs(r * 2 - (n - 1))
                val dc = kotlin.math.abs(c * 2 - (n - 1))
                v += ((2 * (n - 1) - dr - dc) / 2).coerceAtLeast(0) * 2
            }
            // 边列棋子不会被斜向夹击，略安全。
            if (c == 0 || c == n - 1) v += 6
            // 中心控制小加分。
            val centerR = kotlin.math.abs(r * 2 - (n - 1))
            val centerC = kotlin.math.abs(c * 2 - (n - 1))
            v += ((2 * (n - 1) - centerR - centerC) / 4).coerceAtLeast(0) * 2
            score += if (s == side) v else -v
            // 机动性：统计该子可到的空格数（兵只向前，王四个方向），被困死的子等于半个死子。
            var mob = 0
            val dirs: IntArray = if (king) intArrayOf(-1, 1) else intArrayOf(if (s == 0) -1 else 1)
            for (dr in dirs) for (dc in intArrayOf(-1, 1)) {
                val nr = r + dr; val nc = c + dc
                if (nr in 0 until n && nc in 0 until n && board[nr][nc] == 0) mob++
            }
            if (s == side) mobOwn += mob else mobOpp += mob
        }
        score += (mobOwn - mobOpp) * 3
        // 反跳棋目标是尽快送掉自己的棋子；无路可走即赢，所以局面评估方向要反过来。
        return if (rules.variant.losing) -score else score
    }
}