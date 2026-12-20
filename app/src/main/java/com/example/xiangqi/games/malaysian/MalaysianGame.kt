package com.example.xiangqi.games.malaysian

import kotlin.random.Random

data class MMove(val fr: Int, val fc: Int, val tr: Int, val tc: Int)

/**
 * 马来西亚象棋 Main Chator 真实规则：
 * - 8×8 棋盘，无王车易位、无吃过路兵、兵无起手双步；
 * - 王一步任意方向，Mantri(后)现代后走法，Gajah(象)现代象走法，Kuda(马)走日，Chemor(车)走直线，Bidaq(兵)直走一格斜吃；
 * - 升变：兵到达对方底线（白 row0 / 黑 row7）后，只有落在棋盘两条大对角线上立即升变；
 *   否则变成“待升变兵”（PENDING），之后只能沿该直行一格一格退回大对角线上的目标格，
 *   到达目标格立即升变成该直行对应的棋子（王所在直行升变成 Mantri，两中心直行都变 Q）；
 *   两翼直行目标行依次为 [0,1,2,3,3,2,1,0]（白）/ [7,6,5,4,4,5,6,7]（黑），升变棋子 [R,N,B,Q,Q,B,N,R]。
 */
class MalaysianRules {

    companion object {
        const val PAWN = 1
        const val ROOK = 2
        const val KNIGHT = 3
        const val BISHOP = 4
        const val QUEEN = 5
        const val KING = 6
        const val PENDING = 7

        val PROMO_TYPE = intArrayOf(ROOK, KNIGHT, BISHOP, QUEEN, QUEEN, BISHOP, KNIGHT, ROOK)
        val PROMO_ROW_WHITE = intArrayOf(0, 1, 2, 3, 3, 2, 1, 0)
        val PROMO_ROW_BLACK = intArrayOf(7, 6, 5, 4, 4, 5, 6, 7)
    }

    fun initialBoard(): Array<IntArray> {
        val b = Array(8) { IntArray(8) }
        // 白方（side 0）在下方：a1..h1 = R N B K Q B N R（王 d1=col3，后 e1=col4）
        val wBack = intArrayOf(ROOK, KNIGHT, BISHOP, KING, QUEEN, BISHOP, KNIGHT, ROOK)
        // 黑方（side 1）在上方：a8..h8 = R N B Q K B N R（后 d8=col3，王 e8=col4）
        val bBack = intArrayOf(ROOK, KNIGHT, BISHOP, QUEEN, KING, BISHOP, KNIGHT, ROOK)
        for (c in 0..7) {
            b[7][c] = wBack[c]
            b[6][c] = PAWN
            b[0][c] = -bBack[c]
            b[1][c] = -PAWN
        }
        return b
    }

    fun sideOf(p: Int): Int = if (p > 0) 0 else if (p < 0) 1 else -1
    fun typeOf(p: Int): Int = if (p < 0) -p else p
    fun mk(side: Int, type: Int): Int = if (side == 0) type else -type

    fun promoRow(side: Int, c: Int): Int = if (side == 0) PROMO_ROW_WHITE[c] else PROMO_ROW_BLACK[c]
    fun promoType(c: Int): Int = PROMO_TYPE[c]

    private fun inside(r: Int, c: Int) = r in 0..7 && c in 0..7

    /** 伪合法着法（不检查己方王是否被将军）。 */
    fun pseudoMoves(board: Array<IntArray>, side: Int): List<MMove> {
        val out = ArrayList<MMove>()
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (sideOf(p) != side) continue
            val tp = typeOf(p)
            when (tp) {
                PENDING -> {
                    val target = promoRow(side, c)
                    val nr = when {
                        r < target -> r + 1
                        r > target -> r - 1
                        else -> -1
                    }
                    if (nr in 0..7 && board[nr][c] == 0) out.add(MMove(r, c, nr, c))
                }
                PAWN -> {
                    val dr = if (side == 0) -1 else 1
                    val nr = r + dr
                    if (inside(nr, c) && board[nr][c] == 0) out.add(MMove(r, c, nr, c))
                    for (dc in intArrayOf(-1, 1)) {
                        val nc = c + dc
                        if (inside(nr, nc) && board[nr][nc] != 0 && sideOf(board[nr][nc]) == 1 - side) {
                            out.add(MMove(r, c, nr, nc))
                        }
                    }
                }
                KNIGHT -> {
                    val offs = arrayOf(intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
                        intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1))
                    for (o in offs) {
                        val nr = r + o[0]; val nc = c + o[1]
                        if (inside(nr, nc) && (board[nr][nc] == 0 || sideOf(board[nr][nc]) != side)) out.add(MMove(r, c, nr, nc))
                    }
                }
                KING -> {
                    for (dr in -1..1) for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nr = r + dr; val nc = c + dc
                        if (inside(nr, nc) && (board[nr][nc] == 0 || sideOf(board[nr][nc]) != side)) out.add(MMove(r, c, nr, nc))
                    }
                }
                ROOK -> {
                    for (d in arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))) {
                        var nr = r + d[0]; var nc = c + d[1]
                        while (inside(nr, nc)) {
                            val q = board[nr][nc]
                            if (q == 0) out.add(MMove(r, c, nr, nc))
                            else {
                                if (sideOf(q) != side) out.add(MMove(r, c, nr, nc))
                                break
                            }
                            nr += d[0]; nc += d[1]
                        }
                    }
                }
                BISHOP -> addRayMoves(board, out, r, c, side, true, false)
                QUEEN -> addRayMoves(board, out, r, c, side, true, true)
            }
        }
        return out
    }

    private fun addRayMoves(board: Array<IntArray>, out: ArrayList<MMove>, r: Int, c: Int, side: Int,
                            diag: Boolean, ortho: Boolean) {
        val dirs = ArrayList<IntArray>()
        if (diag) dirs.addAll(arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1)))
        if (ortho) dirs.addAll(arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1)))
        for (d in dirs) {
            var nr = r + d[0]; var nc = c + d[1]
            while (inside(nr, nc)) {
                val q = board[nr][nc]
                if (q == 0) out.add(MMove(r, c, nr, nc))
                else {
                    if (sideOf(q) != side) out.add(MMove(r, c, nr, nc))
                    break
                }
                nr += d[0]; nc += d[1]
            }
        }
    }

    /** 是否被 bySide 方攻击（用于将军判断；待升变兵没有攻击力）。 */
    fun isAttacked(board: Array<IntArray>, r: Int, c: Int, bySide: Int): Boolean {
        // 兵（斜前方一格）
        val pr = if (bySide == 0) r + 1 else r - 1
        if (pr in 0..7) {
            for (dc in intArrayOf(-1, 1)) {
                val pc = c + dc
                if (pc in 0..7) {
                    val p = board[pr][pc]
                    if (sideOf(p) == bySide && typeOf(p) == PAWN) return true
                }
            }
        }
        // 马
        for (o in arrayOf(intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
            intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1))) {
            val nr = r + o[0]; val nc = c + o[1]
            if (inside(nr, nc)) {
                val p = board[nr][nc]
                if (sideOf(p) == bySide && typeOf(p) == KNIGHT) return true
            }
        }
        // 王（相邻一格）
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (inside(nr, nc)) {
                val p = board[nr][nc]
                if (sideOf(p) == bySide && typeOf(p) == KING) return true
            }
        }
        // 直线（车/后）
        for (d in arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))) {
            var nr = r + d[0]; var nc = c + d[1]
            while (inside(nr, nc)) {
                val p = board[nr][nc]
                if (p != 0) {
                    if (sideOf(p) == bySide && (typeOf(p) == ROOK || typeOf(p) == QUEEN)) return true
                    break
                }
                nr += d[0]; nc += d[1]
            }
        }
        // 斜线（象/后）
        for (d in arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))) {
            var nr = r + d[0]; var nc = c + d[1]
            while (inside(nr, nc)) {
                val p = board[nr][nc]
                if (p != 0) {
                    if (sideOf(p) == bySide && (typeOf(p) == BISHOP || typeOf(p) == QUEEN)) return true
                    break
                }
                nr += d[0]; nc += d[1]
            }
        }
        return false
    }

    fun findKing(board: Array<IntArray>, side: Int): Pair<Int, Int>? {
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (sideOf(p) == side && typeOf(p) == KING) return r to c
        }
        return null
    }

    fun inCheck(board: Array<IntArray>, side: Int): Boolean {
        val k = findKing(board, side) ?: return true
        return isAttacked(board, k.first, k.second, 1 - side)
    }

    fun applyMove(board: Array<IntArray>, m: MMove): Array<IntArray> {
        val nb = Array(8) { board[it].clone() }
        val piece = nb[m.fr][m.fc]
        val side = sideOf(piece)
        val tp = typeOf(piece)
        nb[m.fr][m.fc] = 0
        nb[m.tr][m.tc] = 0
        var np = piece
        if (tp == PENDING) {
            if (m.tr == promoRow(side, m.tc)) np = mk(side, promoType(m.tc))
        } else if (tp == PAWN) {
            val lastRank = if (side == 0) 0 else 7
            if (m.tr == lastRank) {
                if (m.tr == promoRow(side, m.tc)) np = mk(side, promoType(m.tc))
                else np = mk(side, PENDING)
            }
        }
        nb[m.tr][m.tc] = np
        return nb
    }

    /** 真正的合法着法：走完后己方王不能被将军。 */
    fun legalMoves(board: Array<IntArray>, side: Int): List<MMove> {
        val res = ArrayList<MMove>()
        val pseudo = pseudoMoves(board, side)
        for (m in pseudo) {
            val nb = applyMove(board, m)
            if (!inCheck(nb, side)) res.add(m)
        }
        return res
    }
}

/** 马来西亚象棋 AI：迭代加深 Alpha-Beta + Zobrist 置换表 + 静态搜索 + 棋子位置评估。 */
class MalaysianAi(private val rules: MalaysianRules) {

    companion object {
        private const val MATE = 1_000_000
        private const val INF = 2_000_000
        private const val TT_SIZE = 1 shl 17
        private const val TT_MASK = TT_SIZE - 1
        private const val FLAG_EXACT = 0
        private const val FLAG_LOWER = 1
        private const val FLAG_UPPER = 2
        private const val MAX_QDEPTH = 4
    }

    private class SearchAbort : RuntimeException(null, null, false, false)

    private val values = IntArray(8).also {
        it[MalaysianRules.PAWN] = 100
        it[MalaysianRules.ROOK] = 500
        it[MalaysianRules.KNIGHT] = 320
        it[MalaysianRules.BISHOP] = 330
        it[MalaysianRules.QUEEN] = 900
        it[MalaysianRules.KING] = 20000
        it[MalaysianRules.PENDING] = 70
    }

    private val pst: Array<IntArray> = buildPst()

    private fun buildPst(): Array<IntArray> {
        val t = Array(8) { IntArray(64) }
        fun center(r: Int, c: Int): Int {
            val dr = kotlin.math.abs(r * 2 - 7)
            val dc = kotlin.math.abs(c * 2 - 7)
            return ((14 - dr - dc) / 2).coerceAtLeast(0)
        }
        for (r in 0..7) for (c in 0..7) {
            val i = r * 8 + c
            val ce = center(r, c)
            val pawnAdv = when (r) {
                6 -> 0; 5 -> 6; 4 -> 14; 3 -> 26; 2 -> 40; 1 -> 58; else -> 0
            }
            t[MalaysianRules.PAWN][i] = pawnAdv + if (c in 2..5) 6 else 0
            t[MalaysianRules.KNIGHT][i] = ce * 7
            t[MalaysianRules.BISHOP][i] = ce * 5 + if (c in 2..5) 4 else 0
            t[MalaysianRules.ROOK][i] = (if (r == 1) 14 else if (r == 2) 6 else 0) + if (c == 3 || c == 4) 6 else 0
            t[MalaysianRules.QUEEN][i] = ce * 3
            t[MalaysianRules.KING][i] = when {
                (r == 0 || r == 7) && c <= 2 -> 12
                r == 0 || r == 7 -> 4
                ce >= 5 -> -10
                else -> 0
            }
            t[MalaysianRules.PENDING][i] = 0
        }
        return t
    }

    // Zobrist 哈希：棋子编码 p+7（-7..7）对应 0..14。
    private val zPiece = Array(8) { Array(8) { LongArray(15) } }
    private val zSide: Long

    init {
        val rng = java.util.Random(0x4D414C415953L)
        for (r in 0..7) for (c in 0..7) for (p in 0..14) zPiece[r][c][p] = rng.nextLong()
        zSide = rng.nextLong()
    }

    private fun zp(r: Int, c: Int, p: Int): Long = if (p == 0) 0L else zPiece[r][c][p + 7]

    private fun hashOf(board: Array<IntArray>, side: Int): Long {
        var h = 0L
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p != 0) h = h xor zPiece[r][c][p + 7]
        }
        if (side == 1) h = h xor zSide
        return h
    }

    private fun hashAfter(hash: Long, before: Array<IntArray>, after: Array<IntArray>, m: MMove): Long {
        var h = hash
        val moved = before[m.fr][m.fc]
        val target = before[m.tr][m.tc]
        val placed = after[m.tr][m.tc]
        h = h xor zp(m.fr, m.fc, moved) xor zp(m.tr, m.tc, target) xor zp(m.tr, m.tc, placed)
        return h
    }

    // 置换表（固定大小，键值校验防止哈希碰撞误用）。
    private val ttKey = LongArray(TT_SIZE)
    private val ttDepth = IntArray(TT_SIZE) { -1 }
    private val ttScore = IntArray(TT_SIZE)
    private val ttFlag = IntArray(TT_SIZE)
    private val ttMove = IntArray(TT_SIZE) { -1 }
    private val killers = Array(64) { IntArray(2) { -1 } }
    private val history = Array(2) { IntArray(1 shl 12) }

    private var deadlineNs = 0L
    private var nodes = 0

    private fun tick() {
        nodes++
        if ((nodes and 1023) == 0 && System.nanoTime() > deadlineNs) throw SearchAbort()
    }

    private fun encode(m: MMove): Int = (m.fr shl 9) or (m.fc shl 6) or (m.tr shl 3) or m.tc
    private fun decode(v: Int): MMove? {
        if (v < 0) return null
        return MMove((v ushr 9) and 7, (v ushr 6) and 7, (v ushr 3) and 7, v and 7)
    }

    private fun isPromotionMove(board: Array<IntArray>, m: MMove): Boolean {
        val p = board[m.fr][m.fc]
        val tp = rules.typeOf(p)
        if (tp == MalaysianRules.PAWN) return m.tr == (if (rules.sideOf(p) == 0) 0 else 7)
        if (tp == MalaysianRules.PENDING) return m.tr == rules.promoRow(rules.sideOf(p), m.tc)
        return false
    }

    private fun orderMoves(board: Array<IntArray>, moves: List<MMove>, tt: MMove?, ply: Int, side: Int): List<MMove> {
        if (moves.size <= 1) return moves
        val k1 = if (ply in killers.indices) killers[ply][0] else -1
        val k2 = if (ply in killers.indices) killers[ply][1] else -1
        val si = side.coerceIn(0, 1)
        return moves.sortedByDescending { m ->
            val code = encode(m)
            val target = board[m.tr][m.tc]
            when {
                tt != null && m == tt -> 1_000_000
                target != 0 -> 100_000 + values[rules.typeOf(target)] * 8 -
                        values[rules.typeOf(board[m.fr][m.fc])]
                isPromotionMove(board, m) -> 90_000 + values[rules.promoType(m.tc)]
                code == k1 -> 80_000
                code == k2 -> 79_000
                else -> history[si][code].coerceAtMost(20_000)
            }
        }
    }

    fun bestMove(board: Array<IntArray>, side: Int, depth: Int = 6, timeMs: Long = 1200L): MMove? {
        val moves = rules.legalMoves(board, side)
        if (moves.isEmpty()) return null
        val startHash = hashOf(board, side)
        val rootMoves = orderMoves(board, moves, null, 0, side)
        var best: MMove = rootMoves[0]
        var bestScore = -INF
        deadlineNs = System.nanoTime() + timeMs.coerceAtLeast(20L) * 1_000_000L
        nodes = 0
        // 清理上一局的杀手着法（置换表按完整局面键校验，可跨局复用）。
        for (k in killers) { k[0] = -1; k[1] = -1 }
        java.util.Arrays.fill(history[0], 0)
        java.util.Arrays.fill(history[1], 0)

        val maxDepth = depth.coerceIn(1, 16)
        try {
            for (d in 1..maxDepth) {
                var alpha = -INF
                var iterBest: MMove? = null
                var iterScore = -INF
                val ordered = if (d == 1) rootMoves else {
                    val prev = best
                    listOf(prev) + rootMoves.filter { it != prev }
                }
                for (m in ordered) {
                    if (System.nanoTime() > deadlineNs && d > 1) throw SearchAbort()
                    val nb = rules.applyMove(board, m)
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
                if (bestScore >= MATE - 100) break
                if (System.nanoTime() > deadlineNs) break
            }
        } catch (_: SearchAbort) {
            // 保留上一层完整搜索得到的最佳着法，丢弃未完成层。
        }
        return best
    }

    private fun negamax(board: Array<IntArray>, side: Int, depth: Int, ply: Int, alpha0: Int, beta: Int, hash: Long): Int {
        tick()
        val idx = ((hash xor (hash ushr 32)).toInt()) and TT_MASK
        var alpha = alpha0
        var b = beta
        var ttMv: MMove? = null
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
            ttMv = decode(ttMove[idx])
        }

        val moves = rules.legalMoves(board, side)
        if (moves.isEmpty()) {
            return if (rules.inCheck(board, side)) -(MATE - ply) else 0
        }
        if (depth <= 0) return quiesce(board, side, ply, alpha, b, MAX_QDEPTH, hash)

        val ordered = orderMoves(board, moves, ttMv, ply, side)
        var bestScore = -INF
        var bestMove: MMove? = null
        var cutoff = false
        for (m in ordered) {
            val nb = rules.applyMove(board, m)
            val nh = hashAfter(hash, board, nb, m) xor zSide
            val sc = -negamax(nb, 1 - side, depth - 1, ply + 1, -b, -alpha, nh)
            if (sc > bestScore) { bestScore = sc; bestMove = m }
            if (sc > alpha) alpha = sc
            if (alpha >= b) {
                cutoff = true
                val code = encode(m)
                if (ply in killers.indices && killers[ply][0] != code) {
                    killers[ply][1] = killers[ply][0]
                    killers[ply][0] = code
                }
                if (board[m.tr][m.tc] == 0 && !isPromotionMove(board, m)) {
                    val si = side.coerceIn(0, 1)
                    history[si][code] = (history[si][code] + depth * depth * 30).coerceAtMost(20_000)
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
            ttMove[idx] = encode(bestMove)
        }
        return bestScore
    }

    private fun quiesce(board: Array<IntArray>, side: Int, ply: Int, alpha0: Int, beta: Int, qdepth: Int, hash: Long): Int {
        tick()
        val inChk = rules.inCheck(board, side)
        var alpha = alpha0
        if (!inChk) {
            val stand = evaluate(board, side)
            if (stand >= beta) return beta
            if (stand > alpha) alpha = stand
            if (qdepth <= 0) return alpha
            val pseudo = rules.pseudoMoves(board, side)
            val tactics = ArrayList<MMove>()
            for (m in pseudo) {
                val isCapture = board[m.tr][m.tc] != 0
                if (!isCapture && !isPromotionMove(board, m)) continue
                val nb = rules.applyMove(board, m)
                if (!rules.inCheck(nb, side)) tactics.add(m)
            }
            if (tactics.isEmpty()) return alpha
            for (m in orderMoves(board, tactics, null, ply, side)) {
                val nb = rules.applyMove(board, m)
                val nh = hashAfter(hash, board, nb, m) xor zSide
                val sc = -quiesce(nb, 1 - side, ply + 1, -beta, -alpha, qdepth - 1, nh)
                if (sc >= beta) return beta
                if (sc > alpha) alpha = sc
            }
            return alpha
        }
        // 被将军时不能站着不动，必须搜索全部合法应将着法。
        val legal = rules.legalMoves(board, side)
        if (legal.isEmpty()) return -(MATE - ply)
        if (qdepth <= 0) return evaluate(board, side)
        for (m in orderMoves(board, legal, null, ply, side)) {
            val nb = rules.applyMove(board, m)
            val nh = hashAfter(hash, board, nb, m) xor zSide
            val sc = -quiesce(nb, 1 - side, ply + 1, -beta, -alpha, qdepth - 1, nh)
            if (sc >= beta) return beta
            if (sc > alpha) alpha = sc
        }
        return alpha
    }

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

    private fun pawnFiles(board: Array<IntArray>): Array<IntArray> {
        val files = Array(2) { IntArray(8) }
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p != 0 && rules.typeOf(p) == MalaysianRules.PAWN) files[rules.sideOf(p)][c]++
        }
        return files
    }

    /** 粗略机动性：车/象/后按滑行格数、马按 8 个落点、王按周围空格统计。 */
    private fun mobility(board: Array<IntArray>, s: Int): Int {
        var mob = 0
        val knightSteps = arrayOf(
            intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
            intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
        )
        val diag = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
        val ortho = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p == 0 || rules.sideOf(p) != s) continue
            when (rules.typeOf(p)) {
                MalaysianRules.KNIGHT -> {
                    for (d in knightSteps) {
                        val nr = r + d[0]; val nc = c + d[1]
                        if (nr !in 0..7 || nc !in 0..7) continue
                        val q = board[nr][nc]
                        if (q == 0 || rules.sideOf(q) != s) mob++
                    }
                }
                MalaysianRules.BISHOP, MalaysianRules.ROOK, MalaysianRules.QUEEN -> {
                    val t = rules.typeOf(p)
                    val dirs: List<IntArray> = when (t) {
                        MalaysianRules.BISHOP -> diag.toList()
                        MalaysianRules.ROOK -> ortho.toList()
                        else -> (diag + ortho).toList()
                    }
                    for (d in dirs) {
                        var nr = r + d[0]; var nc = c + d[1]
                        while (nr in 0..7 && nc in 0..7) {
                            val q = board[nr][nc]
                            if (q == 0) mob++
                            else {
                                if (rules.sideOf(q) != s) mob++
                                break
                            }
                            nr += d[0]; nc += d[1]
                        }
                    }
                }
                MalaysianRules.KING -> {
                    for (dr in -1..1) for (dc in -1..1) {
                        if (dr == 0 && dc == 0) continue
                        val nr = r + dr; val nc = c + dc
                        if (nr !in 0..7 || nc !in 0..7) continue
                        val q = board[nr][nc]
                        if (q == 0 || rules.sideOf(q) != s) mob++
                    }
                }
                else -> {}
            }
        }
        return mob
    }

    private fun evaluate(board: Array<IntArray>, side: Int): Int {
        var whiteScore = 0
        var whiteBishops = 0
        var blackBishops = 0
        val files = pawnFiles(board)
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p == 0) continue
            val s = rules.sideOf(p)
            val tp = rules.typeOf(p)
            var v = values[tp]
            val rr = if (s == 0) r else 7 - r
            v += pst[tp][rr * 8 + c]
            when (tp) {
                MalaysianRules.PAWN -> {
                    val adv = if (s == 0) 7 - r else r
                    v += adv * 4
                    // 通路兵：前方及相邻直行没有对方兵。
                    var passed = true
                    var rr2 = if (s == 0) r - 1 else r + 1
                    while (rr2 in 0..7 && passed) {
                        for (dc in -1..1) {
                            val cc = c + dc
                            if (cc in 0..7) {
                                val q = board[rr2][cc]
                                if (q != 0 && rules.sideOf(q) != s && rules.typeOf(q) == MalaysianRules.PAWN) {
                                    passed = false; break
                                }
                            }
                        }
                        rr2 += if (s == 0) -1 else 1
                    }
                    if (passed) v += 18 + adv * 7
                }
                MalaysianRules.PENDING -> {
                    val dist = kotlin.math.abs(r - rules.promoRow(s, c))
                    v += (7 - dist) * 8
                }
                MalaysianRules.BISHOP -> if (s == 0) whiteBishops++ else blackBishops++
                MalaysianRules.ROOK, MalaysianRules.QUEEN -> {
                    // 车/后占开放线或半开放线加分；车到对方次底线（7 线）加压。
                    val ownPawn = files[s][c]; val oppPawn = files[1 - s][c]
                    if (tp == MalaysianRules.ROOK) {
                        if (ownPawn == 0) v += if (oppPawn == 0) 20 else 11
                        if ((s == 0 && r == 1) || (s == 1 && r == 6)) v += 14
                    } else {
                        if (ownPawn == 0 && oppPawn == 0) v += 8
                    }
                }
                MalaysianRules.KING -> {
                    // 兵盾：王前方相邻三格有己方兵时小幅加分。
                    val dir = if (s == 0) -1 else 1
                    var shield = 0
                    val sr = r + dir
                    if (sr in 0..7) for (dc in -1..1) {
                        val cc = c + dc
                        if (cc in 0..7) {
                            val q = board[sr][cc]
                            if (q != 0 && rules.sideOf(q) == s && rules.typeOf(q) == MalaysianRules.PAWN) shield++
                        }
                    }
                    v += shield * 11
                    // 王周围 2 格内敌方大子越多越危险；王翼/后翼无兵遮挡的开放线扣分。
                    var danger = 0
                    for (r2 in (r - 2).coerceAtLeast(0)..(r + 2).coerceAtMost(7)) {
                        for (c2 in (c - 2).coerceAtLeast(0)..(c + 2).coerceAtMost(7)) {
                            val q = board[r2][c2]
                            if (q == 0 || rules.sideOf(q) == s) continue
                            val qt = rules.typeOf(q)
                            if (qt != MalaysianRules.PAWN && qt != MalaysianRules.KING) danger++
                        }
                    }
                    v -= danger.coerceAtMost(5) * 7
                    for (dc in -1..1) {
                        val cc = c + dc
                        if (cc in 0..7 && files[s][cc] == 0) v -= 12
                    }
                }
                else -> {}
            }
            if (s == 0) whiteScore += v else whiteScore -= v
        }
        if (whiteBishops >= 2) whiteScore += 28
        if (blackBishops >= 2) whiteScore -= 28

        // 兵型：叠兵、孤兵扣分，连兵小幅加分。
        for (s in 0..1) {
            val sign = if (s == 0) 1 else -1
            for (c in 0..7) {
                val n = files[s][c]
                if (n == 0) continue
                if (n > 1) whiteScore -= sign * (n - 1) * 9
                val left = if (c > 0) files[s][c - 1] else 0
                val right = if (c < 7) files[s][c + 1] else 0
                if (left == 0 && right == 0) whiteScore -= sign * 10
                else whiteScore += sign * 3
            }
        }
        // 机动性差值。
        whiteScore += (mobility(board, 0) - mobility(board, 1)) * 2
        val scoreForSide = if (side == 0) whiteScore else -whiteScore
        // 行棋方微小先手分。
        return scoreForSide + 4
    }
}

/** 马来西亚象棋对局管理：状态、悔棋、存盘、胜负判定。 */
class MalaysianGameManager(val rules: MalaysianRules = MalaysianRules()) {

    private data class Snap(val board: Array<IntArray>, val side: Int, val lastMove: MMove?, val result: Int)

    var board: Array<IntArray> = rules.initialBoard()
        private set
    var side: Int = 0
        private set
    var result: Int = 0 // 0 进行中，1 白胜，2 黑胜，3 和棋
        private set
    var lastMove: MMove? = null
        private set
    var whiteIsComputer = false
    var blackIsComputer = true
    var onChange: (() -> Unit)? = null

    private val snapshots = ArrayList<Snap>()
    private val history = ArrayList<Pair<Int, MMove>>()

    fun isComputerTurn(): Boolean = if (side == 0) whiteIsComputer else blackIsComputer
    fun canUndo(): Boolean = snapshots.isNotEmpty()
    fun historyList(): List<Pair<Int, MMove>> = history.toList()
    fun legalMoves(): List<MMove> = rules.legalMoves(board, side)

    private fun refreshResult() {
        val lm = rules.legalMoves(board, side)
        result = if (lm.isNotEmpty()) 0 else if (rules.inCheck(board, side)) (if (side == 0) 2 else 1) else 3
    }

    fun play(m: MMove): Boolean {
        if (result != 0) return false
        val valid = legalMoves().firstOrNull { it.fr == m.fr && it.fc == m.fc && it.tr == m.tr && it.tc == m.tc } ?: return false
        snapshots.add(Snap(Array(8) { board[it].clone() }, side, lastMove, result))
        history.add(side to valid)
        board = rules.applyMove(board, valid)
        lastMove = valid
        side = 1 - side
        refreshResult()
        onChange?.invoke()
        return true
    }

    fun undoForHuman() {
        if (snapshots.isEmpty()) return
        fun restoreOne() {
            val s = snapshots.removeAt(snapshots.size - 1)
            board = s.board; side = s.side; lastMove = s.lastMove; result = s.result
            if (history.isNotEmpty()) history.removeAt(history.size - 1)
        }
        restoreOne()
        var guard = 0
        while (snapshots.isNotEmpty() && isComputerTurn() && !(whiteIsComputer && blackIsComputer) && guard++ < 4) restoreOne()
        onChange?.invoke()
    }

    fun reset() {
        board = rules.initialBoard(); side = 0; lastMove = null; result = 0
        snapshots.clear(); history.clear()
        refreshResult()
        onChange?.invoke()
    }

    fun saveState(): String {
        val b = board.joinToString("/") { row -> row.joinToString(",") }
        val cfg = "${if (whiteIsComputer) 1 else 0},${if (blackIsComputer) 1 else 0}"
        val lm = lastMove?.let { "${it.fr},${it.fc},${it.tr},${it.tc}" } ?: ""
        return "$b|$side|$cfg|$lm"
    }

    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 3) return false
            val rows = p[0].split("/")
            if (rows.size != 8) return false
            val nb = Array(8) { IntArray(8) }
            for (r in rows.indices) {
                val cells = rows[r].split(",")
                if (cells.size != 8) return false
                for (c in cells.indices) {
                    val v = cells[c].toInt()
                    val t = if (v < 0) -v else v
                    if (v != 0 && t !in MalaysianRules.PAWN..MalaysianRules.PENDING) return false
                    nb[r][c] = v
                }
            }
            val newSide = p[1].toInt().let { if (it == 1) 1 else 0 }
            val cfg = p[2].split(",")
            val newWhiteComputer = cfg.getOrNull(0) == "1"
            val newBlackComputer = cfg.getOrNull(1) == "1"
            var newLast: MMove? = null
            if (p.size >= 4 && p[3].isNotBlank()) {
                val q = p[3].split(",")
                if (q.size == 4) {
                    val m = MMove(q[0].toInt(), q[1].toInt(), q[2].toInt(), q[3].toInt())
                    if (m.fr !in 0..7 || m.fc !in 0..7 || m.tr !in 0..7 || m.tc !in 0..7) return false
                    newLast = m
                }
            }
            // 全部校验通过后再替换，坏存档不会污染当前对局
            board = nb; side = newSide; lastMove = newLast
            whiteIsComputer = newWhiteComputer; blackIsComputer = newBlackComputer
            snapshots.clear(); history.clear()
            refreshResult()
            true
        } catch (_: Exception) { false }
    }
}