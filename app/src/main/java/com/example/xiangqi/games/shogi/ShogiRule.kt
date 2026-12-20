package com.example.xiangqi.games.shogi

/**
 * 日本将棋规则核心（纯 Kotlin，可主机单测）。
 *
 * 坐标（与 Fairy-Stockfish shogi 真机确认一致）：
 *  - board[row][col]，row0=rank9(顶)、row8=rank1(底)；col0=file a(左)..col8=file i(右)。
 *  - 先手(sente)大写、坐底部、向 row 减小方向进攻；后手(gote)小写、坐顶部。
 *  - USI：(row,col)→"('a'+col)(9-row)"，如 (6,2)→"c3"。
 *
 * 支持：8 种棋子走法、成子(升变，可选时生成成/不成两条)、打入(持子分双方)、将军/将死、SFEN 解析/生成。
 * 简化：打ち歩詰め/千日手/入玉 未严格实现（引擎走子保证合法，本地主要供显示与人类交互校验）。
 */
const val SHOGI_SIZE = 9

data class ShogiMove(
    val fromRow: Int,
    val fromCol: Int,
    val toRow: Int,
    val toCol: Int,
    val promo: Boolean = false,
    val drop: Char = ' '
)

sealed class ShogiResult {
    object Playing : ShogiResult()
    data class Checkmate(val senteWins: Boolean) : ShogiResult()
    /** 千日手：同一局面（棋盘+手番+持子）第 4 次出现。winner=null 为普通和棋；非空为连续王手方判负后的胜方。 */
    data class Sennichite(val winner: Boolean?) : ShogiResult()
}

class ShogiState(
    var board: Array<CharArray>,
    var promoted: MutableSet<Pair<Int, Int>>,
    var senteToMove: Boolean,
    var senteHands: MutableMap<Char, Int>,
    var goteHands: MutableMap<Char, Int>,
    var moveCount: Int
) {
    fun hands(sente: Boolean) = if (sente) senteHands else goteHands
    fun clone(): ShogiState = ShogiState(
        Array(SHOGI_SIZE) { r -> board[r].clone() },
        HashSet(promoted), senteToMove,
        HashMap(senteHands), HashMap(goteHands), moveCount
    )
}

object ShogiRule {

    const val EMPTY: Char = ' '
    const val KING = 'K'; const val ROOK = 'R'; const val BISHOP = 'B'; const val GOLD = 'G'
    const val SILVER = 'S'; const val KNIGHT = 'N'; const val LANCE = 'L'; const val PAWN = 'P'

    private val ORTH = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
    private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))

    fun isSente(p: Char): Boolean = p != EMPTY && p.isUpperCase()
    fun base(p: Char): Char = p.uppercaseChar()
    fun of(p: Char, sente: Boolean): Char = if (sente) p.uppercaseChar() else p.lowercaseChar()
    private fun fwd(sente: Boolean) = if (sente) -1 else 1
    private fun inBoard(r: Int, c: Int) = r in 0 until SHOGI_SIZE && c in 0 until SHOGI_SIZE

    fun emptyBoard(): Array<CharArray> = Array(SHOGI_SIZE) { CharArray(SHOGI_SIZE) { EMPTY } }

    fun initial(): ShogiState {
        val (b, prom) = parseBoard("lnsgkgsnl/1r5b1/ppppppppp/9/9/9/PPPPPPPPP/1B5R1/LNSGKGSNL")
        return ShogiState(b, prom, true, HashMap(), HashMap(), 1)
    }

    /** 成子后的等效类型（成银/桂/香/步 走法等同金）。 */
    private fun effectiveType(type: Char, promoted: Boolean): Char = when {
        !promoted -> type
        type == SILVER || type == KNIGHT || type == LANCE || type == PAWN -> GOLD
        else -> type  // 成R/成B/成G/成K 保持原 base（龙/马额外步单独处理）
    }

    private fun canPromote(sente: Boolean, type: Char, fromPromoted: Boolean, fromRow: Int, tr: Int): Boolean {
        if (type == KING || type == GOLD || fromPromoted) return false
        // 日本将棋官方规则：起点或终点位于升变区（先手 1~3 段 / 后手 7~9 段）即可选择升变，
        // 所以从升变区“走出来”的着法也允许升变。
        return if (sente) fromRow <= 2 || tr <= 2 else fromRow >= 6 || tr >= 6
    }

    private fun mustPromote(sente: Boolean, type: Char, tr: Int): Boolean = when (type) {
        PAWN, LANCE -> if (sente) tr == 0 else tr == 8
        KNIGHT -> if (sente) tr <= 1 else tr >= 7
        else -> false
    }

    /** 生成 (r,c) 棋子的伪合法移动（含成子两条）。 */
    fun pseudoMoves(s: ShogiState, r: Int, c: Int): List<ShogiMove> {
        val p = s.board[r][c]
        if (p == EMPTY) return emptyList()
        val sente = isSente(p)
        val type = base(p)
        val fromPromoted = (r to c) in s.promoted
        val eff = effectiveType(type, fromPromoted)
        val moves = ArrayList<ShogiMove>()

        fun emit(fr: Int, fc: Int, tr: Int, tc: Int, sen: Boolean, tp: Char, fp: Boolean) {
            val can = canPromote(sen, tp, fp, fr, tr)
            val must = mustPromote(sen, tp, tr)
            if (can && must) moves.add(ShogiMove(fr, fc, tr, tc, promo = true))
            else {
                moves.add(ShogiMove(fr, fc, tr, tc, promo = false))
                if (can) moves.add(ShogiMove(fr, fc, tr, tc, promo = true))
            }
        }
        fun target(nr: Int, nc: Int) {
            if (!inBoard(nr, nc)) return
            if (s.board[nr][nc] != EMPTY && isSente(s.board[nr][nc]) == sente) return
            emit(r, c, nr, nc, sente, type, fromPromoted)
        }
        fun slide(dirs: Array<IntArray>) {
            for (d in dirs) {
                var nr = r + d[0]; var nc = c + d[1]
                while (inBoard(nr, nc)) {
                    if (s.board[nr][nc] == EMPTY) emit(r, c, nr, nc, sente, type, fromPromoted)
                    else {
                        if (isSente(s.board[nr][nc]) != sente) emit(r, c, nr, nc, sente, type, fromPromoted)
                        break
                    }
                    nr += d[0]; nc += d[1]
                }
            }
        }

        val f = fwd(sente)
        when (eff) {
            KING -> for (d in ORTH + DIAG) target(r + d[0], c + d[1])
            ROOK -> slide(ORTH)
            BISHOP -> slide(DIAG)
            GOLD -> {
                target(r + f, c); target(r + f, c - 1); target(r + f, c + 1)
                target(r, c - 1); target(r, c + 1); target(r - f, c)
            }
            SILVER -> {
                target(r + f, c); target(r + f, c - 1); target(r + f, c + 1)
                target(r - f, c - 1); target(r - f, c + 1)
            }
            KNIGHT -> { target(r + 2 * f, c - 1); target(r + 2 * f, c + 1) }
            LANCE -> {
                var nr = r + f
                while (inBoard(nr, c)) {
                    if (s.board[nr][c] == EMPTY) emit(r, c, nr, c, sente, type, fromPromoted)
                    else {
                        if (isSente(s.board[nr][c]) != sente) emit(r, c, nr, c, sente, type, fromPromoted)
                        break
                    }
                    nr += f
                }
            }
            PAWN -> target(r + f, c)
        }
        // 龙/马：成飞车/成角行 额外 8 方向一步
        if (fromPromoted && type == ROOK) for (d in DIAG) target(r + d[0], c + d[1])
        if (fromPromoted && type == BISHOP) for (d in ORTH) target(r + d[0], c + d[1])
        return moves
    }

    /** 打入着法（当前方持子 → 空位）。 */
    fun dropMoves(s: ShogiState): List<ShogiMove> {
        val sente = s.senteToMove
        val res = ArrayList<ShogiMove>()
        for ((piece, cnt) in s.hands(sente)) {
            if (cnt <= 0) continue
            for (r in 0 until SHOGI_SIZE) for (c in 0 until SHOGI_SIZE) {
                if (s.board[r][c] == EMPTY && dropLegal(s, r, c, piece, sente))
                    res.add(ShogiMove(-1, -1, r, c, drop = piece))
            }
        }
        return res
    }

    private fun dropLegal(s: ShogiState, r: Int, c: Int, piece: Char, sente: Boolean): Boolean {
        if (piece !in "RBGSNLP") return false
        when (piece) {
            PAWN, LANCE -> { if (sente && r == 0) return false; if (!sente && r == 8) return false }
            KNIGHT -> { if (sente && r <= 1) return false; if (!sente && r >= 7) return false }
        }
        if (piece == PAWN) {
            for (rr in 0 until SHOGI_SIZE) {
                val q = s.board[rr][c]
                if (q != EMPTY && base(q) == PAWN && isSente(q) == sente && (rr to c) !in s.promoted) return false
            }
        }
        return true
    }

    fun legalMoves(s: ShogiState, sente: Boolean): List<ShogiMove> = legalMovesInternal(s, sente, true)

    private fun legalMovesInternal(s: ShogiState, sente: Boolean, checkDropMate: Boolean): List<ShogiMove> {
        val list = ArrayList<ShogiMove>()
        for (r in 0 until SHOGI_SIZE) for (c in 0 until SHOGI_SIZE) {
            val p = s.board[r][c]
            if (p != EMPTY && isSente(p) == sente) {
                for (m in pseudoMoves(s, r, c)) {
                    val copy = s.clone(); applyMove(copy, m)
                    if (!inCheck(copy, sente)) list.add(m)
                }
            }
        }
        for (m in dropMoves(s)) {
            val copy = s.clone(); applyMove(copy, m)
            if (inCheck(copy, sente)) continue
            // 打步诘（打ち歩詰め）：兵打入直接将军并成死局是禁手。
            // 递归判断对手是否真的无合法应手时也必须带上打步诘检查：
            // 否则若对手唯一“应手”本身是另一手打步诘，会被误算成有应手，从而放过原本的打步诘。
            if (checkDropMate && m.drop == PAWN && inCheck(copy, !sente)) {
                if (legalMovesInternal(copy, !sente, true).isEmpty()) continue
            }
            list.add(m)
        }
        return list
    }

    fun applyMove(s: ShogiState, m: ShogiMove) {
        val sente = s.senteToMove
        val hands = s.hands(sente)
        if (m.drop != ' ') {
            s.promoted.remove(m.toRow to m.toCol)
            s.board[m.toRow][m.toCol] = of(m.drop, sente)
            hands[m.drop] = (hands[m.drop] ?: 1) - 1
        } else {
            val piece = s.board[m.fromRow][m.fromCol]
            val captured = s.board[m.toRow][m.toCol]
            val wasPromoted = (m.fromRow to m.fromCol) in s.promoted
            s.board[m.fromRow][m.fromCol] = EMPTY
            s.promoted.remove(m.fromRow to m.fromCol)
            // 目标格原来若是对方的成子，先把目标格的成子标记清掉
            s.promoted.remove(m.toRow to m.toCol)
            s.board[m.toRow][m.toCol] = piece
            // 已升变的棋子移动后必须继续保持升变状态（USI 不会在着法里重复标 +）
            if (m.promo || wasPromoted) s.promoted.add(m.toRow to m.toCol)
            if (captured != EMPTY && base(captured) != KING) {
                val b = base(captured)
                hands[b] = (hands[b] ?: 0) + 1
            }
        }
        s.senteToMove = !sente
        s.moveCount++
    }

    private fun findKing(s: ShogiState, sente: Boolean): Pair<Int, Int>? {
        val k = of(KING, sente)
        for (r in 0 until SHOGI_SIZE) for (c in 0 until SHOGI_SIZE) if (s.board[r][c] == k) return r to c
        return null
    }

    /** (r,c) 是否被 bySente 方攻击。 */
    fun attacked(s: ShogiState, r: Int, c: Int, bySente: Boolean): Boolean {
        for (rr in 0 until SHOGI_SIZE) for (cc in 0 until SHOGI_SIZE) {
            val p = s.board[rr][cc]
            if (p == EMPTY || isSente(p) != bySente) continue
            for (m in pseudoMoves(s, rr, cc)) if (m.toRow == r && m.toCol == c) return true
        }
        return false
    }

    fun inCheck(s: ShogiState, sente: Boolean): Boolean {
        val kp = findKing(s, sente) ?: return false
        return attacked(s, kp.first, kp.second, !sente)
    }

    fun hasLegalMove(s: ShogiState, sente: Boolean): Boolean = legalMoves(s, sente).isNotEmpty()

    fun result(s: ShogiState): ShogiResult {
        val sente = s.senteToMove
        if (!hasLegalMove(s, sente)) return ShogiResult.Checkmate(senteWins = !sente)
        return ShogiResult.Playing
    }

    // ---------------- 坐标 ----------------

    /**
     * 内部坐标 → 标准 USI：列在前（1~9，右到左）、行在后（a~i，上到下），如 (6,2)→"7g"。
     * 打入写作 "P*7g"。
     */
    fun squareToUci(r: Int, c: Int): String = "${9 - c}${'a' + r}"

    fun moveToUci(m: ShogiMove): String {
        if (m.drop != ' ') return "${m.drop}*${squareToUci(m.toRow, m.toCol)}"
        return squareToUci(m.fromRow, m.fromCol) + squareToUci(m.toRow, m.toCol) + if (m.promo) "+" else ""
    }

    /** 解析标准 USI 着法（如 "7g7f"、"7g7f+"、"P*5e"）；非法或 (none)/resign 返回 null。 */
    fun parseUci(raw: String): ShogiMove? {
        val t = raw.trim()
        // 打入：P*5e（兼容部分引擎的 P@5e）
        if (t.contains("@") || t.contains("*")) {
            if (t.length != 4) return null
            val piece = t[0].uppercaseChar()
            if (piece !in "RBGSNLP" || (t[1] != '*' && t[1] != '@')) return null
            val rest = t.substring(2)
            val fileCh = rest[0]
            val rankCh = rest[1].lowercaseChar()
            if (fileCh !in '1'..'9' || rankCh !in 'a'..'i') return null
            val col = 9 - (fileCh - '0')
            val row = rankCh - 'a'
            return ShogiMove(-1, -1, row, col, drop = piece)
        }
        if (t.length < 4) return null
        val fc = t[0]; val fr = t[1].lowercaseChar(); val tc = t[2]; val tr = t[3].lowercaseChar()
        if (fc !in '1'..'9' || tc !in '1'..'9' || fr !in 'a'..'i' || tr !in 'a'..'i') return null
        val fromCol = 9 - (fc - '0'); val fromRow = fr - 'a'
        val toCol = 9 - (tc - '0'); val toRow = tr - 'a'
        val promo = t.length >= 5 && t[4] == '+'
        return ShogiMove(fromRow, fromCol, toRow, toCol, promo)
    }

    // ---------------- SFEN ----------------

    private fun parseBoard(sfenRows: String): Pair<Array<CharArray>, MutableSet<Pair<Int, Int>>> {
        val b = Array(SHOGI_SIZE) { CharArray(SHOGI_SIZE) { EMPTY } }
        val prom = HashSet<Pair<Int, Int>>()
        val rows = sfenRows.split('/')
        for (ri in rows.indices) {
            if (ri >= SHOGI_SIZE) break
            val row = rows[ri]
            var c = 0; var i = 0
            while (i < row.length) {
                val ch = row[i]
                if (ch.isDigit()) {
                    c += ch - '0'; i++; continue
                }
                if (c !in 0 until SHOGI_SIZE) break
                var promoted = false
                val piece: Char
                if (ch == '+') {
                    // 标准 SFEN：升变标记 "+" 在棋子前面，如 "+P"
                    promoted = true
                    i++
                    if (i >= row.length) break
                    piece = row[i]
                    i++
                } else if (i + 1 < row.length && row[i + 1] == '+') {
                    // 兼容旧版本存档里写成 "P+" 的落子标记
                    promoted = true
                    piece = ch
                    i += 2
                } else {
                    piece = ch
                    i++
                }
                b[ri][c] = piece
                if (promoted) prom.add(ri to c)
                c++
            }
        }
        return b to prom
    }

    fun parseFen(sfen: String): ShogiState {
        val parts = sfen.trim().split(Regex("\\s+"))
        val (b, prom) = parseBoard(parts[0])
        val sente = parts.getOrNull(1) != "w"   // 'b'=先手待走(默认), 'w'=后手待走
        val sh = HashMap<Char, Int>(); val gh = HashMap<Char, Int>()
        val handStr = parts.getOrNull(2) ?: "-"
        if (handStr != "-") {
            fun addHand(ch: Char, n: Int) {
                if (n <= 0) return
                val u = ch.uppercaseChar()
                if (u != 'P' && u !in "RBGSNL") return
                if (ch.isUpperCase()) sh[u] = (sh[u] ?: 0) + n
                else gh[u] = (gh[u] ?: 0) + n
            }
            var i = 0
            while (i < handStr.length) {
                val ch = handStr[i]
                if (ch.isDigit()) {
                    // 标准 SFEN：“数量+棋子”，如 2P、10p（十位以上两位数字）
                    var n = 0
                    while (i < handStr.length && handStr[i].isDigit()) {
                        n = n * 10 + (handStr[i] - '0'); i++
                    }
                    if (i >= handStr.length) break
                    val pc = handStr[i]
                    if (pc.isLetter()) { addHand(pc, n); i++ } else i++
                } else if (ch.isLetter()) {
                    // 兼容旧版本/非标准写法：“棋子+数量”，如 P2；单个 P 数量为 1
                    val pc = ch; i++
                    var n = 0
                    while (i < handStr.length && handStr[i].isDigit()) {
                        n = n * 10 + (handStr[i] - '0'); i++
                    }
                    addHand(pc, if (n == 0) 1 else n)
                } else i++
            }
        }
        val moveNo = parts.getOrNull(3)?.toIntOrNull() ?: 1
        return ShogiState(b, prom, sente, sh, gh, moveNo)
    }

    fun toFen(s: ShogiState): String {
        val sb = StringBuilder()
        for (r in 0 until SHOGI_SIZE) {
            var empty = 0
            for (c in 0 until SHOGI_SIZE) {
                val p = s.board[r][c]
                if (p == EMPTY) empty++
                else {
                    if (empty > 0) { sb.append(empty); empty = 0 }
                    // 标准 SFEN 升变标记 "+" 写在棋子前面，如 "+P"
                    if ((r to c) in s.promoted) sb.append('+')
                    sb.append(p)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < SHOGI_SIZE - 1) sb.append('/')
        }
        sb.append(if (s.senteToMove) " b" else " w")
        // 持子：按 SFEN 规范“数量+棋子”输出，大写=先手、小写=后手，固定棋子顺序
        val hand = StringBuilder()
        for (pc in "RBGSNLP") {
            val sn = s.senteHands[pc] ?: 0
            if (sn > 0) { if (sn > 1) hand.append(sn); hand.append(pc) }
            val gn = s.goteHands[pc] ?: 0
            if (gn > 0) { if (gn > 1) hand.append(gn); hand.append(pc.lowercaseChar()) }
        }
        sb.append(" ").append(if (hand.isEmpty()) "-" else hand.toString())
        sb.append(" ").append(s.moveCount)
        return sb.toString()
    }
}
