package com.example.xiangqi.games.reversi

import com.example.xiangqi.EngineLevel

/**
 * 黑白棋对局管理器：棋盘、轮走方（黑先，含 pass）、悔棋快照栈、玩家配置、结果。
 * 纯逻辑，通过 onChange 通知刷新；edaxCommands() 生成喂给 Edax 的命令块。
 */
class ReversiGameManager {

    var board: Array<CharArray> = ReversiRule.initial()
        private set

    /** 当前轮走方：BLACK/WHITE；' ' 表示结束。 */
    var turn: Char = ReversiRule.BLACK
        private set

    private val history = ArrayList<ReversiMove>()
    /** 悔棋栈：走子前的 (棋盘, 轮走方) 快照。 */
    private val undoStack = ArrayList<Pair<Array<CharArray>, Char>>()

    var lastMove: ReversiMove? = null
        private set

    var blackIsComputer: Boolean = false
    var whiteIsComputer: Boolean = true
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    var hintDepth: Int = EngineLevel.ADVANCED.depth

    var editMode: Boolean = false
    var onChange: (() -> Unit)? = null

    fun isComputerTurn(): Boolean = if (turn == ReversiRule.BLACK) blackIsComputer else whiteIsComputer

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    /** 落子历史（供查看棋谱）。 */
    fun moveList(): List<ReversiMove> = history.toList()

    /** 当前方能否在 (r,c) 落子（能夹吃即合法）。 */
    fun canPlay(r: Int, c: Int): Boolean =
        !editMode && turn != ' ' && ReversiRule.flipsFor(board, r, c, turn).isNotEmpty()

    /** 供棋盘高亮：当前方所有合法落点。 */
    fun legalTargets(): List<ReversiMove> =
        if (editMode || turn == ' ') emptyList() else ReversiRule.legalMoves(board, turn)

    fun play(r: Int, c: Int): Boolean {
        if (editMode || turn == ' ') return false
        if (ReversiRule.flipsFor(board, r, c, turn).isEmpty()) return false
        undoStack.add(ReversiRule.cloneBoard(board) to turn)
        val mover = turn
        ReversiRule.applyMove(board, r, c, mover)
        history.add(ReversiMove(r, c))
        lastMove = ReversiMove(r, c)
        turn = ReversiRule.nextTurn(board, mover)   // 可能 pass 或结束(' ')
        onChange?.invoke()
        return true
    }

    fun undoOne(): Boolean {
        val snap = undoStack.removeLastOrNull() ?: return false
        board = snap.first
        turn = snap.second
        history.removeLastOrNull()
        lastMove = history.lastOrNull()
        onChange?.invoke()
        return true
    }

    fun undoForHuman(): Boolean {
        if (undoStack.isEmpty()) return false
        undoOne()
        if (!(blackIsComputer && whiteIsComputer)) {
            while (undoStack.isNotEmpty() && turn != ' ' && isComputerTurn()) undoOne()
        }
        return true
    }

    fun reset() {
        board = ReversiRule.initial()
        history.clear()
        undoStack.clear()
        turn = ReversiRule.BLACK
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    fun result(): ReversiResult = ReversiRule.result(board)

    /** 生成喂给 Edax 的命令块：setboard <64格棋盘> <当前行棋方> + go。
     *  不能只重放 history：黑白棋中途有一方 pass 时 history 少一手，Edax 会按步数奇偶算错行棋方。
     *  直接用当前棋盘 + 明确指定 X/O 行棋方，pass 后也能算对。 */
    fun edaxCommands(): String {
        val sb = StringBuilder("setboard ")
        for (r in 0 until REVERSI_SIZE) for (c in 0 until REVERSI_SIZE) {
            sb.append(when (board[r][c]) {
                ReversiRule.BLACK -> 'X'
                ReversiRule.WHITE -> 'O'
                else -> '-'
            })
        }
        sb.append(' ').append(if (turn == ReversiRule.BLACK) 'X' else 'O')
        sb.append("\ngo")
        return sb.toString()
    }

    // 编辑模式（摆局）
    fun editPlace(r: Int, c: Int, piece: Char) {
        board[r][c] = piece
        onChange?.invoke()
    }

    fun editClear() {
        board = ReversiRule.emptyBoard()
        history.clear()
        undoStack.clear()
        lastMove = null
        onChange?.invoke()
    }

    /** 若当前轮走方无子可下但对手有，则自动跳过（pass）；双方都无则置为结束状态。 */
    private fun normalizeTurn() {
        if (turn == ' ') return
        if (ReversiRule.hasLegalMove(board, turn)) return
        val other = ReversiRule.opponent(turn)
        turn = if (ReversiRule.hasLegalMove(board, other)) other else ' '
    }

    fun setPosition(newBoard: Array<CharArray>, blackToMove: Boolean) {
        board = ReversiRule.cloneBoard(newBoard)
        history.clear()
        undoStack.clear()
        turn = if (blackToMove) ReversiRule.BLACK else ReversiRule.WHITE
        normalizeTurn()
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    /** 序列化对局（轮走|棋盘|历史|配置）。 */
    fun saveState(): String {
        val hist = history.joinToString(" ") { "${it.row},${it.col}" }
        val cfg = "${if (blackIsComputer) 1 else 0},${if (whiteIsComputer) 1 else 0},$computerDepth,$hintDepth"
        // 悔棋栈：每层快照 = 棋盘行(/) + 轮走方，层间用 ';' 分隔
        val stack = undoStack.joinToString(";") { (b, t) ->
            b.joinToString("/") { String(it) } + "," + t
        }
        return "$turn|" + board.joinToString("/") { String(it) } + "|$hist|$cfg|$stack"
    }

    /** 从存档恢复（含悔棋快照栈，可悔到退出前；引擎靠 history 重建局面）。 */
    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 4) return false
            val rows = p[1].split("/")
            if (rows.size != REVERSI_SIZE || rows.any { it.length != REVERSI_SIZE || it.any { ch -> ch != ReversiRule.EMPTY && ch != ReversiRule.BLACK && ch != ReversiRule.WHITE } }) return false
            if (p[0].isEmpty() || (p[0][0] != ReversiRule.BLACK && p[0][0] != ReversiRule.WHITE && p[0][0] != ' ')) return false
            val newBoard = rows.map { it.toCharArray() }.toTypedArray()
            val newTurn = p[0][0]
            val newHistory = ArrayList<ReversiMove>()
            if (p[2].isNotBlank()) for (t in p[2].split(" ")) {
                val rc = t.split(",")
                val r = rc[0].toInt(); val c = rc[1].toInt()
                if (r !in 0 until REVERSI_SIZE || c !in 0 until REVERSI_SIZE) return false
                newHistory.add(ReversiMove(r, c))
            }
            val cfg = p[3].split(",")
            if (cfg.size < 4) return false
            val newBlackComputer = cfg[0] == "1"; val newWhiteComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt(); val newHintDepth = cfg[3].toInt()
            val newUndo = ArrayList<Pair<Array<CharArray>, Char>>()
            if (p.size >= 5 && p[4].isNotBlank()) {
                for (seg in p[4].split(";")) {
                    val f = seg.split(",")
                    if (f.size < 2) return false
                    val srows = f[0].split("/")
                    if (srows.size != REVERSI_SIZE || srows.any { row ->
                            row.length != REVERSI_SIZE || row.any { ch ->
                                ch != ReversiRule.EMPTY && ch != ReversiRule.BLACK && ch != ReversiRule.WHITE
                            }
                        }) return false
                    val st = f[1][0]
                    if (st != ReversiRule.BLACK && st != ReversiRule.WHITE) return false
                    newUndo.add(srows.map { it.toCharArray() }.toTypedArray() to st)
                }
            }
            if (newUndo.size != newHistory.size) return false
            // 全部校验通过后再一次性替换
            board = newBoard; turn = newTurn
            normalizeTurn()
            history.clear(); history.addAll(newHistory)
            lastMove = newHistory.lastOrNull()
            blackIsComputer = newBlackComputer; whiteIsComputer = newWhiteComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            undoStack.clear(); undoStack.addAll(newUndo)
            editMode = false
            true
        } catch (e: Exception) {
            false
        }
    }
}
