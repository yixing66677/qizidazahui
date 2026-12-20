package com.example.xiangqi.games.other

import kotlin.random.Random

/**
 * 揭棋（Jieqi / 暗棋象棋）官方规则核心（纯 Kotlin，可本地 JVM 单测）。
 *
 * 规则要点：
 *  - 9×10 中国象棋棋盘；帅/将开局明置在九宫中心，其余每方 15 枚暗子在本方 15 个原位置内洗乱。
 *  - 暗子第一步按其“原位置兵种”行棋，走完落地翻开；翻开后按真实兵种行棋。
 *  - 翻开后的士可以出九宫、象可以过河，但仍只能斜走一步 / 飞田且受象眼阻挡。
 *  - 马（无论明暗）受蹩马腿限制；暗士限九宫、暗象限本方半场，且都受象眼/合法位置限制。
 *  - 将帅不出九宫；将帅照面算互相将军；不能送将；吃将、将死或令对方无合法着法获胜。
 */
object JieqiRules {
    const val COLS = 9
    const val ROWS = 10
    const val N = COLS * ROWS

    const val EMPTY = 0

    // 兵种编号（code % 10）：1 帅/将，2 车，3 炮，4 马，5 象，6 士，7 兵/卒
    const val KING = 1
    const val ROOK = 2
    const val CANNON = 3
    const val HORSE = 4
    const val ELEPHANT = 5
    const val ADVISOR = 6
    const val PAWN = 7

    /** 红方 1..7，黑方 11..17。 */
    fun side(code: Int): Int = when (code) {
        in 1..7 -> 1
        in 11..17 -> 2
        else -> 0
    }

    fun type(code: Int): Int = if (code == 0) 0 else code % 10

    class State(
        val board: IntArray,
        val revealed: BooleanArray,
        val origin: IntArray
    ) {
        fun clone(): State = State(board.copyOf(), revealed.copyOf(), origin.copyOf())
    }

    private val BACK_TYPES = intArrayOf(ROOK, HORSE, ELEPHANT, ADVISOR, KING, ADVISOR, ELEPHANT, HORSE, ROOK)

    /** 每个棋盘点的“原位兵种”：暗子第一步必须按它行棋。 */
    fun buildOrigin(): IntArray {
        val o = IntArray(N)
        for (c in 0 until COLS) {
            o[c] = BACK_TYPES[c]
            o[9 * COLS + c] = BACK_TYPES[c]
        }
        for (c in intArrayOf(1, 7)) {
            o[2 * COLS + c] = CANNON
            o[7 * COLS + c] = CANNON
        }
        for (c in intArrayOf(0, 2, 4, 6, 8)) {
            o[3 * COLS + c] = PAWN
            o[6 * COLS + c] = PAWN
        }
        return o
    }

    /** 官方开局：将帅明置，其余每方 15 枚暗子在各自 15 个原点位中随机打乱。 */
    fun initialState(random: Random = Random.Default): State {
        val origin = buildOrigin()
        val board = IntArray(N)
        val revealed = BooleanArray(N)
        // 黑方在上（0..4），红方在下（9..5）
        initSide(board, revealed, origin, side = 2, random)
        initSide(board, revealed, origin, side = 1, random)
        return State(board, revealed, origin)
    }

    fun initSide(board: IntArray, revealed: BooleanArray, origin: IntArray, side: Int, random: Random) {
        val base = if (side == 2) 10 else 0
        val rows = if (side == 1) intArrayOf(9, 7, 6) else intArrayOf(0, 2, 3)
        val backRow = rows[0]; val cannonRow = rows[1]; val pawnRow = rows[2]
        val positions = ArrayList<Int>(15)
        val pool = ArrayList<Int>(15)
        for (c in 0 until COLS) {
            val idx = backRow * COLS + c
            if (origin[idx] == KING) {
                board[idx] = base + KING
                revealed[idx] = true
            } else {
                positions.add(idx)
                pool.add(base + origin[idx])
            }
        }
        for (c in intArrayOf(1, 7)) {
            val idx = cannonRow * COLS + c
            positions.add(idx); pool.add(base + CANNON)
        }
        for (c in intArrayOf(0, 2, 4, 6, 8)) {
            val idx = pawnRow * COLS + c
            positions.add(idx); pool.add(base + PAWN)
        }
        pool.shuffle(random)
        for (i in positions.indices) board[positions[i]] = pool[i]
    }

    fun inBoard(r: Int, c: Int): Boolean = r in 0 until ROWS && c in 0 until COLS
    fun inPalace(side: Int, r: Int, c: Int): Boolean = c in 3..5 && if (side == 1) r in 7..9 else r in 0..2

    private fun forward(side: Int): Int = if (side == 1) -1 else 1

    private fun crossedRiver(side: Int, r: Int): Boolean = if (side == 1) r <= 4 else r >= 5

    /** 某格棋子的伪合法落点（不考虑己方被将），暗子按原位兵种、明子按真实兵种。 */
    fun pieceTargets(s: State, from: Int): List<Int> {
        val code = s.board[from]
        if (code == EMPTY) return emptyList()
        val side = side(code)
        val r = from / COLS
        val c = from % COLS
        val hidden = !s.revealed[from]
        val mt = if (hidden) s.origin[from] else type(code)
        val out = ArrayList<Int>()

        fun canLand(nr: Int, nc: Int): Boolean {
            if (!inBoard(nr, nc)) return false
            val q = s.board[nr * COLS + nc]
            return q == EMPTY || side(q) != side
        }

        fun add(nr: Int, nc: Int) {
            if (canLand(nr, nc)) out.add(nr * COLS + nc)
        }

        when (mt) {
            KING -> {
                // 帅/将：九宫内直线一步
                for (d in ORTHO) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (inPalace(side, nr, nc)) add(nr, nc)
                }
                // 将帅照面：同列无遮挡时可直接“飞将”吃掉对方将帅
                val f = forward(side)
                var rr = r + f
                while (inBoard(rr, c)) {
                    val q = s.board[rr * COLS + c]
                    if (q != EMPTY) {
                        if (side(q) != side && type(q) == KING) out.add(rr * COLS + c)
                        break
                    }
                    rr += f
                }
            }
            ROOK -> {
                for (d in ORTHO) {
                    var nr = r + d[0]; var nc = c + d[1]
                    while (inBoard(nr, nc)) {
                        val q = s.board[nr * COLS + nc]
                        if (q == EMPTY) out.add(nr * COLS + nc)
                        else {
                            if (side(q) != side) out.add(nr * COLS + nc)
                            break
                        }
                        nr += d[0]; nc += d[1]
                    }
                }
            }
            CANNON -> {
                for (d in ORTHO) {
                    var nr = r + d[0]; var nc = c + d[1]
                    var screen = false
                    while (inBoard(nr, nc)) {
                        val q = s.board[nr * COLS + nc]
                        if (!screen) {
                            if (q == EMPTY) out.add(nr * COLS + nc) else screen = true
                        } else if (q != EMPTY) {
                            if (side(q) != side) out.add(nr * COLS + nc)
                            break
                        }
                        nr += d[0]; nc += d[1]
                    }
                }
            }
            HORSE -> {
                for (d in HORSE_STEPS) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (!inBoard(nr, nc)) continue
                    // 蹩马腿：暗马明马都必须检查
                    val legR = if (kotlin.math.abs(d[0]) == 2) r + d[0] / 2 else r
                    val legC = if (kotlin.math.abs(d[1]) == 2) c + d[1] / 2 else c
                    if (s.board[legR * COLS + legC] != EMPTY) continue
                    add(nr, nc)
                }
            }
            ELEPHANT -> {
                for (d in DIAG) {
                    val nr = r + d[0] * 2; val nc = c + d[1] * 2
                    if (!inBoard(nr, nc)) continue
                    // 塞象眼：明象暗象都受影响
                    if (s.board[(r + d[0]) * COLS + (c + d[1])] != EMPTY) continue
                    // 暗象不能过河；翻开后的象可以过河
                    if (hidden) {
                        if (side == 1 && nr < 5) continue
                        if (side == 2 && nr > 4) continue
                    }
                    add(nr, nc)
                }
            }
            ADVISOR -> {
                for (d in DIAG) {
                    val nr = r + d[0]; val nc = c + d[1]
                    if (!inBoard(nr, nc)) continue
                    // 暗士限九宫；翻开后的士可以离开九宫、过河
                    if (hidden && !inPalace(side, nr, nc)) continue
                    add(nr, nc)
                }
            }
            PAWN -> {
                val f = forward(side)
                add(r + f, c)
                if (crossedRiver(side, r)) {
                    add(r, c - 1)
                    add(r, c + 1)
                }
            }
        }
        return out
    }

    fun findKing(s: State, side: Int): Int {
        val target = if (side == 1) KING else 10 + KING
        for (i in 0 until N) if (s.board[i] == target) return i
        return -1
    }

    /** 某格是否被 bySide 方棋子攻击（暗子按其原位兵种的走法攻击）。 */
    fun isAttacked(s: State, target: Int, bySide: Int): Boolean {
        for (from in 0 until N) {
            val code = s.board[from]
            if (code == EMPTY || side(code) != bySide) continue
            if (pieceTargets(s, from).contains(target)) return true
        }
        return false
    }

    fun inCheck(s: State, side: Int): Boolean {
        val k = findKing(s, side)
        if (k < 0) return true
        return isAttacked(s, k, 3 - side)
    }

    /** 执行走法（原地修改状态）：暗子落地翻开，返回被吃棋子。 */
    fun applyMove(s: State, from: Int, to: Int): Int {
        val code = s.board[from]
        val target = s.board[to]
        s.board[from] = EMPTY
        s.revealed[from] = false
        s.board[to] = code
        s.revealed[to] = true
        return target
    }

    /** 合法着法：走完后己方将帅不能被将军（吃对方将帅直接合法）。 */
    fun legalMoves(s: State, side: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        val enemyKing = if (side == 1) 10 + KING else KING
        for (from in 0 until N) {
            val code = s.board[from]
            if (code == EMPTY || side(code) != side) continue
            for (to in pieceTargets(s, from)) {
                if (s.board[to] == enemyKing) {
                    out.add(from to to)
                    continue
                }
                val ns = s.clone()
                applyMove(ns, from, to)
                if (!inCheck(ns, side)) out.add(from to to)
            }
        }
        return out
    }

    private val ORTHO = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))
    private val DIAG = arrayOf(intArrayOf(-1, -1), intArrayOf(-1, 1), intArrayOf(1, -1), intArrayOf(1, 1))
    private val HORSE_STEPS = arrayOf(
        intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, -2), intArrayOf(-1, 2),
        intArrayOf(1, -2), intArrayOf(1, 2), intArrayOf(2, -1), intArrayOf(2, 1)
    )
}