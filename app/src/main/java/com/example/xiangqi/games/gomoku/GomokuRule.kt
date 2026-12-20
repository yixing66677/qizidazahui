package com.example.xiangqi.games.gomoku

/**
 * 五子棋规则核心（纯 Kotlin，可主机单测）。
 *
 * 交叉点棋盘，黑先，双方轮流在空点落子，横/竖/斜任意方向连续 5 子即获胜；棋盘下满无胜者判平。
 * 无吃子、无禁手（简化）。尺寸动态：自由规则支持 13～22 路；标准五子棋和连珠固定 15 路。
 *
 * 坐标：board[row][col]，0..size-1。棋子 Char：' ' 空、'X' 黑、'O' 白。
 */
const val GOMOKU_SIZE = 15

/** 对局结果。 */
sealed class GomokuResult {
    object Playing : GomokuResult()
    data class Win(val blackWins: Boolean, val reason: String? = null) : GomokuResult()
    object Draw : GomokuResult()
}

object GomokuRule {

    const val EMPTY: Char = ' '
    const val BLACK: Char = 'X'
    const val WHITE: Char = 'O'

    /** 规则：0=自由五子棋（连五及以上都赢），1=标准五子棋（长连不算赢），2=连珠（黑方有禁手）。 */
    const val RULE_FREE = 0
    const val RULE_STANDARD = 1
    const val RULE_RENJU = 2

    /** Rapfi 在 13～22 路自由规则下有匹配的神经网络权重；标准/连珠只支持 15 路。 */
    const val MIN_FREE_SIZE = 13
    const val MAX_FREE_SIZE = 22
    val FREE_SIZES: List<Int> = (MIN_FREE_SIZE..MAX_FREE_SIZE).toList()

    fun isValidFreeSize(size: Int): Boolean = size in MIN_FREE_SIZE..MAX_FREE_SIZE

    private val DIRS = arrayOf(
        intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1)
    )

    fun emptyBoard(size: Int = GOMOKU_SIZE): Array<CharArray> = Array(size) { CharArray(size) { EMPTY } }

    fun cloneBoard(b: Array<CharArray>): Array<CharArray> = Array(b.size) { r -> b[r].clone() }

    fun inBoard(board: Array<CharArray>, r: Int, c: Int): Boolean =
        r in board.indices && c in board[0].indices

    fun opponent(s: Char): Char = if (s == BLACK) WHITE else BLACK

    fun canPlace(board: Array<CharArray>, r: Int, c: Int): Boolean =
        inBoard(board, r, c) && board[r][c] == EMPTY

    fun place(board: Array<CharArray>, r: Int, c: Int, side: Char) {
        board[r][c] = side
    }

    fun isFull(board: Array<CharArray>): Boolean =
        board.all { row -> row.none { it == EMPTY } }

    /** 以 (r,c) 为最后一手，按指定规则判断该方是否获胜。 */
    fun checkWin(board: Array<CharArray>, r: Int, c: Int, rule: Int = RULE_FREE): Boolean {
        val s = board[r][c]
        if (s == EMPTY) return false
        for (d in DIRS) {
            var count = 1
            count += ray(board, r, c, d[0], d[1], s)
            count += ray(board, r, c, -d[0], -d[1], s)
            when (rule) {
                RULE_FREE -> if (count >= 5) return true
                RULE_STANDARD -> if (count == 5) return true          // 长连不算赢
                RULE_RENJU -> {
                    if (s == WHITE) { if (count >= 5) return true }   // 白方长连算赢
                    else if (count == 5) return true                  // 黑方只有恰好五连算赢
                }
                else -> if (count >= 5) return true
            }
        }
        return false
    }

    // ---------------- 连珠黑方禁手判定 ----------------

    /**
     * 黑方落子后判定禁手：长连、四四、三三。
     * 返回 null 表示合法；否则返回原因。调用前黑子必须已经放在 (r,c) 上。
     */
    fun renjuForbiddenReason(board: Array<CharArray>, r: Int, c: Int): String? {
        if (board[r][c] != BLACK) return null
        return forbiddenReasonAt(board, r, c, 3)
    }

    /**
     * RIF 递归禁手判定（带深度上限避免活三互相递归无限展开）。
     * 一个“三”必须能由一步不违反禁手的黑棋变成活四（直四）；若延伸点本身是四四/三三/长连禁手，
     * 则该三为“假三”，不计入三三。调用前黑子必须已放在 (r,c)。
     */
    private fun forbiddenReasonAt(board: Array<CharArray>, r: Int, c: Int, depth: Int): String? {
        // 连珠规则：同一手既成五又形成长连时，五连优先（黑方直接获胜），不能判成长连禁手。
        var hasFive = false
        var hasOverline = false
        for (d in DIRS) {
            val cnt = 1 + ray(board, r, c, d[0], d[1], BLACK) + ray(board, r, c, -d[0], -d[1], BLACK)
            if (cnt == 5) hasFive = true
            else if (cnt >= 6) hasOverline = true
        }
        if (hasFive) return null
        if (hasOverline) return "长连"
        // 双四：统计有两个及以上方向各自存在成五点（同一方向的活四只算一个四）
        var fourDirs = 0
        for (d in DIRS) {
            val pts = HashSet<Long>()
            collectWinningPoints(board, r, c, d[0], d[1], pts)
            if (pts.isNotEmpty()) fourDirs++
        }
        if (fourDirs >= 2) return "四四"

        // 三三：每个方向上若能再落一子（且该子不违反禁手）形成活四，记为一个活三方向
        var openThreeDirs = 0
        for (d in DIRS) {
            if (hasOpenThree(board, r, c, d[0], d[1], depth)) openThreeDirs++
        }
        if (openThreeDirs >= 2) return "三三"
        return null
    }

    /** 收集相对于刚落黑子 (r,c) 在方向 (dr,dc) 上，再补一子即可形成恰好五连的空点。 */
    private fun collectWinningPoints(
        board: Array<CharArray>, r: Int, c: Int, dr: Int, dc: Int, out: HashSet<Long>
    ) {
        for (k in -4..4) {
            if (k == 0) continue
            val er = r + dr * k
            val ec = c + dc * k
            if (!inBoard(board, er, ec) || board[er][ec] != EMPTY) continue
            board[er][ec] = BLACK
            val cnt = 1 +
                ray(board, er, ec, dr, dc, BLACK) +
                ray(board, er, ec, -dr, -dc, BLACK)
            // 这条五连必须包含原来的 (r,c)，且长度恰好为 5（长连不算活四/成五）
            val containsOrigin = isOnLine(er, ec, dr, dc, r, c)
            board[er][ec] = EMPTY
            if (containsOrigin && cnt == 5) out.add((er.toLong() shl 32) or ec.toLong())
        }
    }

    private fun isOnLine(r0: Int, c0: Int, dr: Int, dc: Int, r: Int, c: Int): Boolean {
        val ddr = r - r0
        val ddc = c - c0
        return ddr * dc - ddc * dr == 0 && (dr == 0 || ddr % dr == 0) && (dc == 0 || ddc % dc == 0)
    }

    /** 当前方向上，是否能在 (r,c) 附近再补一子形成两个不同成五点的活四（即活三）；补子本身必须是合法黑着。 */
    private fun hasOpenThree(board: Array<CharArray>, r: Int, c: Int, dr: Int, dc: Int, depth: Int): Boolean {
        for (k in -4..4) {
            if (k == 0) continue
            val er = r + dr * k
            val ec = c + dc * k
            if (!inBoard(board, er, ec) || board[er][ec] != EMPTY) continue
            board[er][ec] = BLACK
            // 补子后该方向上的连续黑子数必须不超过 4（若已成五则不是“三”）
            val cnt = 1 + ray(board, er, ec, dr, dc, BLACK) + ray(board, er, ec, -dr, -dc, BLACK)
            val extensionForbidden = cnt <= 4 && depth > 0 &&
                forbiddenReasonAt(board, er, ec, depth - 1) != null
            if (cnt <= 4 && !extensionForbidden) {
                // 统计在这条线上再补一子能形成恰好五连的空点（必须同时包含原点 (r,c) 和补子点）
                val pts = HashSet<Long>()
                for (j in -4..4) {
                    if (j == 0) continue
                    val fr = er + dr * j
                    val fc = ec + dc * j
                    if (!inBoard(board, fr, fc) || board[fr][fc] != EMPTY) continue
                    board[fr][fc] = BLACK
                    val c2 = 1 +
                        ray(board, fr, fc, dr, dc, BLACK) +
                        ray(board, fr, fc, -dr, -dc, BLACK)
                    val ok = isOnLine(fr, fc, dr, dc, r, c) && c2 == 5
                    board[fr][fc] = EMPTY
                    if (ok) pts.add((fr.toLong() shl 32) or fc.toLong())
                }
                if (pts.size >= 2) { board[er][ec] = EMPTY; return true }
            }
            board[er][ec] = EMPTY
        }
        return false
    }

    private fun ray(board: Array<CharArray>, r: Int, c: Int, dr: Int, dc: Int, s: Char): Int {
        var n = 0
        var rr = r + dr
        var cc = c + dc
        while (inBoard(board, rr, cc) && board[rr][cc] == s) {
            n++; rr += dr; cc += dc
        }
        return n
    }

    fun resultAfterMove(board: Array<CharArray>, r: Int, c: Int, side: Char, rule: Int = RULE_FREE): GomokuResult {
        if (checkWin(board, r, c, rule)) return GomokuResult.Win(side == BLACK)
        if (isFull(board)) return GomokuResult.Draw
        return GomokuResult.Playing
    }

    /** 生成 XBoard 引擎输入命令（历史遗留，Figrid 用 Piskvork）。 */
    fun toEngineCommands(board: Array<CharArray>, blackToMove: Boolean): String {
        val n = board.size
        val sb = StringBuilder()
        sb.append("force\nboard\n")
        for (r in 0 until n) {
            for (c in 0 until n) {
                sb.append(when (board[r][c]) { EMPTY -> '.'; BLACK -> 'X'; else -> 'O' })
            }
            sb.append('\n')
        }
        sb.append('\n')
        sb.append(if (blackToMove) "black" else "white")
        return sb.toString()
    }

    /** 解析引擎坐标为 (row,col)，兼容 "x,y"/"h8"。 */
    fun parseMove(raw: String, size: Int = GOMOKU_SIZE): Pair<Int, Int>? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        fun ok(r: Int, c: Int) = r in 0 until size && c in 0 until size
        if (t.contains(",")) {
            val parts = t.split(",")
            val a = parts[0].trim().toIntOrNull() ?: return null
            val b = parts[1].trim().toIntOrNull() ?: return null
            if (ok(b, a)) return Pair(b, a)
            if (ok(a, b)) return Pair(a, b)
            return null
        }
        val m = Regex("([a-zA-Z])(\\d+)").find(t)
        if (m != null) {
            val col = m.groupValues[1][0].lowercaseChar() - 'a'
            val row = (m.groupValues[2].toIntOrNull() ?: return null) - 1
            if (ok(row, col)) return Pair(row, col)
        }
        return null
    }

    /**
     * 生成 Piskvork 命令：`START <size>` + `BOARD` + 逐子 `x,y,c`(x=列,y=行,0基;c=1己方/2对方) + `DONE`。
     * 每次带 START size 可随棋盘尺寸(自由规则 13～22 路、标准/连珠 15 路)重置引擎。
     */
    fun toPiskvorkBoard(board: Array<CharArray>, sideToMove: Char): String {
        val n = board.size
        val sb = StringBuilder()
        sb.append("START ").append(n).append('\n')
        sb.append("BOARD\n")
        for (r in 0 until n) for (c in 0 until n) {
            val p = board[r][c]
            if (p != EMPTY) {
                val color = if (p == sideToMove) 1 else 2
                sb.append("$c,$r,$color\n")
            }
        }
        sb.append("DONE")
        return sb.toString()
    }

    /** 解析 Piskvork 走法 "x,y" 或 "h8" 为 (row,col)。 */
    fun parsePiskvorkMove(raw: String, size: Int = GOMOKU_SIZE): Pair<Int, Int>? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        fun ok(r: Int, c: Int) = r in 0 until size && c in 0 until size
        val comma = Regex("(\\d+)\\s*,\\s*(\\d+)").find(t)
        if (comma != null) {
            val x = comma.groupValues[1].toInt()
            val y = comma.groupValues[2].toInt()
            if (ok(y, x)) return y to x // x=col,y=row
            if (ok(x, y)) return x to y
            return null
        }
        val fr = Regex("([a-zA-Z])(\\d+)").find(t)
        if (fr != null) {
            val col = fr.groupValues[1][0].lowercaseChar() - 'a'
            val row = (fr.groupValues[2].toIntOrNull() ?: return null) - 1
            if (ok(row, col)) return row to col
        }
        return null
    }
}
