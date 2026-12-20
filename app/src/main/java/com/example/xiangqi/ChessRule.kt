package com.example.xiangqi

import kotlin.math.abs

/**
 * 中国象棋规则核心。
 *
 * 负责：
 *  - 初始局面、棋盘深拷贝；
 *  - 各棋子走法生成（马蹩腿、象塞眼、炮打隔子、兵过河、九宫、楚河汉界）；
 *  - 将军判定（含“将帅不能对脸”）与合法性过滤（不能送将）；
 *  - 将死 / 困毙判定；
 *  - 棋盘状态 ↔ UCI FEN 字符串互转；
 *  - 走法 ↔ UCI 坐标串互转。
 *
 * 全部为纯函数，不依赖 Android，便于单元测试与复用。
 */
object ChessRule {

    /** 正交四方向：上、下、左、右。 */
    private val ORTHO = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))

    /** 斜向四方向。 */
    private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))

    /** 马的 8 个落点相对位移。 */
    private val HORSE_STEPS = arrayOf(
        intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(2, -1), intArrayOf(2, 1),
        intArrayOf(-1, -2), intArrayOf(1, -2), intArrayOf(-1, 2), intArrayOf(1, 2)
    )

    /** 创建一个空棋盘。 */
    fun emptyBoard(): Array<CharArray> = Array(BOARD_ROWS) { CharArray(BOARD_COLS) { Piece.EMPTY } }

    /** 标准开局棋盘。 */
    fun initialBoard(): Array<CharArray> {
        val b = emptyBoard()
        // 底线（黑 row0 / 红 row9）：車馬象士將士象馬車
        val back = charArrayOf('r', 'n', 'b', 'a', 'k', 'a', 'b', 'n', 'r')
        for (c in 0 until BOARD_COLS) {
            b[0][c] = back[c]
            b[9][c] = back[c].uppercaseChar()
        }
        // 炮：黑 row2，红 row7
        b[2][1] = 'c'; b[2][7] = 'c'
        b[7][1] = 'C'; b[7][7] = 'C'
        // 兵/卒：黑 row3，红 row6
        for (c in intArrayOf(0, 2, 4, 6, 8)) {
            b[3][c] = 'p'
            b[6][c] = 'P'
        }
        return b
    }

    /** 深拷贝棋盘。 */
    fun cloneBoard(b: Array<CharArray>): Array<CharArray> = Array(BOARD_ROWS) { r -> b[r].clone() }

    /** 坐标是否在棋盘内。 */
    fun inBoard(r: Int, c: Int): Boolean = r in 0 until BOARD_ROWS && c in 0 until BOARD_COLS

    /** 是否在指定方的九宫内。 */
    private fun inPalace(r: Int, c: Int, side: Side): Boolean {
        if (c < 3 || c > 5) return false
        return if (side == Side.RED) r in 7..9 else r in 0..2
    }

    /** 红方是否已过河（位于上半区 row<=4）。 */
    private fun redCrossed(r: Int): Boolean = r <= 4

    /** 黑方是否已过河（位于下半区 row>=5）。 */
    private fun blackCrossed(r: Int): Boolean = r >= 5

    /**
     * 生成 (r,c) 处棋子的“伪合法”走法（仅考虑棋子本身走法与吃子规则，
     * 不检查走完后是否被将军）。
     */
    fun pseudoLegalMoves(b: Array<CharArray>, r: Int, c: Int): List<Move> {
        val piece = b[r][c]
        if (Piece.isEmpty(piece)) return emptyList()
        val side = Piece.sideOf(piece)!!
        val type = Piece.typeOf(piece)
        val moves = ArrayList<Move>()

        /** 目标格可落子（空位或敌子）。 */
        fun canLand(tr: Int, tc: Int): Boolean =
            inBoard(tr, tc) && (Piece.isEmpty(b[tr][tc]) || !Piece.belongsTo(b[tr][tc], side))

        when (type) {
            Piece.R_KING -> {
                // 帅/将：九宫内直线一步（帅将照面属于禁着/被将，不是可以飞过去吃子的走法）
                for (d in ORTHO) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (inPalace(nr, nc, side) && canLand(nr, nc)) moves.add(Move(r, c, nr, nc))
                }
            }
            Piece.R_ADVISOR -> {
                // 仕/士：九宫内斜一步
                for (d in DIAG) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (inPalace(nr, nc, side) && canLand(nr, nc)) moves.add(Move(r, c, nr, nc))
                }
            }
            Piece.R_ELEPHANT -> {
                // 相/象：斜走两步（田字），塞象眼，不能过河
                for (d in DIAG) {
                    val nr = r + d[0] * 2; val nc = c + d[1] * 2
                    val eyeR = r + d[0]; val eyeC = c + d[1]
                    if (!inBoard(nr, nc)) continue
                    // 象眼被堵
                    if (!Piece.isEmpty(b[eyeR][eyeC])) continue
                    // 不能过河
                    val crossed = if (side == Side.RED) nr <= 4 else nr >= 5
                    if (crossed) continue
                    if (canLand(nr, nc)) moves.add(Move(r, c, nr, nc))
                }
            }
            Piece.R_HORSE -> {
                // 马：走日字，蹩马腿
                for (d in HORSE_STEPS) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (!inBoard(nr, nc)) continue
                    // 腿：优先沿位移较大的轴方向取相邻格
                    val legR = if (abs(d[0]) == 2) r + d[0] / 2 else r
                    val legC = if (abs(d[1]) == 2) c + d[1] / 2 else c
                    if (!Piece.isEmpty(b[legR][legC])) continue // 蹿马腿
                    if (canLand(nr, nc)) moves.add(Move(r, c, nr, nc))
                }
            }
            Piece.R_CHARIOT -> {
                // 车：直线任意距离，遇子阻挡
                for (d in ORTHO) {
                    var nr = r + d[0]; var nc = c + d[1]
                    while (inBoard(nr, nc)) {
                        if (Piece.isEmpty(b[nr][nc])) {
                            moves.add(Move(r, c, nr, nc))
                        } else {
                            if (!Piece.belongsTo(b[nr][nc], side)) moves.add(Move(r, c, nr, nc))
                            break
                        }
                        nr += d[0]; nc += d[1]
                    }
                }
            }
            Piece.R_CANNON -> {
                // 炮：直线移动需通路；吃子需恰好一个炮架
                for (d in ORTHO) {
                    var nr = r + d[0]; var nc = c + d[1]
                    var screenFound = false
                    while (inBoard(nr, nc)) {
                        val p = b[nr][nc]
                        if (Piece.isEmpty(p)) {
                            if (!screenFound) moves.add(Move(r, c, nr, nc)) // 无架时可平移
                        } else {
                            if (!screenFound) {
                                screenFound = true // 第一个子成为炮架
                            } else {
                                // 炮架之后的第一个子：是敌子则可吃，之后停止
                                if (!Piece.belongsTo(p, side)) moves.add(Move(r, c, nr, nc))
                                break
                            }
                        }
                        nr += d[0]; nc += d[1]
                    }
                }
            }
            Piece.R_PAWN -> {
                // 兵/卒：过河前只能前进，过河后可横移，永不后退
                val forward = if (side == Side.RED) -1 else 1
                val fr = r + forward
                if (canLand(fr, c)) moves.add(Move(r, c, fr, c))
                val crossed = if (side == Side.RED) redCrossed(r) else blackCrossed(r)
                if (crossed) {
                    if (canLand(r, c - 1)) moves.add(Move(r, c, r, c - 1))
                    if (canLand(r, c + 1)) moves.add(Move(r, c, r, c + 1))
                }
            }
        }
        return moves
    }

    /**
     * 生成 (r,c) 处棋子的合法走法：在伪合法基础上过滤掉“走完后自己被将军”的着法
     * （含送将与将帅对脸）。
     */
    fun legalMoves(b: Array<CharArray>, r: Int, c: Int): List<Move> {
        val piece = b[r][c]
        val side = Piece.sideOf(piece) ?: return emptyList()
        val result = ArrayList<Move>()
        for (m in pseudoLegalMoves(b, r, c)) {
            val copy = cloneBoard(b)
            applyMove(copy, m)
            if (!isInCheck(copy, side)) result.add(m)
        }
        return result
    }

    /** 某方全部合法走法。 */
    fun allLegalMoves(b: Array<CharArray>, side: Side): List<Move> {
        val list = ArrayList<Move>()
        for (r in 0 until BOARD_ROWS) for (c in 0 until BOARD_COLS) {
            if (Piece.belongsTo(b[r][c], side)) list.addAll(legalMoves(b, r, c))
        }
        return list
    }

    /** 某方是否有任意合法走法。 */
    fun hasLegalMove(b: Array<CharArray>, side: Side): Boolean {
        for (r in 0 until BOARD_ROWS) for (c in 0 until BOARD_COLS) {
            if (Piece.belongsTo(b[r][c], side) && legalMoves(b, r, c).isNotEmpty()) return true
        }
        return false
    }

    /** 在棋盘上执行走法（原地修改），返回被吃的棋子（空位返回 EMPTY）。 */
    fun applyMove(b: Array<CharArray>, m: Move): Char {
        val captured = b[m.toRow][m.toCol]
        b[m.toRow][m.toCol] = b[m.fromRow][m.fromCol]
        b[m.fromRow][m.fromCol] = Piece.EMPTY
        return captured
    }

    /** 找到某方的王（帅/将）坐标。 */
    fun findKing(b: Array<CharArray>, side: Side): IntArray? {
        val king = if (side == Side.RED) Piece.R_KING else Piece.B_KING
        for (r in 0 until BOARD_ROWS) for (c in 0 until BOARD_COLS) if (b[r][c] == king) return intArrayOf(r, c)
        return null
    }

    /** 判断 [side] 当前是否被将军。 */
    fun isInCheck(b: Array<CharArray>, side: Side): Boolean {
        val king = findKing(b, side) ?: return false
        return isAttacked(b, king[0], king[1], side.opposite())
    }

    /**
     * 判断格 (tr,tc) 是否被 [bySide] 攻击。综合：车/炮/将帅对脸（射线）、马、兵。
     * 仕/相永远无法攻击到对方王区，故省略。
     */
    fun isAttacked(b: Array<CharArray>, tr: Int, tc: Int, bySide: Side): Boolean {
        // 1) 正交射线：车、炮（隔一个炮架）、以及将帅对脸（同列无遮挡的敌将）
        for (d in ORTHO) {
            var nr = tr + d[0]; var nc = tc + d[1]
            var screen = false
            while (inBoard(nr, nc)) {
                val p = b[nr][nc]
                if (!Piece.isEmpty(p)) {
                    if (!screen) {
                        if (Piece.belongsTo(p, bySide)) {
                            val t = Piece.typeOf(p)
                            if (t == Piece.R_CHARIOT) return true
                            // 将帅对脸：仅竖向（同列）成立
                            if (t == Piece.R_KING && d[1] == 0) return true
                        }
                        screen = true
                    } else {
                        if (Piece.belongsTo(p, bySide) && Piece.typeOf(p) == Piece.R_CANNON) return true
                        break
                    }
                }
                nr += d[0]; nc += d[1]
            }
        }
        // 2) 马：从目标反推 8 个可能的马位，并检查蹩腿
        for (d in HORSE_STEPS) {
            val or = tr + d[0]; val oc = tc + d[1]
            if (!inBoard(or, oc)) continue
            val p = b[or][oc]
            if (Piece.belongsTo(p, bySide) && Piece.typeOf(p) == Piece.R_HORSE) {
                // 马在 (or,oc) 攻击 (tr,tc)：腿为马朝目标方向的第一步
                val dRow = tr - or; val dCol = tc - oc
                val legR = if (abs(dRow) == 2) or + dRow / 2 else or
                val legC = if (abs(dCol) == 2) oc + dCol / 2 else oc
                if (Piece.isEmpty(b[legR][legC])) return true
            }
        }
        // 3) 兵/卒：敌兵的前进一步或过河后的横一步
        if (bySide == Side.RED) {
            // 红兵向上攻击：位于目标下方 (tr+1) 的红兵
            if (inBoard(tr + 1, tc) && b[tr + 1][tc] == Piece.R_PAWN) return true
            // 过河红兵横移：与目标同行、左右相邻、且已过河(tr<=4)
            if (redCrossed(tr)) {
                if (inBoard(tr, tc - 1) && b[tr][tc - 1] == Piece.R_PAWN) return true
                if (inBoard(tr, tc + 1) && b[tr][tc + 1] == Piece.R_PAWN) return true
            }
        } else {
            if (inBoard(tr - 1, tc) && b[tr - 1][tc] == Piece.B_PAWN) return true
            if (blackCrossed(tr)) {
                if (inBoard(tr, tc - 1) && b[tr][tc - 1] == Piece.B_PAWN) return true
                if (inBoard(tr, tc + 1) && b[tr][tc + 1] == Piece.B_PAWN) return true
            }
        }
        return false
    }

    /** 将帅是否对脸（同列且中间无子）。用于局面校验。 */
    fun kingsFacing(b: Array<CharArray>): Boolean {
        val rk = findKing(b, Side.RED) ?: return false
        val bk = findKing(b, Side.BLACK) ?: return false
        if (rk[1] != bk[1]) return false
        val top = minOf(rk[0], bk[0]); val bottom = maxOf(rk[0], bk[0])
        for (r in top + 1 until bottom) if (!Piece.isEmpty(b[r][rk[1]])) return false
        return true
    }

    // ---------------------------------------------------------------------
    // FEN / UCI 转换
    // ---------------------------------------------------------------------

    /** 棋盘 → FEN 字符串（含轮到哪方）。 */
    fun toFen(b: Array<CharArray>, side: Side): String {
        val sb = StringBuilder()
        for (r in 0 until BOARD_ROWS) {
            var empty = 0
            for (c in 0 until BOARD_COLS) {
                val p = b[r][c]
                if (Piece.isEmpty(p)) {
                    empty++
                } else {
                    if (empty > 0) { sb.append(empty); empty = 0 }
                    sb.append(p)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < BOARD_ROWS - 1) sb.append('/')
        }
        sb.append(' ').append(side.fenChar())
        return sb.toString()
    }

    /** FEN 字符串 → 棋盘 + 轮走方。 */
    fun parseFen(fen: String): Pair<Array<CharArray>, Side> {
        val tokens = fen.trim().split(Regex("\\s+"))
        val placement = tokens.getOrElse(0) { "" }
        val sideChar = tokens.getOrNull(1)?.firstOrNull() ?: 'w'
        val b = emptyBoard()
        val rows = placement.split('/')
        for (ri in rows.indices) {
            if (ri >= BOARD_ROWS) break
            var c = 0
            for (ch in rows[ri]) {
                if (ch.isDigit()) {
                    c += ch - '0'
                } else {
                    if (c in 0 until BOARD_COLS) b[ri][c] = ch
                    c++
                }
            }
        }
        return b to Side.fromFenChar(sideChar)
    }

    /** 内部走法 → UCI 串（如 "h2e2"）。 */
    fun moveToUci(m: Move): String {
        val ff = 'a' + m.fromCol
        val fr = 9 - m.fromRow
        val tf = 'a' + m.toCol
        val tr = 9 - m.toRow
        return "$ff$fr$tf$tr"
    }

    /** UCI 串 → 内部走法；非法返回 null。 */
    fun uciToMove(uci: String): Move? {
        if (uci.length < 4) return null
        val fc = uci[0] - 'a'
        val fr = 9 - (uci[1] - '0')
        val tc = uci[2] - 'a'
        val tr = 9 - (uci[3] - '0')
        if (!inBoard(fr, fc) || !inBoard(tr, tc)) return null
        return Move(fr, fc, tr, tc)
    }

    /**
     * 生成人类可读的走棋文本（用于“查看棋谱”）。
     * 形如：红 車 h0i0（吃 卒）。
     */
    fun moveToText(b: Array<CharArray>, m: Move): String {
        val piece = b[m.fromRow][m.fromCol]
        val sideName = if (Piece.isRed(piece)) "红" else "黑"
        val captured = b[m.toRow][m.toCol]
        val capText = if (Piece.isEmpty(captured)) "" else " 吃${Piece.displayChar(captured)}"
        return "$sideName ${Piece.displayChar(piece)} ${moveToUci(m)}$capText"
    }
}
