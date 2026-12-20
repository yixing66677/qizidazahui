package com.example.xiangqi.games.shogi

import com.example.xiangqi.EngineLevel

/**
 * 将棋对局管理器：ShogiState、悔棋快照栈、轮走方、玩家配置、结果、SFEN 生成。
 * 纯逻辑，通过 onChange 通知刷新。
 */
class ShogiGameManager {

    var state: ShogiState = ShogiRule.initial()
        private set

    private val undoStack = ArrayList<ShogiState>()
    /** 着法历史（供查看棋谱 / 存档）。 */
    private val history = ArrayList<ShogiMove>()

    var lastMove: ShogiMove? = null
        private set

    var senteIsComputer: Boolean = false
    var goteIsComputer: Boolean = true
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    var hintDepth: Int = EngineLevel.ADVANCED.depth

    var editMode: Boolean = false
    var onChange: (() -> Unit)? = null

    fun isSenteTurn(): Boolean = state.senteToMove

    fun isComputerTurn(): Boolean = if (state.senteToMove) senteIsComputer else goteIsComputer

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    /** 当前方在 (r,c) 棋子的合法移动（供选中高亮）。 */
    fun legalMovesFor(r: Int, c: Int): List<ShogiMove> {
        if (editMode) return emptyList()
        val p = state.board[r][c]
        if (p == ShogiRule.EMPTY || ShogiRule.isSente(p) != state.senteToMove) return emptyList()
        return ShogiRule.legalMoves(state, state.senteToMove).filter { it.fromRow == r && it.fromCol == c }
    }

    /** 当前方所有合法着法（移动 + 打入）。 */
    fun allLegalMoves(): List<ShogiMove> =
        if (editMode) emptyList() else ShogiRule.legalMoves(state, state.senteToMove)

    fun play(m: ShogiMove): Boolean {
        if (editMode) return false
        if (result() != ShogiResult.Playing) return false
        val legal = ShogiRule.legalMoves(state, state.senteToMove)
        if (m !in legal) return false
        undoStack.add(state.clone())
        ShogiRule.applyMove(state, m)
        history.add(m)
        lastMove = m
        onChange?.invoke()
        return true
    }

    /** 应用引擎着法：必须严格属于当前局面的合法着法（含打步诘、二步、入王等限制），避免非法引擎返回值写坏局面。 */
    fun playEngine(m: ShogiMove): Boolean {
        if (editMode) return false
        if (result() != ShogiResult.Playing) return false
        if (!m.drop.isWhitespace() && m.drop != ' ') {
            if (m.toRow !in 0..8 || m.toCol !in 0..8) return false
        } else {
            if (m.fromRow !in 0..8 || m.fromCol !in 0..8 || m.toRow !in 0..8 || m.toCol !in 0..8) return false
        }
        val legal = ShogiRule.legalMoves(state, state.senteToMove)
        if (m !in legal) return false
        undoStack.add(state.clone())
        ShogiRule.applyMove(state, m)
        history.add(m)
        lastMove = m
        onChange?.invoke()
        return true
    }

    fun undoOne(): Boolean {
        val s = undoStack.removeLastOrNull() ?: return false
        state = s
        history.removeLastOrNull()
        lastMove = history.lastOrNull()
        onChange?.invoke()
        return true
    }

    fun undoForHuman(): Boolean {
        if (undoStack.isEmpty()) return false
        undoOne()
        if (!(senteIsComputer && goteIsComputer)) {
            while (undoStack.isNotEmpty() && isComputerTurn()) undoOne()
        }
        return true
    }

    fun reset() {
        state = ShogiRule.initial()
        undoStack.clear()
        history.clear()
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    /** 着法历史（供查看棋谱）。 */
    fun moveList(): List<ShogiMove> = history.toList()

    /**
     * 结果判定：先判詰み，再判千日手（同一局面含手番/持子出现 4 次；忽略 SFEN 的步数末字段）。
     * 若重复循环中一方每一步都在王手，则连续王手方判负；否则普通千日手和棋。
     */
    fun result(): ShogiResult {
        val base = ShogiRule.result(state)
        if (base != ShogiResult.Playing) return base
        val states = ArrayList<ShogiState>(undoStack.size + 1)
        states.addAll(undoStack)
        states.add(state)
        fun key(st: ShogiState): String = ShogiRule.toFen(st).split(" ").take(3).joinToString(" ")
        val curKey = key(state)
        val occ = ArrayList<Int>()
        for (i in states.indices) if (key(states[i]) == curKey) occ.add(i)
        if (occ.size < 4) return ShogiResult.Playing
        val start = occ[occ.size - 4]
        val end = occ.last()
        val sideNow = state.senteToMove // 当前轮走方；对手是刚走完的一方
        var oppAllCheck = true; var oppMoved = false
        var selfAllCheck = true; var selfMoved = false
        for (i in start + 1..end) {
            val st = states[i]
            if (st.senteToMove == sideNow) {
                // 对手刚走完，sideNow 轮到走：若被将军说明对手王手
                oppMoved = true
                if (!ShogiRule.inCheck(st, sideNow)) oppAllCheck = false
            } else {
                // sideNow 刚走完，对手轮到走
                selfMoved = true
                if (!ShogiRule.inCheck(st, !sideNow)) selfAllCheck = false
            }
        }
        if (oppMoved && oppAllCheck) return ShogiResult.Sennichite(winner = sideNow)
        if (selfMoved && selfAllCheck) return ShogiResult.Sennichite(winner = !sideNow)
        return ShogiResult.Sennichite(null)
    }

    /** 当前局面 SFEN（喂给引擎）。 */
    fun currentSfen(): String = ShogiRule.toFen(state)

    // 编辑模式（摆局）
    fun editPlace(r: Int, c: Int, piece: Char) {
        state.board[r][c] = piece
        // 摆局时重放的棋子一律按“未成子”处理，避免残留原棋子的成子标记
        state.promoted.remove(r to c)
        onChange?.invoke()
    }

    fun editClear() {
        state = ShogiState(ShogiRule.emptyBoard(), HashSet(), state.senteToMove, HashMap(), HashMap(), 1)
        undoStack.clear()
        history.clear()
        lastMove = null
        onChange?.invoke()
    }

    fun setPosition(newState: ShogiState, senteToMove: Boolean) {
        state = newState.clone()
        state.senteToMove = senteToMove
        undoStack.clear()
        history.clear()
        lastMove = null
        editMode = false
        onChange?.invoke()
    }

    /** 序列化对局（当前SFEN|悔棋快照栈各SFEN|配置|着法历史USI）。 */
    fun saveState(): String {
        val cfg = "${if (senteIsComputer) 1 else 0},${if (goteIsComputer) 1 else 0},$computerDepth,$hintDepth"
        val stack = undoStack.joinToString(";") { ShogiRule.toFen(it) }
        val moves = history.joinToString(" ") { ShogiRule.moveToUci(it) }
        return "${currentSfen()}|$stack|$cfg|$moves"
    }

    /** 从存档恢复（含悔棋快照栈，可悔到退出前）。 */
    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 3) return false
            val newState = ShogiRule.parseFen(p[0])
            val newUndo = ArrayList<ShogiState>()
            if (p[1].isNotBlank()) for (f in p[1].split(";")) newUndo.add(ShogiRule.parseFen(f))
            val cfg = p[2].split(",")
            if (cfg.size < 4) return false
            val newSenteComputer = cfg[0] == "1"
            val newGoteComputer = cfg[1] == "1"
            val newComputerDepth = cfg[2].toInt()
            val newHintDepth = cfg[3].toInt()
            val newHistory = ArrayList<ShogiMove>()
            if (p.size >= 4 && p[3].isNotBlank()) {
                for (t in p[3].split(" ")) {
                    val m = ShogiRule.parseUci(t) ?: return false
                    newHistory.add(m)
                }
            }
            if (newUndo.size != newHistory.size) return false
            // 全部解析成功后再一次性替换，损坏存档不会把当前对局改到一半
            state = newState
            undoStack.clear(); undoStack.addAll(newUndo)
            senteIsComputer = newSenteComputer; goteIsComputer = newGoteComputer
            computerDepth = newComputerDepth; hintDepth = newHintDepth
            history.clear(); history.addAll(newHistory)
            lastMove = history.lastOrNull(); editMode = false
            true
        } catch (e: Exception) {
            false
        }
    }
}
