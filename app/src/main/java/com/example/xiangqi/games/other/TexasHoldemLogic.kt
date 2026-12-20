package com.example.xiangqi.games.other

import kotlin.random.Random

/** 标准 52 张牌：rank 2..14（14=A），suit 0♠ 1♥ 2♦ 3♣。 */
data class PokerCard(val rank: Int, val suit: Int) {
    val id: Int get() = (rank - 2) * 4 + suit

    companion object {
        fun fullDeck(): List<PokerCard> = (0 until 52).map { fromId(it) }
        fun fromId(id: Int): PokerCard = PokerCard(id / 4 + 2, id % 4)
    }
}

/** 7 张牌取最佳 5 张的牌力评分；分数越大越强，可直接比较大小。 */
object TexasHoldemEval {
    fun rankName(r: Int): String = when (r) { 14 -> "A"; 13 -> "K"; 12 -> "Q"; 11 -> "J"; else -> r.toString() }
    fun suitSymbol(s: Int): String = arrayOf("♠", "♥", "♦", "♣")[s.coerceIn(0, 3)]

    private fun score(cat: Int, vararg ranks: Int): Int {
        var s = cat shl 20
        for (i in ranks.indices) s = s or (ranks[i] shl (16 - i * 4))
        return s
    }

    private fun straightTop(present: BooleanArray): Int {
        var run = 0
        for (r in 14 downTo 2) {
            if (present[r]) {
                run++
                if (run >= 5) return r + 4
            } else run = 0
        }
        // A-2-3-4-5 小顺
        if (present[14] && present[2] && present[3] && present[4] && present[5]) return 5
        return 0
    }

    fun categoryName(score: Int): String = when (score ushr 20) {
        8 -> "同花顺"; 7 -> "四条"; 6 -> "葫芦"; 5 -> "同花"; 4 -> "顺子"
        3 -> "三条"; 2 -> "两对"; 1 -> "一对"; else -> "高牌"
    }

    fun evaluate7(cards: List<PokerCard>): Int {
        val rc = IntArray(15)
        val suitPresent = Array(4) { BooleanArray(15) }
        val suitCount = IntArray(4)
        for (c in cards) {
            rc[c.rank]++
            suitPresent[c.suit][c.rank] = true
            suitCount[c.suit]++
        }
        // 同花顺
        for (s in 0..3) if (suitCount[s] >= 5) {
            val top = straightTop(suitPresent[s])
            if (top > 0) return score(8, top)
        }
        // 四条
        for (r in 14 downTo 2) if (rc[r] == 4) {
            val kicker = (14 downTo 2).first { it != r && rc[it] > 0 }
            return score(7, r, kicker)
        }
        // 葫芦
        var trip = -1
        for (r in 14 downTo 2) if (rc[r] >= 3) { trip = r; break }
        if (trip >= 0) {
            var pair = -1
            for (r in 14 downTo 2) if (r != trip && rc[r] >= 2) { pair = r; break }
            if (pair >= 0) return score(6, trip, pair)
        }
        // 同花
        for (s in 0..3) if (suitCount[s] >= 5) {
            val ranks = ArrayList<Int>(7)
            for (r in 14 downTo 2) if (suitPresent[s][r]) ranks.add(r)
            return score(5, ranks[0], ranks[1], ranks[2], ranks[3], ranks[4])
        }
        // 顺子
        val present = BooleanArray(15) { rc[it] > 0 }
        val st = straightTop(present)
        if (st > 0) return score(4, st)
        // 三条
        if (trip >= 0) {
            val kick = ArrayList<Int>(2)
            for (r in 14 downTo 2) if (r != trip && rc[r] > 0) { kick.add(r); if (kick.size == 2) break }
            return score(3, trip, kick[0], kick[1])
        }
        // 两对 / 一对
        val pairs = ArrayList<Int>(3)
        for (r in 14 downTo 2) if (rc[r] >= 2) pairs.add(r)
        if (pairs.size >= 2) {
            val p1 = pairs[0]; val p2 = pairs[1]
            val kicker = (14 downTo 2).first { it != p1 && it != p2 && rc[it] > 0 }
            return score(2, p1, p2, kicker)
        }
        if (pairs.size == 1) {
            val p = pairs[0]
            val kick = ArrayList<Int>(3)
            for (r in 14 downTo 2) if (r != p && rc[r] > 0) { kick.add(r); if (kick.size == 3) break }
            return score(1, p, kick[0], kick[1], kick[2])
        }
        val high = ArrayList<Int>(5)
        for (r in 14 downTo 2) if (rc[r] > 0) { high.add(r); if (high.size == 5) break }
        return score(0, high[0], high[1], high[2], high[3], high[4])
    }
}

/** 单挑底池结算修正：一方全下后，高于对手可跟总额的未跟注部分必须退回。 */
data class TexasBetFix(
    val pot: Int, val hBet: Int, val aBet: Int, val currentBet: Int,
    val hStack: Int, val aStack: Int
)

object TexasRules {
    /**
     * 只在某一方已经没有筹码（全下）且双方本街下注不等时退回多出的未跟注筹码。
     * - 人类全下但下注少于电脑：电脑多出的部分立刻退回；
     * - 电脑全下但下注少于人类：人类多出的部分立刻退回；
     * - 双方都全下但下注不等：下注多的一方拿回差额，再摊牌。
     */
    fun refundUncalled(
        pot: Int, hBet: Int, aBet: Int, currentBet: Int, hStack: Int, aStack: Int
    ): TexasBetFix {
        if (hBet > aBet && aStack == 0) {
            val diff = hBet - aBet
            return TexasBetFix(pot - diff, aBet, aBet, aBet, hStack + diff, aStack)
        }
        if (aBet > hBet && hStack == 0) {
            val diff = aBet - hBet
            return TexasBetFix(pot - diff, hBet, hBet, hBet, hStack, aStack + diff)
        }
        return TexasBetFix(pot, hBet, aBet, currentBet, hStack, aStack)
    }
}

object TexasHoldemAi {
    /** 用蒙特卡洛随机模拟估算当前胜率（0..1）。 */
    fun winRate(
        hole: List<PokerCard>, community: List<PokerCard>, iterations: Int,
        rng: Random = Random.Default
    ): Double {
        val used = HashSet<Int>()
        for (c in hole) used.add(c.id)
        for (c in community) used.add(c.id)
        val rem = PokerCard.fullDeck().filter { it.id !in used }.map { it.id }.toIntArray()
        val needBoard = (5 - community.size).coerceAtLeast(0)
        val iters = iterations.coerceAtLeast(1)
        var wins = 0.0
        val pool = IntArray(rem.size)
        for (t in 0 until iters) {
            System.arraycopy(rem, 0, pool, 0, rem.size)
            var size = pool.size
            fun draw(): PokerCard {
                val idx = rng.nextInt(size)
                val id = pool[idx]; pool[idx] = pool[size - 1]; size--
                return PokerCard.fromId(id)
            }
            val opp1 = draw(); val opp2 = draw()
            val board = ArrayList<PokerCard>(5)
            board.addAll(community)
            repeat(needBoard) { board.add(draw()) }
            val my7 = ArrayList<PokerCard>(7); my7.addAll(hole); my7.addAll(board)
            val opp7 = ArrayList<PokerCard>(7); opp7.addAll(board); opp7.add(opp1); opp7.add(opp2)
            val a = TexasHoldemEval.evaluate7(my7); val b = TexasHoldemEval.evaluate7(opp7)
            if (a > b) wins += 1.0 else if (a == b) wins += 0.5
        }
        return wins / iters
    }

    enum class Action { FOLD, CALL, RAISE }

    /**
     * 电脑决策：跟注/过牌用 CALL；加注用 RAISE；弃牌用 FOLD。
     * toCall = 需要跟的筹码；pot = 当前底池；canRaise = 还能不能继续加注。
     */
    fun decide(
        hole: List<PokerCard>, community: List<PokerCard>, toCall: Int, pot: Int,
        canRaise: Boolean, stack: Int, raiseCount: Int, level: Int, rng: Random = Random.Default
    ): Action {
        if (stack <= 0) return Action.CALL
        val iters = when (level) { 0 -> 100; 2 -> 500; else -> 240 }
        val eq = winRate(hole, community, iters, rng)
        val tol = when (level) { 0 -> 0.06; 2 -> 0.0; else -> 0.025 }
        val canRaiseNow = canRaise && raiseCount < 6 && stack > toCall
        if (toCall <= 0) {
            val raiseTh = when (level) { 0 -> 0.70; 2 -> 0.58; else -> 0.63 }
            return if (canRaiseNow && eq > raiseTh) Action.RAISE else Action.CALL
        }
        val potOdds = toCall.toDouble() / (pot + toCall).coerceAtLeast(1)
        if (eq + tol < potOdds) return Action.FOLD
        val raiseTh = when (level) { 0 -> 0.78; 2 -> 0.66; else -> 0.70 }
        if (canRaiseNow && eq > raiseTh) return Action.RAISE
        return Action.CALL
    }
}