package com.example.xiangqi.games.go

/**
 * 围棋规则核心（纯 Kotlin，可主机单测）。
 *
 * 支持：落子、气、提子、禁自杀、简单打劫（禁立即回提刚提的1子）、GTP 坐标。
 * 终局数目交给引擎(KataGo)或简化处理；本地主要负责合法性与提子。
 *
 * 坐标：board[row][col]，row/col 0..size-1。GTP：列字母 A..T(跳过 I)，行数字 1..size（row0=第1行）。
 * 棋子：' ' 空、'X' 黑、'O' 白。
 */
const val GO_SIZE = 19

data class GoMove(val row: Int, val col: Int)

object GoRule {

    const val EMPTY: Char = ' '
    const val BLACK: Char = 'X'
    const val WHITE: Char = 'O'

    // GTP 列字母，跳过 I（围棋传统）
    private const val GTP_COLS = "ABCDEFGHJKLMNOPQRST"

    fun emptyBoard(size: Int = GO_SIZE): Array<CharArray> = Array(size) { CharArray(size) { EMPTY } }

    fun cloneBoard(b: Array<CharArray>): Array<CharArray> = Array(b.size) { r -> b[r].clone() }

    fun sameBoard(a: Array<CharArray>, b: Array<CharArray>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) if (!a[i].contentEquals(b[i])) return false
        return true
    }

    fun inBounds(board: Array<CharArray>, r: Int, c: Int): Boolean =
        r in board.indices && c in board.indices

    fun opponent(s: Char): Char = if (s == BLACK) WHITE else BLACK

    private val DIRS = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))

    /** 返回 (r,c) 所在同色块的 stones 列表。 */
    fun group(board: Array<CharArray>, r: Int, c: Int): List<Pair<Int, Int>> {
        val side = board[r][c]
        if (side == EMPTY) return emptyList()
        val seen = Array(board.size) { BooleanArray(board.size) }
        val stones = ArrayList<Pair<Int, Int>>()
        val queue = ArrayDeque<Pair<Int, Int>>()
        queue.add(r to c); seen[r][c] = true
        while (queue.isNotEmpty()) {
            val (cr, cc) = queue.removeFirst()
            stones.add(cr to cc)
            for (d in DIRS) {
                val nr = cr + d[0]; val nc = cc + d[1]
                if (inBounds(board, nr, nc) && !seen[nr][nc] && board[nr][nc] == side) {
                    seen[nr][nc] = true; queue.add(nr to nc)
                }
            }
        }
        return stones
    }

    /** (r,c) 所在块的气数。 */
    fun liberties(board: Array<CharArray>, r: Int, c: Int): Int {
        val side = board[r][c]
        if (side == EMPTY) return 0
        val libs = HashSet<Pair<Int, Int>>()
        for ((sr, sc) in group(board, r, c)) {
            for (d in DIRS) {
                val nr = sr + d[0]; val nc = sc + d[1]
                if (inBounds(board, nr, nc) && board[nr][nc] == EMPTY) libs.add(nr to nc)
            }
        }
        return libs.size
    }

    /** 落子 (r,c) 会提掉的对方棋子（模拟后）。 */
    fun capturedBy(board: Array<CharArray>, r: Int, c: Int, side: Char): List<Pair<Int, Int>> {
        if (!inBounds(board, r, c) || board[r][c] != EMPTY) return emptyList()
        val copy = cloneBoard(board)
        copy[r][c] = side
        val opp = opponent(side)
        val captured = LinkedHashSet<Pair<Int, Int>>()
        val seen = HashSet<Pair<Int, Int>>()
        for (d in DIRS) {
            val nr = r + d[0]; val nc = c + d[1]
            if (inBounds(copy, nr, nc) && copy[nr][nc] == opp) {
                val key = nr to nc
                if (key !in seen) {
                    seen.add(key)
                    if (liberties(copy, nr, nc) == 0) captured.addAll(group(copy, nr, nc))
                }
            }
        }
        return captured.toList()
    }

    /**
     * 合法性：空位 + 非自杀（落子后己块有气或能提子）。
     * ko: 若传入 koPoint（上一步被提的单子点），禁止直接下回该点。
     */
    fun isLegal(board: Array<CharArray>, r: Int, c: Int, side: Char, koPoint: Pair<Int, Int>? = null): Boolean {
        if (!inBounds(board, r, c) || board[r][c] != EMPTY) return false
        if (koPoint != null && koPoint == (r to c)) return false
        val captured = capturedBy(board, r, c, side)
        if (captured.isNotEmpty()) return true
        val copy = cloneBoard(board); copy[r][c] = side
        return liberties(copy, r, c) > 0
    }

    /** 执行落子并提子，返回被提子数；非法返回 -1。同时给出新的劫点（提1子且己方单子的简单情形）。 */
    fun play(board: Array<CharArray>, r: Int, c: Int, side: Char): Int {
        val captured = capturedBy(board, r, c, side)
        if (!isLegal(board, r, c, side)) return -1
        board[r][c] = side
        for ((pr, pc) in captured) board[pr][pc] = EMPTY
        return captured.size
    }

    fun count(board: Array<CharArray>, side: Char): Int {
        var n = 0
        for (row in board) for (p in row) if (p == side) n++
        return n
    }

    /**
     * 中国规则/面积计分（与 KataGo 配置的 tromp-taylor 一致）：
     * 己方棋子数 + 只被己方棋子围住的空点；双方都接触的空点为中立地。
     * 返回 Pair(黑空/子总数, 白空/子总数)，不含贴目。
     */
    fun areaScore(board: Array<CharArray>): Pair<Int, Int> {
        val n = board.size
        var black = 0; var white = 0
        for (row in board) for (p in row) { if (p == BLACK) black++ else if (p == WHITE) white++ }
        val seen = Array(n) { BooleanArray(n) }
        for (r in 0 until n) for (c in 0 until n) {
            if (board[r][c] != EMPTY || seen[r][c]) continue
            val region = ArrayList<Pair<Int, Int>>()
            var touchesBlack = false; var touchesWhite = false
            val q = ArrayDeque<Pair<Int, Int>>()
            q.add(r to c); seen[r][c] = true
            while (q.isNotEmpty()) {
                val (cr, cc) = q.removeFirst()
                region.add(cr to cc)
                for (d in DIRS) {
                    val nr = cr + d[0]; val nc = cc + d[1]
                    if (!inBounds(board, nr, nc)) continue
                    when (board[nr][nc]) {
                        BLACK -> touchesBlack = true
                        WHITE -> touchesWhite = true
                        else -> if (!seen[nr][nc]) { seen[nr][nc] = true; q.add(nr to nc) }
                    }
                }
            }
            if (touchesBlack && !touchesWhite) black += region.size
            else if (touchesWhite && !touchesBlack) white += region.size
        }
        return black to white
    }

    const val KOMI = 7.5

    /**
     * 死子确认后的中国规则面积计分：先把双方确认的死子从棋盘上拿掉，
     * 再按“己方活子 + 只被己方围住的空点”数子（死子原位置变成对方地）。
     */
    fun areaScoreWithDead(board: Array<CharArray>, dead: Array<BooleanArray>?): Pair<Int, Int> {
        val copy = cloneBoard(board)
        if (dead != null) {
            for (r in copy.indices) for (c in copy[r].indices) {
                if (r < dead.size && c < dead[r].size && dead[r][c]) copy[r][c] = EMPTY
            }
        }
        return areaScore(copy)
    }

    /** 落子 → GTP 坐标（如 D16）。 */
    fun toGtp(m: GoMove): String = "${GTP_COLS[m.col]}${m.row + 1}"

    /** GTP 坐标（如 D16）→ GoMove；PASS/RESIGN 返回 null。 */
    fun parseGtp(raw: String): GoMove? {
        val t = raw.trim().uppercase()
        if (t == "PASS" || t == "RESIGN" || t.isEmpty()) return null
        val col = GTP_COLS.indexOf(t[0])
        val row = t.substring(1).trim().toIntOrNull() ?: return null
        if (col < 0 || row < 1) return null
        return GoMove(row - 1, col)
    }
}
