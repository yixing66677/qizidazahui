package com.example.xiangqi.games.connect4

/** 四子棋对局管理器：7 列 × 6 行，红方先手，列满不可落，横竖斜连四获胜。纯逻辑。 */
class Connect4GameManager {

    companion object {
        const val COLS = 7
        const val ROWS = 6
        const val EMPTY = 0
        const val P1 = 1   // 红（先手）
        const val P2 = 2   // 黄（后手）
    }

    /** board[行][列]，行 0 为最上方，行 5 为最下方。 */
    var board: Array<IntArray> = Array(ROWS) { IntArray(COLS) }
        private set

    var turn: Int = P1
        private set

    private val history = ArrayList<Int>()
    var lastMove: Pair<Int, Int>? = null
        private set

    var p1IsComputer: Boolean = false
    var p2IsComputer: Boolean = true
    var computerDepth: Int = 12
    var hintDepth: Int = 12

    var onChange: (() -> Unit)? = null

    fun history(): List<Int> = history.toList()
    fun isComputerTurn(): Boolean = if (turn == P1) p1IsComputer else p2IsComputer
    fun canUndo(): Boolean = history.isNotEmpty()

    fun legalColumns(): List<Int> = (0 until COLS).filter { board[0][it] == EMPTY }

    /** 返回落在该列后的行号；非法返回 -1。 */
    fun dropRow(col: Int): Int {
        if (col !in 0 until COLS) return -1
        for (r in ROWS - 1 downTo 0) if (board[r][col] == EMPTY) return r
        return -1
    }

    fun play(col: Int): Boolean {
        if (result() != 0) return false
        val r = dropRow(col)
        if (r < 0) return false
        val side = turn
        board[r][col] = side
        history.add(col)
        lastMove = r to col
        turn = if (side == P1) P2 else P1
        onChange?.invoke()
        return true
    }

    fun undoOne(): Boolean {
        val col = history.removeLastOrNull() ?: return false
        for (r in 0 until ROWS) {
            if (board[r][col] != EMPTY) {
                board[r][col] = EMPTY
                break
            }
        }
        turn = if (turn == P1) P2 else P1
        lastMove = null
        if (history.isNotEmpty()) {
            val c = history.last()
            for (r in ROWS - 1 downTo 0) {
                if (board[r][c] != EMPTY) { lastMove = r to c; break }
            }
        }
        onChange?.invoke()
        return true
    }

    fun undoForHuman() {
        if (history.isEmpty()) return
        undoOne()
        if (!(p1IsComputer && p2IsComputer)) {
            while (history.isNotEmpty() && isComputerTurn()) undoOne()
        }
    }

    fun reset() {
        board = Array(ROWS) { IntArray(COLS) }
        turn = P1
        history.clear()
        lastMove = null
        onChange?.invoke()
    }

    /** 1=红胜，2=黄胜，0=未结束，-1=平局。 */
    fun result(): Int {
        val mv = lastMove ?: return if (legalColumns().isEmpty()) -1 else 0
        val (r, c) = mv
        val s = board[r][c]
        if (s == EMPTY) return 0
        if (checkWin(r, c, s)) return s
        return if (legalColumns().isEmpty()) -1 else 0
    }

    private fun checkWin(r: Int, c: Int, s: Int): Boolean = checkWinOn(board, r, c, s)

    private fun checkWinOn(b: Array<IntArray>, r: Int, c: Int, s: Int): Boolean {
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1))
        for (d in dirs) {
            var n = 1
            n += rayOn(b, r, c, d[0], d[1], s)
            n += rayOn(b, r, c, -d[0], -d[1], s)
            if (n >= 4) return true
        }
        return false
    }

    private fun rayOn(b: Array<IntArray>, r: Int, c: Int, dr: Int, dc: Int, s: Int): Int {
        var n = 0
        var rr = r + dr; var cc = c + dc
        while (rr in 0 until ROWS && cc in 0 until COLS && b[rr][cc] == s) { n++; rr += dr; cc += dc }
        return n
    }

    /** 测试用：直接摆盘并指定轮走方。 */
    internal fun debugBoard(rows: Array<String>, side: Int) {
        require(rows.size == ROWS)
        val b = Array(ROWS) { r ->
            IntArray(COLS) { c ->
                val ch = rows[r][c]
                if (ch == '0') EMPTY else if (ch == '1') P1 else P2
            }
        }
        board = b
        turn = side
        history.clear()
        lastMove = null
    }

    /** 兜底内置 AI：迭代加深 Alpha-Beta + 置换表 + 窗口评估（能赢必赢、必须挡必挡）。 */
    fun fallbackMove(): Int {
        if (legalColumns().isEmpty()) return -1
        return Connect4Ai.bestColumn(board, turn)
    }

    fun saveState(): String {
        val rows = board.joinToString("/") { it.joinToString("") }
        val hist = history.joinToString(",")
        val cfg = "${if (p1IsComputer) 1 else 0},${if (p2IsComputer) 1 else 0},$computerDepth,$hintDepth"
        return "$rows|$turn|$hist|$cfg"
    }

    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 4) return false
            val rows = p[0].split("/")
            if (rows.size != ROWS || rows.any { it.length != COLS }) return false
            val newBoard = Array(ROWS) { r -> IntArray(COLS) { c ->
                val v = rows[r][c] - '0'
                if (v !in 0..2) return false
                v
            } }
            val newTurn = p[1].toInt()
            if (newTurn != P1 && newTurn != P2) return false
            val newHistory = ArrayList<Int>()
            if (p[2].isNotBlank()) p[2].split(",").forEach {
                val c = it.toInt()
                if (c !in 0 until COLS) return false
                newHistory.add(c)
            }
            val cfg = p[3].split(",")
            if (cfg.size < 4) return false
            val newP1Computer = cfg[0] == "1"; val newP2Computer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt(); val newHintDepth = cfg[3].toInt()
            // 按历史列号重放，校验棋盘、轮走方、末手完全一致（防止坏存档/篡改存档把盘面搞乱）
            val replay = Array(ROWS) { IntArray(COLS) }
            var replayTurn = P1
            var replayLast: Pair<Int, Int>? = null
            for ((idx, col) in newHistory.withIndex()) {
                var rr = -1
                for (r in ROWS - 1 downTo 0) if (replay[r][col] == EMPTY) { rr = r; break }
                if (rr < 0) return false
                replay[rr][col] = replayTurn
                replayLast = rr to col
                val mover = replayTurn
                replayTurn = if (replayTurn == P1) P2 else P1
                // 对局已经分出胜负或满盘后，历史里不应再出现后续落子
                if (idx < newHistory.lastIndex) {
                    val full = (0 until COLS).all { replay[0][it] != EMPTY }
                    if (checkWinOn(replay, rr, col, mover) || full) return false
                }
            }
            if (replayTurn != newTurn) return false
            for (r in 0 until ROWS) for (c in 0 until COLS) {
                if (replay[r][c] != newBoard[r][c]) return false
            }
            // 全部校验通过后再替换
            board = newBoard; turn = newTurn; history.clear(); history.addAll(newHistory)
            lastMove = replayLast
            p1IsComputer = newP1Computer; p2IsComputer = newP2Computer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            true
        } catch (_: Exception) { false }
    }
}