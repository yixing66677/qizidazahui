package com.example.xiangqi.games.popular

import kotlin.random.Random

/** 简化四人麻将（136 张：万/条/筒/东南西北中发白），支持摸牌、吃、碰、杠、胡与本地 AI。 */
object MahjongRules {

    fun tileName(t: Int): String = when {
        t in 0..8 -> "${t + 1}万"
        t in 9..17 -> "${t - 9 + 1}条"
        t in 18..26 -> "${t - 18 + 1}筒"
        else -> listOf("东", "南", "西", "北", "中", "发", "白").getOrElse(t - 27) { "?" }
    }

    fun newWall(): MutableList<Int> {
        val w = ArrayList<Int>(136)
        for (t in 0..33) repeat(4) { w.add(t) }
        w.shuffle(Random.Default)
        return w
    }

    private val ORPHAN_TILES = setOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33)

    /** 十三幺：十三种幺九/字牌各一张，再加其中任意一张。 */
    fun isThirteenOrphansShape(hand: List<Int>): Boolean {
        if (hand.size != 14) return false
        val s = hand.toSet()
        return s.size == 13 && s.containsAll(ORPHAN_TILES)
    }

    fun canWin(hand: List<Int>, meldCount: Int): Boolean {
        if (meldCount !in 0..4) return false
        val need = 3 * (4 - meldCount) + 2
        if (hand.size != need) return false
        if (hand.any { it !in 0..33 }) return false
        val counts = IntArray(34)
        for (t in hand) counts[t]++
        if (meldCount == 0 && hand.size == 14) {
            // 七对（简化规则允许四张同牌算两对）
            if ((0..33).all { counts[it] % 2 == 0 } && counts.sum() / 2 == 7) return true
            if (isThirteenOrphansShape(hand)) return true
        }
        for (p in 0..33) {
            if (counts[p] < 2) continue
            counts[p] -= 2
            if (formMelds(counts, 4 - meldCount)) return true
            counts[p] += 2
        }
        return false
    }

    private fun formMelds(c: IntArray, need: Int): Boolean {
        if (need == 0) return c.all { it == 0 }
        var first = -1
        for (i in 0..33) if (c[i] > 0) { first = i; break }
        if (first < 0) return false
        if (c[first] >= 3) {
            c[first] -= 3
            if (formMelds(c, need - 1)) { c[first] += 3; return true }
            c[first] += 3
        }
        if (first < 27) {
            val pos = first % 9
            if (pos <= 6 && c[first + 1] > 0 && c[first + 2] > 0) {
                c[first]--; c[first + 1]--; c[first + 2]--
                val ok = formMelds(c, need - 1)
                c[first]++; c[first + 1]++; c[first + 2]++
                if (ok) return true
            }
        }
        return false
    }

    /** AI 出牌：向听数最小、进张最多，再优先打孤张字牌/幺九。 */
    fun aiChooseDiscard(hand: List<Int>, meldCount: Int = 0, visible: IntArray? = null): Int =
        MahjongShanten.chooseDiscard(hand, meldCount.coerceIn(0, 4), visible)
}

class MahjongGame {

    val hands = Array(4) { ArrayList<Int>() }
    val melds = Array(4) { ArrayList<List<Int>>() }
    val rivers = Array(4) { ArrayList<Int>() }
    var wall: MutableList<Int> = ArrayList()
        private set

    var phase = 1 // 1 进行中，2 结束
    var winner = -1 // 0..3 胜者，-1 未结束/流局
    var isDrawGame = false
    var current = 0
    var lastDiscard = -1
    var lastDiscarder = -1

    var awaitHumanClaim = false
    var claimPong = false
    var claimKong = false
    var claimWin = false
    var claimChiOptions: List<List<Int>> = emptyList()
    var humanMustDiscard = false
    var humanCanSelfWin = false

    /** AI 碰/杠后直接出牌，下一次循环不摸牌。 */
    var aiMustDiscard = false
    var winScore: MahjongScore? = null
    var winSelfDraw = false

    fun saveState(): String {
        val handsEnc = (0..3).joinToString(";") { hands[it].joinToString(",") }
        val meldsEnc = (0..3).joinToString(";") { s ->
            melds[s].joinToString("+") { it.joinToString(",") }
        }
        val riversEnc = (0..3).joinToString(";") { rivers[it].joinToString(",") }
        val chiEnc = if (claimChiOptions.isEmpty()) "-" else claimChiOptions.joinToString("+") { it.joinToString(",") }
        val wsEnc = winScore?.let { sc -> sc.fans.joinToString("^") { "${it.name}=${it.value}" } } ?: "-"
        return listOf(
            phase.toString(), winner.toString(), if (isDrawGame) "1" else "0",
            current.toString(), lastDiscard.toString(), lastDiscarder.toString(),
            if (awaitHumanClaim) "1" else "0", if (claimPong) "1" else "0",
            if (claimKong) "1" else "0", if (claimWin) "1" else "0", chiEnc,
            if (humanMustDiscard) "1" else "0", if (humanCanSelfWin) "1" else "0",
            if (aiMustDiscard) "1" else "0", if (winSelfDraw) "1" else "0",
            wsEnc, handsEnc, meldsEnc, riversEnc, wall.joinToString(",")
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|", limit = 20)
            if (p.size < 20) return false
            fun parseTiles(text: String): List<Int>? {
                if (text.isBlank()) return emptyList()
                val out = ArrayList<Int>()
                for (tok in text.split(",")) {
                    val v = tok.toIntOrNull() ?: return null
                    if (v !in 0..33) return null
                    out.add(v)
                }
                return out
            }
            val ph = p[0].toIntOrNull() ?: return false
            val wn = p[1].toIntOrNull() ?: return false
            val cur = p[3].toIntOrNull() ?: return false
            val ld = p[4].toIntOrNull() ?: return false
            val ldr = p[5].toIntOrNull() ?: return false
            if (ph !in 1..2 || wn !in -1..3 || cur !in 0..3) return false
            if (ld !in -1..33 || ldr !in -1..3) return false
            val newChi = if (p[10] == "-") emptyList() else p[10].split("+").map { parseTiles(it) ?: return false }
            val ws: MahjongScore? = when {
                p[15] == "-" -> null
                p[15].isBlank() -> MahjongScore(emptyList())
                else -> {
                    val fans = ArrayList<MahjongFan>()
                    for (part in p[15].split("^")) {
                        val kv = part.split("=")
                        if (kv.size != 2) return false
                        val valNum = kv[1].toIntOrNull() ?: return false
                        fans.add(MahjongFan(kv[0], valNum))
                    }
                    MahjongScore(fans)
                }
            }
            val handParts = p[16].split(";")
            val meldParts = p[17].split(";")
            val riverParts = p[18].split(";")
            if (handParts.size != 4 || meldParts.size != 4 || riverParts.size != 4) return false
            val newHands = Array(4) { parseTiles(handParts[it]) ?: return false }
            val newMelds = Array(4) { seat ->
                if (meldParts[seat].isBlank()) emptyList()
                else meldParts[seat].split("+").map { parseTiles(it) ?: return false }
            }
            val newRivers = Array(4) { parseTiles(riverParts[it]) ?: return false }
            val newWall = parseTiles(p[19]) ?: return false
            for (seat in 0..3) {
                hands[seat].clear(); hands[seat].addAll(newHands[seat])
                melds[seat].clear(); melds[seat].addAll(newMelds[seat])
                rivers[seat].clear(); rivers[seat].addAll(newRivers[seat])
            }
            wall = newWall.toMutableList()
            phase = ph; winner = wn; isDrawGame = p[2] == "1"
            current = cur; lastDiscard = ld; lastDiscarder = ldr
            awaitHumanClaim = p[6] == "1"; claimPong = p[7] == "1"
            claimKong = p[8] == "1"; claimWin = p[9] == "1"
            claimChiOptions = newChi
            humanMustDiscard = p[11] == "1"; humanCanSelfWin = p[12] == "1"
            aiMustDiscard = p[13] == "1"; winSelfDraw = p[14] == "1"
            winScore = ws
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun newGame() {
        wall = MahjongRules.newWall()
        for (i in 0..3) {
            hands[i].clear(); melds[i].clear(); rivers[i].clear()
            repeat(13) { hands[i].add(wall.removeAt(wall.size - 1)) }
            hands[i].sort()
        }
        phase = 1; winner = -1; isDrawGame = false
        current = 0; lastDiscard = -1; lastDiscarder = -1
        clearClaims()
        humanMustDiscard = false; humanCanSelfWin = false
        aiMustDiscard = false
        winScore = null; winSelfDraw = false
        humanDraw()
    }

    private fun popWall(): Int? = if (wall.isEmpty()) null else wall.removeAt(wall.size - 1)

    private fun clearClaims() {
        awaitHumanClaim = false
        claimPong = false
        claimKong = false
        claimWin = false
        claimChiOptions = emptyList()
    }

    fun humanDraw(): Boolean {
        val t = popWall()
        if (t == null) { phase = 2; isDrawGame = true; winner = -1; return false }
        hands[0].add(t); hands[0].sort()
        current = 0
        clearClaims()
        aiMustDiscard = false
        humanMustDiscard = true
        humanCanSelfWin = MahjongRules.canWin(hands[0], melds[0].size)
        return true
    }

    fun aiDrawAndCheck(seat: Int): Boolean {
        val t = popWall()
        if (t == null) { phase = 2; isDrawGame = true; winner = -1; return false }
        hands[seat].add(t); hands[seat].sort()
        if (MahjongRules.canWin(hands[seat], melds[seat].size)) {
            phase = 2; winner = seat; isDrawGame = false
            winScore = MahjongScoring.score(hands[seat], melds[seat], true)
            winSelfDraw = true
            return false
        }
        return true
    }

    private fun aiWinsOn(tile: Int, excludeSeat: Int): Int {
        if (tile !in 0..33) return -1
        for (off in 1..3) {
            val seat = (excludeSeat + off) % 4
            if (seat == 0) continue
            val test = ArrayList(hands[seat]).apply { add(tile) }
            if (MahjongRules.canWin(test, melds[seat].size)) return seat
        }
        return -1
    }

    private fun finishAiRon(seat: Int, tile: Int) {
        val full = ArrayList(hands[seat]).apply { add(tile) }
        phase = 2; winner = seat; isDrawGame = false
        winScore = MahjongScoring.score(full, melds[seat], false)
        winSelfDraw = false
        clearClaims()
        humanMustDiscard = false; humanCanSelfWin = false
        aiMustDiscard = false
    }

    /** AI 打出一张牌；检查人类吃碰杠胡、AI 荣和与 AI 之间的碰/杠。 */
    fun aiDiscard(seat: Int, tile: Int) {
        if (phase != 1) return
        val h = hands[seat]
        val idx = h.indexOf(tile)
        if (idx < 0) return
        h.removeAt(idx)
        rivers[seat].add(tile)
        lastDiscard = tile; lastDiscarder = seat
        humanMustDiscard = false
        aiMustDiscard = false
        clearClaims()
        val canClaimNow = wall.isNotEmpty()
        val c0 = hands[0].count { it == tile }
        claimPong = canClaimNow && c0 >= 2
        claimKong = canClaimNow && c0 >= 3
        // 吃只能吃上家（你坐 0 号位，上家是 3 号位电脑）
        claimChiOptions = if (canClaimNow && (seat + 1) % 4 == 0) McrRules.chiOptions(hands[0], tile) else emptyList()
        val test = ArrayList(hands[0]).apply { add(tile) }
        claimWin = MahjongRules.canWin(test, melds[0].size)
        val aiWinner = aiWinsOn(tile, seat)
        // 人类可胡时等待人类选择；人类放弃后会在 finishAiDiscard 里再检查 AI 荣和
        if (claimWin) {
            awaitHumanClaim = true
            return
        }
        if (aiWinner >= 0) { finishAiRon(aiWinner, tile); return }
        if (claimPong || claimKong || claimChiOptions.isNotEmpty()) {
            awaitHumanClaim = true
            return
        }
        finishAiDiscard(seat)
    }

    private fun finishAiDiscard(seat: Int) {
        val w = aiWinsOn(lastDiscard, seat)
        if (w >= 0) { finishAiRon(w, lastDiscard); return }
        if (aiTryClaimDiscard(seat, lastDiscard)) return
        advanceFrom(seat)
    }

    private fun removeOneDiscardFromRiver(discarder: Int, tile: Int): Boolean {
        if (discarder !in 0..3 || tile !in 0..33) return false
        val rv = rivers[discarder]
        if (rv.isEmpty()) return false
        if (rv.last() == tile) { rv.removeAt(rv.size - 1); return true }
        val i = rv.lastIndexOf(tile)
        if (i < 0) return false
        rv.removeAt(i)
        return true
    }

    /**
     * 检查电脑对一张刚打出的牌的碰/杠。牌墙已空时只能荣和不能鸣牌。
     * 返回 true 表示已被电脑鸣牌（current/aiMustDiscard 已更新）或杠上开花直接结束。
     */
    private fun aiTryClaimDiscard(discarder: Int, tile: Int): Boolean {
        if (phase != 1 || wall.isEmpty() || tile !in 0..33) return false
        for (off in 1..3) {
            val seat = (discarder + off) % 4
            if (seat == 0) continue
            val cnt = hands[seat].count { it == tile }
            if (cnt < 2) continue
            removeOneDiscardFromRiver(discarder, tile)
            lastDiscard = -1; lastDiscarder = -1
            clearClaims()
            humanMustDiscard = false; humanCanSelfWin = false
            if (cnt >= 3) {
                repeat(3) { hands[seat].remove(tile) }
                melds[seat].add(listOf(tile, tile, tile, tile))
                val replacement = popWall()
                if (replacement != null) {
                    hands[seat].add(replacement); hands[seat].sort()
                    current = seat
                    if (MahjongRules.canWin(hands[seat], melds[seat].size)) {
                        phase = 2; winner = seat; isDrawGame = false
                        winScore = MahjongScoring.score(hands[seat], melds[seat], true)
                        winSelfDraw = true
                        aiMustDiscard = false
                        return true
                    }
                    aiMustDiscard = true
                    return true
                }
                // 理论上 wall 非空时 popWall 不会失败；若失败按流局处理
                phase = 2; isDrawGame = true; winner = -1
                return true
            } else {
                repeat(2) { hands[seat].remove(tile) }
                melds[seat].add(listOf(tile, tile, tile))
                current = seat
                aiMustDiscard = true
                return true
            }
        }
        return false
    }

    private fun advanceFrom(discarder: Int) {
        current = (discarder + 1) % 4
        if (current == 0) humanDraw()
    }

    /** 人类打出一张牌；检查 AI 荣和与 AI 碰/杠，否则轮到下家电脑。 */
    fun humanDiscard(tile: Int) {
        if (phase != 1 || !humanMustDiscard) return
        val idx = hands[0].indexOf(tile)
        if (idx < 0) return
        hands[0].removeAt(idx)
        rivers[0].add(tile)
        lastDiscard = tile; lastDiscarder = 0
        humanMustDiscard = false
        humanCanSelfWin = false
        clearClaims()
        aiMustDiscard = false
        val w = aiWinsOn(tile, 0)
        if (w >= 0) { finishAiRon(w, tile); return }
        if (aiTryClaimDiscard(0, tile)) return
        current = 1
    }

    fun humanClaimWin() {
        if (phase != 1 || !awaitHumanClaim || !claimWin) return
        val full = ArrayList(hands[0]).apply { add(lastDiscard) }
        phase = 2; winner = 0; isDrawGame = false
        winScore = MahjongScoring.score(full, melds[0], false)
        winSelfDraw = false
        clearClaims()
        humanMustDiscard = false; humanCanSelfWin = false
    }

    fun humanSelfWin() {
        if (phase != 1 || !humanCanSelfWin) return
        phase = 2; winner = 0; isDrawGame = false
        winScore = MahjongScoring.score(hands[0], melds[0], true)
        winSelfDraw = true
        clearClaims()
        humanMustDiscard = false; humanCanSelfWin = false
    }

    /** 若人类放弃荣和而改碰/杠/吃，先检查是否有电脑能荣和，电脑胡优先于鸣牌。 */
    private fun aiWinBeforeHumanClaim(): Boolean {
        if (lastDiscard !in 0..33 || lastDiscarder !in 1..3) return false
        val w = aiWinsOn(lastDiscard, lastDiscarder)
        if (w < 0) return false
        finishAiRon(w, lastDiscard)
        return true
    }

    fun humanPong() {
        if (phase != 1 || !awaitHumanClaim || !claimPong) return
        if (aiWinBeforeHumanClaim()) return
        val t = lastDiscard
        removeOneDiscardFromRiver(lastDiscarder, t)
        repeat(2) { hands[0].remove(t) }
        melds[0].add(listOf(t, t, t))
        clearClaims()
        lastDiscard = -1; lastDiscarder = -1
        current = 0
        aiMustDiscard = false
        humanMustDiscard = true; humanCanSelfWin = false
    }

    fun humanChi(option: List<Int>) {
        if (phase != 1 || !awaitHumanClaim) return
        if (claimChiOptions.none { it.sorted() == option.sorted() }) return
        if (aiWinBeforeHumanClaim()) return
        val t = lastDiscard
        val opt = option.sorted()
        val need = opt.toMutableList().also { it.remove(t) }
        val tmp = ArrayList(hands[0])
        for (x in need) {
            val i = tmp.indexOf(x)
            if (i < 0) return
            tmp.removeAt(i)
        }
        removeOneDiscardFromRiver(lastDiscarder, t)
        hands[0].clear(); hands[0].addAll(tmp); hands[0].sort()
        melds[0].add(opt)
        clearClaims()
        lastDiscard = -1; lastDiscarder = -1
        current = 0
        aiMustDiscard = false
        humanMustDiscard = true; humanCanSelfWin = false
    }

    fun humanKong() {
        if (phase != 1 || !awaitHumanClaim || !claimKong) return
        if (aiWinBeforeHumanClaim()) return
        val t = lastDiscard
        removeOneDiscardFromRiver(lastDiscarder, t)
        repeat(3) { hands[0].remove(t) }
        melds[0].add(listOf(t, t, t, t))
        clearClaims()
        lastDiscard = -1; lastDiscarder = -1
        current = 0
        aiMustDiscard = false
        val replacement = popWall()
        if (replacement == null) {
            phase = 2; isDrawGame = true; winner = -1; humanMustDiscard = false; return
        }
        hands[0].add(replacement); hands[0].sort()
        humanMustDiscard = true
        humanCanSelfWin = MahjongRules.canWin(hands[0], melds[0].size)
    }

    /** 人类放弃对上一张电脑弃牌的响应，继续检查 AI 荣和、碰杠并推进。 */
    fun skipHumanClaim() {
        if (!awaitHumanClaim) return
        val discarder = lastDiscarder
        clearClaims()
        if (discarder !in 1..3) return
        finishAiDiscard(discarder)
    }
}