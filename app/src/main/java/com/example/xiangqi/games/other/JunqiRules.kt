package com.example.xiangqi.games.other

import kotlin.random.Random

/**
 * 大陆军棋（二人陆战棋）官方规则核心：12 行 × 5 列共 60 停靠点，每方 25 子。
 *
 * 棋盘：每方 6 行；靠己方底线第 1 行第 2、4 列为大本营，共 5 个行营呈 X 形，开局全空；
 * 每半场第 2 行与第 6 行是横向铁路，左右两列（第 1、5 列）是贯穿铁路，正中第 3 列穿过中线的一格也是铁路；
 * 中线只有左、中、右三处相通（左/右/中均为铁路）。
 * 走法：公路每次相邻一步；铁路直行不限格（不能拐弯），工兵可沿空铁路任意转弯；行营中的棋子每次只走一步；
 * 军旗、地雷、大本营中的棋子不可移动；行营中的棋子不可被攻击。
 * 吃子：大子吃小子、同级同归于尽；炸弹与任何棋子同归于尽（包括地雷）；地雷只能被工兵排掉；
 * 其余棋子碰地雷阵亡；任意棋子吃到军旗立即获胜；对方无合法着法也获胜。
 *
 * 翻棋模式差异（由参数 flipMode 控制）：
 *  - 只有已经翻开的棋子可以移动；
 *  - 背面暗子不能被攻击，必须先翻开；
 *  - 大本营作为普通点，棋子可以进出；
 *  - 对方 3 颗地雷全部清除后才能攻击/扛走军旗。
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

    /** 相邻两点是否为铁路连接。中线三处相通：左右两列为贯穿铁路，正中第 3 列也是铁路连接。 */
    fun isRailEdge(r1: Int, c1: Int, r2: Int, c2: Int): Boolean {
        if (r1 == r2) {
            if (kotlin.math.abs(c1 - c2) != 1) return false
            return r1 == 1 || r1 == 5 || r1 == 6 || r1 == 10
        }
        if (c1 == c2) {
            if (kotlin.math.abs(r1 - r2) != 1) return false
            if (c1 == 0 || c1 == 4) return minOf(r1, r2) in 1..9
            // 正中列（第 3 列）只有跨中线（第 6 行与第 7 行之间）这一格是铁路
            return c1 == 2 && minOf(r1, r2) == 5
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

    /** 每方 25 枚棋子各类型数量（下标同棋子类型常量）。 */
    val FULL_COUNTS = intArrayOf(
        0, 3, 3, 3, 2, 2, 2, 2, 1, 1, 2, 3, 1
    )

    /** 开局随机布阵（满足官方布阵约束）。 */
    fun initialState(random: Random = Random.Default): IntArray {
        val board = IntArray(N)
        setupSide(board, backRow = 11, secondRow = 10, frontRow = 6, sign = 1, random = random)
        setupSide(board, backRow = 0, secondRow = 1, frontRow = 5, sign = -1, random = random)
        return board
    }

    /** 翻棋开局：50 枚棋子全部混洗后背面朝上随机摆在 50 个非行营点位上（10 个行营空置）。 */
    fun flipInitialState(random: Random = Random.Default): IntArray {
        val pieces = ArrayList<Int>(50)
        for (sign in intArrayOf(1, -1)) {
            for (type in 1..12) repeat(FULL_COUNTS[type]) { pieces.add(sign * type) }
        }
        pieces.shuffle(random)
        val slots = (0 until N).filter { !isCamp(it) }.toMutableList()
        slots.shuffle(random)
        val board = IntArray(N)
        for (k in pieces.indices) board[slots[k]] = pieces[k]
        return board
    }

    /** 暗棋/明棋布阵合法性检查：返回 null 表示合法，否则返回中文错误原因。 */
    fun setupConstraintError(board: IntArray, side: Int): String? {
        if (board.size != N) return "棋盘大小不正确"
        val back = if (side == 1) 11 else 0
        val second = if (side == 1) 10 else 1
        val front = if (side == 1) 6 else 5
        val ownRowRange = if (side == 1) 6..11 else 0..5
        var ownCount = 0
        for (i in 0 until N) {
            val code = board[i]
            if (side(code) != side) continue
            ownCount++
            val t = abs(code)
            val r = i / COLS
            if (r !in ownRowRange) return "棋子必须摆在己方半场"
            when (t) {
                FLAG -> if (r != back || !isHQ(i)) return "军旗必须放在己方大本营"
                MINE -> if (r != back && r != second) return "地雷只能放在己方最后两排"
                BOMB -> if (r == front) return "炸弹不能放在最前排"
            }
            if (isCamp(i)) return "行营开局必须留空"
        }
        if (ownCount != 25) return "每方必须有 25 枚棋子"
        // 兵种数量必须与标准配置一致
        for (t in 1..12) {
            if (board.count { abs(it) == t && side(it) == side } != FULL_COUNTS[t]) return "棋子数量不符合标准配置"
        }
        return null
    }

    /** 布阵阶段交换两枚己方棋子；若交换后违反布阵限制则回滚并返回错误原因。 */
    fun swapSetup(board: IntArray, side: Int, a: Int, b: Int): String? {
        if (a !in 0 until N || b !in 0 until N) return "位置无效"
        if (a == b) return null
        if (side(board[a]) != side || side(board[b]) != side) return "只能交换己方棋子"
        val tmp = board[a]; board[a] = board[b]; board[b] = tmp
        val err = setupConstraintError(board, side)
        if (err != null) {
            val back = board[a]; board[a] = board[b]; board[b] = back
        }
        return err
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

    fun hasCommander(board: IntArray, side: Int): Boolean =
        board.any { side(it) == side && abs(it) == COMMANDER }

    fun hasMine(board: IntArray, side: Int): Boolean =
        board.any { side(it) == side && abs(it) == MINE }

    /** 翻棋中是否存在尚未翻开的棋子。 */
    fun hasHiddenPiece(board: IntArray, shown: BooleanArray): Boolean {
        for (i in 0 until N) if (board[i] != 0 && !shown[i]) return true
        return false
    }

    /**
     * 某方全部合法着法（不含任何近似走法）。
     * @param shown 翻棋模式下各点是否已翻开；仅 flipMode=true 时生效。
     * @param flipMode 翻棋规则：只能移动明子、不可攻击暗子、大本营可进出、对方地雷未清完不可扛旗。
     */
    fun legalMoves(
        board: IntArray, side: Int,
        shown: BooleanArray? = null, flipMode: Boolean = false
    ): List<Move> {
        val out = ArrayList<Move>()
        val enemyHasMine = flipMode && hasMine(board, -side)
        for (from in 0 until N) {
            val code = board[from]
            if (side(code) != side) continue
            if (flipMode && shown != null && !shown[from]) continue
            val a = abs(code)
            if (a == FLAG || a == MINE) continue
            val r = from / COLS; val c = from % COLS
            if (!flipMode && isHQ(r, c)) continue // 明棋/暗棋：大本营中的棋子不可移动；翻棋大本营为普通点
            val seen = HashSet<Int>()

            fun tryAdd(to: Int) {
                val t = board[to]
                if (t != 0) {
                    if (side(t) == side) return
                    if (isCamp(to)) return // 行营中的棋子不可攻击
                    if (flipMode && shown != null && !shown[to]) return // 翻棋：暗子不能被攻击，只能翻开
                    if (flipMode && abs(t) == FLAG && enemyHasMine) return // 对方地雷未清完不可扛旗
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
        val attackerMovedTo: Int = -1,
        /** 翻棋中对方地雷未清完却尝试扛旗：非法动作，棋盘不变。 */
        val illegal: Boolean = false
    )

    /**
     * 执行碰子结算，修改 board：先清空 from，再按官方的炸弹/地雷/军衔规则落子或同归于尽。
     * @param minesMustBeCleared 翻棋规则：对方尚有地雷时不能攻击军旗。
     */
    fun applyMove(board: IntArray, move: Move, minesMustBeCleared: Boolean = false): MoveResult {
        val from = move.from; val to = move.to
        val a = board[from]
        val d = board[to]
        if (minesMustBeCleared && d != 0 && abs(d) == FLAG && hasMine(board, side(d))) {
            return MoveResult(illegal = true)
        }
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