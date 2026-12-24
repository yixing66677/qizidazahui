package com.example.xiangqi.games.other

/** 掼蛋简化规则：两副牌 108 张、4 人（0 你 + 2 队友 对 1/3 电脑）、每人 27 张；固定级牌 2，无进贡/还贡。 */
data class GdCard(val id: Int) {
    val deck: Int get() = id / 54
    val local: Int get() = id % 54
    val isJoker: Boolean get() = local >= 52
    /** 牌面点数：1=A、2..10、11=J、12=Q、13=K、16=小王、17=大王。 */
    val rank: Int get() = when {
        local == 52 -> 16
        local == 53 -> 17
        else -> (local / 4) + 1
    }
    /** 花色：0♠ 1♥ 2♦ 3♣；王为 -1。 */
    val suit: Int get() = if (isJoker) -1 else local % 4
    /** 掼蛋大小：3..13、A(14)、2(15，固定级牌)、小王(16)、大王(17)。 */
    val value: Int get() = when (rank) {
        1 -> 14
        2 -> 15
        else -> rank
    }

    fun shortName(): String = when (rank) {
        16 -> "小王"; 17 -> "大王"
        else -> {
            val r = when (rank) { 1 -> "A"; 11 -> "J"; 12 -> "Q"; 13 -> "K"; else -> rank.toString() }
            r + arrayOf("♠", "♥", "♦", "♣")[suit.coerceIn(0, 3)]
        }
    }

    companion object {
        fun deckAll(): List<GdCard> = (0 until 108).map { GdCard(it) }
    }
}

enum class GdType { SINGLE, PAIR, TRIPLE, FULL_HOUSE, STRAIGHT, THREE_PAIRS, TWO_TRIPLES, BOMB, STRAIGHT_FLUSH, JOKER_BOMB }

data class GdPattern(
    val type: GdType,
    val mainValue: Int,
    val bombPower: Int = 0,
    val cards: List<GdCard>
) {
    val isBomb: Boolean get() = type == GdType.BOMB || type == GdType.STRAIGHT_FLUSH || type == GdType.JOKER_BOMB
    val size: Int get() = cards.size
}

object GdRules {
    const val SEATS = 4

    fun teamOf(seat: Int): Int = if (seat == 0 || seat == 2) 1 else 2
    fun partnerOf(seat: Int): Int = (seat + 2) % 4
    fun seatName(seat: Int): String = when (seat) {
        0 -> "你（红队）"; 1 -> "电脑A（蓝队）"; 2 -> "队友（红队）"; else -> "电脑B（蓝队）"
    }

    fun deal(rng: kotlin.random.Random): Array<MutableList<GdCard>> {
        val deck = GdCard.deckAll().shuffled(rng).toMutableList()
        return Array(SEATS) { seat -> deck.subList(seat * 27, (seat + 1) * 27).toMutableList() }
    }

    private fun naturalRank(card: GdCard): Int = card.rank // 1..13

    /**
     * 连续点数序列的“最大点数”：普通连续返回最大自然点数；10JQKA / QKA 这类 A 当大的组合返回 14。
     * len 为顺子长度（如 5）、连对 3 对（3）、钢板 2 个三张（2）。不连续返回 -1。
     */
    private fun sequenceHigh(ranks: Set<Int>, len: Int): Int {
        if (ranks.size != len) return -1
        // A 当大：例如 5 张的 10,11,12,13,A；3 对的 Q,K,A；2 个三张的 K,A
        val aceHigh = setOf(1) + ((15 - len)..13).toSet()
        if (ranks == aceHigh) return 14
        val mn = ranks.min(); val mx = ranks.max()
        return if (mx - mn == len - 1) mx else -1
    }

    /** 识别任意一组牌的牌型；不合法返回 null。 */
    fun evaluate(cards: List<GdCard>): GdPattern? {
        if (cards.isEmpty()) return null
        val n = cards.size
        // 四王炸（两副牌正好两大两小）
        if (n == 4 && cards.all { it.isJoker }) return GdPattern(GdType.JOKER_BOMB, 17, 100000, cards.sortedBy { it.id })
        val byVal = cards.groupBy { it.value }
        // 单张 / 对子 / 三张
        if (n == 1) return GdPattern(GdType.SINGLE, cards[0].value, 0, cards)
        if (n == 2 && byVal.size == 1) return GdPattern(GdType.PAIR, cards[0].value, 0, cards.sortedBy { it.id })
        if (n == 3 && byVal.size == 1) return GdPattern(GdType.TRIPLE, cards[0].value, 0, cards.sortedBy { it.id })
        // 炸弹：4 张同点，或 5 张及以上同点
        if (byVal.size == 1 && n >= 4) {
            val v = cards[0].value
            val power = if (n == 4) 100 + v else if (n == 5) 200 + v else 300 + (n - 6) * 50 + v
            return GdPattern(GdType.BOMB, v, power, cards.sortedBy { it.id })
        }
        if (n == 5) {
            // 三带二
            if (byVal.size == 2 && byVal.values.map { it.size }.sorted() == listOf(2, 3)) {
                val triple = byVal.entries.first { it.value.size == 3 }.key
                return GdPattern(GdType.FULL_HOUSE, triple, 0, cards.sortedBy { it.value })
            }
            // 顺子 / 同花顺：不能含王
            if (cards.none { it.isJoker }) {
                val ranks = cards.map { naturalRank(it) }.toSet()
                val high = sequenceHigh(ranks, 5)
                if (high > 0) {
                    val sameSuit = cards.all { it.suit == cards[0].suit }
                    return if (sameSuit) GdPattern(GdType.STRAIGHT_FLUSH, high, 250 + high, cards.sortedBy { it.value })
                    else GdPattern(GdType.STRAIGHT, high, 0, cards.sortedBy { it.value })
                }
            }
        }
        if (n == 6 && cards.none { it.isJoker }) {
            // 钢板（两连三张，如 333444 / KKKAAA）与三连对（连对，如 334455 / QQKKAA）
            val byRank = cards.groupBy { naturalRank(it) }
            if (byRank.size == 2 && byRank.values.all { it.size == 3 }) {
                val high = sequenceHigh(byRank.keys, 2)
                if (high > 0) return GdPattern(GdType.TWO_TRIPLES, high, 0, cards.sortedBy { it.value })
            }
            if (byRank.size == 3 && byRank.values.all { it.size == 2 }) {
                val high = sequenceHigh(byRank.keys, 3)
                if (high > 0) return GdPattern(GdType.THREE_PAIRS, high, 0, cards.sortedBy { it.value })
            }
        }
        return null
    }

    fun canBeat(cand: GdPattern, cur: GdPattern?): Boolean {
        if (cur == null) return true
        if (cand.isBomb || cur.isBomb) {
            if (cand.isBomb && !cur.isBomb) return true
            if (!cand.isBomb && cur.isBomb) return false
            return cand.bombPower > cur.bombPower
        }
        if (cand.type != cur.type) return false
        return cand.mainValue > cur.mainValue
    }

    fun typeName(t: GdType): String = when (t) {
        GdType.SINGLE -> "单张"; GdType.PAIR -> "对子"; GdType.TRIPLE -> "三张"
        GdType.FULL_HOUSE -> "三带二"; GdType.STRAIGHT -> "顺子"
        GdType.THREE_PAIRS -> "三连对"; GdType.TWO_TRIPLES -> "钢板"
        GdType.BOMB -> "炸弹"; GdType.STRAIGHT_FLUSH -> "同花顺"; GdType.JOKER_BOMB -> "四王炸"
    }

    fun valueName(v: Int): String = when (v) {
        11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"; 16 -> "小王"; 17 -> "大王"; else -> v.toString()
    }

    fun patternLabel(p: GdPattern): String = when (p.type) {
        GdType.BOMB -> "${p.size}张炸弹·${valueName(p.mainValue)}"
        GdType.STRAIGHT_FLUSH -> "同花顺·到${valueName(p.mainValue)}"
        GdType.JOKER_BOMB -> "四王炸"
        GdType.STRAIGHT -> "顺子·到${valueName(p.mainValue)}"
        else -> "${typeName(p.type)}·${valueName(p.mainValue)}"
    }
}

object GuandanAi {
    /** 枚举手牌里所有有代表性的合法牌型（同点牌用代表张即可；顺子会额外找同花顺）。 */
    fun candidates(hand: List<GdCard>): List<GdPattern> {
        val out = ArrayList<GdPattern>()
        fun add(cards: List<GdCard>) {
            val p = GdRules.evaluate(cards) ?: return
            out.add(p)
        }
        for (c in hand) add(listOf(c))
        val byVal = hand.groupBy { it.value }
        for ((_, grp) in byVal) {
            if (grp.size >= 2) add(grp.take(2))
            if (grp.size >= 3) add(grp.take(3))
            if (grp.size >= 4) for (k in 4..grp.size) add(grp.take(k))
        }
        val jokers = hand.filter { it.isJoker }
        if (jokers.size >= 4) add(jokers.take(4))
        val tripleVals = byVal.filter { it.value.size >= 3 }.keys
        val pairVals = byVal.filter { it.value.size >= 2 }.keys
        for (tv in tripleVals) for (pv in pairVals) if (pv != tv) {
            add(byVal[tv]!!.take(3) + byVal[pv]!!.take(2))
        }
        val nonJokerByRank = hand.filter { !it.isJoker }.groupBy { it.rank }
        // 三连对（连对）：三个连续对子，支持 A23 与 QKA（A 当大）
        val pairRankWindows = (1..11).map { listOf(it, it + 1, it + 2) } + listOf(listOf(12, 13, 1))
        for (w in pairRankWindows) {
            if (w.all { (nonJokerByRank[it]?.size ?: 0) >= 2 }) {
                add(w.flatMap { nonJokerByRank[it]!!.take(2) })
            }
        }
        // 钢板：两个连续三张，支持 KA（A 当大）
        val tripleRankWindows = (1..12).map { listOf(it, it + 1) } + listOf(listOf(13, 1))
        for (w in tripleRankWindows) {
            if (w.all { (nonJokerByRank[it]?.size ?: 0) >= 3 }) {
                add(w.flatMap { nonJokerByRank[it]!!.take(3) })
            }
        }
        val windows = ArrayList<List<Int>>()
        for (s in 1..9) windows.add((s..s + 4).toList())
        windows.add(listOf(10, 11, 12, 13, 1))
        for (w in windows) {
            if (!w.all { nonJokerByRank.containsKey(it) }) continue
            add(w.map { nonJokerByRank[it]!!.first() })
            for (suit in 0..3) {
                val suited = w.map { r -> nonJokerByRank[r]!!.firstOrNull { it.suit == suit } }
                if (suited.all { it != null }) add(suited.map { it!! })
            }
        }
        return out.distinctBy { p ->
            p.type.name + "|" + p.mainValue + "|" + p.bombPower + "|" + p.cards.map { it.id }.sorted().joinToString(",")
        }
    }

    private fun removeCards(hand: List<GdCard>, used: List<GdCard>): List<GdCard> {
        val ids = used.mapTo(HashSet(used.size)) { it.id }
        return hand.filter { it.id !in ids }
    }

    /** 估算把一手牌拆成若干合法牌型最少还要几手；带缓存与节点的有限回溯，比单路径贪心更准。 */
    private class TurnEstimator {
        private val memo = HashMap<String, Int>()
        private val candMemo = HashMap<String, List<GdPattern>>()
        private var work = 0
        private val workLimit = 800

        private fun keyOf(hand: List<GdCard>): String =
            hand.map { it.id }.sorted().joinToString(",")

        fun estimate(hand: List<GdCard>): Int {
            if (hand.isEmpty()) return 0
            val key = keyOf(hand)
            memo[key]?.let { return it }
            if (GdRules.evaluate(hand) != null) {
                memo[key] = 1
                return 1
            }
            // 节点预算用尽时退回可靠的贪心上界，保证速度且绝不返回非法下界
            if (work >= workLimit) {
                val g = greedy(hand, HashMap())
                memo[key] = g
                return g
            }
            work++
            val cands = candMemo.getOrPut(key) { candidates(hand) }
            val patterns = cands.filter { it.size in 2 until hand.size }
                .sortedWith(
                    compareByDescending<GdPattern> { it.size }
                        .thenBy { if (it.isBomb) 1 else 0 }
                        .thenBy { it.mainValue }
                )
            var best = hand.size // 全部单张走，一定是合法上界
            val branch = when {
                hand.size <= 6 -> 14
                hand.size <= 12 -> 12
                hand.size <= 18 -> 10
                else -> 8
            }
            var tried = 0
            for (p in patterns) {
                val sub = 1 + estimate(removeCards(hand, p.cards))
                if (sub < best) best = sub
                tried++
                if (best <= 2) break
                if (tried >= branch) break
            }
            memo[key] = best
            return best
        }

        /** 旧的单路径贪心：作为节点预算耗尽时的快速回退上界。 */
        private fun greedy(hand: List<GdCard>, cache: MutableMap<String, Int>): Int {
            if (hand.isEmpty()) return 0
            val key = keyOf(hand)
            cache[key]?.let { return it }
            if (GdRules.evaluate(hand) != null) {
                cache[key] = 1
                return 1
            }
            val cands = candidates(hand)
            var chosen: GdPattern? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (p in cands) {
                if (p.size == hand.size) {
                    cache[key] = 1
                    return 1
                }
                var sc = p.size * 10.0 - p.mainValue * 0.02
                if (p.isBomb) sc -= 3.0
                if (sc > bestScore) {
                    bestScore = sc
                    chosen = p
                }
            }
            val result = if (chosen == null) hand.size
            else 1 + greedy(removeCards(hand, chosen.cards), cache)
            cache[key] = result
            return result
        }
    }

    /** 潜在炸弹数（四张同点/四王），用来衡量一手棋有没有拆散炸弹。 */
    private fun potentialBombs(hand: List<GdCard>): Int {
        var n = hand.groupBy { it.value }.count { it.value.size >= 4 }
        if (hand.count { it.isJoker } >= 4) n++
        return n
    }

    private fun opponentMinLeft(handSizes: IntArray?, seat: Int): Int {
        if (handSizes == null) return 27
        var min = 27
        for (s in 0 until 4) {
            if (s == seat || GdRules.teamOf(s) == GdRules.teamOf(seat)) continue
            val left = handSizes.getOrNull(s) ?: continue
            if (left > 0 && left < min) min = left
        }
        return min
    }

    /**
     * 决策：null 表示不要（过牌）。
     * 保留“不压队友、能一手走完直接走”的原则；在此基础上：
     *  - 用“剩余手数”评估一手棋，避免为了压一张小牌拆散对子/顺子/炸弹；
     *  - 领牌兼顾下家威胁：对手只剩 1 张时用组合牌封锁，队友只剩 1 张且轮到队友时喂最低单张；
     *  - 跟牌时若下家对手只剩 1 张，优先用炸弹保证其无法接牌；炸弹只在关键局面使用。
     */
    fun decide(
        hand: List<GdCard>, current: GdPattern?, currentSeat: Int, seat: Int,
        handSizes: IntArray? = null
    ): GdPattern? {
        if (hand.isEmpty()) return null
        val all = candidates(hand)
        // 不压队友的牌（队友领牌或队友当前最大时让过）；但若自己能一手出完，则允许接队友的牌直接走掉
        if (current != null && currentSeat == GdRules.partnerOf(seat)) {
            val finishOnPartner = all.filter { GdRules.canBeat(it, current) && it.size == hand.size }
            return finishOnPartner.minByOrNull { it.bombPower * 1000 + it.mainValue }
        }
        val valid = all.filter { GdRules.canBeat(it, current) }
        if (valid.isEmpty()) return null
        // 能一次走完直接走（不论领牌还是跟牌）
        val finish = valid.filter { it.size == hand.size }
        if (finish.isNotEmpty()) return finish.minByOrNull { it.bombPower * 1000 + it.mainValue }

        val estimator = TurnEstimator()
        val oppLeft = opponentMinLeft(handSizes, seat)
        val nextSeat = (seat + 1) % 4
        val nextIsOpp = nextSeat != seat && GdRules.teamOf(nextSeat) != GdRules.teamOf(seat)
        val nextOppOne = nextIsOpp && handSizes?.getOrNull(nextSeat) == 1
        val partnerOne = handSizes?.getOrNull(GdRules.partnerOf(seat)) == 1
        val bombs = valid.filter { it.isBomb }.sortedBy { it.bombPower }

        if (current == null) {
            val nonBomb = valid.filter { !it.isBomb }
            val pool = if (nonBomb.isNotEmpty()) nonBomb else valid
            var best = pool[0]
            var bestScore = Double.NEGATIVE_INFINITY
            val bombsBefore = potentialBombs(hand)
            for (p in pool) {
                val rest = removeCards(hand, p.cards)
                var sc = -estimator.estimate(rest) * 1000.0 - rest.size * 3.0
                sc -= p.mainValue * 1.4
                if (p.isBomb) sc -= 260.0 + p.bombPower * 0.04
                else {
                    val broke = bombsBefore - potentialBombs(rest)
                    if (broke > 0) sc -= 180.0 * broke
                }
                if (partnerOne && p.type == GdType.SINGLE) {
                    // 队友只剩一张时，领牌尽量出小数单张，给队友留出接牌走掉的机会。
                    sc += 140.0 - p.mainValue * 9.0
                } else if (oppLeft == 1) {
                    if (p.type != GdType.SINGLE) sc += 360.0
                    else sc += -60.0 + p.mainValue * 6.0
                } else if (oppLeft == 2) {
                    // 对手只剩两张时尽量用组合牌封锁，单张则出偏大的逼其拆牌/接不上。
                    if (p.type != GdType.SINGLE) sc += 90.0
                    else sc += p.mainValue * 2.2
                }
                if (sc > bestScore) { bestScore = sc; best = p }
            }
            return best
        }

        // 跟牌：如果下家对手只剩一张，而手里有炸弹，优先用最小炸弹锁死这一轮（单张无法压炸弹）。
        if (nextOppOne && bombs.isNotEmpty()) return bombs.first()

        val nonBomb = valid.filter { !it.isBomb }
        if (nonBomb.isNotEmpty()) {
            // 对手只剩一张且当前是单张：尽量出大单张顶住，别让对手顺势走掉。
            if (oppLeft == 1 && current.type == GdType.SINGLE) {
                val singles = nonBomb.filter { it.type == GdType.SINGLE }
                if (singles.isNotEmpty()) return singles.maxByOrNull { it.mainValue }
            }
            var best = nonBomb[0]
            var bestScore = Double.NEGATIVE_INFINITY
            val bombsBefore = potentialBombs(hand)
            for (p in nonBomb) {
                val rest = removeCards(hand, p.cards)
                val turnsAfter = estimator.estimate(rest)
                var sc = -turnsAfter * 1000.0 - rest.size * 3.0 - p.mainValue * 1.5
                val broke = bombsBefore - potentialBombs(rest)
                if (broke > 0) sc -= 180.0 * broke
                if (turnsAfter <= 1) sc += 45.0
                if (oppLeft <= 2) sc += p.mainValue * 2.0
                if (sc > bestScore) { bestScore = sc; best = p }
            }
            return best
        }

        // 只剩炸弹可压：当前就是炸弹时必须压；否则只在对手快走完/自己马上能脱手/能封住下家时使用。
        val bomb = bombs.firstOrNull() ?: return null
        val curIsBomb = current.isBomb
        val turnsAfterBomb = estimator.estimate(removeCards(hand, bomb.cards))
        return if (curIsBomb || nextOppOne || oppLeft <= 3 || turnsAfterBomb <= 1) bomb else null
    }
}