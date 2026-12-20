package com.example.xiangqi.games.chess

import com.example.xiangqi.EngineLevel

/**
 * 国际象棋对局管理器：维护局面状态、悔棋栈、轮走方、玩家配置与结果判定。
 *
 * 纯逻辑容器，不碰 UI、不直接调引擎；由 ChessActivity 协调，通过 onChange 通知刷新。
 * 悔棋采用“走子前状态快照栈”，简单可靠（国际象棋状态含易位/吃过路兵等，快照最稳）。
 */
class ChessGameManager {

    var state: ChessState = ChessRule.initial()
        private set

    /** 悔棋快照栈：每次走子前压入走子前的完整状态。 */
    private val undoStack = ArrayList<ChessState>()
    /** 着法历史（供查看棋谱 / 存档）。 */
    private val history = ArrayList<ChessMove>()

    // ---- 玩家配置 ----
    var whiteIsComputer: Boolean = false
    var blackIsComputer: Boolean = true
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    var hintDepth: Int = EngineLevel.ADVANCED.depth

    /** 最近一步，用于棋盘高亮。 */
    var lastMove: ChessMove? = null
        private set

    var editMode: Boolean = false

    var onChange: (() -> Unit)? = null

    fun isWhiteTurn(): Boolean = state.whiteToMove

    fun isComputerTurn(): Boolean = if (state.whiteToMove) whiteIsComputer else blackIsComputer

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun currentFen(): String = ChessRule.toFen(state)

    /** 某格当前方可走的合法着法；非本方棋子返回空。 */
    fun legalMovesFor(r: Int, c: Int): List<ChessMove> {
        if (editMode) return emptyList()
        val p = state.board[r][c]
        if (ChessRule.isEmpty(p)) return emptyList()
        if (ChessRule.isWhite(p) != state.whiteToMove) return emptyList()
        return ChessRule.legalMoves(state, r, c)
    }

    /** 执行一步（仅当合法）。 */
    fun playMove(move: ChessMove): Boolean {
        if (editMode) return false
        if (result() != ChessResult.Playing) return false
        if (move.fromRow !in 0..7 || move.fromCol !in 0..7 || move.toRow !in 0..7 || move.toCol !in 0..7) return false
        val piece = state.board[move.fromRow][move.fromCol]
        if (ChessRule.isEmpty(piece) || ChessRule.isWhite(piece) != state.whiteToMove) return false
        val legal = ChessRule.legalMoves(state, move.fromRow, move.fromCol)
        if (move !in legal) return false
        undoStack.add(state.clone())
        ChessRule.applyMove(state, move)
        history.add(move)
        lastMove = move
        onChange?.invoke()
        return true
    }

    /** 撤销一步。 */
    fun undoOne(): Boolean {
        val s = undoStack.removeLastOrNull() ?: return false
        state = s
        history.removeLastOrNull()
        lastMove = history.lastOrNull()
        onChange?.invoke()
        return true
    }

    /** 面向人类的悔棋：对电脑时回退到再次轮到人类。 */
    fun undoForHuman(): Boolean {
        if (undoStack.isEmpty()) return false
        undoOne()
        if (!(whiteIsComputer && blackIsComputer)) {
            while (undoStack.isNotEmpty() && isComputerTurn()) undoOne()
        }
        return true
    }

    fun reset() {
        state = ChessRule.initial()
        undoStack.clear()
        history.clear()
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    /** 着法历史（供查看棋谱）。 */
    fun moveList(): List<ChessMove> = history.toList()

    /** 编辑模式：直接放置/清除棋子。 */
    fun editPlace(r: Int, c: Int, piece: Char) {
        state.board[r][c] = piece
        onChange?.invoke()
    }

    /** 编辑模式：清空棋盘（保留当前轮走方、无易位）。 */
    fun editClear() {
        state = ChessState(ChessRule.emptyBoard(), state.whiteToMove, hashSetOf<Char>(), -1, -1)
        onChange?.invoke()
    }

    /** 摆局完成：以给定棋盘为新局面，清空历史；默认双方保留易位权利。 */
    fun setPosition(board: Array<CharArray>, whiteToMove: Boolean) {
        state = ChessState(
            Array(8) { r -> board[r].clone() },
            whiteToMove,
            hashSetOf('K', 'Q', 'k', 'q'),
            -1, -1
        )
        undoStack.clear()
        history.clear()
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    fun result(): ChessResult = ChessRule.result(state, undoStack.map { ChessRule.positionKey(it) })

    fun isCurrentInCheck(): Boolean = ChessRule.inCheck(state, state.whiteToMove)

    /** 序列化对局（当前FEN|悔棋快照栈各FEN|配置|着法历史UCI）。 */
    fun saveState(): String {
        val cfg = "${if (whiteIsComputer) 1 else 0},${if (blackIsComputer) 1 else 0},$computerDepth,$hintDepth"
        val stack = undoStack.joinToString(";") { ChessRule.toFen(it) }
        val moves = history.joinToString(" ") { ChessRule.moveToUci(it) }
        return "${currentFen()}|$stack|$cfg|$moves"
    }

    /** 从存档恢复（含悔棋快照栈，可悔到退出前）。 */
    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 3) return false
            val newState = ChessRule.parseFen(p[0])
            val newUndo = ArrayList<ChessState>()
            if (p[1].isNotBlank()) for (f in p[1].split(";")) newUndo.add(ChessRule.parseFen(f))
            val cfg = p[2].split(",")
            if (cfg.size < 4) return false
            val newWhiteComputer = cfg[0] == "1"; val newBlackComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt(); val newHintDepth = cfg[3].toInt()
            val newHistory = ArrayList<ChessMove>()
            if (p.size >= 4 && p[3].isNotBlank()) for (t in p[3].split(" ")) {
                val m = ChessRule.uciToMove(t) ?: continue
                newHistory.add(m)
            }
            // 全部解析成功后再一次性替换
            state = newState
            undoStack.clear(); undoStack.addAll(newUndo)
            whiteIsComputer = newWhiteComputer; blackIsComputer = newBlackComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            history.clear(); history.addAll(newHistory)
            lastMove = history.lastOrNull(); editMode = false
            true
        } catch (e: Exception) {
            false
        }
    }
}
