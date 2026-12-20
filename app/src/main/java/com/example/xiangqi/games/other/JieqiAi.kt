package com.example.xiangqi.games.other

/**
 * 揭棋内置 AI：严格不偷看暗子身份。
 *
 * 旧版只有“走一步 + 对手直接吃子”的浅层修正；新版改为在 [sanitize] 后的公开信息局面上做
 * 迭代加深 Alpha-Beta 搜索（默认 0.6 秒，最深 4 层）：
 *  - 所有未翻开的棋子统一视为通用暗子，评估只按其公开的“原点兵种”给先验价值，绝不读取真实兵种；
 *  - 暗子走完落地后，搜索假设它按原点兵种继续行动（这是双方都能从棋盘公开信息推断出的先验，
 *    不是偷看真实身份），因此可以真正搜索多回合的吃子、将军与反吃；
 *  - 评估包含公开子力、翻子信息收益、兵推进、车炮马中心控制与将帅安危；
 *  - 搜索带时间上限，超时丢弃未完成层，保留上一层完整结果。
 */
object JieqiAi {
    const val UNKNOWN_VALUE = 55
    private val TYPE_VALUE = intArrayOf(0, 100000, 400, 220, 200, 80, 80, 40)
    private const val MATE = 500_000
    private const val INF = 2_000_000
    private const val MAX_DEPTH = 4

    private class SearchAbort : RuntimeException(null, null, false, false)

    fun sanitize(state: JieqiRules.State): JieqiRules.State {
        val b = state.board.copyOf()
        val rev = state.revealed.copyOf()
        for (i in 0 until JieqiRules.N) {
            val code = b[i]
            if (code != 0 && !rev[i]) {
                b[i] = if (JieqiRules.side(code) == 1) 7 else 17
            }
        }
        // origin 仍需保留，暗子的第一步按原点位兵种行动。
        return JieqiRules.State(b, rev, state.origin.copyOf())
    }

    private fun knownValue(code: Int, revealed: Boolean, originType: Int): Int {
        if (revealed) return TYPE_VALUE[JieqiRules.type(code)]
        // 暗子不知道真实兵种：只看公开的原点位做少量先验，绝不读取 code 中的真实类型。
        val prior = when (originType) {
            JieqiRules.ROOK -> 26
            JieqiRules.CANNON -> 20
            JieqiRules.HORSE -> 18
            JieqiRules.KING -> 0
            else -> 8
        }
        return UNKNOWN_VALUE + prior
    }

    private fun centerBonus(r: Int, c: Int): Int =
        (4 - kotlin.math.abs(r - 4) - kotlin.math.abs(c - 4)).coerceAtLeast(0) * 2

    fun bestMove(state: JieqiRules.State, side: Int = 2): Pair<Int, Int>? = bestMove(state, side, 600L)

    fun bestMove(state: JieqiRules.State, side: Int, timeMs: Long): Pair<Int, Int>? {
        val shadow = sanitize(state)
        val deadline = System.nanoTime() + timeMs.coerceAtLeast(20L) * 1_000_000L
        val searcher = Searcher(shadow, deadline)
        val rootMoves = searcher.legalMoves(shadow, side)
        if (rootMoves.isEmpty()) return null
        val orderedRoot = searcher.orderMoves(shadow, rootMoves, side)
        var best = orderedRoot[0]
        try {
            for (depth in 1..MAX_DEPTH) {
                var alpha = -INF
                var iterBest: Pair<Int, Int>? = null
                var iterScore = -INF
                val ordered = if (depth == 1) orderedRoot else listOf(best) + orderedRoot.filter { it != best }
                for (m in ordered) {
                    if (depth > 1 && System.nanoTime() > deadline) throw SearchAbort()
                    val saved = searcher.apply(shadow, m.first, m.second)
                    val capturedKing = searcher.capturedKing(saved.captured, side)
                    val sc = if (capturedKing) MATE - 1
                    else -searcher.negamax(shadow, 3 - side, depth - 1, 1, -INF, -alpha)
                    searcher.undo(shadow, m.first, m.second, saved)
                    if (sc > iterScore) { iterScore = sc; iterBest = m }
                    if (sc > alpha) alpha = sc
                }
                if (iterBest != null) best = iterBest
                if (System.nanoTime() > deadline) break
                if (depth >= MAX_DEPTH) break
            }
        } catch (_: SearchAbort) {
            // 丢弃未完成的一层，保留上一层完整结果
        }
        return best
    }

    private class Saved(
        val from: Int, val to: Int,
        val fromCode: Int, val fromRev: Boolean,
        val toCode: Int, val toRev: Boolean,
        val captured: Int
    )

    private class Searcher(val root: JieqiRules.State, val deadline: Long) {
        var nodes = 0

        fun tick() {
            nodes++
            if ((nodes and 127) == 0 && System.nanoTime() > deadline) throw SearchAbort()
        }

        fun capturedKing(captured: Int, bySide: Int): Boolean =
            captured != 0 && JieqiRules.type(captured) == JieqiRules.KING && JieqiRules.side(captured) != bySide

        /**
         * 在公开信息局面上落子：若原棋子是暗子，则翻开的假设兵种取其公开原点兵种；
         * 返回落子前信息，供 undo 完整恢复（不修改真实棋盘）。
         */
        fun apply(st: JieqiRules.State, from: Int, to: Int): Saved {
            val code = st.board[from]
            val hidden = !st.revealed[from]
            val saved = Saved(from, to, code, st.revealed[from], st.board[to], st.revealed[to], st.board[to])
            st.board[from] = 0
            st.revealed[from] = false
            val placed = if (hidden) JieqiRules.side(code) * st.origin[from] else code
            st.board[to] = placed
            st.revealed[to] = true
            return saved
        }

        fun undo(st: JieqiRules.State, from: Int, to: Int, saved: Saved) {
            st.board[from] = saved.fromCode
            st.revealed[from] = saved.fromRev
            st.board[to] = saved.toCode
            st.revealed[to] = saved.toRev
        }

        /** 合法着法：用原位/公开假设棋子走法生成，并过滤送将；吃对方将帅直接合法。 */
        fun legalMoves(st: JieqiRules.State, side: Int): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            val enemyKing = if (side == 1) 10 + JieqiRules.KING else JieqiRules.KING
            for (from in 0 until JieqiRules.N) {
                val code = st.board[from]
                if (code == 0 || JieqiRules.side(code) != side) continue
                val targets = JieqiRules.pieceTargets(st, from)
                for (to in targets) {
                    if (st.board[to] == enemyKing) { out.add(from to to); continue }
                    val saved = apply(st, from, to)
                    val ok = !JieqiRules.inCheck(st, side)
                    undo(st, from, to, saved)
                    if (ok) out.add(from to to)
                }
            }
            return out
        }

        fun orderMoves(st: JieqiRules.State, moves: List<Pair<Int, Int>>, side: Int): List<Pair<Int, Int>> {
            if (moves.size <= 1) return moves
            return moves.sortedByDescending { (from, to) ->
                val target = st.board[to]
                val mover = st.board[from]
                var sc = quickMoveScore(st, from, to, side)
                if (target != 0) {
                    val tv = knownValue(target, st.revealed[to], st.origin[to])
                    val mv = knownValue(mover, st.revealed[from], st.origin[from])
                    sc += tv * 3 - mv
                    if (JieqiRules.type(target) == JieqiRules.KING && JieqiRules.side(target) != side) sc += 1_000_000
                }
                if (!st.revealed[from]) sc += 30 // 翻暗子获得信息，优先一点
                sc
            }
        }

        private fun quickMoveScore(st: JieqiRules.State, from: Int, to: Int, side: Int): Int {
            val mover = st.board[from]
            val hidden = !st.revealed[from]
            val mt = if (hidden) st.origin[from] else JieqiRules.type(mover)
            val tr = to / JieqiRules.COLS
            val tc = to % JieqiRules.COLS
            var sc = 0
            if (mt == JieqiRules.PAWN) {
                val adv = if (side == 2) tr else (JieqiRules.ROWS - 1 - tr)
                sc += adv * 4
                if (adv >= 5) sc += 14
            } else if (mt == JieqiRules.ROOK || mt == JieqiRules.CANNON || mt == JieqiRules.HORSE) {
                sc += centerBonus(tr, tc) * 2
            }
            sc += centerBonus(tr, tc) / 2
            return sc
        }

        fun negamax(st: JieqiRules.State, side: Int, depth: Int, ply: Int, alpha0: Int, beta: Int): Int {
            tick()
            val moves = legalMoves(st, side)
            if (moves.isEmpty()) return -(MATE - ply)
            if (depth <= 0) return evaluate(st, side)
            var alpha = alpha0
            val ordered = orderMoves(st, moves, side)
            for (m in ordered) {
                val saved = apply(st, m.first, m.second)
                val capturedEnemyKing = saved.captured != 0 &&
                    JieqiRules.side(saved.captured) != side &&
                    JieqiRules.type(saved.captured) == JieqiRules.KING
                val sc = if (capturedEnemyKing) MATE - (ply + 1)
                else -negamax(st, 3 - side, depth - 1, ply + 1, -beta, -alpha)
                undo(st, m.first, m.second, saved)
                if (sc >= beta) return beta
                if (sc > alpha) alpha = sc
            }
            return alpha
        }

        /** 公开信息局面评估（side 视角）：不读取任何暗子的真实身份。 */
        private fun evaluate(st: JieqiRules.State, side: Int): Int {
            var score = 0
            val opp = 3 - side
            for (i in 0 until JieqiRules.N) {
                val code = st.board[i]
                if (code == 0) continue
                val s = JieqiRules.side(code)
                val revealed = st.revealed[i]
                val originType = st.origin[i]
                var v = knownValue(code, revealed, originType)
                val r = i / JieqiRules.COLS
                val c = i % JieqiRules.COLS
                if (revealed) {
                    val t = JieqiRules.type(code)
                    when (t) {
                        JieqiRules.PAWN -> {
                            val adv = if (s == 2) r else (JieqiRules.ROWS - 1 - r)
                            v += adv * 4
                            if (adv >= 5) v += 14
                        }
                        JieqiRules.ROOK, JieqiRules.CANNON, JieqiRules.HORSE ->
                            v += centerBonus(r, c) * 2
                        JieqiRules.KING -> {
                            // 将帅留在九宫且靠中间略安全
                            v += if (c == 4) 12 else if (c in 3..5) 4 else -8
                        }
                        else -> v += centerBonus(r, c) / 3
                    }
                } else {
                    // 暗子只看公开原点：兵种未明时给很小的中心/推进倾向
                    if (originType == JieqiRules.PAWN) {
                        val adv = if (s == 2) r else (JieqiRules.ROWS - 1 - r)
                        v += adv * 2
                    } else {
                        v += centerBonus(r, c) / 3
                    }
                }
                score += if (s == side) v else -v
            }
            // 己方将帅是否被将军（仅作轻量风险提示；终局由无合法着法/吃将判断）。
            if (JieqiRules.inCheck(st, side)) score -= 55
            if (JieqiRules.inCheck(st, opp)) score += 35
            // 轮到我方走棋的微小先手分。
            score += 4
            return score
        }
    }
}