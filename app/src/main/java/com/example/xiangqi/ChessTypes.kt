package com.example.xiangqi

/**
 * 中国象棋基础类型与常量定义。
 *
 * 棋盘坐标系约定（内部逻辑坐标，与显示方向无关）：
 *  - 使用 ROWS=10 行、COLS=9 列的二维数组 board[row][col]。
 *  - row = 0 表示棋盘最上方（黑方底线），row = 9 表示最下方（红方底线）。
 *  - col = 0 表示最左侧，col = 8 表示最右侧。
 * 该约定与 UCI/FEN 的换算关系：
 *  - UCI rank（0~9，0 在底部红方） = 9 - row
 *  - UCI file（字母 a~i，0~8）      = col
 *
 * 棋子用 Char 表示：大写为红方、小写为黑方，'\u0000' 表示空位。
 * 字母含义沿用国际象棋风格：K帅/将 A仕/士 B相/象 N马 R车 C炮 P兵/卒。
 */

/** 棋盘行数（10）。 */
const val BOARD_ROWS = 10

/** 棋盘列数（9）。 */
const val BOARD_COLS = 9

/** 对局双方。 */
enum class Side {
    RED, BLACK;

    /** 返回对手一方。 */
    fun opposite(): Side = if (this == RED) BLACK else RED

    /** FEN 中轮到走棋的标记字符：红=w，黑=b。 */
    fun fenChar(): Char = if (this == RED) 'w' else 'b'

    companion object {
        /** 由 FEN 字符解析出阵营。 */
        fun fromFenChar(c: Char): Side = if (c == 'b') BLACK else RED
    }
}

/**
 * 一步走法：从 (fromRow,fromCol) 走到 (toRow,toCol)，使用内部逻辑坐标。
 */
data class Move(
    val fromRow: Int,
    val fromCol: Int,
    val toRow: Int,
    val toCol: Int
)

/** 对局结果。 */
sealed class GameResult {
    /** 对局仍在进行。 */
    object Playing : GameResult()

    /** 某一方的王被将死（[winner] 获胜）。 */
    data class Checkmate(val winner: Side) : GameResult()

    /** 困毙：轮走方无合法着法但未被将军，按象棋规则判负（[winner] 获胜）。 */
    data class Stalemate(val winner: Side) : GameResult()

    /** 和棋（60 回合自然限着或双方均无违规的重复局面）。 */
    object Draw : GameResult()

    /** 循环违规判负：[kind] 为“长将”或“长捉”，[winner] 为对方。 */
    data class PerpetualViolation(val winner: Side, val kind: String) : GameResult()
}

/**
 * 棋子字符常量与判定工具。集中管理棋子表示，避免各处硬编码。
 */
object Piece {
    /** 空位字符。 */
    const val EMPTY: Char = '\u0000'

    // 红方（大写）
    const val R_KING = 'K'
    const val R_ADVISOR = 'A'
    const val R_ELEPHANT = 'B'
    const val R_HORSE = 'N'
    const val R_CHARIOT = 'R'
    const val R_CANNON = 'C'
    const val R_PAWN = 'P'

    // 黑方（小写）
    const val B_KING = 'k'
    const val B_ADVISOR = 'a'
    const val B_ELEPHANT = 'b'
    const val B_HORSE = 'n'
    const val B_CHARIOT = 'r'
    const val B_CANNON = 'c'
    const val B_PAWN = 'p'

    /** 是否为空位。 */
    fun isEmpty(p: Char): Boolean = p == EMPTY

    /** 是否红方棋子（大写字母）。 */
    fun isRed(p: Char): Boolean = p != EMPTY && p.isUpperCase()

    /** 是否黑方棋子（小写字母）。 */
    fun isBlack(p: Char): Boolean = p != EMPTY && p.isLowerCase()

    /** 棋子所属阵营；空位返回 null。 */
    fun sideOf(p: Char): Side? = when {
        isEmpty(p) -> null
        isRed(p) -> Side.RED
        else -> Side.BLACK
    }

    /** 棋子种类（统一转大写）：K/A/B/N/R/C/P。 */
    fun typeOf(p: Char): Char = p.uppercaseChar()

    /** 该棋子是否属于指定阵营。 */
    fun belongsTo(p: Char, side: Side): Boolean = when (side) {
        Side.RED -> isRed(p)
        Side.BLACK -> isBlack(p)
    }

    /**
     * 棋子在棋盘上显示的中文汉字。
     * 参照界面截图：红方 帥仕相馬車炮兵，黑方 將士象馬車炮卒。
     * 马/车/炮 双方同字，仅靠颜色区分。
     */
    fun displayChar(p: Char): String = when (p) {
        R_KING -> "帥"; B_KING -> "將"
        R_ADVISOR -> "仕"; B_ADVISOR -> "士"
        R_ELEPHANT -> "相"; B_ELEPHANT -> "象"
        R_HORSE -> "馬"; B_HORSE -> "馬"
        R_CHARIOT -> "車"; B_CHARIOT -> "車"
        R_CANNON -> "炮"; B_CANNON -> "炮"
        R_PAWN -> "兵"; B_PAWN -> "卒"
        else -> ""
    }
}
