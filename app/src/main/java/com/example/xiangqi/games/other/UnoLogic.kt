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
     * 没有能出的牌返回卡为 null（需要抽牌）；有则优先功能牌/跟色，变颜色选手牌里最多的颜色。
     * nextPlayerCards 为下家手牌数（-1 表示未知）：下家越接近出完，越优先用 +2/+4/禁手压制。
     */
    fun decide(
        hand: List<UnoCard>, top: UnoCard, currentColor: Int, level: Int, rng: Random,
        nextPlayerCards: Int = -1
    ): Decision {
        val playable = hand.filter { UnoRules.canPlay(it, top, currentColor) }
        if (playable.isEmpty()) return Decision(null, -1)
        val counts = IntArray(4)
        for (c in hand) if (c.color in 0..3) counts[c.color]++
        val bestColor = counts.indices.maxByOrNull { counts[it] } ?: 0
        val nonWild = playable.filter { it.color >= 0 }
        // 只有万能牌可出时优先 +4 压制；下家越接近出完，+4/+2/禁手的优先级越高
        val pool = if (nonWild.isNotEmpty()) nonWild else playable
        val threat = when {
            nextPlayerCards in 1..3 -> (4 - nextPlayerCards) * 32.0
            else -> 0.0
        }
        val choice = pool.maxByOrNull { c ->
            var sc = 0.0
            when (c.kind) {
                UnoKind.DRAW2 -> sc += 85 + threat * 1.2
                UnoKind.SKIP -> sc += 75 + threat
                UnoKind.REVERSE -> sc += 65 + threat * 0.35
                UnoKind.NUM -> sc += 30 + counts[c.color.coerceIn(0, 3)] * 4
                UnoKind.WILD4 -> sc += 52 + threat * 1.3
                UnoKind.WILD -> sc += 42 + threat * 0.5
            }
            // 能在本回合直接出完就选它
            if (hand.size == 1) sc += 1000
            if (level == 0 && c.kind == UnoKind.NUM) sc += rng.nextInt(4)
            else if (level == 1 && c.kind == UnoKind.NUM) sc += rng.nextInt(2)
            sc
        }!!
        val chosenColor = if (choice.color in 0..3) choice.color else bestColor
        return Decision(choice, chosenColor)
    }
}