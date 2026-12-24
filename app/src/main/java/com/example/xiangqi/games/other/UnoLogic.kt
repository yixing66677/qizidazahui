package com.example.xiangqi.games.other

import kotlin.random.Random

enum class UnoKind { NUM, SKIP, REVERSE, DRAW2, WILD, WILD4 }

/** UNO 牌：color 0红 1黄 2绿 3蓝；万能牌 color = -1。 */
data class UnoCard(val id: Int, val color: Int, val kind: UnoKind, val num: Int = 0) {
    val isWild: Boolean get() = kind == UnoKind.WILD || kind == UnoKind.WILD4
}

object UnoRules {
    const val PLAYERS = 4
    const val HAND_START = 7
    val COLOR_NAMES = arrayOf("红", "黄", "绿", "蓝")
    val COLOR_VALUES = intArrayOf(
        0xFFD32F2F.toInt(), 0xFFFBC02D.toInt(), 0xFF2E7D32.toInt(), 0xFF1565C0.toInt()
    )

    private val DECK: List<UnoCard> = buildList {
        var id = 0
        for (c in 0..3) {
            add(UnoCard(id++, c, UnoKind.NUM, 0))
            for (n in 1..9) { add(UnoCard(id++, c, UnoKind.NUM, n)); add(UnoCard(id++, c, UnoKind.NUM, n)) }
            repeat(2) { add(UnoCard(id++, c, UnoKind.SKIP)) }
            repeat(2) { add(UnoCard(id++, c, UnoKind.REVERSE)) }
            repeat(2) { add(UnoCard(id++, c, UnoKind.DRAW2)) }
        }
        repeat(4) { add(UnoCard(id++, -1, UnoKind.WILD)) }
        repeat(4) { add(UnoCard(id++, -1, UnoKind.WILD4)) }
    }
    const val DECK_SIZE = 108

    fun fullDeck(): List<UnoCard> = DECK
    fun cardById(id: Int): UnoCard? = if (id in 0 until DECK_SIZE) DECK[id] else null

    fun nextSeat(seat: Int, direction: Int, step: Int): Int = ((seat + direction * step) % PLAYERS + PLAYERS) % PLAYERS

    fun canPlay(card: UnoCard, top: UnoCard, currentColor: Int): Boolean {
        if (card.isWild) return true
        if (card.color == currentColor) return true
        if (card.kind == UnoKind.NUM && top.kind == UnoKind.NUM && card.num == top.num) return true
        if (card.kind != UnoKind.NUM && card.kind == top.kind) return true
        return false
    }

    fun symbol(card: UnoCard): String = when (card.kind) {
        UnoKind.NUM -> card.num.toString()
        UnoKind.SKIP -> "禁"
        UnoKind.REVERSE -> "反"
        UnoKind.DRAW2 -> "+2"
        UnoKind.WILD -> "变"
        UnoKind.WILD4 -> "+4"
    }

    fun cardLabel(card: UnoCard): String = when (card.kind) {
        UnoKind.WILD -> "万能变色牌"
        UnoKind.WILD4 -> "万能+4"
        else -> COLOR_NAMES[card.color.coerceIn(0, 3)] + symbol(card)
    }

    fun colorName(color: Int): String = COLOR_NAMES[color.coerceIn(0, 3)]
}

object UnoAi {
    data class Decision(val card: UnoCard?, val color: Int)

    /**
     * 没有能出的牌返回卡为 null（需要抽牌）。
     * 策略：不只看牌型固定分，还计算“出完后手牌颜色结构 / 万能牌价值 / 下家威胁”：
     *  - 下家只剩 1～3 张时，+2、禁手、+4 的压制价值大幅提高；下家只剩 1 张时优先彻底封住；
     *  - 普通数字牌优先打掉孤立颜色、保留同色连牌，能换成自己颜色更多的颜色才转色；
     *  - 万能牌尽量留到关键回合；只有万能牌可出或下家危险时才用，变色选剩余手牌最多的颜色（平手取红）；
     *  - 低难度只对数字牌保留少量随机扰动，难度 2 完全按评估走。
     */
    fun decide(
        hand: List<UnoCard>, top: UnoCard, currentColor: Int, level: Int, rng: Random,
        nextPlayerCards: Int = -1, handSizes: IntArray? = null, direction: Int = 1, seat: Int = 0
    ): Decision {
        val playable = hand.filter { UnoRules.canPlay(it, top, currentColor) }
        if (playable.isEmpty()) return Decision(null, -1)
        val counts = IntArray(4)
        for (c in hand) if (c.color in 0..3) counts[c.color]++
        val nextCards = if (nextPlayerCards >= 0) nextPlayerCards
            else handSizes?.getOrNull(UnoRules.nextSeat(seat, direction, 1)) ?: -1
        val threat = when {
            nextCards in 1..3 -> (4 - nextCards).toDouble() // 1 张=3，2 张=2，3 张=1
            else -> 0.0
        }
        val prevSeat = UnoRules.nextSeat(seat, -direction, 1)
        val prevCards = handSizes?.getOrNull(prevSeat) ?: -1
        val bestColorAfter = fun(handAfter: List<UnoCard>): Int {
            val cnt = IntArray(4)
            for (c in handAfter) if (c.color in 0..3) cnt[c.color]++
            // 同色牌数优先，其次同色功能牌多一点更灵活；平手保持 0（红）
            var best = 0
            var bestScore = -1
            for (c in 0..3) {
                val sc = cnt[c] * 10 + handAfter.count { it.color == c && it.kind != UnoKind.NUM }
                if (sc > bestScore) { bestScore = sc; best = c }
            }
            return best
        }
        val nonWild = playable.filter { it.color >= 0 }
        val onlyWild = nonWild.isEmpty()
        var bestCard = playable[0]
        var bestScore = Double.NEGATIVE_INFINITY
        var bestColor = 0
        for (c in playable) {
            val rest = hand.filter { it.id != c.id }
            val restCounts = IntArray(4)
            for (x in rest) if (x.color in 0..3) restCounts[x.color]++
            val wildColor = if (c.isWild) bestColorAfter(rest) else c.color
            val afterColor = if (c.isWild) wildColor else c.color
            var sc = rest.size * -0.6 // 优先减少手牌（相同条件下）
            // 出完后形成的颜色结构：同色牌越多越顺，孤立散牌越多越差
            val distinct = restCounts.count { it > 0 }
            sc += restCounts[afterColor.coerceIn(0, 3)] * 5.2
            sc -= distinct * 2.2
            // 手牌颜色越集中，越值得保留万能牌；但本回合能出完时一律优先走完
            when (c.kind) {
                UnoKind.NUM -> {
                    sc += 20.0 + (if (c.color == currentColor) 2.0 else 0.0)
                    sc += (if (top.kind == UnoKind.NUM && c.num == top.num) 3.0 else 0.0)
                    sc -= c.num * 0.25 // 同条件下先出小数字，把大牌留作后手
                }
                UnoKind.SKIP -> {
                    sc += 40.0 + threat * 55.0
                }
                UnoKind.DRAW2 -> {
                    sc += 46.0 + threat * 62.0
                }
                UnoKind.REVERSE -> {
                    var v = 26.0
                    if (threat > 0) {
                        // 反转后轮到原来的上家；只有上家不危险时才算解围
                        v += if (prevCards !in 1..2) threat * 42.0 else -threat * 20.0
                    }
                    // 四人对局里上家牌多时反转能让威胁更大的对手多摸一轮
                    if (prevCards >= 5) v += 4.0
                    sc += v
                }
                UnoKind.WILD -> {
                    // 能不用万能牌就不用；下家快走完时再用作应急
                    sc += 5.0 + threat * 20.0
                }
                UnoKind.WILD4 -> {
                    // +4 是强解围牌：平时省着，危险时优先级最高之一
                    sc += 12.0 + threat * 75.0
                }
            }
            if (c.isWild && onlyWild) {
                // 只有万能牌可出时，优先打掉更有压制力的 +4
                if (c.kind == UnoKind.WILD4) sc += 12.0 else sc += 2.0
            }
            if (hand.size == 1) sc += 1000.0
            if (level == 0 && c.kind == UnoKind.NUM) sc += rng.nextInt(4).toDouble()
            else if (level == 1 && c.kind == UnoKind.NUM) sc += rng.nextInt(2).toDouble()
            if (sc > bestScore) {
                bestScore = sc
                bestCard = c
                bestColor = wildColor
            }
        }
        val chosenColor = if (bestCard.color in 0..3) bestCard.color else bestColor.coerceIn(0, 3)
        return Decision(bestCard, chosenColor)
    }
}