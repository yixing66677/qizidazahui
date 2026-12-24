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

    private fun straightTopMask(mask: Int): Int {
        var run = 0
        for (r in 14 downTo 2) {
            if ((mask and (1 shl r)) != 0) {
                run++
                if (run >= 5) return r + 4
            } else run = 0
        }
        // A-2-3-4-5 小顺
        val wheel = (1 shl 14) or (1 shl 2) or (1 shl 3) or (1 shl 4) or (1 shl 5)
        if ((mask and wheel) == wheel) return 5
        return 0
    }

    fun categoryName(score: Int): String = when (score ushr 20) {
        8 -> "同花顺"; 7 -> "四条"; 6 -> "葫芦"; 5 -> "同花"; 4 -> "顺子"
        3 -> "三条"; 2 -> "两对"; 1 -> "一对"; else -> "高牌"
    }

    /** 7 张牌取最佳 5 张的牌力评分；全程使用基本类型数组，避免蒙特卡洛/精确枚举时大量分配。 */
    fun evaluate7(cards: List<PokerCard>): Int {
        val rc = IntArray(15)
        val suitCount = IntArray(4)
        val suitMask = IntArray(4)
        for (c in cards) {
            val r = c.rank
            val s = c.suit
            rc[r]++
            suitCount[s]++
            suitMask[s] = suitMask[s] or (1 shl r)
        }
        // 同花顺
        for (s in 0..3) if (suitCount[s] >= 5) {
            val top = straightTopMask(suitMask[s])
            if (top > 0) return score(8, top)
        }
        // 四条
        for (r in 14 downTo 2) if (rc[r] == 4) {
            var kicker = 14
            while (kicker >= 2 && (kicker == r || rc[kicker] == 0)) kicker--
            return score(7, r, kicker)
        }
        // 找到最大三条，再看能否组成葫芦
        var trip = -1
        for (r in 14 downTo 2) if (rc[r] >= 3) { trip = r; break }
        if (trip >= 0) {
            var pair = -1
            for (r in 14 downTo 2) if (r != trip && rc[r] >= 2) { pair = r; break }
            if (pair >= 0) return score(6, trip, pair)
        }
        // 同花
        for (s in 0..3) if (suitCount[s] >= 5) {
            val m = suitMask[s]
            val top = IntArray(5)
            var n = 0
            for (r in 14 downTo 2) if ((m and (1 shl r)) != 0) {
                top[n++] = r
                if (n == 5) break
            }
            return score(5, top[0], top[1], top[2], top[3], top[4])
        }
        // 顺子
        var presentMask = 0
        for (r in 2..14) if (rc[r] > 0) presentMask = presentMask or (1 shl r)
        val st = straightTopMask(presentMask)
        if (st > 0) return score(4, st)
        // 三条
        if (trip >= 0) {
            var k1 = -1
            var k2 = -1
            for (r in 14 downTo 2) if (r != trip && rc[r] > 0) {
                if (k1 < 0) k1 = r else { k2 = r; break }
            }
            return score(3, trip, k1, k2)
        }
        // 两对 / 一对
        val pairs = IntArray(2)
        var pc = 0
        for (r in 14 downTo 2) if (rc[r] >= 2) {
            if (pc < 2) pairs[pc] = r
            pc++
            if (pc == 2) break
        }
        if (pc >= 2) {
            val p1 = pairs[0]
            val p2 = pairs[1]
            var kicker = 14
            while (kicker >= 2 && (kicker == p1 || kicker == p2 || rc[kicker] == 0)) kicker--
            return score(2, p1, p2, kicker)
        }
        if (pc == 1) {
            val p = pairs[0]
            val kick = IntArray(3)
            var kn = 0
            for (r in 14 downTo 2) if (r != p && rc[r] > 0) {
                kick[kn++] = r
                if (kn == 3) break
            }
            return score(1, p, kick[0], kick[1], kick[2])
        }
        val high = IntArray(5)
        var hn = 0
        for (r in 14 downTo 2) if (rc[r] > 0) {
            high[hn++] = r
            if (hn == 5) break
        }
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
    private val DECK = Array(52) { PokerCard.fromId(it) }

    /** 河牌圈直接精确枚举所有对手底牌组合；翻牌/转牌/翻前用蒙特卡洛估算。 */
    fun winRate(
        hole: List<PokerCard>, community: List<PokerCard>, iterations: Int,
        rng: Random = Random.Default
    ): Double {
        val used = BooleanArray(52)
        for (c in hole) if (c.id in 0 until 52) used[c.id] = true
        for (c in community) if (c.id in 0 until 52) used[c.id] = true
        val board5 = if (community.size >= 5) community.subList(0, 5) else community

        if (board5.size == 5 && hole.size == 2) {
            val my7 = ArrayList<PokerCard>(7)
            my7.addAll(hole)
            my7.addAll(board5)
            val myScore = TexasHoldemEval.evaluate7(my7)
            val rem = ArrayList<Int>(52)
            for (id in 0 until 52) if (!used[id]) rem.add(id)
            val opp7 = ArrayList<PokerCard>(7)
            for (c in board5) opp7.add(c)
            opp7.add(hole[0]); opp7.add(hole[1])
            var score = 0.0
            var total = 0
            for (i in 0 until rem.size) {
                val a = DECK[rem[i]]
                for (j in i + 1 until rem.size) {
                    opp7[5] = a
                    opp7[6] = DECK[rem[j]]
                    val b = TexasHoldemEval.evaluate7(opp7)
                    if (myScore > b) score += 1.0 else if (myScore == b) score += 0.5
                    total++
                }
            }
            return if (total > 0) score / total else 0.5
        }

        val remIds = ArrayList<Int>(52)
        for (id in 0 until 52) if (!used[id]) remIds.add(id)
        val rem = IntArray(remIds.size) { remIds[it] }
        val needBoard = (5 - community.size).coerceAtLeast(0)
        val iters = iterations.coerceAtLeast(1)
        var wins = 0.0
        val pool = IntArray(rem.size)
        val board = ArrayList<PokerCard>(5)
        val my7 = ArrayList<PokerCard>(7)
        val opp7 = ArrayList<PokerCard>(7)
        for (t in 0 until iters) {
            System.arraycopy(rem, 0, pool, 0, rem.size)
            var size = pool.size
            fun drawCard(): PokerCard {
                val idx = rng.nextInt(size)
                val id = pool[idx]
                pool[idx] = pool[size - 1]
                size--
                return DECK[id]
            }
            val opp1 = drawCard()
            val opp2 = drawCard()
            board.clear()
            board.addAll(community)
            repeat(needBoard) { board.add(drawCard()) }
            my7.clear()
            my7.addAll(hole)
            my7.addAll(board)
            opp7.clear()
            opp7.addAll(board)
            opp7.add(opp1)
            opp7.add(opp2)
            val a = TexasHoldemEval.evaluate7(my7)
            val b = TexasHoldemEval.evaluate7(opp7)
            if (a > b) wins += 1.0 else if (a == b) wins += 0.5
        }
        return wins / iters
    }

    enum class Action { FOLD, CALL, RAISE }

    private fun hasFlushDraw(hole: List<PokerCard>, community: List<PokerCard>): Boolean {
        if (hole.size < 2 || community.size !in 3..4) return false
        val counts = IntArray(4)
        for (c in hole) counts[c.suit]++
        for (c in community) counts[c.suit]++
        return counts.any { it == 4 }
    }

    private fun hasStraightDraw(hole: List<PokerCard>, community: List<PokerCard>): Boolean {
        if (hole.size < 2 || community.size !in 3..4) return false
        val present = BooleanArray(15)
        for (c in hole) present[c.rank] = true
        for (c in community) present[c.rank] = true
        fun makesStraight(): Boolean {
            var run = 0
            for (r in 2..14) {
                if (present[r]) { run++; if (run >= 5) return true } else run = 0
            }
            return present[14] && present[2] && present[3] && present[4] && present[5]
        }
        for (r in 2..14) if (!present[r]) {
            present[r] = true
            val ok = makesStraight()
            present[r] = false
            if (ok) return true
        }
        return false
    }

    /**
     * 电脑决策：跟注/过牌用 CALL；加注用 RAISE；弃牌用 FOLD。
     * 在蒙特卡洛胜率基础上加入底池赔率、对手加注压力、街道位置、听牌半诈唬与筹码深度。
     * toCall = 需要跟的筹码；pot = 当前底池；canRaise = 还能不能继续加注。
     */
    fun decide(
        hole: List<PokerCard>, community: List<PokerCard>, toCall: Int, pot: Int,
        canRaise: Boolean, stack: Int, raiseCount: Int, level: Int, rng: Random = Random.Default
    ): Action {
        if (stack <= 0) return Action.CALL
        val lv = level.coerceIn(0, 2)
        val iters = when (lv) { 0 -> 140; 2 -> 650; else -> 320 }
        val eq = winRate(hole, community, iters, rng)
        val tol = when (lv) { 0 -> 0.055; 2 -> 0.0; else -> 0.025 }
        val canRaiseNow = canRaise && raiseCount < 6 && stack > toCall
        val street = community.size
        val draw = hasFlushDraw(hole, community) || hasStraightDraw(hole, community)

        if (toCall <= 0) {
            val valueTh = when (lv) {
                0 -> if (street == 0) 0.70 else if (street >= 4) 0.56 else 0.64
                2 -> if (street == 0) 0.60 else if (street >= 4) 0.50 else 0.56
                else -> if (street == 0) 0.65 else if (street >= 4) 0.53 else 0.60
            }
            if (canRaiseNow && eq > valueTh) return Action.RAISE
            if (canRaiseNow && draw && lv >= 1) {
                val bluffChance = if (lv == 2) 0.30 else 0.18
                if (rng.nextDouble() < bluffChance) return Action.RAISE
            }
            return Action.CALL
        }

        val potOdds = toCall.toDouble() / (pot + toCall).coerceAtLeast(1)
        val betFrac = toCall.toDouble() / pot.coerceAtLeast(1).toDouble()
        // 面对加注/大注时对手范围更强，对随机牌胜率需打折。
        val rangePenalty = (
            raiseCount * 0.028 +
                (if (betFrac > 0.75) 0.035 else if (betFrac > 0.4) 0.015 else 0.0) +
                (if (street >= 4) 0.01 else 0.0)
            ).coerceAtMost(0.22)
        val adjEq = (eq - rangePenalty).coerceAtLeast(0.0)
        val implied = if (draw && street in 3..4) 0.025 else 0.0
        val callThreshold = (potOdds - tol * 0.5 - implied).coerceAtLeast(0.0)
        if (adjEq < callThreshold) return Action.FOLD

        val valueRaiseTh = when (lv) {
            0 -> 0.80
            2 -> 0.68
            else -> 0.73
        } + raiseCount * 0.02 + (if (street >= 4) 0.01 else 0.0)
        if (canRaiseNow && adjEq > valueRaiseTh) return Action.RAISE
        return Action.CALL
    }
}