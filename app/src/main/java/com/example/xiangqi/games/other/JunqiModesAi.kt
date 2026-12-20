package com.example.xiangqi.games.other

import kotlin.random.Random

/** 军棋各模式共用的子力基础价值。 */
private val JQ_BASE_VALUE = intArrayOf(
    0, 90, 70, 110, 160, 220, 300, 450, 700, 900, 190, 135, 0
)

/**
 * 暗棋 AI（不偷看未探明的对方棋子）：
 *  - 己方棋子与已经亮明的敌方棋子按真实军衔计算；
 *  - 攻击背面敌子时，按标准 25 子配置的概率分布计算期望结果（不计军旗，避免 AI 靠“赌旗”乱碰）；
 *  - 当前为一层期望搜索 + 局面评估（推进、行营、大本营困子、军旗防守/进攻）；
 *  - 人类提示与电脑走棋共用同一函数，只是 side 与“敌方已知掩码”不同。
 */
object JunqiHiddenAi {
    private const val MATE = 1_000_000
    private const val UNKNOWN_VALUE = 120

    fun bestMove(
        board: IntArray,
        side: Int,
        enemyKnown: BooleanArray,
        timeMs: Long = 600L
    ): JunqiRules.Move? {
        val moves = JunqiRules.legalMoves(board, side)
        if (moves.isEmpty()) return null
        val enemy = -side
        // 未知敌子的可能类型与权重（按标准配置；排除军旗，避免赌旗）
        val weights = IntArray(13) { t -> if (t == JunqiRules.FLAG) 0 else JunqiRules.FULL_COUNTS[t] }
        val totalW = weights.sum().coerceAtLeast(1)
        var best: JunqiRules.Move? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (m in moves) {
            val target = board[m.to]
            val score = if (target == 0 || enemyKnown[m.to]) {
                val nb = board.copyOf()
                val res = JunqiRules.applyMove(nb, m)
                if (res.capturedFlag) MATE.toDouble()
                else eval(nb, side, knownAfterMove(enemyKnown, m, nb, side)).toDouble()
            } else {
                var sum = 0.0
                for (t in 1..11) {
                    val w = weights[t]
                    if (w <= 0) continue
                    val nb = board.copyOf()
                    nb[m.to] = enemy * t
                    val res = JunqiRules.applyMove(nb, m)
                    val known = knownAfterMove(enemyKnown, m, nb, side)
                    val v = if (res.capturedFlag) MATE else eval(nb, side, known)
                    sum += v.toDouble() * w
                }
                sum / totalW
            }
            if (score > bestScore + 1e-9) {
                bestScore = score
                best = m
            }
        }
        return best
    }

    /** 走子后更新“敌方已知掩码”：目标点若留下敌方棋子，说明碰子后已亮明；移走/己方占据则清除。 */
    private fun knownAfterMove(
        enemyKnown: BooleanArray, m: JunqiRules.Move, boardAfter: IntArray, side: Int
    ): BooleanArray {
        val out = enemyKnown.copyOf()
        out[m.from] = false
        val dest = boardAfter[m.to]
        out[m.to] = dest != 0 && JunqiRules.side(dest) == -side
        return out
    }

    private fun eval(board: IntArray, side: Int, enemyKnown: BooleanArray): Int {
        val enemy = -side
        var score = 0
        var enemyFlag = -1
        var ownFlag = -1
        for (i in board.indices) {
            val code = board[i]
            if (code == 0) continue
            val s = JunqiRules.side(code)
            val t = JunqiRules.abs(code)
            if (s == side) {
                var v = JQ_BASE_VALUE[t]
                if (t == JunqiRules.FLAG) {
                    ownFlag = i
                    v = 0
                } else if (t != JunqiRules.MINE) {
                    val r = i / JunqiRules.COLS
                    val adv = if (side == 1) JunqiRules.ROWS - 1 - r else r
                    v += adv * when (t) {
                        JunqiRules.ENGINEER -> 6
                        JunqiRules.PLATOON, JunqiRules.COMPANY -> 3
                        JunqiRules.BOMB -> 3
                        else -> 4
                    }
                    if (JunqiRules.isCamp(i)) v += 18 + if (t >= JunqiRules.BRIGADE) 14 else 0
                    if (JunqiRules.isHQ(i)) v -= 35
                }
                score += v
            } else if (s == enemy) {
                if (enemyKnown[i]) {
                    if (t == JunqiRules.FLAG) enemyFlag = i
                    var v = JQ_BASE_VALUE[t]
                    if (t != JunqiRules.FLAG && t != JunqiRules.MINE) {
                        if (JunqiRules.isCamp(i)) v += 18
                        if (JunqiRules.isHQ(i)) v -= 35
                    }
                    score -= v
                } else {
                    score -= UNKNOWN_VALUE
                }
            }
        }
        // 已知的敌方军旗：越接近越有进攻价值
        if (enemyFlag >= 0) {
            for (i in board.indices) {
                val code = board[i]
                if (JunqiRules.side(code) != side) continue
                val t = JunqiRules.abs(code)
                if (t == JunqiRules.FLAG || t == JunqiRules.MINE) continue
                val dist = kotlin.math.abs(i / JunqiRules.COLS - enemyFlag / JunqiRules.COLS) +
                    kotlin.math.abs(i % JunqiRules.COLS - enemyFlag % JunqiRules.COLS)
                score += (9 - dist).coerceAtLeast(0) * 2
            }
        }
        // 己方军旗附近的守子加成
        if (ownFlag >= 0) {
            var guards = 0
            for (i in board.indices) {
                val code = board[i]
                if (JunqiRules.side(code) != side) continue
                val t = JunqiRules.abs(code)
                if (t == JunqiRules.FLAG) continue
                val dist = kotlin.math.abs(i / JunqiRules.COLS - ownFlag / JunqiRules.COLS) +
                    kotlin.math.abs(i % JunqiRules.COLS - ownFlag % JunqiRules.COLS)
                if (dist <= 2) guards++
            }
            score += guards * 5
            if (guards == 0) score -= 40
        }
        return score + 4
    }
}

/**
 * 翻棋 AI：
 *  - 只基于已经翻开的明子做决策，不读取任何暗子的真实身份；
 *  - 每回合在“翻开一枚暗子”与“移动己方一枚明子”之间二选一；
 *  - 明子对明子的吃子、炸弹、地雷、扛旗结果均按真实翻棋规则结算；
 *  - 局面评估包含子力、推进、行营安全、已知军旗的进攻与防守。
 */
object JunqiFlipAi {
    sealed class FlipAction {
        data class Flip(val pos: Int) : FlipAction()
        data class Move(val move: JunqiRules.Move) : FlipAction()
    }

    private const val MATE = 1_000_000

    fun bestAction(
        board: IntArray,
        shown: BooleanArray,
        side: Int,
        rng: Random = Random.Default
    ): FlipAction? {
        val hidden = ArrayList<Int>()
        for (i in 0 until JunqiRules.N) if (board[i] != 0 && !shown[i]) hidden.add(i)
        val moves = JunqiRules.legalMoves(board, side, shown, flipMode = true)
        if (moves.isEmpty()) {
            return if (hidden.isNotEmpty()) FlipAction.Flip(hidden[rng.nextInt(hidden.size)]) else null
        }
        val baseEval = eval(board, shown, side)
        var bestMove: JunqiRules.Move? = null
        var bestScore = Int.MIN_VALUE
        var ownShown = 0
        for (i in 0 until JunqiRules.N) {
            if (shown[i] && board[i] != 0 && JunqiRules.side(board[i]) == side) ownShown++
        }
        for (m in moves) {
            val nb = board.copyOf()
            val res = JunqiRules.applyMove(nb, m, minesMustBeCleared = true)
            if (res.illegal) continue
            val ns = shown.copyOf()
            ns[m.from] = false
            ns[m.to] = nb[m.to] != 0
            val sc = if (res.capturedFlag) MATE else {
                val enemy = -side
                val enemyCanAct = JunqiRules.hasHiddenPiece(nb, ns) ||
                    JunqiRules.legalMoves(nb, enemy, ns, flipMode = true).isNotEmpty()
                if (!enemyCanAct) MATE - 1 else eval(nb, ns, side)
            }
            if (sc > bestScore) {
                bestScore = sc
                bestMove = m
            }
        }
        if (bestMove != null) {
            if (bestScore >= MATE / 2) return FlipAction.Move(bestMove)
            val gain = bestScore - baseEval
            val revealedCount = shown.count { it }
            val wantFlip = hidden.isNotEmpty() && (
                ownShown == 0 ||
                    gain <= 12 ||
                    (ownShown <= 2 && revealedCount < 8 && gain < 60)
                )
            if (!wantFlip) return FlipAction.Move(bestMove)
            return FlipAction.Flip(hidden[rng.nextInt(hidden.size)])
        }
        return if (hidden.isNotEmpty()) FlipAction.Flip(hidden[rng.nextInt(hidden.size)]) else null
    }

    private fun eval(board: IntArray, shown: BooleanArray, side: Int): Int {
        val enemy = -side
        var score = 0
        var enemyFlag = -1
        var ownFlag = -1
        for (i in board.indices) {
            if (!shown[i]) continue
            val code = board[i]
            if (code == 0) continue
            val s = JunqiRules.side(code)
            val t = JunqiRules.abs(code)
            var v = JQ_BASE_VALUE[t]
            if (t == JunqiRules.FLAG) {
                if (s == side) ownFlag = i else enemyFlag = i
                v = 0
            } else if (t != JunqiRules.MINE) {
                val r = i / JunqiRules.COLS
                val adv = if (s == 1) JunqiRules.ROWS - 1 - r else r
                v += adv * when (t) {
                    JunqiRules.ENGINEER -> 6
                    JunqiRules.PLATOON, JunqiRules.COMPANY -> 3
                    JunqiRules.BOMB -> 3
                    else -> 4
                }
                if (JunqiRules.isCamp(i)) v += 18 + if (t >= JunqiRules.BRIGADE) 14 else 0
            }
            if (s == side) score += v else score -= v
        }
        val enemyFlagAttackable = enemyFlag >= 0 && !JunqiRules.hasMine(board, enemy)
        if (enemyFlagAttackable) {
            for (i in board.indices) {
                if (!shown[i]) continue
                val code = board[i]
                if (JunqiRules.side(code) != side) continue
                val t = JunqiRules.abs(code)
                if (t == JunqiRules.FLAG || t == JunqiRules.MINE) continue
                val dist = kotlin.math.abs(i / JunqiRules.COLS - enemyFlag / JunqiRules.COLS) +
                    kotlin.math.abs(i % JunqiRules.COLS - enemyFlag % JunqiRules.COLS)
                score += (9 - dist).coerceAtLeast(0) * 2
            }
        }
        if (ownFlag >= 0) {
            var guards = 0
            for (i in board.indices) {
                if (!shown[i]) continue
                val code = board[i]
                if (JunqiRules.side(code) != side) continue
                val t = JunqiRules.abs(code)
                if (t == JunqiRules.FLAG) continue
                val dist = kotlin.math.abs(i / JunqiRules.COLS - ownFlag / JunqiRules.COLS) +
                    kotlin.math.abs(i % JunqiRules.COLS - ownFlag % JunqiRules.COLS)
                if (dist <= 2) guards++
            }
            score += guards * 5
        }
        return score + 4
    }
}