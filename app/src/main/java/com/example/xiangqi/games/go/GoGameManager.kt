package com.example.xiangqi.games.go

import com.example.xiangqi.EngineLevel

/**
 * 围棋对局管理器：棋盘、轮走方、落子/提子、悔棋快照、劫点、玩家配置、结果、GTP 命令生成。
 */
class GoGameManager {

    var size: Int = GO_SIZE
        private set

    var board: Array<CharArray> = GoRule.emptyBoard(GO_SIZE)
        private set

    var turn: Char = GoRule.BLACK
        private set

    private val history = ArrayList<Pair<GoMove, Char>>()
    private val undoStack = ArrayList<Triple<Array<CharArray>, Char, Pair<Int, Int>?>>()
    /** 摆局模式设置的初始盘面（不含后续 history）；非空时喂引擎用 GTP set_position。 */
    private var baseStones: List<Pair<GoMove, Char>> = emptyList()

    var lastMove: GoMove? = null
        private set
    var koPoint: Pair<Int, Int>? = null
        private set

    var blackIsComputer: Boolean = false
    var whiteIsComputer: Boolean = true
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    var hintDepth: Int = EngineLevel.ADVANCED.depth

    /** 两次停一手后进入死子确认阶段；此时不能再落子，只能标记死子/确认或悔棋/继续对弈。 */
    var deadPhase: Boolean = false
        private set
    /** 被标记为死子的棋盘点（整块切换）；死子确认并数子后仍保留用于棋盘显示。 */
    var deadMarks: Array<BooleanArray> = Array(0) { BooleanArray(0) }
        private set
    var blackDeadConfirmed: Boolean = false
        private set
    var whiteDeadConfirmed: Boolean = false
        private set

    private var finalResult: String? = null
    private var resignedLoser: Char? = null

    var editMode: Boolean = false
    var onChange: (() -> Unit)? = null

    fun isComputerTurn(): Boolean = if (turn == GoRule.BLACK) blackIsComputer else whiteIsComputer
    fun isDeadPhase(): Boolean = deadPhase
    fun canUndo(): Boolean = undoStack.isNotEmpty()

    private fun clearDeadState() {
        deadPhase = false
        deadMarks = Array(0) { BooleanArray(0) }
        blackDeadConfirmed = false
        whiteDeadConfirmed = false
        finalResult = null
        resignedLoser = null
    }

    private fun beginDeadPhase() {
        deadPhase = true
        deadMarks = Array(size) { BooleanArray(size) }
        blackDeadConfirmed = false
        whiteDeadConfirmed = false
        finalResult = null
        resignedLoser = null
    }

    /** 点击棋子/整块切换死活标记；任何改动都会清空双方的已确认状态。 */
    fun toggleDeadAt(r: Int, c: Int): Boolean {
        if (!deadPhase) return false
        if (r !in 0 until size || c !in 0 until size) return false
        if (board[r][c] == GoRule.EMPTY) return false
        val stones = GoRule.group(board, r, c)
        val allDead = stones.all { deadMarks[it.first][it.second] }
        val newDead = !allDead
        for ((sr, sc) in stones) deadMarks[sr][sc] = newDead
        blackDeadConfirmed = false
        whiteDeadConfirmed = false
        onChange?.invoke()
        return true
    }

    /** 某一方确认当前死子标记；黑白双方都确认后拿掉死子并按中国规则面积计分。 */
    fun confirmDead(side: Char): Boolean {
        if (!deadPhase) return false
        if (side == GoRule.BLACK) blackDeadConfirmed = true else if (side == GoRule.WHITE) whiteDeadConfirmed = true else return false
        if (blackDeadConfirmed && whiteDeadConfirmed) finishDeadPhase()
        onChange?.invoke()
        return true
    }

    private fun finishDeadPhase() {
        val (blackArea, whiteArea) = GoRule.areaScoreWithDead(board, deadMarks)
        val blackScore = blackArea.toDouble()
        val whiteScore = whiteArea + GoRule.KOMI
        val win = when {
            blackScore > whiteScore -> "黑胜 ${"%.1f".format(blackScore - whiteScore)} 目"
            whiteScore > blackScore -> "白胜 ${"%.1f".format(whiteScore - blackScore)} 目"
            else -> "和棋"
        }
        finalResult = "对局结束：黑 $blackArea 子/地，白 $whiteArea 子/地 + 贴目 ${GoRule.KOMI} = ${"%.1f".format(whiteScore)}；$win"
        resignedLoser = null
        deadPhase = false
        koPoint = null
        lastMove = null
    }

    /** 双方对死子死活有争议时恢复对弈：撤销刚才连续的两手停一手，回到正常落子阶段。 */
    fun resumeFromDeadPhase() {
        if (!deadPhase) return
        var restoreKo: Pair<Int, Int>? = null
        repeat(2) {
            if (history.isNotEmpty() && history.last().first.row < 0) {
                history.removeAt(history.size - 1)
                if (undoStack.isNotEmpty()) restoreKo = undoStack.removeAt(undoStack.size - 1).third
            }
        }
        koPoint = restoreKo
        lastMove = history.lastOrNull()?.first?.takeIf { it.row >= 0 }
        clearDeadState()
        onChange?.invoke()
    }

    fun canPlay(r: Int, c: Int): Boolean {
        if (editMode || deadPhase || finalResult != null) return false
        if (turn == ' ' || !GoRule.isLegal(board, r, c, turn, koPoint)) return false
        // 位置超级劫（Tromp-Taylor/KataGo 规则）：落子后不允许出现与之前任意局面完全相同的棋盘（停一手不受此限）
        val next = GoRule.cloneBoard(board)
        GoRule.play(next, r, c, turn)
        return undoStack.none { GoRule.sameBoard(it.first, next) }
    }

    fun play(r: Int, c: Int): Boolean {
        if (turn == ' ' || deadPhase || finalResult != null) return false
        if (!canPlay(r, c)) return false
        undoStack.add(Triple(GoRule.cloneBoard(board), turn, koPoint))
        val captured = GoRule.capturedBy(board, r, c, turn)
        val mover = turn
        GoRule.play(board, r, c, mover)
        history.add(GoMove(r, c) to mover)
        lastMove = GoMove(r, c)
        // 简单劫：提1子且落子为单子时，被提点为劫点
        koPoint = if (captured.size == 1 && GoRule.group(board, r, c).size == 1) captured[0] else null
        turn = GoRule.opponent(mover)
        onChange?.invoke()
        return true
    }

    /** 由引擎(genmove)返回的落子：同样走 play 逻辑（引擎保证合法）。 */
    fun applyEngineMove(m: GoMove): Boolean = play(m.row, m.col)

    fun pass() {
        if (editMode || deadPhase || finalResult != null) return
        undoStack.add(Triple(GoRule.cloneBoard(board), turn, koPoint))
        history.add(GoMove(-1, -1) to turn)
        koPoint = null
        turn = GoRule.opponent(turn)
        lastMove = null
        // 连续两次停一手：进入死子确认阶段（标记完死子、双方确认后才数子）
        if (history.size >= 2) {
            val a = history[history.size - 1].first
            val b = history[history.size - 2].first
            if (a.row < 0 && b.row < 0) beginDeadPhase()
        }
        onChange?.invoke()
    }

    fun undoOne(): Boolean {
        val snap = undoStack.removeLastOrNull() ?: return false
        board = snap.first
        turn = snap.second
        koPoint = snap.third
        if (history.isNotEmpty()) history.removeAt(history.size - 1)
        lastMove = history.lastOrNull()?.first?.takeIf { it.row >= 0 }
        // 悔棋会退出死子确认/终局结果，恢复为正常对局
        if (deadPhase || finalResult != null || deadMarks.isNotEmpty()) clearDeadState()
        onChange?.invoke()
        return true
    }

    fun undoForHuman(): Boolean {
        if (undoStack.isEmpty()) return false
        undoOne()
        if (!(blackIsComputer && whiteIsComputer)) {
            while (undoStack.isNotEmpty() && isComputerTurn()) undoOne()
        }
        return true
    }

    fun reset(newSize: Int = GO_SIZE) {
        size = newSize
        board = GoRule.emptyBoard(size)
        history.clear()
        undoStack.clear()
        turn = GoRule.BLACK
        lastMove = null
        koPoint = null
        editMode = false
        baseStones = emptyList()
        clearDeadState()
        onChange?.invoke()
    }

    /** 死子确认完成或对手认输后的终局结果；对局未结束时返回 null。 */
    fun result(): String? = finalResult

    fun finishByResign(loser: Char) {
        if (editMode || finalResult != null || deadPhase) return
        val winner = GoRule.opponent(loser)
        resignedLoser = loser
        finalResult = "对局结束：${if (winner == GoRule.BLACK) "黑方" else "白方"}胜（对方认输）"
        koPoint = null
        lastMove = null
        onChange?.invoke()
    }

    /** 落子历史（供查看棋谱）：(手, 执子方)，停一手为 (-1,-1)。 */
    fun moveList(): List<Pair<GoMove, Char>> = history.toList()

    /** 生成喂给 KataGo 的 GTP 命令序列：摆局位置 set_position / 普通局 clear_board + 历史 + genmove。 */
    fun gtpCommands(): String {
        val sb = StringBuilder()
        sb.append("boardsize ").append(size).append('\n')
        if (baseStones.isNotEmpty()) {
            sb.append("set_position")
            for ((mv, color) in baseStones) {
                sb.append(' ').append(if (color == GoRule.BLACK) "B" else "W")
                sb.append(' ').append(GoRule.toGtp(mv))
            }
            sb.append('\n')
        } else {
            sb.append("clear_board\n")
        }
        for ((m, color) in history) {
            if (m.row < 0) { sb.append("play ").append(if (color == GoRule.BLACK) "B" else "W").append(" pass\n"); continue }
            sb.append("play ").append(if (color == GoRule.BLACK) "B" else "W").append(' ').append(GoRule.toGtp(m)).append('\n')
        }
        sb.append("genmove ").append(if (turn == GoRule.BLACK) "B" else "W")
        return sb.toString()
    }

    // 编辑模式（摆子）
    fun editPlace(r: Int, c: Int, piece: Char) {
        board[r][c] = piece
        onChange?.invoke()
    }

    fun editClear() {
        board = GoRule.emptyBoard(size)
        history.clear()
        undoStack.clear()
        lastMove = null
        koPoint = null
        baseStones = emptyList()
        clearDeadState()
        onChange?.invoke()
    }

    fun setPosition(newBoard: Array<CharArray>, blackToMove: Boolean) {
        board = GoRule.cloneBoard(newBoard)
        val stones = ArrayList<Pair<GoMove, Char>>()
        for (r in board.indices) for (c in board[r].indices) {
            val p = board[r][c]
            if (p == GoRule.BLACK || p == GoRule.WHITE) stones.add(GoMove(r, c) to p)
        }
        baseStones = stones
        history.clear()
        undoStack.clear()
        turn = if (blackToMove) GoRule.BLACK else GoRule.WHITE
        lastMove = null
        koPoint = null
        editMode = false
        clearDeadState()
        onChange?.invoke()
    }

    /** 序列化对局（轮走|棋盘|历史|劫点|配置|悔棋栈|死子确认）。 */
    fun saveState(): String {
        val hist = history.joinToString(" ") { (mv, col) ->
            val cs = if (col == GoRule.BLACK) "b" else "w"
            if (mv.row < 0) "P$cs" else "${mv.row},${mv.col},$cs"
        }
        val ko = koPoint?.let { "${it.first},${it.second}" } ?: "-"
        val cfg = "${if (blackIsComputer) 1 else 0},${if (whiteIsComputer) 1 else 0},$computerDepth,$hintDepth,$size"
        // 悔棋栈：每层快照 = 棋盘行(/) + 轮走方 + 劫点，层间用 ';' 分隔（棋盘只含 空格/X/O 与 '/'，不含 ','）
        val stack = undoStack.joinToString(";") { (b, t, koSnap) ->
            b.joinToString("/") { String(it) } + "," + t + "," + (koSnap?.let { "${it.first},${it.second}" } ?: "-")
        }
        val deadSeg = when {
            deadPhase -> {
                val rows = deadMarks.joinToString("/") { row -> row.joinToString("") { if (it) "1" else "0" } }
                "1;$rows;${if (blackDeadConfirmed) 1 else 0},${if (whiteDeadConfirmed) 1 else 0}"
            }
            finalResult != null && deadMarks.isNotEmpty() -> {
                val rows = deadMarks.joinToString("/") { row -> row.joinToString("") { if (it) "1" else "0" } }
                "2;$rows;1,1"
            }
            finalResult != null -> {
                val loser = resignedLoser ?: GoRule.BLACK
                "3;" + if (loser == GoRule.BLACK) "b" else "w"
            }
            else -> "0"
        }
        val baseSeg = if (baseStones.isEmpty()) "-" else baseStones.joinToString(";") { (mv, col) ->
            "${mv.row},${mv.col},${if (col == GoRule.BLACK) "b" else "w"}"
        }
        return "$turn|" + board.joinToString("/") { String(it) } + "|$hist|$ko|$cfg|$stack|$deadSeg|$baseSeg"
    }

    /** 从存档恢复（含悔棋快照栈，可悔到退出前；引擎靠 history 重建局面）。 */
    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 5) return false
            val cfg = p[4].split(",")
            if (cfg.size < 5) return false
            val newSize = cfg[4].toInt()
            if (newSize !in listOf(9, 13, 19)) return false
            val rows = p[1].split("/")
            if (rows.size != newSize || rows.any { row -> row.length != newSize || row.any { it != GoRule.EMPTY && it != GoRule.BLACK && it != GoRule.WHITE } }) return false
            if (p[0].isEmpty() || p[0][0] != GoRule.BLACK && p[0][0] != GoRule.WHITE) return false
            val newBoard = rows.map { it.toCharArray() }.toTypedArray()
            val newTurn = p[0][0]
            val newHistory = ArrayList<Pair<GoMove, Char>>()
            if (p[2].isNotBlank()) for (t in p[2].split(" ")) {
                if (t.startsWith("P")) {
                    val col = if (t == "Pb") GoRule.BLACK else GoRule.WHITE
                    newHistory.add(GoMove(-1, -1) to col)
                } else {
                    val xy = t.split(",")
                    val col = if (xy[2] == "b") GoRule.BLACK else GoRule.WHITE
                    val r = xy[0].toInt(); val c = xy[1].toInt()
                    if (r !in 0 until newSize || c !in 0 until newSize) return false
                    newHistory.add(GoMove(r, c) to col)
                }
            }
            val newKo = if (p[3] == "-") null else {
                val k = p[3].split(",")
                val kr = k[0].toInt(); val kc = k[1].toInt()
                if (kr !in 0 until newSize || kc !in 0 until newSize) return false
                Pair(kr, kc)
            }
            val newBlackComputer = cfg[0] == "1"
            val newWhiteComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt()
            val newHintDepth = cfg[3].toInt()
            val newUndoStack = ArrayList<Triple<Array<CharArray>, Char, Pair<Int, Int>?>>()
            if (p.size >= 6 && p[5].isNotBlank()) {
                for (seg in p[5].split(";")) {
                    val f = seg.split(",")
                    if (f.size < 3) return false
                    val srows = f[0].split("/")
                    if (srows.size != newSize || srows.any { row ->
                            row.length != newSize || row.any { it != GoRule.EMPTY && it != GoRule.BLACK && it != GoRule.WHITE }
                        }) return false
                    val sb = srows.map { it.toCharArray() }.toTypedArray()
                    val st = f[1][0]
                    if (st != GoRule.BLACK && st != GoRule.WHITE) return false
                    val sk = if (f[2] == "-") null else {
                        if (f.size < 4) return false
                        val sr = f[2].toInt(); val sc = f[3].toInt()
                        if (sr !in 0 until newSize || sc !in 0 until newSize) return false
                        Pair(sr, sc)
                    }
                    newUndoStack.add(Triple(sb, st, sk))
                }
            }
            if (newUndoStack.size != newHistory.size) return false
            // 死子确认阶段存档（第 7 段）：1;标记行(0/1 字符串用 / 分隔);黑确认,白确认
            var newDeadPhase = false
            var newDeadFinished = false
            var newResignLoser: Char? = null
            var newDeadMarks = Array(newSize) { BooleanArray(newSize) }
            var newBlackDeadConfirmed = false
            var newWhiteDeadConfirmed = false
            if (p.size >= 7 && p[6].isNotBlank() && p[6] != "0") {
                val seg = p[6].split(";")
                if (seg[0] == "3") {
                    if (seg.size < 2) return false
                    newResignLoser = when (seg[1]) {
                        "b" -> GoRule.BLACK
                        "w" -> GoRule.WHITE
                        else -> return false
                    }
                } else {
                    if (seg.size < 3 || (seg[0] != "1" && seg[0] != "2")) return false
                    val mrows = seg[1].split("/")
                    if (mrows.size != newSize || mrows.any { it.length != newSize || it.any { ch -> ch != '0' && ch != '1' } }) return false
                    val marks = Array(newSize) { r -> BooleanArray(newSize) { c -> mrows[r][c] == '1' } }
                    val conf = seg[2].split(",")
                    if (conf.size != 2 || (conf[0] != "0" && conf[0] != "1") || (conf[1] != "0" && conf[1] != "1")) return false
                    newDeadPhase = seg[0] == "1"
                    newDeadFinished = seg[0] == "2"
                    newDeadMarks = marks
                    newBlackDeadConfirmed = conf[0] == "1"
                    newWhiteDeadConfirmed = conf[1] == "1"
                }
            } else if (newHistory.size >= 2) {
                // 兼容旧存档/终局存档：若最后两手都是停一手且没有死子确认段，载入后直接进入死子确认阶段
                val a = newHistory[newHistory.size - 1].first
                val b = newHistory[newHistory.size - 2].first
                if (a.row < 0 && b.row < 0) newDeadPhase = true
            }
            // 第 8 段：摆局模式的初始盘面（r,c,b/w;...，"-" 表示普通开局）
            val newBase = ArrayList<Pair<GoMove, Char>>()
            val baseRaw = p.getOrNull(7)
            if (baseRaw != null && baseRaw != "-") {
                for (seg in baseRaw.split(";")) {
                    val f = seg.split(",")
                    if (f.size != 3 || (f[2] != "b" && f[2] != "w")) return false
                    val br = f[0].toInt(); val bc = f[1].toInt()
                    if (br !in 0 until newSize || bc !in 0 until newSize) return false
                    newBase.add(GoMove(br, bc) to (if (f[2] == "b") GoRule.BLACK else GoRule.WHITE))
                }
            }
            // 全部校验通过后再一次性替换，避免坏存档把当前对局改到一半
            size = newSize
            board = newBoard
            turn = newTurn
            history.clear(); history.addAll(newHistory)
            lastMove = history.lastOrNull()?.first?.takeIf { it.row >= 0 }
            koPoint = newKo
            baseStones = newBase
            blackIsComputer = newBlackComputer; whiteIsComputer = newWhiteComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            undoStack.clear(); undoStack.addAll(newUndoStack)
            editMode = false
            deadPhase = newDeadPhase
            deadMarks = if (newDeadPhase || newDeadFinished) newDeadMarks else Array(0) { BooleanArray(0) }
            blackDeadConfirmed = newBlackDeadConfirmed
            whiteDeadConfirmed = newWhiteDeadConfirmed
            resignedLoser = newResignLoser
            finalResult = null
            if (newDeadFinished) finishDeadPhase()
            else if (newResignLoser != null) {
                val winner = GoRule.opponent(newResignLoser)
                finalResult = "对局结束：${if (winner == GoRule.BLACK) "黑方" else "白方"}胜（对方认输）"
                koPoint = null
                lastMove = null
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
