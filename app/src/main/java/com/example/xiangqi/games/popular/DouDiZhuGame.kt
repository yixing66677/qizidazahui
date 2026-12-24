package com.example.xiangqi.games.popular

import kotlin.random.Random

enum class DDZType {
    SINGLE, PAIR, TRIPLE, TRIPLE_SINGLE, TRIPLE_PAIR, STRAIGHT, PAIR_STRAIGHT,
    AIRPLANE, AIRPLANE_SINGLE, AIRPLANE_PAIR, FOUR_TWO_SINGLE, FOUR_TWO_PAIR, BOMB, ROCKET
}

data class DDZCombo(val type: DDZType, val main: Int, val len: Int, val size: Int)

/** 斗地主玩法：经典三人 / 二人单挑 / 四人两副牌。 */
enum class DDZMode(val label: String) {
    CLASSIC("经典三人斗地主"),
    TWO_PLAYER("二人斗地主"),
    FOUR_PLAYER("四人斗地主（两副牌）")
}

object DDZRules {
    fun rankName(r: Int): String = when (r) {
        11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
        16 -> "小王"; 17 -> "大王"
        else -> r.toString()
    }

    fun newDeck(mode: DDZMode = DDZMode.CLASSIC): MutableList<Int> {
        val d = ArrayList<Int>()
        when (mode) {
            DDZMode.CLASSIC -> {
                for (r in 3..15) repeat(4) { d.add(r) }
                d.add(16); d.add(17)
            }
            DDZMode.TWO_PLAYER -> {
                // 官方二人斗地主：去掉 3、4，剩 46 张（5~2 各 4 张 + 大小王）
                for (r in 5..15) repeat(4) { d.add(r) }
                d.add(16); d.add(17)
            }
            DDZMode.FOUR_PLAYER -> {
                // 两副牌共 108 张：3~2 各 8 张，大小王各 2 张
                for (r in 3..15) repeat(8) { d.add(r) }
                repeat(2) { d.add(16) }
                repeat(2) { d.add(17) }
            }
        }
        d.shuffle(Random.Default)
        return d
    }

    private fun consecutive(ranks: List<Int>): Boolean =
        ranks.all { it in 3..14 } && ranks.zipWithNext().all { (a, b) -> b == a + 1 }

    fun analyze(cards: List<Int>, mode: DDZMode = DDZMode.CLASSIC): DDZCombo? {
        if (cards.isEmpty()) return null
        val counts = IntArray(18)
        for (c in cards) if (c !in 3..17) return null else counts[c]++
        // 按玩法校验单种牌的最大张数，避免“两张一样的王”等非法输入被当成对子/炸弹。
        for (r in 3..17) {
            val maxCopies = when (mode) {
                DDZMode.CLASSIC -> if (r >= 16) 1 else 4
                DDZMode.TWO_PLAYER -> when {
                    r in 3..4 -> 0
                    r >= 16 -> 1
                    else -> 4
                }
                DDZMode.FOUR_PLAYER -> if (r >= 16) 2 else 8
            }
            if (counts[r] > maxCopies) return null
        }
        val n = cards.size
        val keys = (3..17).filter { counts[it] > 0 }
        if (mode == DDZMode.FOUR_PLAYER) return analyzeFour(cards, counts, keys, n)
        if (n == 1) return DDZCombo(DDZType.SINGLE, keys[0], 1, 1)
        if (n == 2) {
            if (counts[16] == 1 && counts[17] == 1) return DDZCombo(DDZType.ROCKET, 17, 1, 2)
            if (keys.size == 1 && counts[keys[0]] == 2) return DDZCombo(DDZType.PAIR, keys[0], 1, 2)
            return null
        }
        if (keys.size == 1) {
            return when (n) {
                3 -> DDZCombo(DDZType.TRIPLE, keys[0], 1, 3)
                4 -> DDZCombo(DDZType.BOMB, keys[0], 1, 4)
                else -> null
            }
        }
        if (keys.size == 2) {
            val triple = keys.firstOrNull { counts[it] == 3 }
            if (triple != null) {
                val other = keys.first { it != triple }
                if (counts[other] == 1) return DDZCombo(DDZType.TRIPLE_SINGLE, triple, 1, n)
                if (counts[other] == 2) return DDZCombo(DDZType.TRIPLE_PAIR, triple, 1, n)
            }
            val four = keys.firstOrNull { counts[it] == 4 }
            if (four != null) {
                val other = keys.first { it != four }
                // 四带二：两张单牌可以是一对（与 DouZero 官方规则一致）
                if (n == 6 && counts[other] == 2) return DDZCombo(DDZType.FOUR_TWO_SINGLE, four, 1, n)
            }
            if (n == 6 && keys.all { counts[it] == 3 } && consecutive(keys.sorted())) {
                return DDZCombo(DDZType.AIRPLANE, keys.min(), 2, n)
            }
        }
        if (keys.size == 3) {
            val four = keys.firstOrNull { counts[it] == 4 }
            if (four != null) {
                val others = keys.filter { it != four }
                if (n == 6 && others.all { counts[it] == 1 }) return DDZCombo(DDZType.FOUR_TWO_SINGLE, four, 1, n)
                if (n == 8 && others.all { counts[it] == 2 }) return DDZCombo(DDZType.FOUR_TWO_PAIR, four, 1, n)
            }
        }
        if (keys.all { counts[it] == 1 } && keys.size >= 5 && consecutive(keys.sorted())) {
            return DDZCombo(DDZType.STRAIGHT, keys.min(), keys.size, n)
        }
        if (keys.all { counts[it] == 2 } && keys.size >= 3 && consecutive(keys.sorted())) {
            return DDZCombo(DDZType.PAIR_STRAIGHT, keys.min(), keys.size, n)
        }
        // 飞机（连续三张）
        if (n >= 6 && n % 3 == 0) {
            val blen = n / 3
            if (blen >= 2 && keys.size == blen && keys.all { counts[it] == 3 } && consecutive(keys.sorted())) {
                return DDZCombo(DDZType.AIRPLANE, keys.min(), blen, n)
            }
        }
        // 飞机带单翅
        if (n >= 8 && n % 4 == 0) {
            val blen = n / 4
            if (blen >= 2) {
                for (start in 3..(14 - blen + 1)) {
                    val seq = (start until start + blen).toList()
                    if (seq.all { counts[it] == 3 }) {
                        val rem = counts.copyOf()
                        seq.forEach { rem[it] -= 3 }
                        val remTotal = rem.sum()
                        if (remTotal == blen) return DDZCombo(DDZType.AIRPLANE_SINGLE, start, blen, n)
                    }
                }
            }
        }
        // 飞机带对翅
        if (n >= 10 && n % 5 == 0) {
            val blen = n / 5
            if (blen >= 2) {
                for (start in 3..(14 - blen + 1)) {
                    val seq = (start until start + blen).toList()
                    if (seq.all { counts[it] == 3 }) {
                        val rem = counts.copyOf()
                        seq.forEach { rem[it] -= 3 }
                        // 飞机带对翅：每个翅膀对子点数必须互不相同（不能把四张同点拆成两对当翅膀）
                        if (rem.sum() == 2 * blen && (3..17).all { rem[it] == 0 || rem[it] == 2 }) {
                            return DDZCombo(DDZType.AIRPLANE_PAIR, start, blen, n)
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * 四人斗地主（两副牌）牌型：
     * 单张、对子（两小王/两大王也算对子）、三张、三带二（不能三带一）、
     * 顺子 5+、连对 3+、飞机（连续三张）、飞机带对翅、炸弹（4 张及以上同点）、天王炸（四张王）。
     */
    private fun analyzeFour(cards: List<Int>, counts: IntArray, keys: List<Int>, n: Int): DDZCombo? {
        if (n == 1) return DDZCombo(DDZType.SINGLE, keys[0], 1, 1)
        if (n == 4 && counts[16] == 2 && counts[17] == 2) return DDZCombo(DDZType.ROCKET, 17, 1, 4)
        if (n == 2) {
            if (keys.size == 1 && counts[keys[0]] == 2) return DDZCombo(DDZType.PAIR, keys[0], 1, 2)
            return null
        }
        if (keys.size == 1) {
            return when {
                n == 3 -> DDZCombo(DDZType.TRIPLE, keys[0], 1, 3)
                n >= 4 -> DDZCombo(DDZType.BOMB, keys[0], 1, n) // 4~8 张同点炸弹
                else -> null
            }
        }
        if (keys.size == 2) {
            val triple = keys.firstOrNull { counts[it] == 3 }
            if (triple != null) {
                val other = keys.first { it != triple }
                if (counts[other] == 2) return DDZCombo(DDZType.TRIPLE_PAIR, triple, 1, n)
            }
            if (n == 6 && keys.all { counts[it] == 3 } && consecutive(keys.sorted())) {
                return DDZCombo(DDZType.AIRPLANE, keys.min(), 2, n)
            }
        }
        if (keys.all { counts[it] == 1 } && keys.size >= 5 && consecutive(keys.sorted())) {
            return DDZCombo(DDZType.STRAIGHT, keys.min(), keys.size, n)
        }
        if (keys.all { counts[it] == 2 } && keys.size >= 3 && consecutive(keys.sorted())) {
            return DDZCombo(DDZType.PAIR_STRAIGHT, keys.min(), keys.size, n)
        }
        if (n >= 6 && n % 3 == 0) {
            val blen = n / 3
            if (blen >= 2 && keys.size == blen && keys.all { counts[it] == 3 } && consecutive(keys.sorted())) {
                return DDZCombo(DDZType.AIRPLANE, keys.min(), blen, n)
            }
        }
        if (n >= 10 && n % 5 == 0) {
            val blen = n / 5
            if (blen >= 2) {
                for (start in 3..(14 - blen + 1)) {
                    val seq = (start until start + blen).toList()
                    if (seq.all { counts[it] == 3 }) {
                        val rem = counts.copyOf()
                        seq.forEach { rem[it] -= 3 }
                        if (rem.sum() == 2 * blen && (3..17).all { rem[it] == 0 || rem[it] == 2 }) {
                            return DDZCombo(DDZType.AIRPLANE_PAIR, start, blen, n)
                        }
                    }
                }
            }
        }
        return null
    }

    fun beats(a: DDZCombo, b: DDZCombo?, mode: DDZMode = DDZMode.CLASSIC): Boolean {
        if (b == null) return true
        if (b.type == DDZType.ROCKET) return false
        if (a.type == DDZType.ROCKET) return true
        if (a.type == DDZType.BOMB && b.type != DDZType.BOMB) return true
        if (a.type != DDZType.BOMB && b.type == DDZType.BOMB) return false
        if (a.type == DDZType.BOMB && b.type == DDZType.BOMB) {
            // 两副牌炸弹：张数多的大，张数相同再比点数；单副牌都是 4 张因此仍比点数
            if (a.size != b.size) return a.size > b.size
            return a.main > b.main
        }
        if (a.type != b.type) return false
        if (a.len != b.len || a.size != b.size) return false
        return a.main > b.main
    }
}


class DouDiZhuGame {

    var mode: DDZMode = DDZMode.CLASSIC
    val playerCount: Int get() = when (mode) {
        DDZMode.CLASSIC -> 3
        DDZMode.TWO_PLAYER -> 2
        DDZMode.FOUR_PLAYER -> 4
    }

    val hands: Array<MutableList<Int>> = Array(4) { ArrayList() }
    /** 发牌后的初始手牌（地主尚未拿底牌），用于后端 DouZero 重放。 */
    val initialHands: Array<List<Int>> = Array(4) { emptyList() }
    /** 从地主第一手出牌开始的完整动作历史，空列表代表“不出”。 */
    val history: MutableList<List<Int>> = ArrayList()
    var bottom: List<Int> = emptyList()
        private set
    var landlord: Int = -1
    var current: Int = 0
    var lastCards: List<Int>? = null
    var lastCombo: DDZCombo? = null
    var lastPlayer: Int = -1
    var passCount: Int = 0
    var phase: Int = 0 // 0 叫地主中，1 出牌中，2 已结束
    var winnerTeam: Int = 0 // 1 地主胜，2 农民胜

    fun saveState(): String {
        val handsEnc = (0..3).joinToString(";") { hands[it].joinToString(",") }
        val initEnc = (0..3).joinToString(";") { initialHands[it].joinToString(",") }
        val histEnc = history.joinToString(";") { "[" + it.joinToString(",") + "]" }
        val lastEnc = lastCards?.joinToString(",") ?: "-"
        return listOf(
            mode.name, phase.toString(), landlord.toString(), current.toString(),
            lastPlayer.toString(), passCount.toString(), winnerTeam.toString(),
            lastEnc, handsEnc, initEnc, bottom.joinToString(","), histEnc
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|", limit = 12)
            if (p.size < 12) return false
            val m = DDZMode.valueOf(p[0])
            val ph = p[1].toIntOrNull() ?: return false
            val ll = p[2].toIntOrNull() ?: return false
            val cur = p[3].toIntOrNull() ?: return false
            val lp = p[4].toIntOrNull() ?: return false
            val pcPass = p[5].toIntOrNull() ?: return false
            val wt = p[6].toIntOrNull() ?: return false
            if (ph !in 0..2 || wt !in 0..2 || pcPass < 0) return false
            val pc = when (m) { DDZMode.CLASSIC -> 3; DDZMode.TWO_PLAYER -> 2; DDZMode.FOUR_PLAYER -> 4 }
            if (ll !in -1 until pc || cur !in 0 until pc || lp !in -1 until pc) return false
            fun parseCards(text: String): List<Int>? {
                if (text.isBlank()) return emptyList()
                val out = ArrayList<Int>()
                for (tok in text.split(",")) {
                    val v = tok.toIntOrNull() ?: return null
                    if (v !in 3..17) return null
                    out.add(v)
                }
                return out
            }
            val last = if (p[7] == "-") null else parseCards(p[7]) ?: return false
            val handParts = p[8].split(";")
            val initParts = p[9].split(";")
            if (handParts.size != 4 || initParts.size != 4) return false
            val newHands = Array(4) { parseCards(handParts[it]) ?: return false }
            val newInit = Array(4) { parseCards(initParts[it]) ?: return false }
            val newBottom = parseCards(p[10]) ?: return false
            if (newBottom.isEmpty()) return false
            val newHist = ArrayList<List<Int>>()
            if (p[11].isNotEmpty()) {
                for (part in p[11].split(";")) {
                    if (part.length < 2 || part.first() != '[' || part.last() != ']') return false
                    val inner = part.substring(1, part.length - 1)
                    newHist.add(parseCards(inner) ?: return false)
                }
            }
            val combo = if (last == null) null else DDZRules.analyze(last, m) ?: return false
            mode = m
            phase = ph; landlord = ll; current = cur; lastPlayer = lp
            passCount = pcPass; winnerTeam = wt
            lastCards = last?.sorted()
            lastCombo = combo
            for (i in 0..3) {
                hands[i].clear(); hands[i].addAll(newHands[i])
                initialHands[i] = newInit[i]
            }
            bottom = newBottom
            history.clear(); history.addAll(newHist)
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun deal() {
        val deck = DDZRules.newDeck(mode)
        val pc = playerCount
        val handSize = if (mode == DDZMode.FOUR_PLAYER) 25 else 17
        val bottomSize = if (mode == DDZMode.FOUR_PLAYER) 8 else 3
        for (i in 0..3) {
            hands[i].clear()
            initialHands[i] = emptyList()
        }
        for (i in 0 until pc) {
            hands[i].addAll(deck.subList(i * handSize, (i + 1) * handSize))
            hands[i].sort()
        }
        bottom = deck.subList(pc * handSize, pc * handSize + bottomSize).sorted()
        for (i in 0 until pc) initialHands[i] = hands[i].toList()
        history.clear()
        landlord = -1; current = 0; lastCards = null; lastCombo = null
        lastPlayer = -1; passCount = 0; phase = 0; winnerTeam = 0
    }

    fun aiCalls(seat: Int): Boolean {
        val s = DDZBot.strength(hands[seat], mode)
        return when (mode) {
            DDZMode.CLASSIC -> when (seat) {
                1 -> s >= 14
                2 -> s >= 16
                else -> false
            }
            DDZMode.TWO_PLAYER -> seat == 1 && s >= 15
            DDZMode.FOUR_PLAYER -> when (seat) {
                1 -> s >= 20
                2 -> s >= 22
                3 -> s >= 24
                else -> false
            }
        }
    }

    fun assignLandlord(seat: Int) {
        if (phase != 0 || seat !in 0 until playerCount || seat !in hands.indices) return
        landlord = seat
        hands[seat].addAll(bottom)
        hands[seat].sort()
        phase = 1
        current = seat
        lastCards = null; lastCombo = null; lastPlayer = -1; passCount = 0
    }

    fun play(seat: Int, cards: List<Int>): Boolean {
        if (phase != 1 || seat != current) return false
        val combo = DDZRules.analyze(cards, mode) ?: return false
        if (!DDZRules.beats(combo, lastCombo, mode)) return false
        val hand = hands[seat]
        val tmp = ArrayList(hand)
        for (c in cards) if (!tmp.remove(c)) return false
        hands[seat] = tmp
        lastCards = cards.sorted()
        lastCombo = combo
        lastPlayer = seat
        passCount = 0
        history.add(cards.sorted())
        if (hands[seat].isEmpty()) {
            phase = 2
            winnerTeam = if (seat == landlord) 1 else 2
            return true
        }
        current = (seat + 1) % playerCount
        return true
    }

    fun pass(seat: Int): Boolean {
        if (phase != 1 || seat != current || lastCards == null) return false
        history.add(emptyList())
        passCount++
        // 三人/二人局分别需要 2/1 家连续不出；四人局需要其余 3 家都不出，才回到最后出牌者重新开轮
        if (passCount >= playerCount - 1) {
            current = lastPlayer
            lastCards = null
            lastCombo = null
            passCount = 0
        } else {
            current = (seat + 1) % playerCount
        }
        return true
    }
}
