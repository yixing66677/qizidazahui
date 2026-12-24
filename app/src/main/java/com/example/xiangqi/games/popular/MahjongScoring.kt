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
 * 简化麻将计番：枚举所有合法“四面子一雀头”拆解，取番数最高的解释。
 * 支持：十三幺、七对、碰碰和、平和、门前清、自摸、断幺、混一色、清一色、字一色、
 * 混老头、大三元、小三元、大四喜、小四喜、一气通贯、三色同顺、三色同刻、全带幺。
 */
object MahjongScoring {
    private data class MeldShape(val sequence: Boolean, val tile: Int)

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

    private fun shapeOfMeld(m: List<Int>): MeldShape? {
        if (m.size !in 3..4) return null
        if (m.any { it !in 0..33 }) return null
        val d = m.distinct()
        if (d.size == 1) return MeldShape(false, m[0])
        if (m.size != 3 || d.size != 3) return null
        val sorted = m.sorted()
        val start = sorted[0]
        if (start >= 27 || start % 9 > 6) return null
        if (sorted[1] == start + 1 && sorted[2] == start + 2 && sorted[0] / 9 == sorted[2] / 9) {
            return MeldShape(true, start)
        }
        return null
    }

    private fun findConcealedMelds(
        c: IntArray,
        need: Int,
        acc: MutableList<MeldShape>,
        out: MutableList<List<MeldShape>>
    ) {
        if (need == 0) {
            if (c.all { it == 0 }) out.add(ArrayList(acc))
            return
        }
        var first = -1
        for (i in 0..33) if (c[i] > 0) { first = i; break }
        if (first < 0) return
        if (c[first] >= 3) {
            c[first] -= 3
            acc.add(MeldShape(false, first))
            findConcealedMelds(c, need - 1, acc, out)
            acc.removeAt(acc.size - 1)
            c[first] += 3
        }
        if (first < 27) {
            val pos = first % 9
            if (pos <= 6 && c[first + 1] > 0 && c[first + 2] > 0) {
                c[first]--; c[first + 1]--; c[first + 2]--
                acc.add(MeldShape(true, first))
                findConcealedMelds(c, need - 1, acc, out)
                acc.removeAt(acc.size - 1)
                c[first]++; c[first + 1]++; c[first + 2]++
            }
        }
    }

    fun score(
        concealed: List<Int>,
        melds: List<List<Int>>,
        selfDrawn: Boolean,
        closed: Boolean = melds.isEmpty()
    ): MahjongScore {
        val full = ArrayList<Int>(concealed.size + melds.sumOf { it.size })
        full.addAll(concealed)
        for (m in melds) full.addAll(m)
        val valid = full.all { it in 0..33 }
        if (!valid || full.isEmpty()) return MahjongScore(emptyList())

        val base = ArrayList<MahjongFan>()
        if (selfDrawn) base.add(MahjongFan("自摸", 1))
        if (melds.isEmpty() && MahjongRules.isThirteenOrphansShape(concealed)) {
            val orphans = ArrayList<MahjongFan>(base)
            if (closed) orphans.add(MahjongFan("门前清", 1))
            orphans.add(MahjongFan("十三幺", 13))
            return MahjongScore(orphans)
        }

        val counts = IntArray(34)
        for (t in full) counts[t]++
        val suits = full.filter { it in 0..26 }.map { it / 9 }.toSet()
        val honor = full.any { isHonor(it) }
        val allHonors = full.all { isHonor(it) }
        val allTerminalOrHonor = full.all { isTerminalOrHonor(it) }

        fun build(shape: List<MahjongFan>): List<MahjongFan> {
            val list = ArrayList<MahjongFan>(base)
            if (closed) list.add(MahjongFan("门前清", 1))
            list.addAll(shape)
            if (full.all { isSimple(it) }) list.add(MahjongFan("断幺", 1))
            if (suits.size == 1) {
                if (honor) list.add(MahjongFan("混一色", 3)) else list.add(MahjongFan("清一色", 6))
            } else if (suits.isEmpty() && honor) {
                list.add(MahjongFan("字一色", 10))
            }
            if (suits.isNotEmpty() && honor && allTerminalOrHonor && !allHonors) {
                list.add(MahjongFan("混老头", 2))
            }
            val d = listOf(counts[31], counts[32], counts[33])
            val dragonTriplets = d.count { it >= 3 }
            if (dragonTriplets == 3) list.add(MahjongFan("大三元", 8))
            else if (dragonTriplets == 2 && d.any { it == 2 }) list.add(MahjongFan("小三元", 4))
            return list
        }

        fun shapeFans(shapes: List<MeldShape>, pair: Int): List<MahjongFan> {
            val fans = ArrayList<MahjongFan>()
            if (shapes.size != 4) return fans
            val allTriplets = shapes.all { !it.sequence }
            if (allTriplets) fans.add(MahjongFan("碰碰和", 2))
            if (shapes.all { it.sequence } && pair in 0..26) fans.add(MahjongFan("平和", 2))

            val seqStarts = shapes.filter { it.sequence }.map { it.tile }.toSet()
            val triplets = shapes.filter { !it.sequence }.map { it.tile }.toSet()

            // 一气通贯：同一花色同时有 123、456、789 三副顺子
            for (s in 0..2) {
                val baseTile = s * 9
                if (seqStarts.contains(baseTile) && seqStarts.contains(baseTile + 3) && seqStarts.contains(baseTile + 6)) {
                    fans.add(MahjongFan("一气通贯", 2))
                    break
                }
            }
            // 三色同顺 / 三色同刻
            for (pos in 0..6) {
                if ((0..2).all { seqStarts.contains(it * 9 + pos) }) {
                    fans.add(MahjongFan("三色同顺", 2))
                    break
                }
            }
            for (pos in 0..8) {
                if ((0..2).all { triplets.contains(it * 9 + pos) }) {
                    fans.add(MahjongFan("三色同刻", 2))
                    break
                }
            }
            // 全带幺：每个面子和雀头都含幺九牌或字牌。
            // 字一色、混老头已整体覆盖“全为幺九/字牌”，不重复计；纯清幺九（全数牌幺九）仍应计全带幺。
            val coveredByAllHonors = allHonors
            val coveredByMixedOldMan = suits.isNotEmpty() && honor && allTerminalOrHonor
            if (!coveredByAllHonors && !coveredByMixedOldMan && isTerminalOrHonor(pair) && shapes.all { sh ->
                    if (sh.sequence) {
                        val pos = sh.tile % 9
                        pos == 0 || pos == 6
                    } else {
                        isTerminalOrHonor(sh.tile)
                    }
                }) {
                fans.add(MahjongFan("全带幺", 2))
            }
            // 四喜：风牌刻子/杠子数量
            val windTriplets = triplets.count { it in 27..30 }
            if (windTriplets >= 4) {
                fans.add(MahjongFan("大四喜", 13))
            } else if (windTriplets == 3 && pair in 27..30) {
                fans.add(MahjongFan("小四喜", 6))
            }
            return fans
        }

        val exposed = ArrayList<MeldShape>()
        var exposedOk = melds.size <= 4
        for (m in melds) {
            val sh = shapeOfMeld(m)
            if (sh == null) { exposedOk = false; break }
            exposed.add(sh)
        }
        val candidates = ArrayList<List<MahjongFan>>()
        if (exposedOk) {
            val c = IntArray(34)
            for (t in concealed) if (t in 0..33) c[t]++
            val need = 4 - melds.size
            if (need in 0..4) {
                for (p in 0..33) {
                    if (c[p] < 2) continue
                    c[p] -= 2
                    val subs = ArrayList<List<MeldShape>>()
                    findConcealedMelds(c, need, ArrayList(), subs)
                    c[p] += 2
                    for (sub in subs) {
                        val allShapes = ArrayList<MeldShape>(4).apply {
                            addAll(exposed); addAll(sub)
                        }
                        candidates.add(build(shapeFans(allShapes, p)))
                    }
                }
            }
        }
        if (closed && isSevenPairs(concealed)) {
            // 七对单独按既有规则计：取清一色/混一色/断幺/混老头/字一色等整体番，不套用四面子牌型。
            candidates.add(build(listOf(MahjongFan("七对", 2))))
        }
        if (candidates.isEmpty()) candidates.add(build(emptyList()))
        val best = candidates.maxByOrNull { list -> list.sumOf { it.value } } ?: emptyList()
        return MahjongScore(best)
    }
}