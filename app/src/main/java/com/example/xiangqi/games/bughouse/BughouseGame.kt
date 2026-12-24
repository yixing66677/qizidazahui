package com.example.xiangqi.games.bughouse

/** Bughouse 整场比赛结果：任意一盘结束，整队立即获胜/失利；特殊死局判和时 winnerTeam = -1。 */
data class BughouseMatchResult(
    val winnerTeam: Int,
    val winningSeat: BughouseSeat?,
    val reason: BughouseEndReason,
    val finishedBoard: Int
) {
    val isDraw: Boolean get() = winnerTeam < 0
}

/**
 * Bughouse 双盘对局管理器（纯逻辑，不依赖 Android）。
 * 主盘（board 0）与副盘（board 1）共 4 个座位，每个座位可独立设为真人或电脑。
 */
class BughouseGame {

    val boards: Array<BughouseBoard> = arrayOf(BughouseBoard(), BughouseBoard())

    /** 当前由真人操作的座位集合；允许为空（4 个电脑）、部分或全部 4 个座位。 */
    var humanSeats: Set<BughouseSeat> = setOf(BughouseSeat.A_WHITE)
        private set

    /**
     * 旧版单真人接口：返回主盘上的真人座位；若主盘全是电脑，则返回任意一个真人座位；
     * 全员电脑时退回 [BughouseSeat.A_WHITE]。新逻辑请使用 [humanSeats] / [isHumanSeat]。
     */
    val humanSeat: BughouseSeat
        get() = humanSeats.firstOrNull { it.board == 0 }
            ?: humanSeats.firstOrNull()
            ?: BughouseSeat.A_WHITE

    var matchResult: BughouseMatchResult? = null
        private set

    var lastTransfer: BughouseTransfer? = null
        private set

    val moveLog: MutableList<String> = ArrayList()

    private data class Snapshot(
        val board0: BughouseBoard,
        val board1: BughouseBoard,
        val lastTransfer: BughouseTransfer?,
        val matchResult: BughouseMatchResult?,
        val log: List<String>
    )

    private val undoStack = ArrayDeque<Snapshot>()

    /** 单真人旧接口：默认主盘真人执白；等价于把真人集合设为 `{seat}`。 */
    fun reset(seat: BughouseSeat = BughouseSeat.A_WHITE) {
        require(seat.board == 0) { "旧版单真人接口要求玩家在主盘 board 0" }
        reset(setOf(seat))
    }

    /** 四座位独立配置：每个座位都可以是真人或电脑，允许空集合（4 个电脑）。 */
    fun reset(humanSeats: Set<BughouseSeat>) {
        this.humanSeats = humanSeats.toSet()
        boards[0] = BughouseBoard()
        boards[1] = BughouseBoard()
        matchResult = null
        lastTransfer = null
        moveLog.clear()
        undoStack.clear()
    }

    /** 仅更新当前座位的真人/电脑归属，保留棋盘、俘虏区、走子记录与悔棋栈，不重开对局。 */
    fun updateHumanSeats(humanSeats: Set<BughouseSeat>) {
        this.humanSeats = humanSeats.toSet()
    }

    fun partnerSeat(): BughouseSeat = humanSeat.partner

    fun sideToMove(boardIdx: Int): BughouseSeat =
        BughouseSeat.of(boardIdx, boards[boardIdx].state.whiteToMove)

    fun isHumanSeat(seat: BughouseSeat): Boolean = seat in humanSeats

    fun isComputerSeat(seat: BughouseSeat): Boolean = seat !in humanSeats

    /** 指定棋盘当前是否轮到真人行棋。 */
    fun isHumanTurn(boardIdx: Int): Boolean =
        matchResult == null && boardIdx in 0..1 && isHumanSeat(sideToMove(boardIdx))

    /** 旧版主盘接口：主盘当前是否轮到真人。 */
    fun isHumanTurn(): Boolean = isHumanTurn(0)

    /** 两盘中任意一盘是否正等待真人落子。 */
    fun hasAnyHumanTurn(): Boolean = (0..1).any { isHumanTurn(it) }

    /** 指定棋盘当前是否轮到电脑行棋。 */
    fun isAiTurn(boardIdx: Int): Boolean =
        matchResult == null && boardIdx in 0..1 && isComputerSeat(sideToMove(boardIdx))

    fun legalMoves(boardIdx: Int): List<BughouseMove> =
        BughouseRule.legalMoves(boards[boardIdx])

    fun canUndoHuman(): Boolean = undoStack.isNotEmpty()

    /** 主盘上的真人走一步或空投一枚棋子（旧版单盘接口）。 */
    fun playHumanMove(move: BughouseMove): Boolean = playHumanMove(0, move)

    /** 任一棋盘上的真人走一步或空投一枚棋子；要求当前行棋方属于 [humanSeats]。 */
    fun playHumanMove(boardIdx: Int, move: BughouseMove): Boolean {
        if (boardIdx !in 0..1) return false
        if (matchResult != null) return false
        if (!isHumanSeat(sideToMove(boardIdx))) return false
        if (move !in BughouseRule.legalMoves(boards[boardIdx])) return false
        pushSnapshot()
        return applyMoveInternal(boardIdx, move)
    }

    /** 电脑在某盘走一步；要求当前行棋方不在 [humanSeats] 中。 */
    fun applyAiMove(boardIdx: Int, move: BughouseMove): Boolean {
        if (boardIdx !in 0..1) return false
        if (matchResult != null) return false
        if (!isComputerSeat(sideToMove(boardIdx))) return false
        if (move !in BughouseRule.legalMoves(boards[boardIdx])) return false
        return applyMoveInternal(boardIdx, move)
    }

    private fun applyMoveInternal(boardIdx: Int, move: BughouseMove): Boolean {
        val board = boards[boardIdx]
        val mover = sideToMove(boardIdx)
        val captured = BughouseRule.applyMove(board, move)
        lastTransfer = if (captured != null) {
            val partner = mover.partner
            boards[partner.board].addPocket(partner.white, captured)
            BughouseTransfer(
                from = mover,
                to = partner,
                piece = captured,
                fromBoard = mover.board,
                toBoard = partner.board
            )
        } else {
            null
        }
        val boardName = if (boardIdx == 0) "主盘" else "搭档盘"
        moveLog.add("$boardName ${mover.colorName} ${move.toUci()}")
        val result = BughouseRule.boardResult(board)
        if (result != null) {
            finishBoardResult(boardIdx, result)
        } else if (isDeadPosition()) {
            finishDeadDraw()
        }
        return true
    }

    private fun finishBoardResult(boardIdx: Int, result: BughouseBoardResult) {
        val winningSeat = BughouseSeat.of(boardIdx, result.winnerWhite)
        matchResult = BughouseMatchResult(
            winnerTeam = winningSeat.team,
            winningSeat = winningSeat,
            reason = result.reason,
            finishedBoard = boardIdx
        )
    }

    private fun finishDeadDraw() {
        matchResult = BughouseMatchResult(
            winnerTeam = -1,
            winningSeat = null,
            reason = BughouseEndReason.DEAD_POSITION,
            finishedBoard = -1
        )
    }

    /**
     * 防御性死局检测：只有双方俘虏区全空、棋盘上没有兵/车/后，且双盘剩余轻子不足以在任何一盘
     * 形成杀棋时才判和。正规 Bughouse 吃子会进入某个口袋（总子力守恒），实际几乎不会走到该分支；
     * 这里主要防止异常/旧存档造成无法结束的死循环。判断保持保守，宁可继续也不误判和棋。
     */
    fun isDeadPosition(): Boolean {
        val minors = ArrayList<MinorPiece>()
        for ((boardIdx, board) in boards.withIndex()) {
            if (board.whitePocket.values.any { it > 0 } || board.blackPocket.values.any { it > 0 }) {
                return false
            }
            for (r in 0..7) {
                for (c in 0..7) {
                    val p = board.state.board[r][c]
                    if (p == ' ') continue
                    when (p.uppercaseChar()) {
                        'K' -> {}
                        'P', 'R', 'Q' -> return false
                        'B', 'N' -> minors.add(
                            MinorPiece(
                                board = boardIdx,
                                white = p.isUpperCase(),
                                bishop = p.uppercaseChar() == 'B',
                                lightSquare = (r + c) % 2 == 0
                            )
                        )
                        else -> return false
                    }
                }
            }
        }
        if (minors.size >= 3) return false
        if (minors.size <= 1) return true
        val a = minors[0]
        val b = minors[1]
        if (a.board != b.board) return true                 // 每盘最多一个轻子，无法成杀
        if (a.white != b.white) {
            // 双方各一个轻子：只有“同色格象对同色格象”必死；异色格双象或含马时
            // 仍可能存在配合将杀，按注释中的保守原则不判和。
            return a.bishop && b.bishop && a.lightSquare == b.lightSquare
        }
        // 同盘同方两个轻子：只有同色格双象必死；双马/异色格双象/象马都保留“可能成杀”的保守判断。
        return a.bishop && b.bishop && a.lightSquare == b.lightSquare
    }

    private data class MinorPiece(
        val board: Int,
        val white: Boolean,
        val bishop: Boolean,
        val lightSquare: Boolean
    )

    private fun pushSnapshot() {
        undoStack.addLast(
            Snapshot(
                boards[0].clone(),
                boards[1].clone(),
                lastTransfer,
                matchResult,
                moveLog.toList()
            )
        )
    }

    /** 撤销玩家上一手，以及那手之后 AI 在双盘上的所有应手。 */
    fun undoHuman(): Boolean {
        val snap = undoStack.removeLastOrNull() ?: return false
        boards[0] = snap.board0.clone()
        boards[1] = snap.board1.clone()
        lastTransfer = snap.lastTransfer
        matchResult = snap.matchResult
        moveLog.clear()
        moveLog.addAll(snap.log)
        return true
    }

    fun saveState(): String =
        "H:${BughouseSeat.encodeSeats(humanSeats)}|${boards[0].engineFen()}|${boards[1].engineFen()}"

    fun loadState(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return try {
            val parts = text.split("|")
            if (parts.size < 3) return false
            val head = parts[0]
            val seats: Set<BughouseSeat> = if (head.startsWith("H:")) {
                BughouseSeat.decodeSeats(head.removePrefix("H:")) ?: return false
            } else {
                // 兼容旧存档 `座位名|FEN0|FEN1`（固定 1 真人坐主盘）。
                val seat = BughouseSeat.valueOf(head)
                if (seat.board != 0) return false
                setOf(seat)
            }
            val b0 = BughouseBoard.parseFen(parts[1]) ?: return false
            val b1 = BughouseBoard.parseFen(parts[2]) ?: return false
            humanSeats = seats
            boards[0] = b0
            boards[1] = b1
            matchResult = null
            lastTransfer = null
            moveLog.clear()
            undoStack.clear()
            checkLoadedResult(0)
            if (matchResult == null) checkLoadedResult(1)
            if (matchResult == null && isDeadPosition()) finishDeadDraw()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun checkLoadedResult(boardIdx: Int) {
        val r = BughouseRule.boardResult(boards[boardIdx]) ?: return
        finishBoardResult(boardIdx, r)
    }
}