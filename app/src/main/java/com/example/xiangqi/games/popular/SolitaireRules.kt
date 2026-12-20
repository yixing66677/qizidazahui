package com.example.xiangqi.games.popular

/** 纸牌三合一（蜘蛛/接龙/空当接龙）的纯规则判定，便于单元测试。 */
object SolitaireRules {
    /** 0♠ 1♥ 2♦ 3♣，花色编号=id/13；点数 1..13=A..K。 */
    fun suit(id: Int): Int = id / 13
    fun rank(id: Int): Int = id % 13 + 1
    fun isRed(id: Int): Boolean = suit(id) == 1 || suit(id) == 2

    /**
     * 蜘蛛纸牌可整叠搬动的条件：从 from 到列尾，全部正面朝上、同花色、点数严格递减 1。
     */
    fun spiderRunValid(cards: List<Pair<Int, Boolean>>, from: Int): Boolean {
        if (from !in cards.indices || !cards[from].second) return false
        for (i in from until cards.size - 1) {
            val (upperId, _) = cards[i]
            val (lowerId, lowerUp) = cards[i + 1]
            if (!lowerUp) return false
            if (suit(upperId) != suit(lowerId) || rank(upperId) != rank(lowerId) + 1) return false
        }
        return true
    }

    /**
     * 接龙 / 空当接龙可整叠搬动的条件：全部正面朝上、红黑交替、点数严格递减 1；
     * 蜘蛛纸牌以外不要求花色一致。
     */
    fun alternatingRunValid(cards: List<Pair<Int, Boolean>>, from: Int): Boolean {
        if (from !in cards.indices || !cards[from].second) return false
        for (i in from until cards.size - 1) {
            val (upperId, _) = cards[i]
            val (lowerId, lowerUp) = cards[i + 1]
            if (!lowerUp) return false
            if (rank(upperId) != rank(lowerId) + 1 || isRed(upperId) == isRed(lowerId)) return false
        }
        return true
    }

    /**
     * 桌面列是否接受搬运牌：目标为空列时，接龙要求首牌为 K，空当接龙任意牌都可放；
     * 目标非空时为红黑交替、点数递减 1。
     */
    fun canPlaceOnTableau(dstTopId: Int?, firstMovedId: Int, emptyRequiresKing: Boolean): Boolean {
        if (dstTopId == null) return !emptyRequiresKing || rank(firstMovedId) == 13
        return rank(dstTopId) == rank(firstMovedId) + 1 && isRed(dstTopId) != isRed(firstMovedId)
    }

    /**
     * 枚举一整列里所有可以作为“可搬牌叠起点”的索引。
     * 例如 8-7-6 连续合法时，0、1、2 都是合法起点；提示不能只看最长的 0，
     * 否则会漏掉把 7-6 移到另一列 8 上等合法走法。
     */
    fun validRunStarts(cards: List<Pair<Int, Boolean>>, spider: Boolean): List<Int> {
        if (cards.isEmpty()) return emptyList()
        return cards.indices.filter { i ->
            if (spider) spiderRunValid(cards, i) else alternatingRunValid(cards, i)
        }
    }

    /** 回收区只能按花色从 A 到 K 依次收牌；fndCount 为该花色已收回的张数。 */
    fun foundationAccepts(fndCount: Int, cardId: Int): Boolean =
        rank(cardId) == fndCount + 1

    /** 空当接龙超级搬牌容量：(可用空当数 + 1) × 2^(可用于中转的空列数)。 */
    fun freeCellCapacity(freeEmptyCells: Int, emptyColsExcludingDest: Int): Int {
        val free = freeEmptyCells.coerceIn(0, 4)
        val cols = emptyColsExcludingDest.coerceIn(0, 7)
        return (free + 1) * (1 shl cols)
    }
}