package com.example.xiangqi.games.chess

/**
 * 国际象棋规则核心（纯 Kotlin，不依赖 Android，便于主机单元测试）。
 *
 * 坐标约定：board[row][col]，row/col 均 0..7。
 *  - row 0 = 第 8 横线（黑方底线），row 7 = 第 1 横线（白方底线），与 FEN 书写顺序一致。
 *  - col 0 = a 列 … col 7 = h 列。
 *  - UCI：file = 'a'+col；rank = 8 - row。如 e2 = (row 6, col 4)。
 *
 * 棋子用 Char：白大写 K Q R B N P，黑小写 k q r b n p，'\u0000' 空位。
 * 支持：王车易位、吃过路兵、兵升变、将军/将死/逼和(和棋)、FEN 读写、UCI 走法读写。
 */

/** 一步走法；promo 为升变目标子（大写，0 表示不升变）。 */
data class ChessMove(
    val fromRow: Int,
    val fromCol: Int,
    val toRow: Int,
    val toCol: Int,
    val promo: Char = ' '
)

/** 对局结果。国际象棋中逼和(stalemate)为和棋。 */
sealed class ChessResult {
    object Playing : ChessResult()
    /** 将死，[whiteWins] 为获胜方。 */
    data class Checkmate(val whiteWins: Boolean) : ChessResult()
    /** 逼和 = 和棋。 */
    object Stalemate : ChessResult()
    /** 五十步规则（双方各走 50 回合即 100 个半回合无兵移动、无吃子）和棋。 */
    object FiftyMove : ChessResult()
    /** 同一局面第三次出现，三次重复和棋。 */
    object ThreefoldRepetition : ChessResult()
    /** 子力不足，任何一方都无法将死对方（如王对王、王象对王、同色格象）。 */
    object InsufficientMaterial : ChessResult()
}

/**
 * 一局国际象棋的可变状态。
 * @param board 8x8 棋盘
 * @param whiteToMove 是否白方走
 * @param castlingRights 用字符集合表示剩余权利：K Q(白) k q(黑)
 * @param epRow/epCol 吃过路兵目标格；-1 表示无
 */
class ChessState(
    var board: Array<CharArray>,
    var whiteToMove: Boolean,
    var castlingRights: MutableSet<Char>,
    var epRow: Int,
    var epCol: Int,
    /** 距上次吃子或兵移动的半回合数（FEN 第 5 字段），满 100 判五十步和棋。 */
    var halfmoveClock: Int = 0,
    /** 回合数（FEN 第 6 字段），黑方走完后 +1。 */
    var fullmoveNumber: Int = 1
) {
    fun clone(): ChessState = ChessState(
        Array(8) { r -> board[r].clone() },
        whiteToMove,
        HashSet(castlingRights),
        epRow, epCol, halfmoveClock, fullmoveNumber
    )
}

object ChessRule {

    const val EMPTY: Char = ' '
    private val ORTHO = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
    private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
    private val KING_STEPS = ORTHO + DIAG
    private val KNIGHT_STEPS = arrayOf(
        intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(2, -1), intArrayOf(2, 1),
        intArrayOf(-1, -2), intArrayOf(1, -2), intArrayOf(-1, 2), intArrayOf(1, 2)
    )

    fun isWhite(p: Char): Boolean = p != EMPTY && p.isUpperCase()
    fun isBlack(p: Char): Boolean = p != EMPTY && p.isLowerCase()
    fun isEmpty(p: Char): Boolean = p == EMPTY
    fun typeOf(p: Char): Char = p.uppercaseChar()
    fun colorOf(p: Char): Boolean? = when {
        isEmpty(p) -> null
        else -> isWhite(p)
    }

    /** 标准开局状态。 */
    fun initial(): ChessState {
        val d = parseFenImpl(START_FEN)
        return ChessState(d.board, d.white, d.castle, d.epR, d.epC, d.halfmove, d.fullmove)
    }

    const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    /** 空棋盘。 */
    fun emptyBoard(): Array<CharArray> = Array(8) { CharArray(8) { EMPTY } }

    private fun inBoard(r: Int, c: Int) = r in 0..7 && c in 0..7

    // ---------------- FEN ----------------

    fun toFen(s: ChessState): String {
        val sb = StringBuilder()
        for (r in 0 until 8) {
            var empty = 0
            for (c in 0 until 8) {
                val p = s.board[r][c]
                if (isEmpty(p)) empty++
                else {
                    if (empty > 0) { sb.append(empty); empty = 0 }
                    sb.append(p)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < 7) sb.append('/')
        }
        sb.append(if (s.whiteToMove) " w " else " b ")
        val castle = StringBuilder()
        if ('K' in s.castlingRights) castle.append('K')
        if ('Q' in s.castlingRights) castle.append('Q')
        if ('k' in s.castlingRights) castle.append('k')
        if ('q' in s.castlingRights) castle.append('q')
        sb.append(if (castle.isEmpty()) "-" else castle.toString())
        sb.append(' ')
        sb.append(if (s.epRow >= 0) squareName(s.epRow, s.epCol) else "-")
        sb.append(' ').append(s.halfmoveClock).append(' ').append(s.fullmoveNumber)
        return sb.toString()
    }

    fun parseFen(fen: String): ChessState {
        val d = parseFenImpl(fen)
        return ChessState(d.board, d.white, d.castle, d.epR, d.epC, d.halfmove, d.fullmove)
    }

    /** 局面重复判定用的键：棋盘 + 行棋方 + 易位权 + 仅当存在合法吃过路兵时的过路兵目标格。 */
    fun positionKey(s: ChessState): String {
        val sb = StringBuilder()
        for (r in 0 until 8) {
            for (c in 0 until 8) sb.append(s.board[r][c])
        }
        sb.append(if (s.whiteToMove) "|w|" else "|b|")
        if ('K' in s.castlingRights) sb.append('K')
        if ('Q' in s.castlingRights) sb.append('Q')
        if ('k' in s.castlingRights) sb.append('k')
        if ('q' in s.castlingRights) sb.append('q')
        sb.append('|')
        if (epCapturePossible(s)) sb.append(squareName(s.epRow, s.epCol)) else sb.append('-')
        return sb.toString()
    }

    private fun epCapturePossible(s: ChessState): Boolean {
        if (s.epRow !in 0..7 || s.epCol !in 0..7) return false
        val white = s.whiteToMove
        if (!isEmpty(s.board[s.epRow][s.epCol])) return false
        val pawnRow = if (white) s.epRow + 1 else s.epRow - 1
        if (!inBoard(pawnRow, s.epCol)) return false
        val capRow = if (white) s.epRow - 1 else s.epRow + 1
        if (!inBoard(capRow, s.epCol)) return false
        val enemyPawn = if (white) 'p' else 'P'
        if (s.board[capRow][s.epCol] != enemyPawn) return false
        val pawn = if (white) 'P' else 'p'
        for (dc in intArrayOf(-1, 1)) {
            val pc = s.epCol + dc
            if (inBoard(pawnRow, pc) && s.board[pawnRow][pc] == pawn) {
                // FIDE 三次重复：只有“合法”的吃过路兵才算局面差异。
                // 若该兵被钉住，吃过路兵会让己方王暴露在将军下，此时过路兵目标格不应写入重复键。
                val after = s.clone()
                after.board[pawnRow][pc] = EMPTY
                after.board[capRow][s.epCol] = EMPTY
                after.board[s.epRow][s.epCol] = pawn
                if (!inCheck(after, white)) return true
            }
        }
        return false
    }

    // Kotlin 无原生多返回值，用内部类承载 FEN 解析结果
    private class FenData(val board: Array<CharArray>, val white: Boolean,
                          val castle: MutableSet<Char>, val epR: Int, val epC: Int,
                          val halfmove: Int = 0, val fullmove: Int = 1)

    private fun parseFenImpl(fen: String): FenData {
        val tokens = fen.trim().split(Regex("\\s+"))
        val board = Array(8) { CharArray(8) { EMPTY } }
        val rows = tokens[0].split('/')
        for (ri in rows.indices) {
            if (ri > 7) break
            var c = 0
            for (ch in rows[ri]) {
                if (ch.isDigit()) c += ch - '0'
                else { if (c in 0..7) board[ri][c] = ch; c++ }
            }
        }
        val white = tokens.getOrNull(1) != "b"
        val castle = HashSet<Char>()
        (tokens.getOrNull(2) ?: "-").forEach { if (it in charArrayOf('K', 'Q', 'k', 'q')) castle.add(it) }
        var epR = -1; var epC = -1
        val ep = tokens.getOrNull(3) ?: "-"
        if (ep.length == 2 && ep != "-") {
            val c = ep[0] - 'a'; val r = 8 - (ep[1] - '0')
            if (c in 0..7 && r in 0..7) { epC = c; epR = r }
        }
        val halfmove = tokens.getOrNull(4)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val fullmove = tokens.getOrNull(5)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return FenData(board, white, castle, epR, epC, halfmove, fullmove)
    }

    // ---------------- 坐标 <-> UCI ----------------

    fun squareName(r: Int, c: Int): String = "${('a' + c)}${8 - r}"

    fun moveToUci(m: ChessMove): String {
        var s = "${squareName(m.fromRow, m.fromCol)}${squareName(m.toRow, m.toCol)}"
        if (m.promo != EMPTY && m.promo != ' ') s += m.promo.lowercaseChar()
        return s
    }

    fun uciToMove(uci: String): ChessMove {
        val fc = uci[0] - 'a'; val fr = 8 - (uci[1] - '0')
        val tc = uci[2] - 'a'; val tr = 8 - (uci[3] - '0')
        val promo = if (uci.length >= 5) uci[4].uppercaseChar() else EMPTY
        return ChessMove(fr, fc, tr, tc, promo)
    }

    // ---------------- 攻击判定 ----------------

    /** (r,c) 是否被 [byWhite] 方攻击（不含“王作为攻击子”的易位场景外均可用）。 */
    fun isAttacked(s: ChessState, r: Int, c: Int, byWhite: Boolean): Boolean {
        // 兵：白兵攻击其上方斜格，故攻击 (r,c) 的白兵在 (r+1, c±1)
        val pawnRow = if (byWhite) r + 1 else r - 1
        for (dc in intArrayOf(-1, 1)) {
            if (inBoard(pawnRow, c + dc)) {
                val p = s.board[pawnRow][c + dc]
                if (p != EMPTY && typeOf(p) == 'P' && isWhite(p) == byWhite) return true
            }
        }
        // 马
        for (d in KNIGHT_STEPS) {
            val nr = r + d[0]; val nc = c + d[1]
            if (inBoard(nr, nc)) {
                val p = s.board[nr][nc]
                if (p != EMPTY && typeOf(p) == 'N' && isWhite(p) == byWhite) return true
            }
        }
        // 王
        for (d in KING_STEPS) {
            val nr = r + d[0]; val nc = c + d[1]
            if (inBoard(nr, nc)) {
                val p = s.board[nr][nc]
                if (p != EMPTY && typeOf(p) == 'K' && isWhite(p) == byWhite) return true
            }
        }
        // 直线：车/后
        for (d in ORTHO) {
            var nr = r + d[0]; var nc = c + d[1]
            while (inBoard(nr, nc)) {
                val p = s.board[nr][nc]
                if (p != EMPTY) {
                    if (isWhite(p) == byWhite && (typeOf(p) == 'R' || typeOf(p) == 'Q')) return true
                    break
                }
                nr += d[0]; nc += d[1]
            }
        }
        // 斜线：象/后
        for (d in DIAG) {
            var nr = r + d[0]; var nc = c + d[1]
            while (inBoard(nr, nc)) {
                val p = s.board[nr][nc]
                if (p != EMPTY) {
                    if (isWhite(p) == byWhite && (typeOf(p) == 'B' || typeOf(p) == 'Q')) return true
                    break
                }
                nr += d[0]; nc += d[1]
            }
        }
        return false
    }

    private fun findKing(s: ChessState, white: Boolean): IntArray {
        val king = if (white) 'K' else 'k'
        for (r in 0..7) for (c in 0..7) if (s.board[r][c] == king) return intArrayOf(r, c)
        return intArrayOf(-1, -1)
    }

    fun inCheck(s: ChessState, white: Boolean): Boolean {
        val k = findKing(s, white)
        if (k[0] < 0) return false
        return isAttacked(s, k[0], k[1], !white)
    }

    // ---------------- 走法生成 ----------------

    /** 某格棋子的伪合法走法（不含“走完后被将”过滤，但含易位/吃过路兵/升变）。 */
    fun pseudoMoves(s: ChessState, r: Int, c: Int): List<ChessMove> {
        val p = s.board[r][c]
        if (isEmpty(p)) return emptyList()
        val white = isWhite(p)
        val moves = ArrayList<ChessMove>()

        fun landable(tr: Int, tc: Int): Boolean =
            inBoard(tr, tc) && (isEmpty(s.board[tr][tc]) || isWhite(s.board[tr][tc]) != white)

        when (typeOf(p)) {
            'P' -> {
                val dir = if (white) -1 else 1
                val startRow = if (white) 6 else 1
                val promoRow = if (white) 0 else 7
                // 前进一格
                val fr = r + dir
                if (inBoard(fr, c) && isEmpty(s.board[fr][c])) {
                    addPawn(moves, r, c, fr, c, promoRow)
                    // 前进两格
                    val fr2 = r + dir * 2
                    if (r == startRow && isEmpty(s.board[fr2][c])) moves.add(ChessMove(r, c, fr2, c))
                }
                // 斜吃 / 吃过路兵
                for (dc in intArrayOf(-1, 1)) {
                    val tc = c + dc
                    if (!inBoard(fr, tc)) continue
                    val target = s.board[fr][tc]
                    val epPawn = if (white) 'p' else 'P'
                    if (!isEmpty(target) && isWhite(target) != white) addPawn(moves, r, c, fr, tc, promoRow)
                    else if (isEmpty(target) && fr == s.epRow && tc == s.epCol && s.board[r][tc] == epPawn)
                        moves.add(ChessMove(r, c, fr, tc))
                }
            }
            'N' -> for (d in KNIGHT_STEPS) {
                val nr = r + d[0]; val nc = c + d[1]
                if (landable(nr, nc)) moves.add(ChessMove(r, c, nr, nc))
            }
            'K' -> {
                for (d in KING_STEPS) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (landable(nr, nc)) moves.add(ChessMove(r, c, nr, nc))
                }
                addCastling(s, r, c, white, moves)
            }
            'B', 'R', 'Q' -> {
                val dirs = when (typeOf(p)) {
                    'B' -> DIAG
                    'R' -> ORTHO
                    else -> KING_STEPS
                }
                for (d in dirs) {
                    var nr = r + d[0]; var nc = c + d[1]
                    while (inBoard(nr, nc)) {
                        val t = s.board[nr][nc]
                        if (isEmpty(t)) moves.add(ChessMove(r, c, nr, nc))
                        else {
                            if (isWhite(t) != white) moves.add(ChessMove(r, c, nr, nc))
                            break
                        }
                        nr += d[0]; nc += d[1]
                    }
                }
            }
        }
        return moves
    }

    private fun addPawn(list: MutableList<ChessMove>, fr: Int, fc: Int, tr: Int, tc: Int, promoRow: Int) {
        if (tr == promoRow) {
            for (q in charArrayOf('Q', 'R', 'B', 'N')) list.add(ChessMove(fr, fc, tr, tc, q))
        } else list.add(ChessMove(fr, fc, tr, tc))
    }

    private fun addCastling(s: ChessState, r: Int, c: Int, white: Boolean, moves: MutableList<ChessMove>) {
        if (inCheck(s, white)) return
        val row = if (white) 7 else 0
        if (r != row || c != 4) return
        val kingSide = if (white) 'K' else 'k'
        val queenSide = if (white) 'Q' else 'q'
        val enemy = !white
        // 短易位：f,g 空，f/g 不被攻击，e-h 车在位
        if (kingSide in s.castlingRights &&
            isEmpty(s.board[row][5]) && isEmpty(s.board[row][6]) &&
            s.board[row][7] == (if (white) 'R' else 'r') &&
            !isAttacked(s, row, 5, enemy) && !isAttacked(s, row, 6, enemy)
        ) moves.add(ChessMove(row, 4, row, 6))
        // 长易位：b,c,d 空，c/d 不被攻击，a 车在位
        if (queenSide in s.castlingRights &&
            isEmpty(s.board[row][1]) && isEmpty(s.board[row][2]) && isEmpty(s.board[row][3]) &&
            s.board[row][0] == (if (white) 'R' else 'r') &&
            !isAttacked(s, row, 3, enemy) && !isAttacked(s, row, 2, enemy)
        ) moves.add(ChessMove(row, 4, row, 2))
    }

    /** 某格棋子的合法走法（过滤走完后己方被将）。 */
    fun legalMoves(s: ChessState, r: Int, c: Int): List<ChessMove> {
        val p = s.board[r][c]
        if (isEmpty(p)) return emptyList()
        val white = isWhite(p)
        return pseudoMoves(s, r, c).filter { m ->
            val copy = s.clone()
            applyMove(copy, m)
            !inCheck(copy, white)
        }
    }

    fun allLegalMoves(s: ChessState): List<ChessMove> {
        val list = ArrayList<ChessMove>()
        val white = s.whiteToMove
        for (r in 0..7) for (c in 0..7) {
            val p = s.board[r][c]
            if (!isEmpty(p) && isWhite(p) == white) list.addAll(legalMoves(s, r, c))
        }
        return list
    }

    fun hasAnyLegalMove(s: ChessState): Boolean {
        val white = s.whiteToMove
        for (r in 0..7) for (c in 0..7) {
            val p = s.board[r][c]
            if (!isEmpty(p) && isWhite(p) == white && legalMoves(s, r, c).isNotEmpty()) return true
        }
        return false
    }

    // ---------------- 执行走法（原地修改） ----------------

    fun applyMove(s: ChessState, m: ChessMove) {
        val piece = s.board[m.fromRow][m.fromCol]
        val white = isWhite(piece)
        val type = typeOf(piece)

        // 吃过路兵：兵斜进、目标为空、命中 ep 格，且相邻格确实有对方兵（防止畸形 FEN/非法走法误删棋子）
        val epPawn = if (white) 'p' else 'P'
        val isEnPassant = type == 'P' && m.toCol != m.fromCol && isEmpty(s.board[m.toRow][m.toCol]) &&
            m.toRow == s.epRow && m.toCol == s.epCol &&
            inBoard(m.fromRow, m.toCol) && s.board[m.fromRow][m.toCol] == epPawn
        val isCapture = !isEmpty(s.board[m.toRow][m.toCol]) || isEnPassant
        if (isEnPassant) {
            s.board[m.fromRow][m.toCol] = EMPTY
        }

        // 易位：王横移两格，同步移车
        val isCastle = type == 'K' && kotlin.math.abs(m.toCol - m.fromCol) == 2
        if (isCastle) {
            val row = m.fromRow
            if (m.toCol == 6) { // 短易位：h 车 → f
                s.board[row][5] = s.board[row][7]
                s.board[row][7] = EMPTY
            } else if (m.toCol == 2) { // 长易位：a 车 → d
                s.board[row][3] = s.board[row][0]
                s.board[row][0] = EMPTY
            }
        }

        // 移动
        s.board[m.toRow][m.toCol] = piece
        s.board[m.fromRow][m.fromCol] = EMPTY

        // 升变
        if (type == 'P' && (m.toRow == 0 || m.toRow == 7)) {
            val q = if (m.promo != EMPTY && m.promo != ' ') m.promo else 'Q'
            s.board[m.toRow][m.toCol] = if (white) q else q.lowercaseChar()
        }

        // 半回合钟：兵移动或吃子清零，否则 +1
        if (type == 'P' || isCapture) s.halfmoveClock = 0 else s.halfmoveClock++
        if (!white) s.fullmoveNumber++

        // 更新易位权利
        updateCastling(s, piece, m)

        // 更新吃过路兵目标
        if (type == 'P' && kotlin.math.abs(m.toRow - m.fromRow) == 2) {
            s.epRow = (m.fromRow + m.toRow) / 2
            s.epCol = m.fromCol
        } else {
            s.epRow = -1; s.epCol = -1
        }

        s.whiteToMove = !s.whiteToMove
    }

    private fun updateCastling(s: ChessState, piece: Char, m: ChessMove) {
        val white = isWhite(piece)
        // 王移动 → 失去双方该色权利
        if (typeOf(piece) == 'K') {
            s.castlingRights.remove(if (white) 'K' else 'k')
            s.castlingRights.remove(if (white) 'Q' else 'q')
        }
        // 车从起点移动
        if (m.fromRow == 7 && m.fromCol == 0) s.castlingRights.remove('Q')
        if (m.fromRow == 7 && m.fromCol == 7) s.castlingRights.remove('K')
        if (m.fromRow == 0 && m.fromCol == 0) s.castlingRights.remove('q')
        if (m.fromRow == 0 && m.fromCol == 7) s.castlingRights.remove('k')
        // 车在起点被吃
        if (m.toRow == 7 && m.toCol == 0) s.castlingRights.remove('Q')
        if (m.toRow == 7 && m.toCol == 7) s.castlingRights.remove('K')
        if (m.toRow == 0 && m.toCol == 0) s.castlingRights.remove('q')
        if (m.toRow == 0 && m.toCol == 7) s.castlingRights.remove('k')
    }

    // ---------------- 结果判定 ----------------

    /** 子力不足死局判定（FIDE）：王对王、王象/王马对王、双方只剩同色格象。 */
    fun insufficientMaterial(s: ChessState): Boolean {
        var pieces = 0
        var onlyBishops = true
        var bishopSquareColor = -1
        for (r in 0..7) for (c in 0..7) {
            val p = s.board[r][c]
            if (isEmpty(p) || typeOf(p) == 'K') continue
            pieces++
            val t = typeOf(p)
            if (t == 'B') {
                val col = (r + c) % 2
                if (bishopSquareColor < 0) bishopSquareColor = col
                else if (bishopSquareColor != col) onlyBishops = false
            } else {
                onlyBishops = false
            }
        }
        if (pieces == 0) return true
        if (pieces == 1) {
            for (r in 0..7) for (c in 0..7) {
                val t = typeOf(s.board[r][c])
                if (t == 'B' || t == 'N') return true
            }
        }
        return onlyBishops && pieces > 0
    }

    /**
     * 结果判定。先判将死/逼和（终局立即生效），再判子力不足、五十步规则（100 半回合）与三次重复。
     * [priorPositionKeys] 为此前各局面的 positionKey 列表（不含当前局面）。
     */
    fun result(s: ChessState, priorPositionKeys: List<String> = emptyList()): ChessResult {
        if (!hasAnyLegalMove(s)) {
            val checked = inCheck(s, s.whiteToMove)
            return if (checked) ChessResult.Checkmate(whiteWins = !s.whiteToMove)
            else ChessResult.Stalemate
        }
        if (insufficientMaterial(s)) return ChessResult.InsufficientMaterial
        if (s.halfmoveClock >= 100) return ChessResult.FiftyMove
        val key = positionKey(s)
        if (priorPositionKeys.count { it == key } + 1 >= 3) return ChessResult.ThreefoldRepetition
        return ChessResult.Playing
    }
}
