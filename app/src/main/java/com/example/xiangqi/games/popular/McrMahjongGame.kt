package com.example.xiangqi.games.popular

import org.json.JSONArray
import org.json.JSONObject

/**
 * 国标麻将单局计分：
 * - 自摸：三家各付 total，赢家净得 3*total；
 * - 荣和：仅放铳者付 total，其余两家不扣分。
 */
internal fun mcrScoreDeltas(winnerSeat: Int, total: Int, selfDrawn: Boolean, loserSeat: Int): IntArray {
    val deltas = IntArray(4)
    if (winnerSeat !in 0..3 || total <= 0) return deltas
    if (selfDrawn) {
        for (s in 0..3) deltas[s] = if (s == winnerSeat) total * 3 else -total
    } else if (loserSeat in 0..3 && loserSeat != winnerSeat) {
        deltas[winnerSeat] += total
        deltas[loserSeat] -= total
    }
    return deltas
}

/** 国标麻将（MCR，无花牌，8 番起和）单局核心状态。 */
class McrMahjongGame {
    companion object {
        const val PLAYING = 0
        const val OVER = 1
    }

    val hands = Array(4) { ArrayList<Int>() }
    val melds = Array(4) { ArrayList<McrMeld>() }
    val rivers = Array(4) { ArrayList<Int>() }
    val wall: MutableList<Int> = MahjongTiles.newWall()
    val drawn = IntArray(4) { -1 }
    val scores = IntArray(4)

    var current = 0
    var phase = PLAYING
    var winner = -1
    var winTile = -1
    var winSelfDraw = false
    var winAboutKong = false
    var winWallLast = false
    var winFan: McrFanResult? = null
    var lastDiscard = -1
    var lastDiscarder = -1
    var afterKong = false
    var lastDrawWasWallLast = false
    var pendingClaim = false           // 碰/吃/杠后轮到该玩家直接出牌（不摸牌）
    var awaitingHumanClaim = false     // 等待人类选择胡/碰/杠/吃/过
    var claimTile = -1
    var claimFrom = -1
    var humanCanHu = false
    var humanCanPeng = false
    var humanCanGang = false
    var humanChiOptions: List<List<Int>> = emptyList()
    var humanJustDrew = false
    var roundOverText = ""
    var lastActionNote = ""

    init {
        repeat(13) {
            for (s in 0..3) hands[s].add(wall.removeAt(wall.lastIndex))
        }
    }

    fun saveState(): String {
        fun cards(list: List<Int>) = list.joinToString(",")
        val handsEnc = (0..3).joinToString(";") { cards(hands[it]) }
        val meldsEnc = (0..3).joinToString(";") { s ->
            melds[s].joinToString("+") { m ->
                "${m.type},${m.tile},${m.offer},${if (m.concealed) 1 else 0},${m.fromSeat}"
            }
        }
        val riversEnc = (0..3).joinToString(";") { cards(rivers[it]) }
        val chiEnc = if (humanChiOptions.isEmpty()) "-"
            else humanChiOptions.joinToString("+") { cards(it) }
        val fanEnc = winFan?.let { f ->
            f.total.toString() + "#" + f.fans.joinToString("^") { "${it.first}=${it.second}" }
        } ?: "-"
        fun bool(b: Boolean) = if (b) "1" else "0"
        return listOf(
            current.toString(), phase.toString(), winner.toString(), winTile.toString(),
            bool(winSelfDraw), bool(winAboutKong), bool(winWallLast), fanEnc,
            lastDiscard.toString(), lastDiscarder.toString(), bool(afterKong), bool(lastDrawWasWallLast),
            bool(pendingClaim), bool(awaitingHumanClaim), claimTile.toString(), claimFrom.toString(),
            bool(humanCanHu), bool(humanCanPeng), bool(humanCanGang), chiEnc, bool(humanJustDrew),
            roundOverText.replace("|", "｜"), lastActionNote.replace("|", "｜"),
            handsEnc, meldsEnc, riversEnc, cards(wall), drawn.joinToString(","), scores.joinToString(",")
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|", limit = 29)
            if (p.size < 29) return false
            fun intAt(i: Int): Int = p[i].toIntOrNull() ?: throw IllegalArgumentException()
            fun boolAt(i: Int) = p[i] == "1"
            fun parseCards(text: String, allowEmpty: Boolean = true): List<Int> {
                if (text.isBlank()) {
                    if (allowEmpty) return emptyList()
                    throw IllegalArgumentException()
                }
                val out = ArrayList<Int>()
                for (tok in text.split(",")) {
                    val v = tok.toIntOrNull() ?: throw IllegalArgumentException()
                    if (v !in 0..33) throw IllegalArgumentException()
                    out.add(v)
                }
                return out
            }
            val cur = intAt(0); val ph = intAt(1); val wn = intAt(2); val wt = intAt(3)
            if (cur !in 0..3 || ph !in 0..1 || wn !in -1..3 || wt !in -1..33) return false
            val ld = intAt(8); val ldr = intAt(9); val ct = intAt(14); val cf = intAt(15)
            if (ld !in -1..33 || ldr !in -1..3 || ct !in -1..33 || cf !in -1..3) return false
            val newChi = if (p[19] == "-") emptyList()
                else p[19].split("+").map { parseCards(it) }
            val newFan: McrFanResult? = when (p[7]) {
                "-" -> null
                else -> {
                    val parts = p[7].split("#", limit = 2)
                    if (parts.size != 2) return false
                    val total = parts[0].toIntOrNull() ?: return false
                    val fans = ArrayList<Pair<String, Int>>()
                    if (parts[1].isNotEmpty()) {
                        for (part in parts[1].split("^")) {
                            val kv = part.split("=", limit = 2)
                            if (kv.size != 2) return false
                            val n = kv[1].toIntOrNull() ?: return false
                            fans.add(kv[0] to n)
                        }
                    }
                    McrFanResult(total, fans)
                }
            }
            val handParts = p[23].split(";")
            val meldParts = p[24].split(";")
            val riverParts = p[25].split(";")
            if (handParts.size != 4 || meldParts.size != 4 || riverParts.size != 4) return false
            val newHands = Array(4) { parseCards(handParts[it]) }
            val newMelds = Array(4) { seat ->
                if (meldParts[seat].isBlank()) emptyList()
                else meldParts[seat].split("+").map { m ->
                    val f = m.split(",")
                    if (f.size != 5) throw IllegalArgumentException()
                    val type = f[0].toIntOrNull() ?: throw IllegalArgumentException()
                    val tile = f[1].toIntOrNull() ?: throw IllegalArgumentException()
                    val offer = f[2].toIntOrNull() ?: throw IllegalArgumentException()
                    val con = f[3].toIntOrNull() ?: throw IllegalArgumentException()
                    val from = f[4].toIntOrNull() ?: throw IllegalArgumentException()
                    if (type !in 0..2 || tile !in 0..33 || offer !in 0..3 || con !in 0..1 || from !in -1..3)
                        throw IllegalArgumentException()
                    McrMeld(type, tile, offer, con == 1, from)
                }
            }
            val newRivers = Array(4) { parseCards(riverParts[it]) }
            val newWall = parseCards(p[26]).toMutableList()
            val drParts = p[27].split(",")
            val scParts = p[28].split(",")
            if (drParts.size != 4 || scParts.size != 4) return false
            val newDrawn = IntArray(4) { i ->
                val v = drParts[i].toIntOrNull() ?: return false
                if (v !in -1..33) return false
                v
            }
            val newScores = IntArray(4) { i -> scParts[i].toIntOrNull() ?: return false }
            for (seat in 0..3) {
                hands[seat].clear(); hands[seat].addAll(newHands[seat])
                melds[seat].clear(); melds[seat].addAll(newMelds[seat])
                rivers[seat].clear(); rivers[seat].addAll(newRivers[seat])
                drawn[seat] = newDrawn[seat]
                scores[seat] = newScores[seat]
            }
            wall.clear(); wall.addAll(newWall)
            current = cur; phase = ph; winner = wn; winTile = wt
            winSelfDraw = boolAt(4); winAboutKong = boolAt(5); winWallLast = boolAt(6)
            winFan = newFan
            lastDiscard = ld; lastDiscarder = ldr
            afterKong = boolAt(10); lastDrawWasWallLast = boolAt(11)
            pendingClaim = boolAt(12); awaitingHumanClaim = boolAt(13)
            claimTile = ct; claimFrom = cf
            humanCanHu = boolAt(16); humanCanPeng = boolAt(17); humanCanGang = boolAt(18)
            humanChiOptions = newChi
            humanJustDrew = boolAt(20)
            roundOverText = p[21]; lastActionNote = p[22]
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun newWallRemaining(): Int = wall.size

    /** 摸牌；返回摸到的牌，牌墙为空返回 -1 并结束牌局。 */
    fun draw(seat: Int, replacement: Boolean = false): Int {
        if (phase != PLAYING) return -1
        if (wall.isEmpty()) {
            phase = OVER
            winner = -1
            roundOverText = "流局：牌墙已摸完"
            return -1
        }
        val t = wall.removeAt(wall.lastIndex)
        drawn[seat] = t
        hands[seat].add(t)
        lastDrawWasWallLast = wall.isEmpty()
        afterKong = replacement
        if (seat == 0) humanJustDrew = true
        lastActionNote = if (replacement) "杠上补牌：${MahjongTiles.name(t)}" else "摸牌：${MahjongTiles.name(t)}"
        return t
    }

    fun visibleCount(tile: Int): Int {
        var n = 0
        for (r in rivers) for (t in r) if (t == tile) n++
        for (seat in 0..3) {
            for (m in melds[seat]) {
                if (m.concealed) continue
                for (t in m.tiles()) if (t == tile) n++
            }
        }
        return n
    }

    fun is4thTile(
        tile: Int,
        selfDrawn: Boolean,
        handFull: List<Int>,
        robbingKong: Boolean = false
    ): Boolean {
        val shown = visibleCount(tile)
        return when {
            // 国标“和绝张”只统计牌池与已亮明的牌，自己暗手里的牌不算亮明
            selfDrawn -> shown >= 3
            // 抢杠和时和牌张还在加杠者手里，不在牌河中，不能把和牌张本身减掉
            robbingKong -> shown >= 3
            // 普通荣和时弃牌仍在牌河中，visibleCount 包含该张，需减去后再要求另外 3 张已亮明
            else -> shown - 1 >= 3
        }
    }

    fun computeWin(
        seat: Int,
        tile: Int,
        selfDrawn: Boolean,
        aboutKong: Boolean = false,
        wallLast: Boolean = false
    ): McrFanResult {
        val handFull = if (selfDrawn) ArrayList(hands[seat]) else ArrayList(hands[seat]).also { it.add(tile) }
        // 抢杠：荣和且 aboutKong=true；此时和牌张不在牌河
        val robbingKong = !selfDrawn && aboutKong
        val is4th = is4thTile(tile, selfDrawn, handFull, robbingKong)
        return McrRules.calculateFan(
            handFull, tile, melds[seat], selfDrawn, is4th, aboutKong, wallLast,
            seatWind = seat, prevalentWind = 0
        )
    }

    fun declareWin(
        seat: Int,
        tile: Int,
        selfDrawn: Boolean,
        aboutKong: Boolean = false,
        wallLast: Boolean = false,
        loserSeat: Int = -1
    ): McrFanResult {
        val res = computeWin(seat, tile, selfDrawn, aboutKong, wallLast)
        // 国标麻将 8 番起和：即使底层算番异常/番数不足，也绝不能把牌局判为结束并结算
        if (res.total < 8) return res
        phase = OVER
        winner = seat
        winTile = tile
        winSelfDraw = selfDrawn
        winAboutKong = aboutKong
        winWallLast = wallLast
        winFan = res
        val resolvedLoser = when {
            selfDrawn -> -1
            loserSeat in 0..3 && loserSeat != seat -> loserSeat
            lastDiscarder in 0..3 && lastDiscarder != seat -> lastDiscarder
            else -> -1
        }
        val deltas = mcrScoreDeltas(seat, res.total, selfDrawn, resolvedLoser)
        for (s in 0..3) scores[s] += deltas[s]
        val how = if (selfDrawn) "自摸" else "荣和"
        val fanText = if (res.fans.isEmpty()) "" else res.fans.joinToString("、") { "${it.first}${it.second}番" }
        roundOverText = buildString {
            append("${seatName(seat)} $how ${MahjongTiles.name(tile)}，${res.total} 番")
            if (fanText.isNotEmpty()) append("\n$fanText")
        }
        return res
    }

    fun discard(seat: Int, tile: Int) {
        val idx = hands[seat].indexOf(tile)
        if (idx < 0) return
        hands[seat].removeAt(idx)
        rivers[seat].add(tile)
        lastDiscard = tile
        lastDiscarder = seat
        drawn[seat] = -1
        afterKong = false
        if (seat == 0) humanJustDrew = false
        lastActionNote = "${seatName(seat)} 打出 ${MahjongTiles.name(tile)}"
    }

    // 牌墙摸空后最后一张弃牌只能荣和，不能再吃碰杠
    fun canPeng(seat: Int, tile: Int): Boolean = wall.isNotEmpty() && hands[seat].count { it == tile } >= 2

    fun canGang(seat: Int, tile: Int): Boolean =
        wall.isNotEmpty() && hands[seat].count { it == tile } >= 3

    fun canChi(seat: Int, tile: Int): List<List<Int>> {
        if (wall.isEmpty()) return emptyList()
        if (seat == lastDiscarder) return emptyList()
        if ((lastDiscarder + 1) % 4 != seat) return emptyList()
        return McrRules.chiOptions(hands[seat], tile)
    }

    fun findAnGang(seat: Int): Int? {
        if (wall.isEmpty()) return null
        for (t in 0 until 34) if (hands[seat].count { it == t } >= 4) return t
        return null
    }

    fun findBuGang(seat: Int): Int? {
        if (wall.isEmpty()) return null
        for (m in melds[seat]) {
            if (m.type == 1 && hands[seat].any { it == m.tile }) return m.tile
        }
        return null
    }

    fun offerFrom(ownerSeat: Int, fromSeat: Int): Int {
        val rel = (fromSeat - ownerSeat + 4) % 4
        val offer = (4 - rel) % 4
        return if (offer == 0) 1 else offer
    }

    private fun takeClaimedDiscard(fromSeat: Int) {
        if (fromSeat in 0..3 && rivers[fromSeat].isNotEmpty()) {
            rivers[fromSeat].removeAt(rivers[fromSeat].lastIndex)
        }
        lastDiscard = -1
        lastDiscarder = -1
    }

    fun doPeng(seat: Int, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || seat == fromSeat) return
        if (lastDiscard != tile || lastDiscarder != fromSeat || tile !in 0 until 34) return
        if (!canPeng(seat, tile)) return
        repeat(2) { hands[seat].remove(tile) }
        takeClaimedDiscard(fromSeat)
        melds[seat].add(McrMeld(1, tile, offerFrom(seat, fromSeat), false, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 碰 ${MahjongTiles.name(tile)}"
    }

    fun doGang(seat: Int, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || wall.isEmpty() || seat == fromSeat) return
        if (lastDiscard != tile || lastDiscarder != fromSeat || tile !in 0 until 34) return
        if (hands[seat].count { it == tile } < 3) return
        repeat(3) { hands[seat].remove(tile) }
        takeClaimedDiscard(fromSeat)
        melds[seat].add(McrMeld(2, tile, offerFrom(seat, fromSeat), false, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 明杠 ${MahjongTiles.name(tile)}"
        draw(seat, replacement = true)
    }

    fun doChi(seat: Int, option: List<Int>, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || option.size != 3 || tile !in option) return
        if (seat == fromSeat || lastDiscard != tile || lastDiscarder != fromSeat) return
        if ((fromSeat + 1) % 4 != seat) return
        if (canChi(seat, tile).none { it.sorted() == option.sorted() }) return
        val need = option.toMutableList()
        need.remove(tile)
        if (need.any { it !in hands[seat] }) return
        for (t in need) hands[seat].remove(t)
        takeClaimedDiscard(fromSeat)
        val middle = option.sorted().getOrElse(1) { tile }
        melds[seat].add(McrMeld(0, middle, offerFrom(seat, fromSeat), false, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 吃 ${option.joinToString(" ") { MahjongTiles.name(it) }}"
    }

    fun doAnGang(seat: Int, tile: Int) {
        // 必须刚摸牌（或杠后补牌）且牌墙还有牌；不能凭碰后/吃后直接暗杠
        if (phase != PLAYING || wall.isEmpty() || drawn[seat] < 0) return
        if (hands[seat].count { it == tile } < 4) return
        repeat(4) { hands[seat].remove(tile) }
        melds[seat].add(McrMeld(2, tile, 0, concealed = true))
        lastActionNote = "${seatName(seat)} 暗杠 ${MahjongTiles.name(tile)}"
        draw(seat, replacement = true)
    }

    fun doBuGang(seat: Int, tile: Int) {
        if (phase != PLAYING || wall.isEmpty() || drawn[seat] < 0) return
        val idx = melds[seat].indexOfFirst { it.type == 1 && it.tile == tile }
        val hi = hands[seat].indexOf(tile)
        if (idx < 0 || hi < 0) return
        hands[seat].removeAt(hi)
        val m = melds[seat][idx]
        melds[seat][idx] = m.copy(type = 2)
        lastActionNote = "${seatName(seat)} 加杠 ${MahjongTiles.name(tile)}"
        draw(seat, replacement = true)
    }

    fun aiStateRequest(
        seat: Int,
        action: String,
        winTile: Int = -1,
        lastDiscard: Int = -1,
        lastDiscarder: Int = -1,
        aboutKong: Boolean = false,
        wallLast: Boolean = false
    ): JSONObject {
        val packs = JSONArray()
        for (s in 0..3) {
            val arr = JSONArray()
            for (m in McrRules.packsJsonForAi(melds[s])) {
                arr.put(
                    JSONObject()
                        .put("type", m["type"])
                        .put("tile", m["tile"])
                        .put("offer", m["offer"])
                        .put("concealed", m["concealed"])
                        .put("from_seat", m["from_seat"])
                )
            }
            packs.put(arr)
        }
        val discards = JSONArray()
        for (s in 0..3) {
            val arr = JSONArray()
            for (t in rivers[s]) arr.put(t)
            discards.put(arr)
        }
        val handArr = JSONArray()
        for (t in hands[seat]) handArr.put(t)
        return JSONObject()
            .put("seat_wind", seat)
            .put("prevalent_wind", 0)
            .put("action", action)
            .put("hand", handArr)
            .put("packs", packs)
            .put("discards", discards)
            .put("wall_remaining", wall.size)
            .put("wall_last", wallLast)
            .put("after_kong", aboutKong)
            .put("win_tile", winTile)
            .put("is_self_drawn", action == "draw")
            .put("last_discard", lastDiscard)
            .put("last_discarder", lastDiscarder)
    }

    fun seatName(seat: Int): String = when (seat) {
        0 -> "你(东)"
        1 -> "电脑南家"
        2 -> "电脑西家"
        3 -> "电脑北家"
        else -> "玩家$seat"
    }

    fun windName(seat: Int): String = listOf("东", "南", "西", "北")[seat.coerceIn(0, 3)]
}