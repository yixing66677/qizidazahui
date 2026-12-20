package com.example.xiangqi.games.variant

/**
 * Shatar（蒙古象棋）终局判定辅助。
 * 引擎在无合法着法时的分值：普通将死为 mate，Niol 特殊和棋与困毙为 cp 0；
 * 若任一方棋盘上只剩王（king），则为 Robado 和棋。
 */
object ShatarEndRules {

    /** FEN 棋盘部分任一方棋子总数（含王）为 1 时，即一方只剩单王（Robado）。 */
    fun isLoneKingPosition(fen: String): Boolean {
        val board = fen.substringBefore(' ').substringBefore('[')
        var white = 0
        var black = 0
        for (ch in board) {
            when (ch) {
                in 'A'..'Z' -> white++
                in 'a'..'z' -> black++
            }
        }
        return white == 1 || black == 1
    }

    /**
     * @param sideToMove 当前轮到的一方（被将死/无着可走的一方）
     * @param score 引擎终局分值字符串，如 "mate 0"、"cp 0"
     * @param checkers 引擎 Checkers 输出（当前被将军的棋子格，空串表示未被将军）
     */
    fun describe(fen: String, sideToMove: Char, score: String?, checkers: String?): String {
        if (isLoneKingPosition(fen)) return "和棋：罗巴多（Robado，一方只剩单王）"
        val sc = score.orEmpty()
        if (sc.startsWith("mate")) {
            val winner = if (sideToMove == 'w') "后手" else "先手"
            return "将死！${winner}胜"
        }
        if (sc.startsWith("cp 0")) {
            return if (!checkers.isNullOrBlank()) "和棋：恩利奥尔（Niol，蒙古象棋特殊将死判和）"
            else "和棋：困毙（无合法着法）"
        }
        return "无合法着法，对局结束"
    }
}