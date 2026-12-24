package com.example.xiangqi.games.bughouse

import com.example.xiangqi.games.chess.ChessMove
import com.example.xiangqi.games.chess.ChessRule
import com.example.xiangqi.games.chess.ChessState

/**
 * Bughouse 双盘搭档赛核心规则（纯 Kotlin，不依赖 Android）。
 *
 * 关键区别：
 *  - 四人两盘：主盘（board 0）与搭档盘（board 1），搭档执相反颜色；
 *  - 吃子不进入自己的口袋，而是立刻进入“搭档”所在棋盘、搭档颜色的俘虏区；
 *  - 轮到自己时可以走棋盘棋子，也可以把俘虏区棋子空投到任意空格（兵不能落底线）；
 *  - 升变棋子被吃后仍按升变后的棋子传给搭档（不像 Crazyhouse 还原成兵）；
 *  - 任意一盘将死或困毙，整支队伍立即失利。
 */
enum class BughouseSeat(val board: Int, val white: Boolean, val team: Int) {
    A_WHITE(0, true, 0),
    A_BLACK(0, false, 1),
    B_WHITE(1, true, 1),
    B_BLACK(1, false, 0);

    /** Bughouse 搭档关系：主盘白 ↔ 搭档盘黑，主盘黑 ↔ 搭档盘白。 */
    val partner: BughouseSeat
        get() = when (this) {
            A_WHITE -> B_BLACK
            A_BLACK -> B_WHITE
            B_WHITE -> A_BLACK
            B_BLACK -> A_WHITE
        }

    val boardOpponent: BughouseSeat
        get() = when (this) {
            A_WHITE -> A_BLACK
            A_BLACK -> A_WHITE
            B_WHITE -> B_BLACK
            B_BLACK -> B_WHITE
        }

    val colorName: String get() = if (white) "白" else "黑"

    companion object {
        fun of(board: Int, white: Boolean): BughouseSeat =
            values().first { it.board == board && it.white == white }

        /** 将一组真人座位编码成逗号分隔的枚举名；空集编码为空字符串。 */
        fun encodeSeats(seats: Set<BughouseSeat>): String =
            values().filter { it in seats }.joinToString(",") { it.name }

        /** 解析 [encodeSeats] 的编码；空字符串表示全员电脑，任何非法座位名返回 null。 */
        fun decodeSeats(raw: String?): Set<BughouseSeat>? {
            if (raw == null) return null
            if (raw.isBlank()) return emptySet()
            val out = LinkedHashSet<BughouseSeat>()
            for (part in raw.split(',')) {
                val name = part.trim()
                if (name.isEmpty()) return null
                val seat = values().firstOrNull { it.name == name } ?: return null
                out.add(seat)
            }
            return out
        }
    }
}

/** 一步 Bughouse 着法：普通走子（含易位、升变）或从俘虏区空投。 */
sealed class BughouseMove {
    data class Normal(val move: ChessMove) : BughouseMove()
    data class Drop(val piece: Char, val row: Int, val col: Int) : BughouseMove() {
        val type: Char get() = piece.uppercaseChar()
    }

    val toRow: Int
        get() = when (this) {
            is Normal -> move.toRow
            is Drop -> row
        }

    val toCol: Int
        get() = when (this) {
            is Normal -> move.toCol
            is Drop -> col
        }

    fun toUci(): String = when (this) {
        is Normal -> ChessRule.moveToUci(move)
        is Drop -> "$type@${ChessRule.squareName(row, col)}"
    }
}

/** 单盘结束原因。Bughouse 中困毙（无合法着法）同样判负；DEAD_POSITION 为防御性死局判和。 */
enum class BughouseEndReason { CHECKMATE, STALEMATE_LOSS, DEAD_POSITION }

data class BughouseBoardResult(
    val winnerWhite: Boolean,
    val reason: BughouseEndReason
)

/** 吃子传子信息，供界面显示“谁吃了什么，传给谁”。 */
data class BughouseTransfer(
    val from: BughouseSeat,
    val to: BughouseSeat,
    val piece: Char,
    val fromBoard: Int,
    val toBoard: Int
)

/** 单盘 Bughouse 状态：棋盘 + 双方俘虏区。 */
class BughouseBoard(
    var state: ChessState = ChessRule.initial(),
    val whitePocket: MutableMap<Char, Int> = LinkedHashMap(),
    val blackPocket: MutableMap<Char, Int> = LinkedHashMap()
) {
    var lastMove: BughouseMove? = null

    fun pocket(white: Boolean): MutableMap<Char, Int> =
        if (white) whitePocket else blackPocket

    fun addPocket(white: Boolean, type: Char) {
        val t = type.uppercaseChar()
        val p = pocket(white)
        p[t] = (p[t] ?: 0) + 1
    }

    fun takePocket(white: Boolean, type: Char): Boolean {
        val t = type.uppercaseChar()
        val p = pocket(white)
        val n = p[t] ?: 0
        if (n <= 0) return false
        if (n == 1) p.remove(t) else p[t] = n - 1
        return true
    }

    fun clone(): BughouseBoard {
        val copy = BughouseBoard(
            state.clone(),
            LinkedHashMap(whitePocket),
            LinkedHashMap(blackPocket)
        )
        copy.lastMove = lastMove
        return copy
    }

    /**
     * 给 Fairy-Stockfish 的 crazyhouse 变体使用的 FEN：棋盘 + [白口袋][黑口袋] + 其余字段。
     *
     * 故意不写 Crazyhouse 的 `~` 升变标记：Bughouse 中升变子被吃后仍以升变后的类型传递，
     * 不写标记时引擎会按完整子力评估，反而更接近 Bughouse；合法着法仍由本规则层二次校验。
     */
    fun engineFen(): String {
        val base = ChessRule.toFen(state)
        val parts = base.split(" ")
        val placement = parts[0]
        val rest = parts.drop(1).joinToString(" ")
        return "$placement[${pocketFenString()}] $rest"
    }

    private fun pocketFenString(): String = buildString {
        for (type in PIECE_ORDER) {
            repeat(whitePocket[type] ?: 0) { append(type) }
        }
        for (type in PIECE_ORDER) {
            repeat(blackPocket[type] ?: 0) { append(type.lowercaseChar()) }
        }
    }

    companion object {
        val PIECE_ORDER = charArrayOf('Q', 'R', 'B', 'N', 'P')

        /** 解析带俘虏区的 FEN；格式错误返回 null。 */
        fun parseFen(fen: String?): BughouseBoard? {
            if (fen.isNullOrBlank()) return null
            return try {
                val lb = fen.indexOf('[')
                val rb = if (lb >= 0) fen.indexOf(']', lb) else -1
                val hasPocket = lb >= 0 && rb > lb
                // Bughouse 不保留 Crazyhouse 的升变标记；若外部/旧 FEN 带了 `~` 需剥掉，避免被当成棋子写进格子。
                val placement = (if (hasPocket) fen.substring(0, lb) else fen.substringBefore(' '))
                    .replace("~", "")
                val pocketPart = if (hasPocket) fen.substring(lb + 1, rb) else ""
                val rest = if (hasPocket) fen.substring(rb + 1).trim() else fen.substringAfter(' ', "")
                val standardFen = if (rest.isBlank()) "$placement w KQkq - 0 1" else "$placement $rest"
                val state = ChessRule.parseFen(standardFen)
                val board = BughouseBoard(state)
                for (raw in pocketPart) {
                    if (!raw.isLetter()) continue
                    val type = raw.uppercaseChar()
                    if (type !in PIECE_ORDER) continue
                    board.addPocket(raw.isUpperCase(), type)
                }
                board
            } catch (_: Exception) {
                null
            }
        }
    }
}

object BughouseRule {

    fun isWhitePiece(p: Char): Boolean = ChessRule.isWhite(p)

    /** 当前行棋方是否至少有一个合法着法（普通走棋或俘虏区空投），用于终局和 AI 快速判断。 */
    fun hasAnyLegalMove(board: BughouseBoard): Boolean {
        val s = board.state
        if (ChessRule.hasAnyLegalMove(s)) return true
        val white = s.whiteToMove
        val pocket = board.pocket(white)
        for (type in BughouseBoard.PIECE_ORDER) {
            if ((pocket[type] ?: 0) <= 0) continue
            for (r in 0..7) {
                for (c in 0..7) {
                    if (!ChessRule.isEmpty(s.board[r][c])) continue
                    if (type == 'P' && (r == 0 || r == 7)) continue
                    val copy = s.clone()
                    copy.board[r][c] = if (white) type else type.lowercaseChar()
                    if (!ChessRule.inCheck(copy, white)) return true
                }
            }
        }
        return false
    }

    /** 当前行棋方全部合法着法：普通走棋 + 俘虏区空投。 */
    fun legalMoves(board: BughouseBoard): List<BughouseMove> {
        val s = board.state
        val white = s.whiteToMove
        val result = ArrayList<BughouseMove>()
        for (m in ChessRule.allLegalMoves(s)) result.add(BughouseMove.Normal(m))
        val pocket = board.pocket(white)
        for (type in BughouseBoard.PIECE_ORDER) {
            if ((pocket[type] ?: 0) <= 0) continue
            for (r in 0..7) {
                for (c in 0..7) {
                    if (!ChessRule.isEmpty(s.board[r][c])) continue
                    // 兵不能空投到第 1 横线或第 8 横线（row 7 / row 0）。
                    if (type == 'P' && (r == 0 || r == 7)) continue
                    val copy = s.clone()
                    copy.board[r][c] = if (white) type else type.lowercaseChar()
                    if (!ChessRule.inCheck(copy, white)) {
                        result.add(BughouseMove.Drop(type, r, c))
                    }
                }
            }
        }
        return result
    }

    /**
     * 执行一步并原地修改 [board]。
     * @return 若本步吃子，返回被吃棋子的类型（大写字母，如 'N'），供对局层传给搭档；否则返回 null。
     */
    fun applyMove(board: BughouseBoard, move: BughouseMove): Char? {
        return when (move) {
            is BughouseMove.Normal -> applyNormal(board, move.move)
            is BughouseMove.Drop -> {
                applyDrop(board, move)
                null
            }
        }
    }

    private fun applyNormal(board: BughouseBoard, m: ChessMove): Char? {
        val s = board.state
        val moving = s.board[m.fromRow][m.fromCol]
        val target = s.board[m.toRow][m.toCol]
        val captured: Char? = when {
            !ChessRule.isEmpty(target) -> ChessRule.typeOf(target)
            // 吃过路兵：兵斜进到空目标格
            ChessRule.typeOf(moving) == 'P' && m.fromCol != m.toCol -> 'P'
            else -> null
        }
        ChessRule.applyMove(s, m)
        board.lastMove = BughouseMove.Normal(m)
        return captured
    }

    private fun applyDrop(board: BughouseBoard, move: BughouseMove.Drop) {
        val s = board.state
        val white = s.whiteToMove
        if (!board.takePocket(white, move.type)) return
        s.board[move.row][move.col] = if (white) move.type else move.type.lowercaseChar()
        s.epRow = -1
        s.epCol = -1
        s.halfmoveClock = 0
        if (!white) s.fullmoveNumber++
        s.whiteToMove = !s.whiteToMove
        board.lastMove = move
    }

    /**
     * 单盘结束判定：无子可走时将死；困毙在 Bughouse 中同样判负（与 Fairy bughouse 的
     * `stalemateValue = -VALUE_MATE` 一致）。注意空投也算合法着法，因此口袋里有子可以解围。
     */
    fun boardResult(board: BughouseBoard): BughouseBoardResult? {
        val s = board.state
        val white = s.whiteToMove
        val king = if (white) 'K' else 'k'
        val hasKing = s.board.any { row -> row.contains(king) }
        if (!hasKing) return BughouseBoardResult(!white, BughouseEndReason.CHECKMATE)
        if (!hasAnyLegalMove(board)) {
            val reason = if (ChessRule.inCheck(s, white)) {
                BughouseEndReason.CHECKMATE
            } else {
                BughouseEndReason.STALEMATE_LOSS
            }
            return BughouseBoardResult(!white, reason)
        }
        return null
    }

    /** 解析 Fairy 返回的普通走法或空投着法；非法格式返回 null。 */
    fun parseUciMove(uci: String?): BughouseMove? {
        val raw = uci?.trim()?.substringBefore(' ')?.lowercase() ?: return null
        if (raw.isBlank() || raw.startsWith("(")) return null
        val at = raw.indexOf('@')
        if (at > 0 && at + 2 < raw.length) {
            val type = raw[0].uppercaseChar()
            if (type !in BughouseBoard.PIECE_ORDER) return null
            val sq = raw.substring(at + 1)
            if (sq.length < 2) return null
            val c = sq[0] - 'a'
            val rank = sq[1] - '0'
            val r = 8 - rank
            if (c !in 0..7 || r !in 0..7) return null
            return BughouseMove.Drop(type, r, c)
        }
        if (raw.length < 4) return null
        val fc = raw[0] - 'a'
        val fr = 8 - (raw[1] - '0')
        val tc = raw[2] - 'a'
        val tr = 8 - (raw[3] - '0')
        if (fc !in 0..7 || fr !in 0..7 || tc !in 0..7 || tr !in 0..7) return null
        val promo = if (raw.length >= 5) raw[4].uppercaseChar() else ChessRule.EMPTY
        return BughouseMove.Normal(ChessMove(fr, fc, tr, tc, promo))
    }
}