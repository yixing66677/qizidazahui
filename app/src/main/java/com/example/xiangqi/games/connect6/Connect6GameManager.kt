package com.example.xiangqi.games.connect6

/** 六子棋管理器：19×19，黑先第一手只下一子，之后每手两子，先连六者胜。 */
class Connect6GameManager {

    companion object {
        const val SIZE = 19
        const val EMPTY = ' '
        const val BLACK = 'X'
        const val WHITE = 'O'
    }

    var board: Array<CharArray> = Array(SIZE) { CharArray(SIZE) { EMPTY } }
        private set
    var turn: Char = BLACK
        private set

    /** 本方本回合还需下几子。 */
    var remaining: Int = 1
        private set
    var lastMove: Pair<Int, Int>? = null
        private set
    var blackIsComputer = false
    var whiteIsComputer = true
    var computerDepth = 3
    var hintDepth = 3
    var editMode = false
    var onChange: (() -> Unit)? = null

    private val moves = ArrayList<Pair<Pair<Int, Int>, Char>>()
    private val snapshots = ArrayList<Snapshot>()

    private data class Snapshot(
        val board: Array<CharArray>, val turn: Char, val remaining: Int, val lastMove: Pair<Int, Int>?,
        val moves: List<Pair<Pair<Int, Int>, Char>>
    )

    fun opponent(s: Char): Char = if (s == BLACK) WHITE else BLACK
    fun isComputerTurn(): Boolean = if (turn == BLACK) blackIsComputer else whiteIsComputer
    fun canUndo(): Boolean = snapshots.isNotEmpty()
    fun history(): List<Pair<Pair<Int, Int>, Char>> = moves.toList()
    fun stonesOf(side: Char): List<Pair<Int, Int>> = moves.filter { it.second == side }.map { it.first }

    fun canPlace(r: Int, c: Int): Boolean = r in 0 until SIZE && c in 0 until SIZE && board[r][c] == EMPTY

    fun play(r: Int, c: Int): Boolean {
        if (editMode || remaining <= 0 || winner() != null || isBoardFull()) return false
        if (!canPlace(r, c)) return false
        snapshots.add(Snapshot(Array(SIZE) { board[it].clone() }, turn, remaining, lastMove, moves.toList()))
        board[r][c] = turn
        moves.add((r to c) to turn)
        lastMove = r to c
        remaining--
        // 六子棋只要本手下出六连就立即获胜（即使这是本回合的第一颗子，也不再补第二颗）
        if (checkWin(r, c, turn)) {
            remaining = 0
        } else if (remaining <= 0) {
            turn = opponent(turn)
            remaining = 2
        }
        onChange?.invoke()
        return true
    }

    /** 落子后立即判定胜负（六连及以上）。 */
    fun winner(): Char? {
        val mv = lastMove ?: return null
        val s = board[mv.first][mv.second]
        if (s == EMPTY) return null
        if (checkWin(mv.first, mv.second, s)) return s
        return null
    }

    fun isBoardFull(): Boolean = board.all { row -> row.none { it == EMPTY } }

    private fun checkWin(r: Int, c: Int, s: Char): Boolean = hasSix(board, r, c, s)

    private fun hasSix(b: Array<CharArray>, r: Int, c: Int, s: Char): Boolean {
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(1, 1), intArrayOf(1, -1))
        for (d in dirs) {
            var n = 1
            var rr = r + d[0]; var cc = c + d[1]
            while (rr in 0 until SIZE && cc in 0 until SIZE && b[rr][cc] == s) { n++; rr += d[0]; cc += d[1] }
            rr = r - d[0]; cc = c - d[1]
            while (rr in 0 until SIZE && cc in 0 until SIZE && b[rr][cc] == s) { n++; rr -= d[0]; cc -= d[1] }
            if (n >= 6) return true
        }
        return false
    }

    fun undoForHuman() {
        if (snapshots.isEmpty()) return
        fun restore(s: Snapshot) {
            board = Array(SIZE) { s.board[it].clone() }
            turn = s.turn; remaining = s.remaining; lastMove = s.lastMove
            moves.clear()
            moves.addAll(s.moves)
        }
        restore(snapshots.removeAt(snapshots.size - 1))
        // 若回到电脑回合或本方回合中途，继续回退到人类回合开头
        if (!(blackIsComputer && whiteIsComputer)) {
            while (snapshots.isNotEmpty() && (isComputerTurn() || remaining < 2 && !(moves.isEmpty() && turn == BLACK))) {
                restore(snapshots.removeAt(snapshots.size - 1))
            }
        }
        onChange?.invoke()
    }

    fun reset() {
        board = Array(SIZE) { CharArray(SIZE) { EMPTY } }
        turn = BLACK
        remaining = 1
        lastMove = null
        moves.clear()
        snapshots.clear()
        editMode = false
        onChange?.invoke()
    }

    /** 本地兜底 AI：能成六必下、必堵对方成六，否则按六格窗口棋型与双杀威胁选点。 */
    fun fallbackMoves(): List<Pair<Int, Int>> = Connect6Ai.bestMoves(board, turn, remaining)

    /** 电脑思考失败时的兜底：返回本回合第一手。 */
    fun fallbackMove(): Pair<Int, Int>? = fallbackMoves().firstOrNull()

    fun saveState(): String {
        val stones = moves.joinToString(";") { "${it.first.first},${it.first.second},${it.second}" }
        val cfg = "${if (blackIsComputer) 1 else 0},${if (whiteIsComputer) 1 else 0},$computerDepth,$hintDepth"
        return "$stones|$turn|$remaining|$cfg"
    }

    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 4) return false
            val parsed = ArrayList<Pair<Pair<Int, Int>, Char>>()
            if (p[0].isNotBlank()) {
                for (t in p[0].split(";")) {
                    val a = t.split(",")
                    if (a.size < 3) return false
                    val r = a[0].toInt(); val c = a[1].toInt(); val s2 = a[2][0]
                    if (r !in 0 until SIZE || c !in 0 until SIZE || (s2 != BLACK && s2 != WHITE)) return false
                    parsed.add((r to c) to s2)
                }
            }
            if (p[1].isEmpty() || (p[1][0] != BLACK && p[1][0] != WHITE)) return false
            val savedTurn = p[1][0]
            val savedRemaining = p[2].toInt()
            if (savedRemaining !in 0..2) return false
            val cfg = p[3].split(",")
            if (cfg.size < 4) return false
            val newBlackComputer = cfg[0] == "1"; val newWhiteComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt(); val newHintDepth = cfg[3].toInt()
            // 按顺序重放棋局并重建悔棋快照，保证读档后也能正常悔棋且历史顺序不乱
            var tmpBoard = Array(SIZE) { CharArray(SIZE) { EMPTY } }
            var t = BLACK
            var rem = 1
            var lm: Pair<Int, Int>? = null
            val tmpMoves = ArrayList<Pair<Pair<Int, Int>, Char>>()
            val newSnapshots = ArrayList<Snapshot>()
            for (entry in parsed) {
                val (pos, s2) = entry
                if (rem <= 0) return false // 已出六连/已满盘后不应再有棋子
                if (tmpBoard[pos.first][pos.second] != EMPTY || s2 != t) return false
                newSnapshots.add(Snapshot(Array(SIZE) { tmpBoard[it].clone() }, t, rem, lm, tmpMoves.toList()))
                tmpBoard[pos.first][pos.second] = s2
                tmpMoves.add(entry)
                lm = pos
                rem--
                if (hasSix(tmpBoard, pos.first, pos.second, s2)) rem = 0
                else if (rem <= 0) { t = opponent(t); rem = 2 }
            }
            // 存档里的轮走方/剩余落子数必须与按历史重放得到的局面完全一致
            if (savedTurn != t || savedRemaining != rem) return false
            // 全部校验通过后再一次性替换
            board = tmpBoard
            moves.clear(); moves.addAll(tmpMoves)
            turn = savedTurn
            remaining = savedRemaining
            lastMove = moves.lastOrNull()?.first
            snapshots.clear(); snapshots.addAll(newSnapshots)
            blackIsComputer = newBlackComputer; whiteIsComputer = newWhiteComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            editMode = false
            true
        } catch (_: Exception) { false }
    }
}