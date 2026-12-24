package com.example.xiangqi.games.other

import kotlin.math.abs

/** Pentago（旋转五子棋）：6×6、四个 3×3 象限；每回合落一子后必须把某个象限顺/逆时针转 90°，先连成五子者胜。 */
object PentagoRules {
    const val N = 6
    const val CELLS = 36

    data class Move(val cell: Int, val quadrant: Int, val clockwise: Boolean)

    fun quadrantOf(cell: Int): Int {
        val r = cell / N; val c = cell % N
        return (r / 3) * 2 + (c / 3)
    }

    /** 把象限 quadrant 旋转 90°（clockwise=true 顺时针），返回新棋盘。 */
    fun rotate(src: IntArray, quadrant: Int, clockwise: Boolean): IntArray {
        val out = src.copyOf()
        val br = (quadrant / 2) * 3; val bc = (quadrant % 2) * 3
        for (lr in 0 until 3) for (lc in 0 until 3) {
            val nr: Int; val nc: Int
            if (clockwise) { nr = lc; nc = 2 - lr } else { nr = 2 - lc; nc = lr }
            out[(br + nr) * N + (bc + nc)] = src[(br + lr) * N + (bc + lc)]
        }
        return out
    }

    /** 落子 + 旋转后的新棋盘（不修改原数组）。 */
    fun applyMove(src: IntArray, side: Int, m: Move): IntArray {
        val b = src.copyOf()
        b[m.cell] = side
        return rotate(b, m.quadrant, m.clockwise)
    }

    private val LINES: List<IntArray> = buildList {
        val dirs = arrayOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        for (r in 0 until N) for (c in 0 until N) for ((dr, dc) in dirs) {
            val er = r + 4 * dr; val ec = c + 4 * dc
            if (er !in 0 until N || ec !in 0 until N) continue
            add(IntArray(5) { k -> (r + k * dr) * N + (c + k * dc) })
        }
    }

    /** 所有连续 5 格窗口（共 32 条）。 */
    val WINDOWS: List<IntArray> get() = LINES

    fun hasFive(board: IntArray, side: Int): Boolean {
        for (line in LINES) {
            var ok = true
            for (i in 0 until 5) if (board[line[i]] != side) { ok = false; break }
            if (ok) return true
        }
        return false
    }

    /** 落子方走完一步后的胜者：先判落子方，再判对手（对手被转出五连算对手胜），都无则 0。 */
    fun winnerAfter(boardAfter: IntArray, mover: Int): Int {
        if (hasFive(boardAfter, mover)) return mover
        if (hasFive(boardAfter, 3 - mover)) return 3 - mover
        return 0
    }

    fun emptyCells(board: IntArray): List<Int> = board.indices.filter { board[it] == 0 }

    /** 存档解析后的完整对局状态。 */
    data class SavedState(val board: IntArray, val turn: Int, val over: Boolean, val winner: Int)

    /**
     * 解析并校验存档：
     * - 36 格只能是 0/1/2，双方棋子数差最多 1（兼容红/蓝任一方先走）
     * - 未结束时不能已有五连或满盘
     * - 结束时胜者必须与棋子五连一致（rotation 可能让对手成五，故胜者不一定等于 turn）
     * - 平局只允许棋盘已满且双方都没有五连
     */
    fun decodeState(raw: String?): SavedState? {
        if (raw == null) return null
        val p = raw.split("|")
        if (p.size != 4) return null
        val list = p[0].split(",").map { it.toIntOrNull() ?: return null }
        if (list.size != CELLS || list.any { it !in 0..2 }) return null
        val b = list.toIntArray()
        val turn = when (p[1]) { "1" -> 1; "2" -> 2; else -> return null }
        if (p[2] != "0" && p[2] != "1") return null
        val over = p[2] == "1"
        val winner = when (p[3]) { "0" -> 0; "1" -> 1; "2" -> 2; else -> return null }
        val c1 = b.count { it == 1 }
        val c2 = b.count { it == 2 }
        if (abs(c1 - c2) > 1) return null
        val w1 = hasFive(b, 1); val w2 = hasFive(b, 2)
        val full = b.none { it == 0 }
        if (over) {
            if (winner == 0) {
                if (!full || w1 || w2) return null
            } else {
                if (winner == 1 && !w1) return null
                if (winner == 2 && !w2) return null
                // 双方同时五连时规则判落子方胜；结束时 turn 仍保留为最后落子方
                if (w1 && w2 && winner != turn) return null
            }
        } else {
            if (winner != 0 || w1 || w2 || full) return null
        }
        return SavedState(b, turn, over, winner)
    }
}

/**
 * Pentago（旋转五子棋）AI v2：
 * - 位棋盘：每方 4 个 3×3 象限各存 9 位；旋转查表 O(1)，落子/撤销无数组拷贝
 * - Zobrist 风格的无碰撞三进制局面键（36 格 0/1/2 精确编码）+ 数组置换表
 * - 迭代加深 Alpha-Beta；根节点全盘扫描并去重等价旋转，内层按威胁/线路启发选点
 * - 节点级战术检测：四缺一补位后转任意无关象限即五连，发现一步杀直接返回
 * - 叶节点先判“轮到谁 + 谁有四缺一威胁”，再评估线路、双威胁、中心控制
 */
object PentagoAi {
    private const val WIN = 1_000_000
    private const val BIG = 10_000_000
    private const val WIN_W = 1_000_000

    private class Abort : RuntimeException(null, null, false, false)

    private fun packMove(cell: Int, q: Int, cw: Boolean): Int =
        (cell shl 3) or (q shl 1) or (if (cw) 1 else 0)

    private fun decodeMove(code: Int): PentagoRules.Move =
        PentagoRules.Move(code ushr 3, (code ushr 1) and 3, (code and 1) == 1)

    private val LINE_MASKS: LongArray = PentagoRules.WINDOWS.map { line ->
        var m = 0L
        for (c in line) m = m or (1L shl c)
        m
    }.toLongArray()

    private val POW3 = LongArray(PentagoRules.CELLS).also {
        var p = 1L
        for (i in it.indices) { it[i] = p; p *= 3L }
    }

    private val CELL_QUAD = IntArray(PentagoRules.CELLS)
    private val CELL_BIT = IntArray(PentagoRules.CELLS)

    /** 9 位象限模式旋转查表。 */
    private val ROT_CW = IntArray(512)
    private val ROT_CCW = IntArray(512)

    /** EXPAND[q][9位模式]：展开成 36 位全局棋盘；CONTRIB 展开成三进制键贡献。 */
    private val EXPAND = Array(4) { LongArray(512) }
    private val CONTRIB = Array(4) { LongArray(512) }

    private val CELL_WINDOW_MASKS: Array<LongArray>
    private val CELL_CENTER_BONUS = IntArray(PentagoRules.CELLS)
    private val INNER_MASK: Long
    private val CENTER4_MASK: Long
    private val MY_W = intArrayOf(0, 4, 22, 190, 4200)
    private val OP_W = intArrayOf(0, 4, 24, 210, 4600)

    init {
        for (cell in 0 until PentagoRules.CELLS) {
            val r = cell / 6; val c = cell % 6
            val q = (r / 3) * 2 + (c / 3)
            val local = (r % 3) * 3 + (c % 3)
            CELL_QUAD[cell] = q
            CELL_BIT[cell] = 1 shl local
            CELL_CENTER_BONUS[cell] = when {
                r in 2..3 && c in 2..3 -> 12
                r in 1..4 && c in 1..4 -> 6
                else -> 0
            }
        }
        for (pat in 0 until 512) {
            var cw = 0; var ccw = 0
            for (lr in 0 until 3) for (lc in 0 until 3) {
                val bit = 1 shl (lr * 3 + lc)
                if (pat and bit == 0) continue
                cw = cw or (1 shl (lc * 3 + (2 - lr)))
                ccw = ccw or (1 shl ((2 - lc) * 3 + lr))
            }
            ROT_CW[pat] = cw
            ROT_CCW[pat] = ccw
        }
        for (q in 0 until 4) {
            val br = (q / 2) * 3; val bc = (q % 2) * 3
            for (pat in 0 until 512) {
                var exp = 0L; var con = 0L
                for (lr in 0 until 3) for (lc in 0 until 3) {
                    if (pat and (1 shl (lr * 3 + lc)) == 0) continue
                    val g = (br + lr) * 6 + (bc + lc)
                    exp = exp or (1L shl g)
                    con += POW3[g]
                }
                EXPAND[q][pat] = exp
                CONTRIB[q][pat] = con
            }
        }
        val lists = Array(PentagoRules.CELLS) { ArrayList<Long>() }
        for (mask in LINE_MASKS) {
            for (cell in 0 until PentagoRules.CELLS) {
                if ((mask ushr cell) and 1L == 1L) lists[cell].add(mask)
            }
        }
        CELL_WINDOW_MASKS = Array(PentagoRules.CELLS) { lists[it].toLongArray() }
        var inner = 0L; var center = 0L
        for (cell in 0 until PentagoRules.CELLS) {
            val r = cell / 6; val c = cell % 6
            if (r in 1..4 && c in 1..4) inner = inner or (1L shl cell)
            if (r in 2..3 && c in 2..3) center = center or (1L shl cell)
        }
        INNER_MASK = inner
        CENTER4_MASK = center
    }

    private fun encodeBoard(board: IntArray): IntArray {
        val b = IntArray(8)
        for (cell in 0 until PentagoRules.CELLS) {
            val v = board[cell]
            if (v == 1 || v == 2) {
                val base = if (v == 1) 0 else 4
                val q = CELL_QUAD[cell]
                b[base + q] = b[base + q] or CELL_BIT[cell]
            }
        }
        return b
    }

    private fun expandSide(b: IntArray, base: Int): Long =
        EXPAND[0][b[base]] or EXPAND[1][b[base + 1]] or
            EXPAND[2][b[base + 2]] or EXPAND[3][b[base + 3]]

    private fun hasFiveBits(bits: Long): Boolean {
        for (mask in LINE_MASKS) if (bits and mask == mask) return true
        return false
    }

    private fun hasFiveQ(b: IntArray, side: Int): Boolean =
        hasFiveBits(expandSide(b, if (side == 1) 0 else 4))

    /** 36 格三进制精确键 + 行动方；不会像 Zobrist 那样碰撞。 */
    private fun keyFor(b: IntArray, turn: Int): Long {
        var k = 0L
        for (q in 0 until 4) {
            k += CONTRIB[q][b[q]] + 2L * CONTRIB[q][b[q + 4]]
        }
        return (k shl 1) or (turn - 1).toLong()
    }

    private fun isOccupied(b: IntArray, cell: Int): Boolean {
        val q = CELL_QUAD[cell]; val bit = CELL_BIT[cell]
        return (b[q] and bit) != 0 || (b[4 + q] and bit) != 0
    }

    /** 原地落子（进 cell 所在象限）+ 旋转任意指定象限 q；撤销必须调用 undoInPlace。 */
    private fun applyInPlace(b: IntArray, side: Int, code: Int) {
        val cell = code ushr 3
        val qRot = (code ushr 1) and 3
        val base = if (side == 1) 0 else 4
        val qCell = CELL_QUAD[cell]
        b[base + qCell] = b[base + qCell] or CELL_BIT[cell]
        val rot = if ((code and 1) == 1) ROT_CW else ROT_CCW
        b[qRot] = rot[b[qRot]]
        b[4 + qRot] = rot[b[4 + qRot]]
    }

    private fun undoInPlace(b: IntArray, side: Int, code: Int) {
        val cell = code ushr 3
        val qRot = (code ushr 1) and 3
        val rot = if ((code and 1) == 1) ROT_CCW else ROT_CW
        b[qRot] = rot[b[qRot]]
        b[4 + qRot] = rot[b[4 + qRot]]
        val base = if (side == 1) 0 else 4
        val qCell = CELL_QUAD[cell]
        b[base + qCell] = b[base + qCell] and CELL_BIT[cell].inv()
    }

    private fun leafScore(b: IntArray, perspective: Int, sideToMove: Int): Int {
        val pBase = if (perspective == 1) 0 else 4
        val oBase = if (perspective == 1) 4 else 0
        val myBits = expandSide(b, pBase)
        val opBits = expandSide(b, oBase)
        if (hasFiveBits(myBits)) return WIN
        if (hasFiveBits(opBits)) return -WIN

        val occupied = myBits or opBits
        var sc = 0
        var myThreatsMask = 0L
        var opThreatsMask = 0L
        for (mask in LINE_MASKS) {
            val mc = java.lang.Long.bitCount(myBits and mask)
            val oc = java.lang.Long.bitCount(opBits and mask)
            if (oc == 0 && mc > 0) {
                sc += MY_W[mc]
                if (mc == 4) myThreatsMask = myThreatsMask or (mask and occupied.inv())
            } else if (mc == 0 && oc > 0) {
                sc -= OP_W[oc]
                if (oc == 4) opThreatsMask = opThreatsMask or (mask and occupied.inv())
            }
        }
        val myT = java.lang.Long.bitCount(myThreatsMask)
        val opT = java.lang.Long.bitCount(opThreatsMask)
        // 四缺一补位后，转任意不相关象限即可保住五连，因此轮到谁有四缺一基本等同于一步杀
        if (sideToMove == perspective) {
            if (myT > 0) return WIN - 16
        } else {
            if (opT > 0) return -WIN + 16
        }
        sc += myT * 1000 + if (myT >= 2) 2100 else 0
        sc -= opT * 1200 + if (opT >= 2) 2400 else 0
        sc += (java.lang.Long.bitCount(myBits and CENTER4_MASK) -
            java.lang.Long.bitCount(opBits and CENTER4_MASK)) * 5
        sc += (java.lang.Long.bitCount(myBits and INNER_MASK) -
            java.lang.Long.bitCount(opBits and INNER_MASK)) * 3
        return sc
    }

    private fun cellHeuristic(myBits: Long, opBits: Long, cell: Int): Int {
        var h = CELL_CENTER_BONUS[cell]
        for (mask in CELL_WINDOW_MASKS[cell]) {
            val mc = java.lang.Long.bitCount(myBits and mask)
            val oc = java.lang.Long.bitCount(opBits and mask)
            if (oc == 0) h += mc * mc * 5 + mc * 10
            if (mc == 0) h += oc * oc * 5 + oc * 12
            if (oc == 0 && mc == 4) h += 50_000
            if (mc == 0 && oc == 4) h += 60_000
            if (oc == 0 && mc == 3) h += 260
            if (mc == 0 && oc == 3) h += 300
        }
        return h
    }

    private class MoveList(val codes: IntArray, val scores: IntArray, val size: Int)

    private class Search(
        initial: IntArray,
        val rootSide: Int,
        val deadlineNs: Long,
        ttCapacity: Int
    ) {
        val b = initial.copyOf()
        val nodes get() = nodeCount
        private var nodeCount = 0

        private val ttMask = ttCapacity - 1
        private val ttKey = LongArray(ttCapacity)
        private val ttDepth = ByteArray(ttCapacity)
        private val ttScore = IntArray(ttCapacity)
        private val ttFlag = ByteArray(ttCapacity)
        private val ttMove = IntArray(ttCapacity) { -1 }
        private val killers = IntArray(48) { -1 }
        private val history = IntArray(288)

        private val dedupeKeys = LongArray(1024)
        private val dedupeStamp = IntArray(1024)
        private var dedupeEpoch = 0
        private val cellOrder = IntArray(PentagoRules.CELLS)
        private val cellScores = IntArray(PentagoRules.CELLS)

        fun tick() {
            nodeCount++
            if ((nodeCount and 63) == 0 && System.nanoTime() >= deadlineNs) throw Abort()
        }

        private fun ttSlot(key: Long): Int {
            var h = key
            h = h xor (h ushr 33)
            h *= -0xae502812aa7333L
            h = h xor (h ushr 29)
            return h.toInt() and ttMask
        }

        private fun beginDedupe() {
            if (dedupeEpoch == Int.MAX_VALUE) {
                dedupeStamp.fill(0)
                dedupeEpoch = 1
            } else dedupeEpoch++
        }

        /** 返回 true 表示新局面，false 表示与本次生成中已有候选取到同一旋转结果。 */
        private fun markDedupe(key: Long): Boolean {
            var idx = ((key xor (key ushr 32)).toInt()) and 1023
            while (true) {
                if (dedupeStamp[idx] != dedupeEpoch) {
                    dedupeStamp[idx] = dedupeEpoch
                    dedupeKeys[idx] = key
                    return true
                }
                if (dedupeKeys[idx] == key) return false
                idx = (idx + 1) and 1023
            }
        }

        private fun insertTop(codes: IntArray, scores: IntArray, countIn: Int, limit: Int, code: Int, score: Int): Int {
            var count = countIn
            if (limit <= 0) return count
            if (count >= limit && score <= scores[limit - 1]) return count
            var pos = if (count < limit) count else limit - 1
            while (pos > 0 && scores[pos - 1] < score) {
                scores[pos] = scores[pos - 1]
                codes[pos] = codes[pos - 1]
                pos--
            }
            codes[pos] = code
            scores[pos] = score
            if (count < limit) count++
            return count
        }

        /**
         * 检查“四缺一”补位后能否连成五子：逐个威胁格尝试 8 种旋转，
         * 找到一步杀立即返回着法编码，否则 -1。每次 apply 后必然配对 undo。
         */
        private fun findThreatWin(side: Int, myBits: Long, opBits: Long): Int {
            val occupied = myBits or opBits
            var threats = 0L
            for (mask in LINE_MASKS) {
                if ((opBits and mask) == 0L && java.lang.Long.bitCount(myBits and mask) == 4) {
                    threats = threats or (mask and occupied.inv())
                }
            }
            if (threats == 0L) return -1
            var t = threats
            while (t != 0L) {
                val cell = java.lang.Long.numberOfTrailingZeros(t)
                t = t and (t - 1)
                for (q in 0 until 4) for (cw in 0..1) {
                    val code = packMove(cell, q, cw == 1)
                    applyInPlace(b, side, code)
                    val win = hasFiveQ(b, side)
                    undoInPlace(b, side, code)
                    if (win) return code
                }
            }
            return -1
        }

        fun generateRootMoves(side: Int, limit: Int): MoveList {
            val opp = 3 - side
            val codes = IntArray(limit)
            val scores = IntArray(limit)
            var count = 0
            beginDedupe()
            for (cell in 0 until PentagoRules.CELLS) {
                if (isOccupied(b, cell)) continue
                for (q in 0 until 4) for (cw in 0..1) {
                    val code = packMove(cell, q, cw == 1)
                    applyInPlace(b, side, code)
                    val win = hasFiveQ(b, side)
                    val sc = when {
                        win -> WIN_W
                        hasFiveQ(b, opp) -> -WIN_W
                        else -> leafScore(b, side, opp)
                    }
                    val ck = keyFor(b, opp)
                    undoInPlace(b, side, code)
                    if (win) return MoveList(intArrayOf(code), intArrayOf(WIN_W), 1)
                    if (!markDedupe(ck)) continue
                    count = insertTop(codes, scores, count, limit, code, sc)
                }
            }
            return MoveList(codes, scores, count)
        }

        fun generateMoves(side: Int, depth: Int, limit: Int): MoveList {
            val opp = 3 - side
            val meBase = if (side == 1) 0 else 4
            val oppBase = if (side == 1) 4 else 0
            val myBits = expandSide(b, meBase)
            val opBits = expandSide(b, oppBase)

            val immediate = findThreatWin(side, myBits, opBits)
            if (immediate >= 0) return MoveList(intArrayOf(immediate), intArrayOf(WIN_W), 1)

            var m = 0
            for (cell in 0 until PentagoRules.CELLS) {
                if (isOccupied(b, cell)) continue
                cellOrder[m] = cell
                cellScores[m] = cellHeuristic(myBits, opBits, cell)
                m++
            }
            if (m == 0) return MoveList(IntArray(0), IntArray(0), 0)
            for (i in 1 until m) {
                val c = cellOrder[i]; val s = cellScores[i]
                var j = i - 1
                while (j >= 0 && cellScores[j] < s) {
                    cellOrder[j + 1] = cellOrder[j]
                    cellScores[j + 1] = cellScores[j]
                    j--
                }
                cellOrder[j + 1] = c
                cellScores[j + 1] = s
            }

            val cellLimit = when {
                depth >= 5 -> 7
                depth >= 3 -> 8
                depth == 2 -> 10
                else -> 12
            }
            val cells = minOf(cellLimit, m)
            val codes = IntArray(limit)
            val scores = IntArray(limit)
            var count = 0
            beginDedupe()
            for (ci in 0 until cells) {
                val cell = cellOrder[ci]
                for (q in 0 until 4) for (cw in 0..1) {
                    val code = packMove(cell, q, cw == 1)
                    applyInPlace(b, side, code)
                    val win = hasFiveQ(b, side)
                    val sc = when {
                        win -> WIN_W
                        hasFiveQ(b, opp) -> -WIN_W
                        else -> leafScore(b, side, opp)
                    }
                    val ck = keyFor(b, opp)
                    undoInPlace(b, side, code)
                    if (win) return MoveList(intArrayOf(code), intArrayOf(WIN_W), 1)
                    if (!markDedupe(ck)) continue
                    count = insertTop(codes, scores, count, limit, code, sc)
                }
            }
            return MoveList(codes, scores, count)
        }

        fun search(side: Int, depth: Int, alphaIn: Int, betaIn: Int, ply: Int = 0): Int {
            tick()
            // 上一手是 3-side；旋转可能同时形成双方五连，规则判落子方优先
            val prev = 3 - side
            if (hasFiveQ(b, prev)) return if (prev == rootSide) WIN else -WIN
            if (hasFiveQ(b, side)) return if (side == rootSide) WIN else -WIN
            if (depth <= 0) return leafScore(b, rootSide, side)

            val key = keyFor(b, side)
            val slot = ttSlot(key)
            var ttBest = -1
            if (ttFlag[slot] != 0.toByte() && ttKey[slot] == key) {
                ttBest = ttMove[slot]
                if (ttDepth[slot] >= depth) {
                    val ts = ttScore[slot]
                    when (ttFlag[slot].toInt()) {
                        1 -> return ts
                        2 -> if (ts >= betaIn) return ts
                        3 -> if (ts <= alphaIn) return ts
                    }
                }
            }

            val limit = when {
                depth >= 5 -> 9
                depth >= 3 -> 11
                depth == 2 -> 13
                else -> 16
            }
            val moves = generateMoves(side, depth, limit)
            if (moves.size == 0) return 0 // 满盘且无五连 = 平局
            // 历史启发：让曾经引发截断的着法更靠前
            if (moves.size > 2) {
                for (i in 0 until moves.size) moves.scores[i] += history[moves.codes[i]] / 8
                for (i in 1 until moves.size) {
                    val c = moves.codes[i]
                    val s = moves.scores[i]
                    var j = i - 1
                    while (j >= 0 && moves.scores[j] < s) {
                        moves.codes[j + 1] = moves.codes[j]
                        moves.scores[j + 1] = moves.scores[j]
                        j--
                    }
                    moves.codes[j + 1] = c
                    moves.scores[j + 1] = s
                }
            }
            if (ttBest >= 0 && moves.codes[0] != ttBest) {
                for (i in 1 until moves.size) {
                    if (moves.codes[i] == ttBest) {
                        val tc = moves.codes[0]; val ts = moves.scores[0]
                        moves.codes[0] = moves.codes[i]; moves.scores[0] = moves.scores[i]
                        moves.codes[i] = tc; moves.scores[i] = ts
                        break
                    }
                }
            }
            val killer = if (ply < killers.size) killers[ply] else -1
            if (killer >= 0 && moves.codes[0] != killer) {
                for (i in 1 until moves.size) {
                    if (moves.codes[i] == killer) {
                        val tc = moves.codes[0]; val ts = moves.scores[0]
                        moves.codes[0] = moves.codes[i]; moves.scores[0] = moves.scores[i]
                        moves.codes[i] = tc; moves.scores[i] = ts
                        break
                    }
                }
            }

            var alpha = alphaIn
            var beta = betaIn
            val maximizing = side == rootSide
            var best = if (maximizing) -BIG else BIG
            var bestMove = moves.codes[0]
            val origAlpha = alphaIn
            val origBeta = betaIn
            var firstMove = true
            for (i in 0 until moves.size) {
                val code = moves.codes[i]
                applyInPlace(b, side, code)
                val sc = try {
                    if (firstMove) {
                        search(3 - side, depth - 1, alpha, beta, ply + 1)
                    } else if (maximizing) {
                        val v = search(3 - side, depth - 1, alpha, alpha + 1, ply + 1)
                        if (v > alpha && v < beta) search(3 - side, depth - 1, alpha, beta, ply + 1) else v
                    } else {
                        val v = search(3 - side, depth - 1, beta - 1, beta, ply + 1)
                        if (v > alpha && v < beta) search(3 - side, depth - 1, alpha, beta, ply + 1) else v
                    }
                } finally {
                    undoInPlace(b, side, code)
                }
                firstMove = false
                if (maximizing) {
                    if (sc > best) { best = sc; bestMove = code }
                    if (best > alpha) alpha = best
                } else {
                    if (sc < best) { best = sc; bestMove = code }
                    if (best < beta) beta = best
                }
                if (alpha >= beta) {
                    if (ply < killers.size) killers[ply] = code
                    history[code] = minOf(8000, history[code] + depth * depth * 4)
                    break
                }
            }

            val flag = when {
                best <= origAlpha -> 3 // UPPER
                best >= origBeta -> 2 // LOWER
                else -> 1 // EXACT
            }
            if (ttFlag[slot] == 0.toByte() || ttKey[slot] != key || ttDepth[slot].toInt() <= depth) {
                ttKey[slot] = key
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttScore[slot] = best
                ttFlag[slot] = flag.toByte()
                ttMove[slot] = bestMove
            }
            return best
        }
    }

    fun bestMove(board: IntArray, side: Int, level: Int, budgetMs: Long = 700L): PentagoRules.Move? {
        if (side !in 1..2 || board.size < PentagoRules.CELLS || board.any { it !in 0..2 }) return null
        val initial = encodeBoard(board)
        if (hasFiveQ(initial, 1) || hasFiveQ(initial, 2)) return null
        if ((0 until PentagoRules.CELLS).none { i -> !isOccupied(initial, i) }) return null

        // 1) 根节点全盘立即五连检测（落子后任意旋转只要成五即直接走）
        for (cell in 0 until PentagoRules.CELLS) {
            if (isOccupied(initial, cell)) continue
            for (q in 0 until 4) for (cw in 0..1) {
                val code = packMove(cell, q, cw == 1)
                applyInPlace(initial, side, code)
                val win = hasFiveQ(initial, side)
                undoInPlace(initial, side, code)
                if (win) return decodeMove(code)
            }
        }

        val lv = level.coerceIn(0, 2)
        val budget = when (lv) {
            0 -> budgetMs.coerceIn(40L, 300L)
            1 -> budgetMs.coerceIn(120L, 1000L)
            else -> budgetMs.coerceIn(300L, 1900L)
        }
        val deadline = System.nanoTime() + budget * 1_000_000L
        val cap = when (lv) {
            0 -> 1 shl 14
            1 -> 1 shl 16
            else -> 1 shl 17
        }
        val search = Search(initial, side, deadline, cap)
        val rootLimit = when (lv) { 0 -> 12; 1 -> 32; else -> 56 }
        val root = search.generateRootMoves(side, rootLimit)
        if (root.size == 0) return null
        val rootCodes = root.codes.copyOf(root.size)
        val rootScores = root.scores.copyOf(root.size)
        val rootCount = root.size
        var bestCode = rootCodes[0]
        val iterScores = IntArray(rootCount) { -BIG }
        val maxDepth = when (lv) { 0 -> 1; 1 -> 5; else -> 8 }

        try {
            outer@ for (depth in 1..maxDepth) {
                var iterBest = -1
                var iterScore = -BIG
                var alpha = -BIG
                var aborted = false
                for (i in 0 until rootCount) {
                    if (depth > 1 && System.nanoTime() >= deadline) { aborted = true; break }
                    val code = rootCodes[i]
                    applyInPlace(search.b, side, code)
                    var sc = 0
                    try {
                        sc = search.search(3 - side, depth - 1, alpha, BIG, 1)
                    } catch (_: Abort) {
                        aborted = true
                    } finally {
                        undoInPlace(search.b, side, code)
                    }
                    if (aborted) break
                    iterScores[i] = sc
                    if (sc > iterScore) { iterScore = sc; iterBest = code }
                    if (sc > alpha) alpha = sc
                    if (alpha >= WIN) break
                }
                if (aborted) break
                if (iterBest >= 0) {
                    bestCode = iterBest
                    // 按本轮分值重排根候选，下一层迭代更快遇到好棋
                    val idxs = (0 until rootCount).sortedByDescending { iterScores[it] }
                    val newCodes = IntArray(rootCount)
                    val newScores = IntArray(rootCount)
                    for (k in 0 until rootCount) {
                        val idx = idxs[k]
                        newCodes[k] = rootCodes[idx]
                        newScores[k] = rootScores[idx]
                    }
                    for (k in 0 until rootCount) {
                        rootCodes[k] = newCodes[k]
                        rootScores[k] = newScores[k]
                        iterScores[k] = -BIG
                    }
                }
                if (iterScore >= WIN - 100) break
                if (System.nanoTime() >= deadline) break
            }
        } catch (_: Abort) {
            // 保留上一层完整迭代结果
        }
        return decodeMove(bestCode)
    }
}