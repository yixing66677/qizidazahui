package com.example.xiangqi.games.popular

/** 简化麻将的一个番种条目。 */
data class MahjongFan(val name: String, val value: Int)

/** 简化麻将和牌后的番型统计（不替代国标/立直规则，只给本地四人麻将计番）。 */
data class MahjongScore(val fans: List<MahjongFan>) {
    val total: Int get() = fans.sumOf { it.value }
    val detail: String get() = if (fans.isEmpty()) "" else fans.joinToString(" + ") { "${it.name}${it.value}番" }
    val summary: String get() = if (fans.isEmpty()) "" else "${total}番：$detail"
}

/**
 * 简化麻将计番：常见番型按“牌型 + 全手牌整体特征”判定，取番数最高的解释。
 * 支持：十三幺、七对、碰碰和、门前清、自摸、断幺、混一色、清一色、字一色、混老头、大三元、小三元。
 */
object MahjongScoring {
    private fun isSimple(t: Int): Boolean = t in 0..26 && (t % 9) in 1..7
    private fun isTerminal(t: Int): Boolean = t in 0..26 && (t % 9 == 0 || t % 9 == 8)
    private fun isHonor(t: Int): Boolean = t >= 27
    private fun isTerminalOrHonor(t: Int): Boolean = isTerminal(t) || isHonor(t)

    private fun isSevenPairs(hand: List<Int>): Boolean {
        if (hand.size != 14) return false
        val c = IntArray(34)
        for (t in hand) if (t in 0..33) c[t]++
        return c.sum() == 14 && (0..33).all { c[it] % 2 == 0 } && c.sum() / 2 == 7
    }

    /** 是否能用“对子 + 若干个刻子/杠子”解释整手牌（所有副露必须都是刻/杠）。 */
    private fun isAllTriplets(concealed: List<Int>, melds: List<List<Int>>): Boolean {
        for (m in melds) {
            if (m.size !in 3..4 || m.distinct().size != 1) return false
        }
        val c = IntArray(34)
        for (t in concealed) if (t in 0..33) c[t]++
        val needTriplets = 4 - melds.size
        if (needTriplets !in 0..4) return false
        for (p in 0..33) {
            if (c[p] < 2) continue
            c[p] -= 2
            var ok = true
            var groups = 0
            for (i in 0..33) {
                if (c[i] % 3 != 0) { ok = false; break }
                groups += c[i] / 3
            }
            c[p] += 2
            if (ok && groups == needTriplets) return true
        }
        return false
    }

    fun score(concealed: List<Int>, melds: List<List<Int>>, selfDrawn: Boolean): MahjongScore {
        val full = ArrayList<Int>(concealed.size + melds.sumOf { it.size })
        full.addAll(concealed)
        for (m in melds) full.addAll(m)
        val valid = full.all { it in 0..33 }
        if (!valid || full.isEmpty()) return MahjongScore(emptyList())

        val base = ArrayList<MahjongFan>()
        if (selfDrawn) base.add(MahjongFan("自摸", 1))
        if (melds.isEmpty() && MahjongRules.isThirteenOrphansShape(concealed)) {
            return MahjongScore(base + MahjongFan("十三幺", 13))
        }

        val counts = IntArray(34)
        for (t in full) counts[t]++
        val suits = full.filter { it in 0..26 }.map { it / 9 }.toSet()
        val honor = full.any { isHonor(it) }

        fun build(shape: List<MahjongFan>): List<MahjongFan> {
            val list = ArrayList<MahjongFan>(base)
            if (melds.isEmpty()) list.add(MahjongFan("门前清", 1))
            list.addAll(shape)
            if (full.all { isSimple(it) }) list.add(MahjongFan("断幺", 1))
            if (suits.size == 1) {
                if (honor) list.add(MahjongFan("混一色", 3)) else list.add(MahjongFan("清一色", 6))
            } else if (suits.isEmpty() && honor) {
                list.add(MahjongFan("字一色", 10))
            }
            if (suits.isNotEmpty() && honor && full.all { isTerminalOrHonor(it) } && !full.all { isHonor(it) }) {
                list.add(MahjongFan("混老头", 2))
            }
            val d = listOf(counts[31], counts[32], counts[33])
            val dragonTriplets = d.count { it >= 3 }
            if (dragonTriplets == 3) list.add(MahjongFan("大三元", 8))
            else if (dragonTriplets == 2 && d.any { it == 2 }) list.add(MahjongFan("小三元", 4))
            return list
        }

        val candidates = ArrayList<List<MahjongFan>>()
        if (isAllTriplets(concealed, melds)) candidates.add(build(listOf(MahjongFan("碰碰和", 2))))
        if (melds.isEmpty() && isSevenPairs(concealed)) candidates.add(build(listOf(MahjongFan("七对", 2))))
        if (candidates.isEmpty()) candidates.add(build(emptyList()))
        val best = candidates.maxByOrNull { list -> list.sumOf { it.value } } ?: emptyList()
        return MahjongScore(best)
    }
}