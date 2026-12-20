package com.example.xiangqi.games.popular

/**
 * 21 点内置提示策略（单副牌、庄家 17 点停牌、不支持加倍/分牌时的基本策略）。
 * 牌编号与 BlackjackActivity 一致：0..51，card / 4 为点数序号（0=A，1..8=2..9，9=10，10=J，11=Q，12=K）。
 */
object BlackjackStrategy {
    enum class Action { HIT, STAND }

    fun valueOfRankIndex(rankIndex: Int): Int = when {
        rankIndex == 0 -> 11
        rankIndex >= 9 -> 10
        else -> rankIndex + 1
    }

    fun dealerUpValue(card: Int): Int = valueOfRankIndex(card / 4)

    /** 返回 (最佳点数, 是否软牌)。软牌表示还有一张按 11 点计算的 A。 */
    fun handInfo(cards: List<Int>): Pair<Int, Boolean> {
        var sum = 0
        var aces = 0
        for (c in cards) {
            val r = c / 4
            if (r == 0) { sum += 11; aces++ } else sum += valueOfRankIndex(r)
        }
        while (sum > 21 && aces > 0) { sum -= 10; aces-- }
        return sum to (aces > 0)
    }

    fun recommend(playerCards: List<Int>, dealerUpCard: Int): Action {
        val (total, soft) = handInfo(playerCards)
        val up = dealerUpValue(dealerUpCard)
        if (total >= 21) return Action.STAND
        if (soft) {
            if (total >= 19) return Action.STAND
            if (total == 18) return if (up in 2..8) Action.STAND else Action.HIT
            return Action.HIT
        }
        return when {
            total >= 17 -> Action.STAND
            total in 13..16 -> if (up in 2..6) Action.STAND else Action.HIT
            total == 12 -> if (up in 4..6) Action.STAND else Action.HIT
            else -> Action.HIT
        }
    }

    fun explain(playerCards: List<Int>, dealerUpCard: Int): String {
        val (total, soft) = handInfo(playerCards)
        val action = recommend(playerCards, dealerUpCard)
        val up = dealerUpValue(dealerUpCard)
        val handWord = if (soft) "软 $total 点" else "$total 点"
        val actWord = if (action == Action.HIT) "要牌" else "停牌"
        return "提示：你当前 $handWord，庄家明牌 $up 点 → 建议「$actWord」"
    }
}