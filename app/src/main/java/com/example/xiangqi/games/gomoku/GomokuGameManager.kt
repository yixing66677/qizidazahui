package com.example.xiangqi.games.gomoku

import com.example.xiangqi.EngineLevel

/**
 * 五子棋对局管理器：棋盘、轮走方（黑先）、落子历史（悔棋）、玩家配置。
 * 纯逻辑，不碰 UI/引擎，通过 onChange 通知刷新。
 */
class GomokuGameManager {

    var size: Int = GOMOKU_SIZE
        private set

    /** 0=自由，1=标准，2=连珠。标准和连珠仅支持 15 路。 */
    var rule: Int = GomokuRule.RULE_FREE
        private set

    var board: Array<CharArray> = GomokuRule.emptyBoard(size)
        private set

    /** 当前轮走方：BLACK 或 WHITE。 */
    var turn: Char = GomokuRule.BLACK
        private set

    private val history = ArrayList<Pair<Int, Int>>()

    var lastMove: Pair<Int, Int>? = null
        private set

    var blackIsComputer: Boolean = false
    var whiteIsComputer: Boolean = true
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    var hintDepth: Int = EngineLevel.ADVANCED.depth

    var editMode: Boolean = false
    var onChange: (() -> Unit)? = null

    fun isComputerTurn(): Boolean = if (turn == GomokuRule.BLACK) blackIsComputer else whiteIsComputer

    fun canUndo(): Boolean = history.isNotEmpty()

    /** 落子顺序历史（供引擎重放）。 */
    fun moveHistory(): List<Pair<Int, Int>> = history.toList()

    /** 当前局面引擎命令文本（供 WinBoard 发送）。 */
    fun enginePosition(): String = GomokuRule.toEngineCommands(board, turn == GomokuRule.BLACK)

    fun play(r: Int, c: Int): Boolean {
        if (editMode || result() != GomokuResult.Playing) return false
        if (!GomokuRule.canPlace(board, r, c)) return false
        GomokuRule.place(board, r, c, turn)
        history.add(Pair(r, c))
        lastMove = Pair(r, c)
        turn = GomokuRule.opponent(turn)
        onChange?.invoke()
        return true
    }

    fun undoOne(): Boolean {
        val mv = history.removeLastOrNull() ?: return false
        board[mv.first][mv.second] = GomokuRule.EMPTY
        turn = GomokuRule.opponent(turn)
        lastMove = history.lastOrNull()
        onChange?.invoke()
        return true
    }

    fun undoForHuman(): Boolean {
        if (history.isEmpty()) return false
        undoOne()
        if (!(blackIsComputer && whiteIsComputer)) {
            while (history.isNotEmpty() && isComputerTurn()) undoOne()
        }
        return true
    }

    fun reset(newSize: Int = GOMOKU_SIZE, newRule: Int = rule) {
        rule = newRule
        size = if (rule == GomokuRule.RULE_FREE) {
            if (GomokuRule.isValidFreeSize(newSize)) newSize else GOMOKU_SIZE
        } else GOMOKU_SIZE
        board = GomokuRule.emptyBoard(size)
        history.clear()
        turn = GomokuRule.BLACK
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    fun result(): GomokuResult {
        val mv = lastMove ?: return if (GomokuRule.isFull(board)) GomokuResult.Draw else GomokuResult.Playing
        val lastSide = GomokuRule.opponent(turn)
        if (rule == GomokuRule.RULE_RENJU && lastSide == GomokuRule.BLACK) {
            val forbidden = GomokuRule.renjuForbiddenReason(board, mv.first, mv.second)
            if (forbidden != null) {
                return GomokuResult.Win(false, "黑方 $forbidden 禁手，白方获胜")
            }
        }
        if (GomokuRule.checkWin(board, mv.first, mv.second, rule)) return GomokuResult.Win(lastSide == GomokuRule.BLACK)
        if (GomokuRule.isFull(board)) return GomokuResult.Draw
        return GomokuResult.Playing
    }

    fun editPlace(r: Int, c: Int, side: Char) {
        board[r][c] = side
        onChange?.invoke()
    }

    fun editClear() {
        board = GomokuRule.emptyBoard(size)
        history.clear()
        lastMove = null
        onChange?.invoke()
    }

    fun setPosition(newBoard: Array<CharArray>, blackToMove: Boolean) {
        board = GomokuRule.cloneBoard(newBoard)
        history.clear()
        turn = if (blackToMove) GomokuRule.BLACK else GomokuRule.WHITE
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    /** 序列化对局（尺寸|棋盘|轮走|历史|配置）用于续玩。 */
    fun saveState(): String {
        val hist = history.joinToString(" ") { "${it.first},${it.second}" }
        val cfg = "${if (blackIsComputer) 1 else 0},${if (whiteIsComputer) 1 else 0},$computerDepth,$hintDepth"
        return "$size|" + board.joinToString("/") { String(it) } + "|$turn|$hist|$cfg|$rule"
    }

    /** 从存档恢复对局（含配置）；成功返回 true。 */
    fun isForbiddenMove(r: Int, c: Int): Boolean = isForbiddenMoveFor(turn, r, c)

    /** 指定落子方是否为连珠禁手：只有黑棋有禁手，白棋不受限制。 */
    fun isForbiddenMoveFor(side: Char, r: Int, c: Int): Boolean {
        if (!GomokuRule.canPlace(board, r, c)) return true
        if (rule != GomokuRule.RULE_RENJU || side != GomokuRule.BLACK) return false
        board[r][c] = GomokuRule.BLACK
        val forbidden = GomokuRule.renjuForbiddenReason(board, r, c) != null
        board[r][c] = GomokuRule.EMPTY
        return forbidden
    }

    /** 从存档恢复对局（含配置）；expectedRule 不为空时，规则不一致直接判失败且不改动当前对局。 */
    fun loadState(s: String, expectedRule: Int? = null): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 5) return false
            val n = p[0].toInt()
            if (!GomokuRule.isValidFreeSize(n)) return false
            val rows = p[1].split("/")
            if (rows.size != n || rows.any { it.length != n }) return false
            val newBoard = rows.map { row ->
                row.map { ch ->
                    if (ch != GomokuRule.EMPTY && ch != GomokuRule.BLACK && ch != GomokuRule.WHITE) return false
                    ch
                }.toCharArray()
            }.toTypedArray()
            if (p[2].isEmpty() || p[2][0] != GomokuRule.BLACK && p[2][0] != GomokuRule.WHITE) return false
            val newTurn = p[2][0]
            val newHistory = ArrayList<Pair<Int, Int>>()
            val seenHistory = Array(n) { BooleanArray(n) }
            if (p[3].isNotBlank()) for (t in p[3].split(" ")) {
                val xy = t.split(",")
                if (xy.size != 2) return false
                val r = xy[0].toInt(); val c = xy[1].toInt()
                if (r !in 0 until n || c !in 0 until n) return false
                // 历史坐标不能重复，且必须确实对应终盘上的棋子（编辑局面会清空历史，不会出现例外）
                if (seenHistory[r][c] || newBoard[r][c] == GomokuRule.EMPTY) return false
                seenHistory[r][c] = true
                newHistory.add(Pair(r, c))
            }
            val cfg = p[4].split(",")
            if (cfg.size < 4) return false
            val newBlackComputer = cfg[0] == "1"; val newWhiteComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt(); val newHintDepth = cfg[3].toInt()
            val newRule = if (p.size >= 6) (p[5].toIntOrNull() ?: return false) else GomokuRule.RULE_FREE
            if (newRule !in 0..2) return false
            if (newRule != GomokuRule.RULE_FREE && n != GOMOKU_SIZE) return false
            if (expectedRule != null && newRule != expectedRule) return false
            // 全部校验通过后一次性替换，坏存档/规则不匹配不会污染当前棋局
            size = n; rule = newRule; board = newBoard; turn = newTurn
            history.clear(); history.addAll(newHistory)
            lastMove = newHistory.lastOrNull()
            blackIsComputer = newBlackComputer; whiteIsComputer = newWhiteComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            editMode = false
            true
        } catch (e: Exception) {
            false
        }
    }
}
