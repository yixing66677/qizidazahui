package com.example.xiangqi.games.other

import kotlin.random.Random

/**
 * 大陆军棋（二人陆战棋）官方规则核心：12 行 × 5 列共 60 停靠点，每方 25 子。
 *
 * 棋盘：每方 6 行；靠己方底线第 1 行第 2、4 列为大本营，共 5 个行营呈 X 形，开局全空；
 * 每半场第 2 行与第 6 行是横向铁路，左右两列（第 1、5 列）是贯穿铁路；
 * 中线只有左、中、右三处相通（左/右为铁路，正中为公路）。
 * 走法：公路每次相邻一步；铁路直行不限格（不能拐弯），工兵可沿空铁路任意转弯；行营中的棋子每次只走一步；
 * 军旗、地雷、大本营中的棋子不可移动；行营中的棋子不可被攻击。
 * 吃子：大子吃小子、同级同归于尽；炸弹与任何棋子同归于尽（包括地雷）；地雷只能被工兵排掉；
 * 其余棋子碰地雷阵亡；任意棋子吃到军旗立即获胜；对方无合法着法也获胜。
 */
object JunqiRules {
    const val ROWS = 12
    const val COLS = 5
    const val N = ROWS * COLS

    const val ENGINEER = 1
    const val PLATOON = 2
    const val COMPANY = 3
    const val BATTALION = 4
    const val REGIMENT = 5
    const val BRIGADE = 6
    const val DIVISION = 7
    const val ARMY = 8
    const val COMMANDER = 9
    const val BOMB = 10
    const val MINE = 11
    const val FLAG = 12

    /** 正数 = 红方（下方真人），负数 = 黑方（上方电脑）。 */
    fun side(code: Int): Int = if (code > 0) 1 else if (code < 0) -1 else 0
    fun owner(code: Int): Int = side(code)
    fun abs(code: Int): Int = kotlin.math.abs(code)
    fun idx(r: Int, c: Int): Int = r * COLS + c

    val CAMP_POINTS: Set<Int> = buildSet {
        for ((r, c) in listOf(2 to 1, 2 to 3, 3 to 2, 4 to 1, 4 to 3, 7 to 1, 7 to 3, 8 to 2, 9 to 1, 9 to 3)) add(idx(r, c))
    }
    val HQ_POINTS: Set<Int> = setOf(idx(0, 1), idx(0, 3), idx(11, 1), idx(11, 3))

    fun isCamp(r: Int, c: Int): Boolean = idx(r, c) in CAMP_POINTS
    fun isCamp(i: Int): Boolean = i in CAMP_POINTS
    fun isHQ(r: Int, c: Int): Boolean = idx(r, c) in HQ_POINTS
    fun isHQ(i: Int): Boolean = i in HQ_POINTS

    fun inBoard(r: Int, c: Int): Boolean = r in 0 until ROWS && c in 0 until COLS

    /** 相邻两点是否为铁路连接。中线只有第 1、5 列是铁路，正中第 3 列只是公路。 */
    fun isRailEdge(r1: Int, c1: Int, r2: Int, c2: Int): Boolean {
        if (r1 == r2) {
            if (kotlin.math.abs(c1 - c2) != 1) return false
            return r1 == 1 || r1 == 5 || r1 == 6 || r1 == 10
        }
        if (c1 == c2) {
            if (kotlin.math.abs(r1 - r2) != 1) return false
            return (c1 == 0 || c1 == 4) && minOf(r1, r2) in 1..9
        }
        return false
    }

    fun isRailPoint(r: Int, c: Int): Boolean =
        r == 1 || r == 5 || r == 6 || r == 10 || ((c == 0 || c == 4) && r in 1..10)

    /** 公路一步可达的相邻点：上下左右（中线仅 1/3/5 列相通）+ 行营的四个斜角点。 */
    fun roadNeighbors(r: Int, c: Int): List<Int> {
        val out = ArrayList<Int>(8)
        for (d in arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))) {
            val nr = r + d[0]; val nc = c + d[1]
            if (!inBoard(nr, nc)) continue
            // 中线（第 5 行与第 6 行之间）只有第 0、2、4 列相连
            if ((r == 5 && nr == 6) || (r == 6 && nr == 5)) {
                if (c == 0 || c == 2 || c == 4) out.add(idx(nr, nc))
            } else {
                out.add(idx(nr, nc))
            }
        }
        // 行营与斜角四点相通
        if (isCamp(r, c)) {
            for (dr in intArrayOf(-1, 1)) for (dc in intArrayOf(-1, 1)) {
                val nr = r + dr; val nc = c + dc
                if (inBoard(nr, nc)) out.add(idx(nr, nc))
            }
        }
        // 反向：相邻行营的斜角也连回行营
        for (dr in intArrayOf(-1, 1)) for (dc in intArrayOf(-1, 1)) {
            val nr = r + dr; val nc = c + dc
            if (inBoard(nr, nc) && isCamp(nr, nc)) out.add(idx(nr, nc))
        }
        return out.distinct()
    }

    /** 开局随机布阵（满足官方布阵约束）。 */
    fun initialState(random: Random = Random.Default): IntArray {
        val board = IntArray(N)
        setupSide(board, backRow = 11, secondRow = 10, frontRow = 6, sign = 1, random = random)
        setupSide(board, backRow = 0, secondRow = 1, frontRow = 5, sign = -1, random = random)
        return board
    }

    private fun setupSide(board: IntArray, backRow: Int, secondRow: Int, frontRow: Int, sign: Int, random: Random) {
        val rows = if (backRow == 11) 6..11 else 0..5
        val slots = ArrayList<Int>()
        for (r in rows) for (c in 0 until COLS) {
            val i = idx(r, c)
            if (!isCamp(i)) slots.add(i)
        }
        // 军旗：两个大本营之一
        val hq = if (random.nextBoolean()) idx(backRow, 1) else idx(backRow, 3)
        board[hq] = sign * FLAG
        slots.remove(hq)

        // 3 枚地雷：只能在己方最后两行
        val mineSlots = slots.filter { it / COLS == backRow || it / COLS == secondRow }.toMutableList()
        mineSlots.shuffle(random)
        for (k in 0 until 3) {
            val p = mineSlots[k]
            board[p] = sign * MINE
            slots.remove(p)
        }
        // 2 枚炸弹：不能放在最前排（靠中线的那一行）
        val bombSlots = slots.filter { it / COLS != frontRow }.toMutableList()
        bombSlots.shuffle(random)
        for (k in 0 until 2) {
            val p = bombSlots[k]
            board[p] = sign * BOMB
            slots.remove(p)
        }
        // 其余 19 枚作战棋子
        val rest = arrayListOf(
            COMMANDER, ARMY,
            DIVISION, DIVISION, BRIGADE, BRIGADE, REGIMENT, REGIMENT,
            BATTALION, BATTALION, COMPANY, COMPANY, COMPANY,
            PLATOON, PLATOON, PLATOON, ENGINEER, ENGINEER, ENGINEER
        )
        rest.shuffle(random)
        slots.shuffle(random)
        for (k in rest.indices) board[slots[k]] = sign * rest[k]
    }

    data class Move(val from: Int, val to: Int)

    /** 某方全部合法着法（不含任何近似走法）。 */
    fun legalMoves(board: IntArray, side: Int): List<Move> {
        val out = ArrayList<Move>()
        for (from in 0 until N) {
            val code = board[from]
            if (side(code) != side) continue
            val a = abs(code)
            if (a == FLAG || a == MINE) continue
            val r = from / COLS; val c = from % COLS
            if (isHQ(r, c)) continue // 大本营中的棋子不可移动
            val seen = HashSet<Int>()

            fun tryAdd(to: Int) {
                val t = board[to]
                if (t != 0) {
                    if (side(t) == side) return
                    if (isCamp(to)) return // 行营中的棋子不可攻击
                }
                if (seen.add(to)) out.add(Move(from, to))
            }

            // 公路一步；行营里的棋子每次只能走一步，因此不再叠加铁路长距离移动
            for (nb in roadNeighbors(r, c)) tryAdd(nb)

            if (!isCamp(r, c) && isRailPoint(r, c)) {
                if (a == ENGINEER) {
                    // 工兵：沿空铁路可转弯，遇子停下（敌子可吃但不能越过）
                    val visited = BooleanArray(N)
                    val queue = ArrayDeque<Int>()
                    queue.add(from); visited[from] = true
                    while (queue.isNotEmpty()) {
                        val cur = queue.removeFirst()
                        val cr = cur / COLS; val cc = cur % COLS
                        for (d in arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))) {
                            val nr = cr + d[0]; val nc = cc + d[1]
                            if (!inBoard(nr, nc)) continue
                            if (!isRailEdge(cr, cc, nr, nc)) continue
                            val ni = idx(nr, nc)
                            if (visited[ni]) continue
                            val t = board[ni]
                            if (t == 0) {
                                visited[ni] = true
                                tryAdd(ni)
                                queue.add(ni)
                            } else {
                                visited[ni] = true
                                tryAdd(ni) // 敌子可吃；己方/行营等会被 tryAdd 拒绝，且不穿过
                            }
                        }
                    }
                } else {
                    // 其他棋子：沿铁路直线不限格，不可拐弯、不可越子
                    for (d in arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))) {
                        var pr = r; var pc = c
                        while (true) {
                            val nr = pr + d[0]; val nc = pc + d[1]
                            if (!inBoard(nr, nc)) break
                            if (!isRailEdge(pr, pc, nr, nc)) break
                            val ni = idx(nr, nc)
                            val t = board[ni]
                            if (t == 0) {
                                tryAdd(ni); pr = nr; pc = nc
                            } else {
                                tryAdd(ni) // 只能吃到第一个敌方棋子（行营不在铁路上）
                                break
                            }
                        }
                    }
                }
            }
        }
        return out
    }

    data class MoveResult(
        val capturedFlag: Boolean = false,
        val attackerMovedTo: Int = -1
    )

    /**
     * 执行碰子结算，修改 board：先清空 from，再按官方的炸弹/地雷/军衔规则落子或同归于尽。
     */
    fun applyMove(board: IntArray, move: Move): MoveResult {
        val from = move.from; val to = move.to
        val a = board[from]
        val d = board[to]
        board[from] = 0
        if (d == 0) {
            board[to] = a
            return MoveResult(attackerMovedTo = to)
        }
        if (abs(d) == FLAG) {
            // 任意棋子走到军旗所在大本营即扛旗获胜
            board[to] = a
            return MoveResult(capturedFlag = true, attackerMovedTo = to)
        }
        val ra = abs(a); val rd = abs(d)
        if (ra == BOMB || rd == BOMB) {
            // 炸弹与任何可吃棋子同归于尽（包括撞地雷）
            board[to] = 0
            return MoveResult()
        }
        if (rd == MINE) {
            if (ra == ENGINEER) {
                board[to] = a // 工兵排雷成功并占据
                return MoveResult(attackerMovedTo = to)
            }
            // 其他棋子碰雷阵亡，地雷留在原地
            return MoveResult()
        }
        return when {
            ra > rd -> { board[to] = a; MoveResult(attackerMovedTo = to) }
            ra < rd -> MoveResult() // 攻方阵亡，守方留在原地
            else -> { board[to] = 0; MoveResult() } // 同级同归于尽
        }
    }
}