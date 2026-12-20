package com.example.xiangqi.games.draughts

/** 跳棋管理器：棋盘状态、回合、必胜/必败、悔棋、存档。 */
class DraughtsGameManager(val variant: DraughtsVariant) {
    val rules = DraughtsRules(variant)
    var board: Array<IntArray> = rules.initialBoard()
        private set
    var side: Int = 0
        private set
    var blackIsComputer = false
    var whiteIsComputer = true
    var lastMove: DraughtsMove? = null
        private set
    var onChange: (() -> Unit)? = null

    private data class Snap(
        val board: Array<IntArray>,
        val side: Int,
        val lastMove: DraughtsMove?,
        val kingSq0: Int, val kingCnt0: Int,
        val kingSq1: Int, val kingCnt1: Int
    )

    private val snapshots = ArrayList<Snap>()
    private val history = ArrayList<Pair<Int, DraughtsMove>>()

    // 弗里斯兰规则：场上仍有兵时，同一王最多连续 3 步非吃子移动。
    // 记录每方最近连续简单移动的王所在格（-1 表示无）和连续次数。
    private val kingSq = intArrayOf(-1, -1)
    private val kingCnt = intArrayOf(0, 0)

    fun isComputerTurn(): Boolean = if (side == 0) blackIsComputer else whiteIsComputer
    fun canUndo(): Boolean = snapshots.isNotEmpty()
    fun historyList(): List<Pair<Int, DraughtsMove>> = history.toList()

    private fun baseLegalMoves(): List<DraughtsMove> = rules.legalMoves(board, side)

    /** 该方是否仍至少有一枚兵。 */
    private fun hasMan(s: Int): Boolean {
        for (row in board) for (p in row) {
            if (rules.sideOf(p) == s && !rules.isKing(p)) return true
        }
        return false
    }

    /** 当前局面完整合法着法（含弗里斯兰三连步王限制）。 */
    fun legalMoves(): List<DraughtsMove> {
        val all = baseLegalMoves()
        if (variant != DraughtsVariant.FRISIAN) return all
        // 有吃子着法时吃子优先（Rules 已经只返回吃子着法），不受简单移动的三连步限制。
        if (all.isEmpty() || all.any { it.captures.isNotEmpty() }) return all
        if (!hasMan(side) || kingCnt[side] < 3 || kingSq[side] < 0) return all
        val n = variant.n
        val restrictedSq = kingSq[side]
        val filtered = all.filter { m ->
            if (m.captures.isNotEmpty()) return@filter true
            val piece = board[m.fr][m.fc]
            val fromSq = m.fr * n + m.fc
            !(rules.isKing(piece) && fromSq == restrictedSq)
        }
        // 受限的王不能再走简单步；如果因此没有任何合法着法，按无棋可走判负，不能把受限着法放回去。
        return filtered
    }

    /** 找到与 m 完全一致的本地合法着法（含连吃路径与升变标记），避免只比较起点/终点。 */
    private fun matchLegal(m: DraughtsMove): DraughtsMove? = legalMoves().firstOrNull {
        it.fr == m.fr && it.fc == m.fc && it.tr == m.tr && it.tc == m.tc &&
            it.captures == m.captures && it.promotedMid == m.promotedMid
    }

    /** 对引擎返回的着法做本地规则校验（尤其 Scan 不跟踪跨回合三连步限制）。 */
    fun isMoveAllowed(m: DraughtsMove): Boolean = matchLegal(m) != null

    /** 结果：1 黑胜，2 白胜，0 未结束。 */
    fun result(): Int {
        if (rules.countPieces(board, 0) == 0) return if (variant.losing) 1 else 2
        if (rules.countPieces(board, 1) == 0) return if (variant.losing) 2 else 1
        if (legalMoves().isEmpty()) {
            if (variant.losing) return if (side == 0) 1 else 2
            return if (side == 0) 2 else 1
        }
        return 0
    }

    private fun takeSnapshot() {
        snapshots.add(Snap(Array(board.size) { board[it].clone() }, side, lastMove,
            kingSq[0], kingCnt[0], kingSq[1], kingCnt[1]))
    }

    /** 在棋盘已经应用完本步之后调用，piece 是走子前该格上的棋子。 */
    private fun updateFrisianKingRule(mover: Int, m: DraughtsMove, piece: Int) {
        if (variant != DraughtsVariant.FRISIAN) return
        if (m.captures.isNotEmpty()) { kingSq[mover] = -1; kingCnt[mover] = 0; return }
        val n = variant.n
        if (!rules.isKing(piece)) { kingSq[mover] = -1; kingCnt[mover] = 0; return }
        val fromSq = m.fr * n + m.fc
        val toSq = m.tr * n + m.tc
        kingCnt[mover] = if (kingSq[mover] == fromSq) minOf(kingCnt[mover] + 1, 3) else 1
        kingSq[mover] = toSq
        // 用新棋盘判断：最后一枚兵刚好升变时限制立即解除。
        if (!hasMan(mover)) { kingSq[mover] = -1; kingCnt[mover] = 0 }
    }

    fun play(m: DraughtsMove): Boolean {
        if (result() != 0) return false
        val valid = matchLegal(m) ?: return false
        val mover = side
        val piece = board[valid.fr][valid.fc]
        takeSnapshot()
        history.add(side to valid)
        board = rules.apply(board, valid)
        updateFrisianKingRule(mover, valid, piece)
        lastMove = valid
        side = 1 - side
        onChange?.invoke()
        return true
    }

    /** 直接执行引擎给出的着法：仍先过本地规则（含弗里斯兰三连步限制），不接受明显非法着法。 */
    fun playTrusted(m: DraughtsMove): Boolean {
        if (result() != 0) return false
        val valid = matchLegal(m) ?: return false
        val mover = side
        val piece = board[valid.fr][valid.fc]
        takeSnapshot()
        history.add(side to valid)
        board = rules.apply(board, valid)
        updateFrisianKingRule(mover, valid, piece)
        lastMove = valid
        side = 1 - side
        onChange?.invoke()
        return true
    }

    fun undoForHuman() {
        if (snapshots.isEmpty()) return
        fun restore(s: Snap) {
            board = s.board; side = s.side; lastMove = s.lastMove
            kingSq[0] = s.kingSq0; kingCnt[0] = s.kingCnt0
            kingSq[1] = s.kingSq1; kingCnt[1] = s.kingCnt1
            if (history.isNotEmpty()) history.removeAt(history.size - 1)
        }
        restore(snapshots.removeAt(snapshots.size - 1))
        while (snapshots.isNotEmpty() && isComputerTurn() && !(blackIsComputer && whiteIsComputer)) {
            restore(snapshots.removeAt(snapshots.size - 1))
        }
        onChange?.invoke()
    }

    fun reset() {
        board = rules.initialBoard(); side = 0; lastMove = null
        snapshots.clear(); history.clear()
        kingSq[0] = -1; kingCnt[0] = 0; kingSq[1] = -1; kingCnt[1] = 0
        onChange?.invoke()
    }

    fun saveState(): String {
        val b = board.joinToString("/") { row -> row.joinToString(",") }
        val cfg = "${if (blackIsComputer) 1 else 0},${if (whiteIsComputer) 1 else 0}"
        val track = "${kingSq[0]},${kingCnt[0]},${kingSq[1]},${kingCnt[1]}"
        return "$b|$side|$cfg|$track"
    }

    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 3) return false
            val rows = p[0].split("/")
            if (rows.size != variant.n) return false
            val nb = Array(variant.n) { IntArray(variant.n) }
            for (r in rows.indices) {
                val cells = rows[r].split(",")
                if (cells.size != variant.n) return false
                for (c in cells.indices) {
                    val v = cells[c].toInt()
                    if (v !in 0..4) return false
                    nb[r][c] = v
                }
            }
            val nSide = p[1].toInt()
            if (nSide !in 0..1) return false
            val cfg = p[2].split(",")
            if (cfg.size < 2) return false
            val newBlackComputer = cfg[0] == "1"; val newWhiteComputer = cfg[1] == "1"
            var kSq0 = -1; var kCnt0 = 0; var kSq1 = -1; var kCnt1 = 0
            if (p.size >= 4) {
                val t = p[3].split(",")
                if (t.size >= 4) {
                    kSq0 = t[0].toInt(); kCnt0 = t[1].toInt()
                    kSq1 = t[2].toInt(); kCnt1 = t[3].toInt()
                }
            }
            if (kCnt0 !in 0..3 || kCnt1 !in 0..3) return false
            val totalSq = variant.n * variant.n
            if (kSq0 !in -1 until totalSq || kSq1 !in -1 until totalSq) return false
            if ((kCnt0 == 0) != (kSq0 == -1) || (kCnt1 == 0) != (kSq1 == -1)) return false
            // 全部校验通过后再替换
            board = nb; side = nSide; lastMove = null
            blackIsComputer = newBlackComputer; whiteIsComputer = newWhiteComputer
            kingSq[0] = kSq0; kingCnt[0] = kCnt0; kingSq[1] = kSq1; kingCnt[1] = kCnt1
            snapshots.clear(); history.clear()
            true
        } catch (_: Exception) { false }
    }
}