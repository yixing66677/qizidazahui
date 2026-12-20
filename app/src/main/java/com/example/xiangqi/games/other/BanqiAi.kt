package com.example.xiangqi.games.other

import java.util.Random

/**
 * 翻棋内置本地 AI。
 *
 * 普通模式不读取暗格里的真实棋子：每次把「从公开信息推导出的剩余暗子池」随机填入暗格，
 * 在若干个采样局面上分别评估走法并取平均（确定性采样，避免偷看底牌）。
 * 上帝版则把当前 pool 的剩余棋子随机填入其他暗格来评估。
 */
object BanqiAi {

    private val VALUES = intArrayOf(0, 45, 95, 110, 160, 110, 120, 220)
    private val DIRS = arrayOf(intArrayOf(-1, 0), intArrayOf(1, 0), intArrayOf(0, -1), intArrayOf(0, 1))

    fun pieceValue(type: Int): Int = if (type in VALUES.indices) VALUES[type] else 0

    fun chooseMove(state0: BanqiState, seat: Int, level: Int): BanqiMove? {
        val base = BanqiRules.legalMoves(state0, seat)
        if (base.isEmpty()) return null
        val lv = level.coerceIn(0, 2)
        val hiddenCount = state0.hidden.count { it }
        val rng = Random(0x5EED2026L + state0.turn * 17L + seat * 131L + state0.quietPlies * 7L + lv * 1009L + hiddenCount * 31L)

        // 首翻定色前只能翻子：优先选靠中间的位置
        if (state0.sideOf[seat] == 0) {
            val flips = base.filter { it.isFlip }
            if (flips.isEmpty()) return null
            val center = intArrayOf(1 * 4 + 1, 1 * 4 + 2, 2 * 4 + 1, 2 * 4 + 2, 0, 3, 28, 31)
            val hiddenSet = flips.map { it.from }.toSet()
            val cell = center.firstOrNull { it in hiddenSet } ?: flips[rng.nextInt(flips.size)].from
            val code = if (state0.isGod) bestGodReveal(state0, seat) else 0
            if (state0.isGod && code == 0) return null
            return BanqiMove(from = cell, isFlip = true, revealCode = code)
        }

        val godPick = if (state0.isGod) bestGodReveal(state0, seat) else 0
        if (state0.isGod && godPick == 0) return null

        val nonFlips = base.filter { !it.isFlip }
        val flips = base.filter { it.isFlip }
        val chosenFlips = if (flips.size <= 10) flips else pickFlipCandidates(state0, seat, flips, 10, rng)
        val candidates = ArrayList<BanqiMove>(nonFlips.size + chosenFlips.size)
        candidates.addAll(nonFlips)
        candidates.addAll(chosenFlips)
        if (candidates.isEmpty()) return null

        val samples = when (lv) {
            0 -> 1
            1 -> 2
            else -> 4
        }
        val scores = DoubleArray(candidates.size)

        for (ci in candidates.indices) {
            val root = candidates[ci]
            var total = 0.0
            for (si in 0 until samples) {
                val fixedCell = if (state0.isGod && root.isFlip) root.from else -1
                val world = sampleWorld(state0, rng, fixedCell, godPick)
                val after = world.copy()
                val applied = if (state0.isGod && root.isFlip) root.copy(revealCode = godPick) else root
                if (!BanqiRules.applyMove(after, applied, validate = false)) {
                    total += -1_000_000_000.0
                    continue
                }
                val value = when {
                    after.winner != -1 -> terminalValue(after, seat)
                    lv == 0 -> evaluateWorld(after, seat) + (rng.nextDouble() - 0.5) * 12.0
                    else -> {
                        val replies = BanqiRules.legalMoves(after, 1 - seat)
                        if (replies.isEmpty()) {
                            1_000_000.0
                        } else {
                            val replyList = if (replies.size > 28) pickReplyCandidates(after, replies, 28, rng) else replies
                            var worst = 1e18
                            for (rep in replyList) {
                                val afterRep = after.copy()
                                if (!BanqiRules.applyMove(afterRep, rep, validate = false)) continue
                                val v = if (afterRep.winner != -1) terminalValue(afterRep, seat) else evaluateWorld(afterRep, seat)
                                if (v < worst) worst = v
                            }
                            if (worst > 1e17) evaluateWorld(after, seat) else worst
                        }
                    }
                }
                total += value
            }
            scores[ci] = total / samples
        }

        var bestIdx = 0
        for (i in 1 until candidates.size) {
            if (scores[i] > scores[bestIdx]) bestIdx = i
        }
        val best = candidates[bestIdx]
        return if (state0.isGod && best.isFlip) best.copy(revealCode = godPick) else best
    }

    /** 上帝版里 AI 自选翻开的棋子：优先己方剩余最大子，没有己方子时翻对方最小子。 */
    private fun bestGodReveal(state: BanqiState, seat: Int): Int {
        if (state.pool.isEmpty()) return 0
        val mySide = state.sideOf[seat]
        if (mySide == 0) {
            return state.pool.maxByOrNull { pieceValue(BanqiRules.type(it)) }!!
        }
        val own = state.pool.filter { BanqiRules.side(it) == mySide }
        if (own.isNotEmpty()) return own.maxByOrNull { pieceValue(BanqiRules.type(it)) }!!
        return state.pool.minByOrNull { pieceValue(BanqiRules.type(it)) }!!
    }

    /** 构造一个不偷看底牌的采样局面：把公开可推导的剩余池随机分配给暗格。 */
    private fun sampleWorld(state: BanqiState, rng: Random, fixedCell: Int, fixedCode: Int): BanqiState {
        val w = state.copy()
        w.isGod = false
        w.pool.clear()
        val pool = BanqiRules.unseenCodes(state).toMutableList()
        if (fixedCell in 0 until BanqiRules.CELLS && fixedCode > 0 && w.hidden[fixedCell]) {
            val idx = pool.indexOf(fixedCode)
            if (idx >= 0) pool.removeAt(idx)
            w.piece[fixedCell] = fixedCode
            pool.shuffle(rng)
            var k = 0
            for (i in 0 until BanqiRules.CELLS) {
                if (w.hidden[i] && i != fixedCell) {
                    w.piece[i] = if (k < pool.size) pool[k++] else 0
                }
            }
        } else {
            pool.shuffle(rng)
            var k = 0
            for (i in 0 until BanqiRules.CELLS) {
                if (w.hidden[i]) {
                    w.piece[i] = if (k < pool.size) pool[k++] else 0
                }
            }
        }
        return w
    }

    private fun pickFlipCandidates(
        state: BanqiState,
        seat: Int,
        flips: List<BanqiMove>,
        limit: Int,
        rng: Random
    ): List<BanqiMove> {
        val mySide = state.sideOf[seat]
        val scored = flips.map { mv ->
            val r = BanqiRules.row(mv.from)
            val c = BanqiRules.col(mv.from)
            var sc = rng.nextDouble() * 3.0
            if (c == 1 || c == 2) sc += 2.0
            if (r in 3..4) sc += 1.5 else if (r == 2 || r == 5) sc += 0.5
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                val j = nr * BanqiRules.COLS + nc
                if (!state.hidden[j] && state.piece[j] > 0) {
                    sc += if (BanqiRules.side(state.piece[j]) == mySide) 0.4 else 1.2
                }
            }
            mv to sc
        }
        return scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    private fun pickReplyCandidates(
        state: BanqiState,
        replies: List<BanqiMove>,
        limit: Int,
        rng: Random
    ): List<BanqiMove> {
        val caps = ArrayList<BanqiMove>()
        val others = ArrayList<BanqiMove>()
        for (m in replies) {
            if (!m.isFlip && state.piece[m.to] > 0) caps.add(m) else others.add(m)
        }
        val out = ArrayList<BanqiMove>(limit)
        for (m in caps) {
            if (out.size >= limit) break
            out.add(m)
        }
        if (out.size < limit) {
            others.shuffle(rng)
            val need = limit - out.size
            for (i in 0 until minOf(need, others.size)) out.add(others[i])
        }
        return out
    }

    private fun terminalValue(state: BanqiState, seat: Int): Double {
        return when (state.winner) {
            seat -> 1_000_000.0
            2 -> 0.0
            else -> -1_000_000.0
        }
    }

    /** 在采样局面（所有暗格已填入身份）上评估 seat 的分数。 */
    private fun evaluateWorld(state: BanqiState, seat: Int): Double {
        if (state.winner != -1) return terminalValue(state, seat)
        val mySide = state.sideOf[seat]
        if (mySide == 0) return 0.0

        var score = 0.0
        for (i in 0 until BanqiRules.CELLS) {
            val code = state.piece[i]
            if (code <= 0) continue
            val sd = BanqiRules.side(code)
            val t = BanqiRules.type(code)
            var v = pieceValue(t).toDouble()
            if (!state.hidden[i]) {
                val r = BanqiRules.row(i)
                val c = BanqiRules.col(i)
                if (c == 1 || c == 2) v += 3.0
                if (r in 3..4) v += 3.0 else if (r == 2 || r == 5) v += 1.0
            }
            score += if (sd == mySide) v else -v
        }

        // 明子机动性差
        val myMob = BanqiRules.legalMoves(state, seat).count { !it.isFlip }
        val oppMob = BanqiRules.legalMoves(state, 1 - seat).count { !it.isFlip }
        score += (myMob - oppMob) * 2.0

        // 相邻威胁的小加权（炮的隔子跳吃另行由搜索体现）
        for (i in 0 until BanqiRules.CELLS) {
            if (state.hidden[i] || state.piece[i] <= 0) continue
            val a = state.piece[i]
            if (BanqiRules.side(a) != mySide) continue
            val r = BanqiRules.row(i)
            val c = BanqiRules.col(i)
            for (d in DIRS) {
                val nr = r + d[0]
                val nc = c + d[1]
                if (nr !in 0 until BanqiRules.ROWS || nc !in 0 until BanqiRules.COLS) continue
                val j = nr * BanqiRules.COLS + nc
                if (state.hidden[j] || state.piece[j] <= 0) continue
                val b = state.piece[j]
                if (BanqiRules.side(b) == mySide) continue
                if (BanqiRules.canCapture(b, a)) score -= pieceValue(BanqiRules.type(a)) * 0.12
                if (BanqiRules.canCapture(a, b)) score += pieceValue(BanqiRules.type(b)) * 0.08
            }
        }
        return score
    }
}