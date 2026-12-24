package com.example.xiangqi.games.popular

/**
 * 麻将向听数 / 进张数计算（34 种牌，含七对子），供所有本地棋牌 AI 共用。
 *
 * 向听数：-1 表示已和牌，0 表示听牌，1 表示一向听……数值越小越接近和牌。
 * 进张数：摸到哪些牌可以让向听数下降（按剩余枚数加权）。
 */
object MahjongShanten {

    private const val TYPES = 34
    private val ORPHANS = intArrayOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33)

    /** 根据手牌张数推断已有副露数（手牌 = 3*(4-副露数)+1 或 +2）。 */
    fun meldsFromHandSize(size: Int): Int = ((14 - size) / 3).coerceIn(0, 4)

    /**
     * 标准型 + 七对子 + 十三幺的最小向听数。
     * @param hand 手牌编号 0..33（万 0..8、条 9..17、筒 18..26、字 27..33）
     * @param meldCount 已副露（吃/碰/明杠/暗杠）数量
     * @param allowQuadAsTwoPairs 七对子是否允许四张同牌算两对（简化麻将/国标为 true，立直为 false）
     */
    fun shanten(hand: List<Int>, meldCount: Int, allowQuadAsTwoPairs: Boolean = true): Int {
        if (meldCount !in 0..4) return 8
        if (hand.isEmpty()) return 8 - 2 * meldCount
        if (hand.any { it !in 0 until TYPES }) return 8
        val isFourteenShape = hand.size % 3 == 2

        val c = IntArray(TYPES)
        for (t in hand) c[t]++
        var best = 8

        fun dfs(melds: Int, taatsu: Int, pair: Boolean) {
            var i = 0
            while (i < TYPES && c[i] == 0) i++
            if (i == TYPES) {
                val t = minOf(taatsu, maxOf(0, 4 - melds))
                val sh = 8 - 2 * melds - t - (if (pair) 1 else 0)
                if (sh < best) best = sh
                return
            }
            // 刻子
            if (melds < 4 && c[i] >= 3) {
                c[i] -= 3
                dfs(melds + 1, taatsu, pair)
                c[i] += 3
            }
            // 顺子
            if (melds < 4 && i < 27 && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
                c[i]--; c[i + 1]--; c[i + 2]--
                dfs(melds + 1, taatsu, pair)
                c[i]++; c[i + 1]++; c[i + 2]++
            }
            // 雀头
            if (!pair && c[i] >= 2) {
                c[i] -= 2
                dfs(melds, taatsu, true)
                c[i] += 2
            }
            // 搭子：对子、两面/边张、嵌张
            if (melds + taatsu < 4) {
                if (c[i] >= 2) {
                    c[i] -= 2
                    dfs(melds, taatsu + 1, pair)
                    c[i] += 2
                }
                if (i < 27 && i % 9 <= 7 && c[i + 1] > 0) {
                    c[i]--; c[i + 1]--
                    dfs(melds, taatsu + 1, pair)
                    c[i]++; c[i + 1]++
                }
                if (i < 27 && i % 9 <= 6 && c[i + 2] > 0) {
                    c[i]--; c[i + 2]--
                    dfs(melds, taatsu + 1, pair)
                    c[i]++; c[i + 2]++
                }
            }
            // 作为孤张跳过一张
            c[i]--
            dfs(melds, taatsu, pair)
            c[i]++
        }
        dfs(meldCount, 0, false)

        if (meldCount == 0) {
            // 七对子：简化规则允许四张同牌当两对，此时只需把奇数张的牌种补/换到全偶数。
            // 13 张手牌有奇数个奇数张牌种，14 张手牌有偶数个；公式即还差多少次换牌。
            if (allowQuadAsTwoPairs) {
                var oddTypes = 0
                for (v in c) if (v % 2 == 1) oddTypes++
                val need = if (isFourteenShape) 2 else 1
                val chiitoi = (oddTypes - need) / 2
                if (chiitoi < best) best = chiitoi
            } else {
                var pairs = 0
                var distinct = 0
                for (v in c) {
                    if (v > 0) distinct++
                    if (v >= 2) pairs++
                }
                val chiitoi = 6 - pairs + maxOf(0, 7 - distinct)
                if (chiitoi < best) best = chiitoi
            }

            // 十三幺：13 种幺九字牌全部集齐，且其中一种成对即和牌。
            var uniqueOrphans = 0
            var hasOrphanPair = false
            for (o in ORPHANS) {
                if (c[o] > 0) uniqueOrphans++
                if (c[o] >= 2) hasOrphanPair = true
            }
            val kokushi = 13 - uniqueOrphans - if (hasOrphanPair) 1 else 0
            if (kokushi < best) best = kokushi
        }
        return best.coerceAtLeast(-1)
    }

    /**
     * 鸣牌（吃/碰）后手牌会多出一张（变成 3n+2 张），必须再打出一张。
     * 这里直接枚举“鸣牌后最该打哪张”得到真实向听数，避免把多出的那张牌当成白赚的进张。
     */
    fun bestShantenAfterDiscard(hand: List<Int>, meldCount: Int, allowQuadAsTwoPairs: Boolean = true): Int {
        if (hand.isEmpty()) return 8 - 2 * meldCount
        var best = 99
        val tried = HashSet<Int>()
        for (t in hand) {
            if (!tried.add(t)) continue
            val left = ArrayList<Int>(hand.size - 1)
            var removed = false
            for (x in hand) {
                if (!removed && x == t) { removed = true } else left.add(x)
            }
            val s = shanten(left, meldCount, allowQuadAsTwoPairs)
            if (s < best) best = s
        }
        return best
    }

    /**
     * 从 3n+1 张手牌摸一张后的有效进张数。
     * @param visible 牌河中已可见的各类牌数量（可为 null），用于扣除已绝张的牌。
     */
    fun ukeire(
        handAfterDiscard: List<Int>,
        meldCount: Int,
        visible: IntArray? = null,
        allowQuadAsTwoPairs: Boolean = true
    ): Int {
        val base = shanten(handAfterDiscard, meldCount, allowQuadAsTwoPairs)
        if (base < 0) return 0
        val counts = IntArray(TYPES)
        for (t in handAfterDiscard) if (t in 0 until TYPES) counts[t]++
        var total = 0
        val next = ArrayList<Int>(handAfterDiscard.size + 1)
        next.addAll(handAfterDiscard)
        for (t in 0 until TYPES) {
            if (counts[t] >= 4) continue
            val remaining = (4 - counts[t] - (visible?.getOrNull(t) ?: 0)).coerceAtLeast(0)
            if (remaining == 0) continue
            next.add(t)
            val s = shanten(next, meldCount, allowQuadAsTwoPairs)
            next.removeAt(next.size - 1)
            if (s < base) total += remaining
        }
        return total
    }

    /**
     * 选择最值得打出的牌：优先向听数最小，其次进张数最多，
     * 再优先打孤张字牌/幺九/边张，并避开对手容易和牌的未见牌。
     * 返回牌编号，手牌为空返回 0。
     */
    fun chooseDiscard(
        hand: List<Int>,
        meldCount: Int = -1,
        visible: IntArray? = null,
        allowQuadAsTwoPairs: Boolean = true
    ): Int {
        if (hand.isEmpty()) return 0
        val mc = if (meldCount in 0..4) meldCount else meldsFromHandSize(hand.size)
        val uniq = hand.filter { it in 0 until TYPES }.distinct().sorted()
        if (uniq.isEmpty()) return hand.first()

        data class Candidate(val tile: Int, val left: List<Int>, val sh: Int)
        val firstPass = ArrayList<Candidate>(uniq.size)
        for (t in uniq) {
            val left = ArrayList<Int>(hand.size - 1)
            var removed = false
            for (x in hand) {
                if (!removed && x == t) { removed = true } else left.add(x)
            }
            firstPass.add(Candidate(t, left, shanten(left, mc, allowQuadAsTwoPairs)))
        }
        val minSh = firstPass.minOf { it.sh }
        var bestTile = firstPass.first().tile
        var bestUkeire = -1
        var bestPref = Int.MIN_VALUE
        for (cand in firstPass) {
            if (cand.sh != minSh) continue
            val uk = ukeire(cand.left, mc, visible, allowQuadAsTwoPairs)
            // 同向听、同进张时：优先孤张字牌/幺九，再考虑保留好形搭子，以及绝对安全牌。
            val ownCount = hand.count { it == cand.tile }
            val pref = discardPreference(cand.tile) + shapeValue(cand.left) +
                safetyBonus(cand.tile, visible, ownCount)
            if (uk > bestUkeire || (uk == bestUkeire && pref > bestPref)) {
                bestUkeire = uk
                bestPref = pref
                bestTile = cand.tile
            }
        }
        return bestTile
    }

    private fun discardPreference(tile: Int): Int = when {
        tile >= 27 -> 45
        tile % 9 == 0 || tile % 9 == 8 -> 30
        tile % 9 == 1 || tile % 9 == 7 -> 14
        else -> 0
    }

    /**
     * 牌河（含副露）中已经能看到的同牌越多，打出去越安全。
     * 字牌四张全现身时是绝对安全牌；数牌绝张仍可能点炮顺子，只给普通安全加分。
     */
    internal fun safetyBonus(tile: Int, visible: IntArray?, ownCount: Int = 1): Int {
        val v = visible?.getOrNull(tile) ?: 0
        if (v <= 0) return 0
        val base = minOf(v, 3) * 7
        val honor = if (tile >= 27) base + if (v >= 2) 18 else 0 else base
        // 字牌四张全现身才绝对安全；数牌即使绝张仍可能被顺子形两面/嵌张/边张待牌放铳。
        val allSeen = if (v + ownCount >= 4) (if (tile >= 27) 95 else 32) else 0
        return honor + allSeen
    }

    /** 粗略形状分：刻子/顺子/对子/两面搭子/嵌张搭子，向听与进张相同时保留更有变化的牌。 */
    private fun shapeValue(hand: List<Int>): Int {
        val c = IntArray(TYPES)
        for (t in hand) if (t in 0 until TYPES) c[t]++
        var score = 0
        for (su in 0..2) {
            val start = su * 9
            for (i in 0..8) {
                val t = start + i
                if (c[t] >= 3) score += 6
                if (i <= 6 && c[t] > 0 && c[t + 1] > 0 && c[t + 2] > 0) score += 8
                if (c[t] >= 2) score += 3
                if (i <= 7 && c[t] > 0 && c[t + 1] > 0) score += 2
                if (i <= 6 && c[t] > 0 && c[t + 2] > 0) score += 1
            }
        }
        for (t in 27..33) {
            if (c[t] >= 3) score += 6
            if (c[t] == 2) score += 3
        }
        return score
    }
}