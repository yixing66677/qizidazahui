package com.example.xiangqi.games.other

import java.util.Random

/** 一步翻棋操作：翻开暗子，或移动/吃子。 */
data class BanqiMove(
    val from: Int,
    val to: Int = -1,
    val isFlip: Boolean = false,
    val revealCode: Int = 0
)

/**
 * 翻棋（暗棋）规则核心：4 列 × 8 行，共 32 枚中国象棋棋子。
 *
 * 棋子编码：side * 8 + type。
 * side：1 = 红方，2 = 黑方。
 * type：1 兵/卒，2 炮/砲，3 马，4 车，5 相/象，6 仕/士，7 帅/将。
 *
 * 普通模式开局把 32 枚棋子随机扣放；上帝版（isGod = true）暗格不预置身份，
 * 翻开时从公共剩余池 pool 中自选一枚放入并从池中移除。
 */
class BanqiState(
    var isGod: Boolean,
    val firstSeat: Int = 0
) {
    val piece = IntArray(BanqiRules.CELLS)
    val hidden = BooleanArray(BanqiRules.CELLS)
    var turn: Int = firstSeat
    /** sideOf[seat]：0 未定，1 红，2 黑。标准玩法首次翻子后确定；固定红先/黑先时开局即确定。 */
    val sideOf = IntArray(2)
    var quietPlies: Int = 0
    /** -1 进行中，0/1 座位号获胜，2 和棋。 */
    var winner: Int = -1
    val capturedRed = ArrayList<Int>()
    val capturedBlack = ArrayList<Int>()
    /** 上帝版公共剩余棋子池；普通模式为空，由已公开信息推导。 */
    val pool = ArrayList<Int>()

    fun copy(): BanqiState {
        val s = BanqiState(isGod, firstSeat)
        System.arraycopy(piece, 0, s.piece, 0, BanqiRules.CELLS)
        System.arraycopy(hidden, 0, s.hidden, 0, BanqiRules.CELLS)
        s.turn = turn
        System.arraycopy(sideOf, 0, s.sideOf, 0, 2)
        s.quietPlies = quietPlies
        s.winner = winner
        s.capturedRed.addAll(capturedRed)
        s.capturedBlack.addAll(capturedBlack)
        s.pool.addAll(pool)
        return s
    }
}

object BanqiRules {
    const val COLS = 4
    const val ROWS = 8
    const val CELLS = COLS * ROWS

    const val SOLDIER = 1
    const val CANNON = 2
    const val HORSE = 3
    const val CHARIOT = 4
    const val ELEPHANT = 5
    const val ADVISOR = 6
    const val GENERAL = 7

    /** 连续 120 个半回合无翻子、无吃子判和。 */
    const val DRAW_PLIES = 120

    private val RED_NAMES = arrayOf("", "兵", "炮", "馬", "車", "相", "仕", "帥")
    private val BLACK_NAMES = arrayOf("", "卒", "砲", "馬", "車", "象", "士", "將")
    private val COUNTS = intArrayOf(0, 5, 2, 2, 2, 2, 2, 1)
    private val DIRS = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))

    fun code(side: Int, type: Int): Int = side * 8 + type
    fun side(code: Int): Int = if (code <= 0) 0 else code / 8
    fun type(code: Int): Int = if (code <= 0) 0 else code % 8

    fun pieceName(code: Int): String {
        if (code <= 0) return ""
        val s = side(code)
        val t = type(code)
        if (t !in 1..7) return ""
        return if (s == 1) RED_NAMES[t] else BLACK_NAMES[t]
    }

    fun sideName(side: Int): String = when (side) {
        1 -> "红方"
        2 -> "黑方"
        else -> "未定"
    }

    fun fullSet(): List<Int> {
        val out = ArrayList<Int>(32)
        for (s in 1..2) {
            for (t in 1..7) {
                repeat(COUNTS[t]) { out.add(code(s, t)) }
            }
        }
        return out
    }

    fun row(cell: Int): Int = cell / COLS
    fun col(cell: Int): Int = cell % COLS
    fun cellName(cell: Int): String = "第${row(cell) + 1}行第${col(cell) + 1}列"

    /**
     * @param firstSide 先手方执色：0 = 翻子定色（标准暗棋），1 = 红先，2 = 黑先。
     *                  固定红先/黑先时，先手座位执 firstSide，另一方执另一色。
     */
    fun newNormal(firstSeat: Int, rng: Random = Random(), firstSide: Int = 0): BanqiState {
        val s = BanqiState(isGod = false, firstSeat = firstSeat)
        val codes = fullSet().toMutableList()
        codes.shuffle(rng)
        for (i in 0 until CELLS) {
            s.piece[i] = codes[i]
            s.hidden[i] = true
        }
        s.turn = firstSeat
        presetSides(s, firstSeat, firstSide)
        return s
    }

    fun newGod(firstSeat: Int, firstSide: Int = 0): BanqiState {
        val s = BanqiState(isGod = true, firstSeat = firstSeat)
        s.hidden.fill(true)
        s.pool.addAll(fullSet())
        s.turn = firstSeat
        presetSides(s, firstSeat, firstSide)
        return s
    }

    private fun presetSides(s: BanqiState, firstSeat: Int, firstSide: Int) {
        if (firstSide != 1 && firstSide != 2) return
        val seat = if (firstSeat in 0..1) firstSeat else 0
        s.sideOf[seat] = firstSide
        s.sideOf[1 - seat] = 3 - firstSide
    }

    /**
     * 从未公开信息可推导出的剩余暗子池（不读取普通模式暗格里的真实身份）。
     * 上帝版下与 state.pool 的多重集合一致。
     */
    fun unseenCodes(state: BanqiState): List<Int> {
        val counts = IntArray(32)
        for (c in fullSet()) counts[c]++
        for (i in 0 until CELLS) {
            if (!state.hidden[i] && state.piece[i] > 0) counts[state.piece[i]]--
        }
        for (c in state.capturedRed) if (c in counts.indices) counts[c]--
        for (c in state.capturedBlack) if (c in counts.indices) counts[c]--
        val out = ArrayList<Int>()
        for (c in counts.indices) {
            repeat(counts[c].coerceAtLeast(0)) { out.add(c) }
        }
        return out
    }

    /** 相邻格吃子等级规则（不含炮的隔子跳吃）。 */
    fun canCapture(attackerCode: Int, targetCode: Int): Boolean {
        if (attackerCode <= 0 || targetCode <= 0) return false
        if (side(attackerCode) == side(targetCode)) return false
        val a = type(attackerCode)
        val t = type(targetCode)
        if (a == CANNON) return false
        if (a == SOLDIER) return t == SOLDIER || t == GENERAL
        if (a == GENERAL) return t != SOLDIER
        return a >= t
    }

    fun legalMoves(state: BanqiState, seat: Int): List<BanqiMove> {
        if (state.winner != -1) return emptyList()
        val out = ArrayList<BanqiMove>()
        // 每回合都可以选择翻开一枚暗子（上帝版由调用方在气泡里补 revealCode）
        for (i in 0 until CELLS) {
            if (state.hidden[i]) out.add(BanqiMove(from = i, isFlip = true))
        }
        val mySide = state.sideOf[seat]
        if (mySide == 0) return out
        for (i in 0 until CELLS) {
            if (state.hidden[i] || state.piece[i] == 0) continue
            val myCode = state.piece[i]
            if (side(myCode) != mySide) continue
            val r = row(i)
            val c = col(i)
            // 车/马/炮/兵/仕/相/帅：平移都只能走相邻一格
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until ROWS || nc !in 0 until COLS) continue
                val j = nr * COLS + nc
                if (state.hidden[j]) continue // 暗子阻挡且不可吃
                val target = state.piece[j]
                if (target == 0) {
                    out.add(BanqiMove(from = i, to = j))
                } else if (side(target) != mySide && canCapture(myCode, target)) {
                    out.add(BanqiMove(from = i, to = j))
                }
            }
            // 炮：隔恰好一枚炮架跳吃其后第一枚已翻开的敌方明子
            if (type(myCode) == CANNON) {
                for (d in DIRS) {
                    var nr = r + d[0]
                    var nc = c + d[1]
                    var screenFound = false
                    while (nr in 0 until ROWS && nc in 0 until COLS) {
                        val j = nr * COLS + nc
                        val occupied = state.hidden[j] || state.piece[j] != 0
                        if (occupied) {
                            if (!screenFound) {
                                screenFound = true
                            } else {
                                if (!state.hidden[j] && state.piece[j] != 0 && side(state.piece[j]) != mySide) {
                                    out.add(BanqiMove(from = i, to = j))
                                }
                                break
                            }
                        }
                        nr += d[0]
                        nc += d[1]
                    }
                }
            }
        }
        return out
    }

    /**
     * 执行一步棋。validate = false 用于 AI 搜索内部已确认合法的着法以提升速度。
     * 返回是否执行成功。
     */
    fun applyMove(state: BanqiState, move: BanqiMove, validate: Boolean = true): Boolean {
        if (state.winner != -1) return false
        val seat = state.turn
        if (move.isFlip) {
            val cell = move.from
            if (cell !in 0 until CELLS || !state.hidden[cell]) return false
            val code: Int
            if (state.isGod) {
                code = move.revealCode
                if (code <= 0 || !state.pool.remove(code)) return false
            } else {
                code = state.piece[cell]
                if (code <= 0) return false
            }
            state.piece[cell] = code
            state.hidden[cell] = false
            if (state.sideOf[seat] == 0) {
                val sd = side(code)
                state.sideOf[seat] = sd
                state.sideOf[1 - seat] = 3 - sd
            }
            state.quietPlies = 0
            state.turn = 1 - seat
            finishTurn(state)
            return true
        }

        val from = move.from
        val to = move.to
        if (from !in 0 until CELLS || to !in 0 until CELLS) return false
        if (validate) {
            val ok = legalMoves(state, seat).any { !it.isFlip && it.from == from && it.to == to }
            if (!ok) return false
        }
        val moved = state.piece[from]
        if (moved <= 0 || state.hidden[from]) return false
        val target = state.piece[to]
        if (state.hidden[to]) return false
        state.piece[to] = moved
        state.piece[from] = 0
        if (target > 0) {
            if (side(target) == 1) state.capturedRed.add(target) else state.capturedBlack.add(target)
            state.quietPlies = 0
        } else {
            state.quietPlies += 1
        }
        state.turn = 1 - seat
        finishTurn(state)
        return true
    }

    private fun finishTurn(state: BanqiState) {
        // 无子可动应优先于步数和棋：若恰好走到第 120 个安静半回合并困死对手，仍算获胜。
        if (legalMoves(state, state.turn).isEmpty()) {
            state.winner = 1 - state.turn
            return
        }
        if (state.quietPlies >= DRAW_PLIES) {
            state.winner = 2
        }
    }

    fun describeMove(state: BanqiState, move: BanqiMove): String {
        if (move.isFlip) {
            val extra = if (state.isGod && move.revealCode != 0) "「${pieceName(move.revealCode)}」" else ""
            return "翻开${cellName(move.from)}$extra"
        }
        val code = state.piece[move.from]
        val target = state.piece[move.to]
        val eat = if (target > 0) "，吃 ${pieceName(target)}" else ""
        return "${pieceName(code)} ${cellName(move.from)} → ${cellName(move.to)}$eat"
    }
}