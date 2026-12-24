package com.example.xiangqi

import android.content.Context
import androidx.annotation.StringRes

/**
 * 电脑水平档位。本质对应传给皮卡鱼的 `go depth` 思考深度，禁止写死在引擎调用处。
 * depth 越大搜索越深、棋力越强（皮卡鱼可远超此范围，这里取手机可接受的档位）：
 *  - 简单 depth=6
 *  - 中等 depth=10
 *  - 高级 depth=14
 *  - 大师 depth=18
 *  - 炼狱 depth=24
 *  - 超神 depth=32
 */
enum class EngineLevel(val depth: Int, val label: String, @StringRes val labelRes: Int) {
    EASY(6, "简单", R.string.lvl_easy),
    MEDIUM(10, "中等", R.string.lvl_medium),
    ADVANCED(14, "高级", R.string.lvl_advanced),
    MASTER(18, "大师", R.string.lvl_master),
    INFERNAL(24, "炼狱", R.string.lvl_infernal),
    LEGENDARY(32, "超神", R.string.lvl_legendary);

    companion object {
        fun fromIndex(i: Int): EngineLevel = values()[i.coerceIn(0, values().size - 1)]
    }
}

/** 根据深度反查显示标签（按当前语言）：等于某预设档用其名称，否则“自定义(深度)”。 */
fun labelForDepth(ctx: Context, depth: Int): String {
    val l = EngineLevel.values().firstOrNull { it.depth == depth }
    return if (l != null) ctx.getString(l.labelRes)
        else ctx.getString(R.string.lvl_custom) + "($depth)"
}

/**
 * 一方的让子选择（可多选，每类可让：0不让 / 1右 / 2左 / 3双）：让子即开局从该方移除相应棋子。
 * 编码/解码格式："车,马,炮,士,象"，各值 0~3。
 */
class HandicapSel {
    var chariot = 0
    var horse = 0
    var cannon = 0
    var advisor = 0
    var elephant = 0

    fun isEmpty(): Boolean = chariot == 0 && horse == 0 && cannon == 0 && advisor == 0 && elephant == 0

    fun encode(): String = "$chariot,$horse,$cannon,$advisor,$elephant"

    /** 旧版单值让子（0不让/1车/2马/3炮）迁移。 */
    fun setLegacy(ordinal: Int) {
        when (ordinal) {
            1 -> chariot = 1
            2 -> horse = 1
            3 -> cannon = 1
        }
    }

    fun copy(): HandicapSel = HandicapSel().also {
        it.chariot = chariot; it.horse = horse; it.cannon = cannon
        it.advisor = advisor; it.elephant = elephant
    }

    override fun toString(): String = encode()

    companion object {
        fun decode(s: String?): HandicapSel = decodeOrNull(s) ?: HandicapSel()

        /** 解析编码串；为空或非法返回 null（用于区分“未保存过”与“不让子”）。 */
        fun decodeOrNull(s: String?): HandicapSel? {
            val p = s?.split(",") ?: return null
            if (p.size < 5) return null
            val h = HandicapSel()
            h.chariot = p[0].toIntOrNull().orZero().coerceIn(0, 3)
            h.horse = p[1].toIntOrNull().orZero().coerceIn(0, 3)
            h.cannon = p[2].toIntOrNull().orZero().coerceIn(0, 3)
            h.advisor = p[3].toIntOrNull().orZero().coerceIn(0, 3)
            h.elephant = p[4].toIntOrNull().orZero().coerceIn(0, 3)
            return h
        }
    }
}

private fun Int?.orZero(): Int = this ?: 0

/**
 * 对局管理器：维护棋盘、走棋历史（悔棋）、当前轮走方、双方玩家配置与让子。
 *
 * 该类是纯逻辑容器，不直接操作 UI，也不直接调用引擎；由 MainActivity 在两者间协调。
 * 通过 [onChange] 回调通知界面刷新。
 */
class ChessGameManager {

    /** 单条历史记录，用于悔棋与棋谱。 */
    data class MoveRecord(
        val move: Move,
        val captured: Char,
        val mover: Side,
        val text: String,
        val fenAfter: String
    )

    /** 循环违规预警：violator 为持续长将/长捉的一方；null 表示双方同时循环，继续重复将判和。 */
    data class PerpetualWarning(val kind: String, val violator: Side?)

    companion object {
        /** 自然限着：连续 60 回合（120 半回合）无吃子判和。 */
        const val NATURAL_LIMIT_PLIES = 120

        /** 自然限着剩余步数预警阈值（按顺序优先提醒更接近终局的档位）。 */
        val NATURAL_WARNING_REMAINING: List<Int> = listOf(20, 10, 5, 3, 2, 1)

        /**
         * 返回本次应当弹出的自然限着预警阈值；null 表示无需提醒。
         * 采用“小于等于阈值”判断，避免一次走子跨过多个回合时漏报。
         */
        fun nextNaturalWarningThreshold(remainingPlies: Int, warned: Set<Int>): Int? =
            NATURAL_WARNING_REMAINING.firstOrNull { remainingPlies <= it && it !in warned }
    }

    /** 当前棋盘。 */
    var board: Array<CharArray> = ChessRule.initialBoard()
        private set

    /** 当前轮走方。 */
    var turn: Side = Side.RED
        private set

    /** 走棋历史栈。 */
    private val history = ArrayList<MoveRecord>()

    /** 最近一步，用于棋盘高亮。 */
    var lastMove: Move? = null
        private set

    // ---- 玩家配置 ----
    var redIsComputer: Boolean = false
    var blackIsComputer: Boolean = true
    /** 电脑实际搜索深度（go depth），可由水平预设或自定义数字设置。 */
    var computerDepth: Int = EngineLevel.ADVANCED.depth
    /** 提示功能使用的搜索深度。 */
    var hintDepth: Int = EngineLevel.ADVANCED.depth
    /** 红方让子（开局移除红方棋子）。 */
    var redHandicap = HandicapSel()
    /** 黑方让子（开局移除黑方棋子）。 */
    var blackHandicap = HandicapSel()

    /** 棋盘/状态发生变化时的回调（界面刷新）。 */
    var onChange: (() -> Unit)? = null

    /** 是否处于“摆设棋局”编辑模式。 */
    var editMode: Boolean = false

    /** 历史步数。 */
    fun historySize(): Int = history.size

    /** 是否可悔棋。 */
    fun canUndo(): Boolean = history.isNotEmpty()

    /** 当前局面 FEN。 */
    fun currentFen(): String = ChessRule.toFen(board, turn)

    /** 走棋记录（UCI 串列表），用于保存棋谱。 */
    fun uciMoveList(): List<String> = history.map { ChessRule.moveToUci(it.move) }

    /** 起始局面 FEN（不含后续走子），用于保存棋谱。 */
    fun startFen(): String {
        val startBoard = ChessRule.cloneBoard(board)
        // 回放逆推较复杂，这里直接以“当前 history 之前的局面”记录：改为在 reset 时保存。
        return startFenSnapshot
    }

    private var startFenSnapshot: String = ChessRule.toFen(board, turn)

    /** 供“查看棋谱”使用的文本列表。 */
    fun moveTextList(): List<String> = history.mapIndexed { i, r -> "${i + 1}. ${r.text}" }

    /** 某格当前方可落子的合法目标；若该格不是轮走方棋子则返回空。 */
    fun legalTargetsFor(r: Int, c: Int): List<Move> {
        if (editMode) return emptyList()
        val p = board[r][c]
        if (!Piece.belongsTo(p, turn)) return emptyList()
        return ChessRule.legalMoves(board, r, c)
    }

    /**
     * 执行一步走棋。仅当 [move] 属于当前轮走方的合法着法时才生效。
     * @return 成功返回 true。
     */
    fun playMove(move: Move): Boolean {
        if (editMode) return false
        if (!ChessRule.inBoard(move.fromRow, move.fromCol) || !ChessRule.inBoard(move.toRow, move.toCol)) return false
        val piece = board[move.fromRow][move.fromCol]
        if (!Piece.belongsTo(piece, turn)) return false
        val legal = ChessRule.legalMoves(board, move.fromRow, move.fromCol)
        if (move !in legal) return false
        val mover = turn
        val text = ChessRule.moveToText(board, move)
        val captured = ChessRule.applyMove(board, move)
        turn = mover.opposite()
        lastMove = move
        // 记录走后的 FEN
        val fenAfter = currentFen()
        history.add(MoveRecord(move, captured, mover, text, fenAfter))
        onChange?.invoke()
        return true
    }

    /** 撤销一步（单手）。 */
    fun undoOne(): Boolean {
        val rec = history.removeLastOrNull() ?: return false
        // 还原棋盘：把子移回，被吃子放回
        board[rec.move.fromRow][rec.move.fromCol] = board[rec.move.toRow][rec.move.toCol]
        board[rec.move.toRow][rec.move.toCol] = rec.captured
        turn = rec.mover
        lastMove = history.lastOrNull()?.move
        onChange?.invoke()
        return true
    }

    /**
     * 面向人类的悔棋：若对手是电脑，则回退到再次轮到人类走棋（通常撤销 2 手）。
     * 双人类对局只撤销 1 手。
     * @return 是否发生了撤销。
     */
    fun undoForHuman(): Boolean {
        if (history.isEmpty()) return false
        val humanUndoOne = redIsComputer && blackIsComputer
        if (humanUndoOne) {
            undoOne()
        } else {
            // 至少撤销 1 手，然后若当前仍轮到电脑，则继续撤销，直到轮到人类或无历史
            undoOne()
            while (history.isNotEmpty() && isComputerTurn()) undoOne()
        }
        return true
    }

    /** 重置对局，应用让子。 */
    fun reset(keepConfig: Boolean = true) {
        board = ChessRule.initialBoard()
        applyHandicap()
        turn = Side.RED
        history.clear()
        lastMove = null
        editMode = false
        startFenSnapshot = currentFen()
        onChange?.invoke()
    }

    /** 按双方让子配置移除棋子。单项去掉本方右侧一枚，双项去掉两侧。 */
    private fun applyHandicap() {
        removeSide(redHandicap, Side.RED)
        removeSide(blackHandicap, Side.BLACK)
    }

    private fun removeSide(h: HandicapSel, side: Side) {
        if (h.isEmpty()) return
        // 每类棋子在本方底线/炮线上的列号：[右, 左]
        val rows = if (side == Side.RED) 9 else 0
        val cannonRow = if (side == Side.RED) 7 else 2
        fun take(n: Int, rightCol: Int, leftCol: Int, atRow: Int = rows) {
            if (n == 1 || n == 3) board[atRow][rightCol] = Piece.EMPTY
            if (n == 2 || n == 3) board[atRow][leftCol] = Piece.EMPTY
        }
        if (side == Side.RED) {
            take(h.chariot, 8, 0)
            take(h.horse, 7, 1)
            take(h.cannon, 7, 1, cannonRow)
            take(h.advisor, 5, 3)
            take(h.elephant, 6, 2)
        } else {
            take(h.chariot, 0, 8)
            take(h.horse, 1, 7)
            take(h.cannon, 1, 7, cannonRow)
            take(h.advisor, 3, 5)
            take(h.elephant, 2, 6)
        }
    }

    /** 载入/设置一个局面（棋盘 + 轮走方），并清空历史。用于载入棋谱、摆局完成。 */
    fun setPosition(newBoard: Array<CharArray>, newTurn: Side) {
        board = newBoard
        turn = newTurn
        history.clear()
        lastMove = null
        startFenSnapshot = ChessRule.toFen(board, turn)
        onChange?.invoke()
    }

    /** 从起始 FEN + UCI 走法序列重建局面（载入棋谱）。任何一步非法则整体失败，不破坏当前对局。 */
    fun loadFromRecord(startFen: String, uciMoves: List<String>): Boolean {
        val (b, s) = ChessRule.parseFen(startFen)
        val canonicalStart = ChessRule.toFen(b, s)
        var curTurn = s
        val recs = ArrayList<MoveRecord>()
        for (uci in uciMoves) {
            val m = ChessRule.uciToMove(uci) ?: return false
            val piece = b[m.fromRow][m.fromCol]
            if (!Piece.belongsTo(piece, curTurn)) return false
            if (m !in ChessRule.legalMoves(b, m.fromRow, m.fromCol)) return false
            val mover = curTurn
            val text = ChessRule.moveToText(b, m)
            val captured = ChessRule.applyMove(b, m)
            curTurn = mover.opposite()
            val fenAfter = ChessRule.toFen(b, curTurn)
            recs.add(MoveRecord(m, captured, mover, text, fenAfter))
        }
        board = b
        turn = curTurn
        history.clear()
        history.addAll(recs)
        lastMove = history.lastOrNull()?.move
        startFenSnapshot = canonicalStart
        onChange?.invoke()
        return true
    }

    /** 该方是否由电脑执子。 */
    fun isComputer(side: Side): Boolean = if (side == Side.RED) redIsComputer else blackIsComputer

    /** 当前是否轮到电脑。 */
    fun isComputerTurn(): Boolean = isComputer(turn)

    /** 当前局面结果判定。 */
    fun evaluateResult(): GameResult {
        // 将帅被吃（例如摆局中的将帅对脸被飞将）：被吃方立即判负
        if (ChessRule.findKing(board, turn) == null) return GameResult.Checkmate(turn.opposite())
        if (!ChessRule.hasLegalMove(board, turn)) {
            return if (ChessRule.isInCheck(board, turn))
                GameResult.Checkmate(turn.opposite())
            else
                GameResult.Stalemate(turn.opposite())
        }
        // 自然限着：连续 60 回合（120 半回合）双方都没有吃子判和
        if (noCapturePlies() >= NATURAL_LIMIT_PLIES) return GameResult.Draw
        // 重复局面：区分长将、长捉同一子（违规方判负）与普通重复和棋
        if (currentOccurrence() >= 3) return perpetualAdjudication() ?: GameResult.Draw
        return GameResult.Playing
    }

    /** 距 120 步自然限着判和还剩多少步（半回合），最低为 0。 */
    fun naturalLimitRemaining(): Int =
        (NATURAL_LIMIT_PLIES - noCapturePlies()).coerceAtLeast(0)

    /**
     * 当前局面第 2 次出现时的循环预警：根据上一次出现到这一次之间的循环着法，
     * 判断是否已有单方每步将军/追捉同一子，或双方同时循环。
     * 终局或尚未形成第二次重复时返回 null。
     */
    fun perpetualWarning(): PerpetualWarning? {
        if (evaluateResult() != GameResult.Playing) return null
        val occ = occurrencePositions()
        if (occ.size != 2) return null
        val e = evaluateCycle(occ[0], occ[1])
        return when {
            e.redCheck && e.blackCheck -> PerpetualWarning("长将", null)
            e.redCheck -> PerpetualWarning("长将", Side.RED)
            e.blackCheck -> PerpetualWarning("长将", Side.BLACK)
            e.redChase && e.blackChase -> PerpetualWarning("长捉", null)
            e.redChase -> PerpetualWarning("长捉", Side.RED)
            e.blackChase -> PerpetualWarning("长捉", Side.BLACK)
            else -> null
        }
    }

    /** 和棋终局的具体原因，用于给玩家明确提示。 */
    fun drawReasonText(): String {
        if (noCapturePlies() >= NATURAL_LIMIT_PLIES) return "60 回合自然限着"
        val occ = occurrencePositions()
        if (occ.size >= 3) {
            val e = evaluateCycle(occ[occ.size - 2], occ[occ.size - 1])
            if (e.redCheck && e.blackCheck) return "双方长将循环"
            if (e.redChase && e.blackChase) return "双方长捉循环"
        }
        return "三次重复局面"
    }

    /**
     * 三次重复局面的循环裁决：检查最近一个重复循环（第 2 次到第 3 次出现之间）。
     * 一方每步都将军则为长将判负（双方都长将则和）；否则一方每步都威胁吃对方同一个棋子则为长捉判负；其余普通和棋。
     */
    fun perpetualAdjudication(): GameResult? {
        val occ = occurrencePositions()
        if (occ.size < 3) return null
        val e = evaluateCycle(occ[occ.size - 2], occ[occ.size - 1])
        if (e.redCheck && e.blackCheck) return GameResult.Draw
        if (e.redCheck) return GameResult.PerpetualViolation(Side.BLACK, "长将")
        if (e.blackCheck) return GameResult.PerpetualViolation(Side.RED, "长将")
        if (e.redChase && e.blackChase) return GameResult.Draw
        if (e.redChase) return GameResult.PerpetualViolation(Side.BLACK, "长捉")
        if (e.blackChase) return GameResult.PerpetualViolation(Side.RED, "长捉")
        return GameResult.Draw
    }

    private data class CycleEval(
        val redCheck: Boolean,
        val blackCheck: Boolean,
        val redChase: Boolean,
        val blackChase: Boolean
    )

    /**
     * 分析 [from] 到 [to] 这两次相同局面之间的循环着法：
     * 统计双方是否每一步都在将军，或每一步都在威胁吃对方同一个棋子。
     */
    private fun evaluateCycle(from: Int, to: Int): CycleEval {
        if (to <= from) return CycleEval(false, false, false, false)
        val (startBoard, _) = ChessRule.parseFen(startFenSnapshot)
        var nextId = 1
        val ids = Array(10) { IntArray(9) { 0 } }
        for (r in 0..9) for (c in 0..8) if (startBoard[r][c] != Piece.EMPTY) ids[r][c] = nextId++
        val allCheck = BooleanArray(2) { true }
        val anyMove = BooleanArray(2) { false }
        val chaseSets = arrayOfNulls<Set<Int>>(2)
        for (i in history.indices) {
            val rec = history[i]
            val m = rec.move
            ids[m.toRow][m.toCol] = ids[m.fromRow][m.fromCol]
            ids[m.fromRow][m.fromCol] = 0
            if (i < from || i >= to) continue
            val moverIdx = if (rec.mover == Side.RED) 0 else 1
            val afterBoard = ChessRule.parseFen(rec.fenAfter).first
            val opp = rec.mover.opposite()
            anyMove[moverIdx] = true
            if (!ChessRule.isInCheck(afterBoard, opp)) allCheck[moverIdx] = false
            val targets = HashSet<Int>()
            for (r in 0..9) for (c in 0..8) {
                val p = afterBoard[r][c]
                if (p == Piece.EMPTY || !Piece.belongsTo(p, rec.mover)) continue
                for (mv in ChessRule.legalMoves(afterBoard, r, c)) {
                    val tp = afterBoard[mv.toRow][mv.toCol]
                    if (tp != Piece.EMPTY && !Piece.belongsTo(tp, rec.mover) && Piece.typeOf(tp) != 'K') {
                        val id = ids[mv.toRow][mv.toCol]
                        if (id > 0) targets.add(id)
                    }
                }
            }
            val prev = chaseSets[moverIdx]
            chaseSets[moverIdx] = if (prev == null) targets else prev.intersect(targets)
        }
        val redCheck = anyMove[0] && allCheck[0]
        val blackCheck = anyMove[1] && allCheck[1]
        val redChase = anyMove[0] && !(chaseSets[0]?.isEmpty() ?: true)
        val blackChase = anyMove[1] && !(chaseSets[1]?.isEmpty() ?: true)
        return CycleEval(redCheck, blackCheck, redChase, blackChase)
    }

    /** 当前局面在起始局面与历史中出现的全部位置索引（含此刻）。 */
    private fun occurrencePositions(): List<Int> {
        val keys = positionKeys()
        val key = positionKey(currentFen())
        return keys.indices.filter { keys[it] == key }
    }

    /** 最近一次吃子之后连续的无吃子半回合数（用于象棋 60 回合自然限着）。 */
    fun noCapturePlies(): Int {
        var n = 0
        for (i in history.indices.reversed()) {
            if (history[i].captured != Piece.EMPTY) break
            n++
        }
        return n
    }

    /** FEN 的局面键：只取子力布局 + 轮走方，忽略步数/自然计数。 */
    private fun positionKey(fen: String): String = fen.split(" ").take(2).joinToString(" ")

    /** 起始局面 + 历次走子后的局面键。 */
    private fun positionKeys(): List<String> {
        val keys = ArrayList<String>(history.size + 1)
        keys.add(positionKey(startFenSnapshot))
        history.forEach { keys.add(positionKey(it.fenAfter)) }
        return keys
    }

    /** 当前局面已出现的次数（含此刻）。 */
    fun currentOccurrence(): Int {
        val key = positionKey(currentFen())
        return positionKeys().count { it == key }
    }

    /** 走 [move] 之后是否会形成第 3 次重复局面（用于让引擎避开重复）。 */
    fun wouldRepeat(move: Move): Boolean {
        val b = ChessRule.cloneBoard(board)
        ChessRule.applyMove(b, move)
        val key = positionKey(ChessRule.toFen(b, turn.opposite()))
        return positionKeys().count { it == key } >= 2
    }

    /** 当前是否被将军（用于界面提示）。 */
    fun isCurrentInCheck(): Boolean = ChessRule.isInCheck(board, turn)

    // ---- 编辑模式（摆设棋局）辅助 ----

    /** 编辑模式下放置/移除棋子。 */
    fun editPlace(r: Int, c: Int, piece: Char) {
        board[r][c] = piece
        onChange?.invoke()
    }

    /** 编辑模式清空棋盘。 */
    fun editClear() {
        board = ChessRule.emptyBoard()
        onChange?.invoke()
    }

    /** 序列化对局（起始FEN|UCI走法序列|配置）。 */
    fun saveState(): String {
        val moves = uciMoveList().joinToString(" ")
        val cfg = "${if (redIsComputer) 1 else 0},${if (blackIsComputer) 1 else 0},$computerDepth,$hintDepth;${redHandicap.encode()};${blackHandicap.encode()}"
        return "$startFenSnapshot|$moves|$cfg"
    }

    /** 从存档恢复（重建局面+历史，悔棋可用）。 */
    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 3) return false
            val cfg = p[2].split(";")
            val head = cfg[0].split(",")
            // 先完整解析配置，再验证棋谱，全部成功后才写入对象，避免坏存档污染当前状态
            val newRedPc = head[0] == "1"
            val newBlackPc = head[1] == "1"
            val newDepth = head[2].toInt()
            val newHint = head[3].toInt()
            val newRedHandicap: HandicapSel
            val newBlackHandicap: HandicapSel
            if (cfg.size >= 3) {
                newRedHandicap = HandicapSel.decode(cfg[1])
                newBlackHandicap = HandicapSel.decode(cfg[2])
            } else {
                // 旧存档：head 第 5 项是单一让子序号，迁移到红方让子
                newRedHandicap = HandicapSel().apply { setLegacy(head.getOrElse(4) { "0" }.toIntOrNull() ?: 0) }
                newBlackHandicap = HandicapSel()
            }
            val moves = if (p[1].isNotBlank()) p[1].split(" ") else emptyList()
            if (!loadFromRecord(p[0], moves)) return false
            redIsComputer = newRedPc; blackIsComputer = newBlackPc
            computerDepth = newDepth; hintDepth = newHint
            redHandicap = newRedHandicap; blackHandicap = newBlackHandicap
            editMode = false
            true
        } catch (e: Exception) {
            false
        }
    }
}
