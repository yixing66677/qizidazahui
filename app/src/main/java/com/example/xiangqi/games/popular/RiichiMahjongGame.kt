package com.example.xiangqi.games.popular

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.random.Random

/** 日本立直麻将单局状态（东风战一局，含立直、宝牌、里宝牌、振听、流局听牌罚符）。 */
class RiichiMahjongGame internal constructor(private val buildEvents: Boolean) {
    constructor() : this(true)
    companion object {
        const val PLAYING = 0
        const val OVER = 1
    }

    val hands = Array(4) { ArrayList<Int>() }
    val melds = Array(4) { ArrayList<RiichiMeld>() }
    val rivers = Array(4) { ArrayList<Int>() }
    val wall: MutableList<Int> = MahjongTiles.newWall()
    val deadWall: MutableList<Int> = ArrayList()
    val doraIndicators = ArrayList<Int>()
    val uraIndicators = ArrayList<Int>()
    val scores = intArrayOf(25000, 25000, 25000, 25000)
    val riichiDeclared = BooleanArray(4)
    val riichiPending = BooleanArray(4)
    val ippatsu = BooleanArray(4)
    val tempFuriten = BooleanArray(4)
    /** 立直后见逃荣和会进入永久振听，直到本局结束都不能再荣和。 */
    val riichiFuriten = BooleanArray(4)
    val drawn = IntArray(4) { -1 }

    var kyotaku = 0
    var current = 0
    var phase = PLAYING
    var winner = -1
    var winTile = -1
    var winSelfDraw = false
    var winLoser = -1
    var winScore: RiichiScore? = null
    var lastDiscard = -1
    var lastDiscarder = -1
    var afterKong = false
    var lastDrawWasWallLast = false
    var pendingClaim = false
    var awaitingHumanClaim = false
    var claimTile = -1
    var claimFrom = -1
    var humanCanHu = false
    var humanCanPeng = false
    var humanCanGang = false
    var humanChiOptions: List<List<Int>> = emptyList()
    var humanJustDrew = false
    var roundOverText = ""
    var lastActionNote = ""

    val events = ArrayList<JSONObject>()
    private val initialTehais = Array(4) { ArrayList<Int>() }
    private val initialDoraMarker: Int

    init {
        // 配牌 13 张
        for (s in 0..3) {
            repeat(13) {
                val t = wall.removeAt(wall.lastIndex)
                hands[s].add(t)
                initialTehais[s].add(t)
            }
        }
        // 14 张王牌：1 张表宝牌指示牌 + 1 张里宝牌指示牌 + 其余作杠上补牌
        repeat(14) { deadWall.add(wall.removeAt(wall.lastIndex)) }
        val dora = deadWall.removeAt(0)
        initialDoraMarker = dora
        doraIndicators.add(dora)
        uraIndicators.add(deadWall.removeAt(0))

        if (buildEvents) {
            val start = JSONObject()
                .put("type", "start_game")
                .put("names", JSONArray(listOf("你", "Mortal南", "Mortal西", "Mortal北")))
                .put("seed", JSONArray(listOf(Random.nextInt(1, 100000), Random.nextInt(1, 100000))))
            events.add(start)
            val tehais = JSONArray()
            for (s in 0..3) {
                val a = JSONArray()
                for (t in initialTehais[s]) a.put(mjaiTile(t))
                tehais.put(a)
            }
            val sk = JSONObject()
                .put("type", "start_kyoku")
                .put("bakaze", "E")
                .put("dora_marker", mjaiTile(dora))
                .put("kyoku", 1)
                .put("honba", 0)
                .put("kyotaku", 0)
                .put("oya", 0)
                .put("scores", JSONArray(listOf(25000, 25000, 25000, 25000)))
                .put("tehais", tehais)
            events.add(sk)
        }
    }

    fun mjaiTile(t: Int): String = when {
        t < 9 -> "${t + 1}m"
        t < 18 -> "${t - 9 + 1}s"
        t < 27 -> "${t - 18 + 1}p"
        t < 31 -> listOf("E", "S", "W", "N")[t - 27]
        t == 31 -> "C"
        t == 32 -> "F"
        else -> "P"
    }

    fun tileFromMjai(code: String): Int {
        if (code.isEmpty()) return -1
        return when (code) {
            "E" -> 27
            "S" -> 28
            "W" -> 29
            "N" -> 30
            "C" -> 31
            "F" -> 32
            "P" -> 33
            else -> {
                val num = code[0].digitToIntOrNull() ?: return -1
                val suit = code.getOrNull(1) ?: return -1
                when (suit) {
                    'm' -> num - 1
                    's' -> 9 + num - 1
                    'p' -> 18 + num - 1
                    else -> -1
                }
            }
        }
    }

    private fun appendEvent(obj: JSONObject) {
        events.add(obj)
    }

    fun draw(seat: Int, replacement: Boolean = false): Int {
        if (phase != PLAYING) return -1
        if (!replacement && wall.isEmpty()) {
            finishDraw()
            return -1
        }
        val t: Int
        if (replacement) {
            if (deadWall.isEmpty()) {
                finishDraw()
                return -1
            }
            t = deadWall.removeAt(deadWall.lastIndex)
        } else {
            t = wall.removeAt(wall.lastIndex)
        }
        drawn[seat] = t
        hands[seat].add(t)
        lastDrawWasWallLast = !replacement && wall.isEmpty()
        afterKong = replacement
        tempFuriten[seat] = false
        if (seat == 0) humanJustDrew = true
        lastActionNote = if (replacement) "${seatName(seat)} 杠上补牌 ${MahjongTiles.name(t)}" else "${seatName(seat)} 摸牌 ${MahjongTiles.name(t)}"
        appendEvent(JSONObject().put("type", "tsumo").put("actor", seat).put("pai", mjaiTile(t)))
        return t
    }

    fun discard(seat: Int, tile: Int, tsumogiri: Boolean = false) {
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
        appendEvent(
            JSONObject().put("type", "dahai").put("actor", seat)
                .put("pai", mjaiTile(tile)).put("tsumogiri", tsumogiri)
        )
        if (riichiPending[seat]) {
            riichiPending[seat] = false
            ippatsu[seat] = true
            appendEvent(
                JSONObject().put("type", "reach_accepted").put("actor", seat)
                    .put("scores", JSONArray(scores.toList())).put("kyotaku", kyotaku)
            )
        } else if (ippatsu[seat]) {
            // 立直后自己下一次打出牌时，一发窗口结束
            ippatsu[seat] = false
        }
    }

    fun declareRiichiAndDiscard(seat: Int, tile: Int): Boolean {
        if (phase != PLAYING) return false
        if (riichiDeclared[seat]) return false
        if (scores[seat] < 1000 || wall.size < 4) return false
        if (melds[seat].any { it.isOpen }) return false
        val idx = hands[seat].indexOf(tile)
        if (idx < 0) return false
        val h13 = ArrayList(hands[seat]).also { it.removeAt(idx) }
        if (!RiichiRules.isTenpai(h13, melds[seat])) return false
        scores[seat] -= 1000
        kyotaku += 1
        riichiDeclared[seat] = true
        riichiPending[seat] = true
        appendEvent(JSONObject().put("type", "reach").put("actor", seat))
        val isTsumo = (tile == drawn[seat])
        discard(seat, tile, tsumogiri = isTsumo)
        lastActionNote = "${seatName(seat)} 立直！打出 ${MahjongTiles.name(tile)}"
        return true
    }

    fun revealDora() {
        if (deadWall.size < 2) return
        // 每杠翻 1 张表宝牌指示牌和 1 张里宝牌指示牌，各自从王牌区取走
        val ind = deadWall.removeAt(deadWall.lastIndex)
        val ura = deadWall.removeAt(deadWall.lastIndex)
        doraIndicators.add(ind)
        uraIndicators.add(ura)
        appendEvent(JSONObject().put("type", "dora").put("dora_marker", mjaiTile(ind)))
    }

    fun visibleCount(tile: Int): Int {
        var n = 0
        for (r in rivers) for (t in r) if (t == tile) n++
        for (seat in 0..3) {
            for (m in melds[seat]) {
                if (m.kind == RiichiRules.KAN_CLOSED) continue
                for (t in m.tiles()) if (t == tile) n++
            }
        }
        for (ind in doraIndicators) if (ind == tile) n++
        return n
    }

    /** 门清手牌（13 张）的听牌张；副露/杠不影响结构。 */
    fun waitTiles(seat: Int): List<Int> = RiichiRules.waitTiles(hands[seat], melds[seat])

    fun isFuriten(seat: Int): Boolean {
        if (tempFuriten[seat] || riichiFuriten[seat]) return true
        val waits = waitTiles(seat).toSet()
        if (waits.isEmpty()) return false
        return rivers[seat].any { it in waits }
    }

    /**
     * 玩家放弃一次可荣和的和牌（见逃）。普通状态下只进入同巡振听（下次摸牌解除）；
     * 立直后见逃则进入永久振听，本局剩余时间都不能荣和。
     */
    fun passWin(seat: Int) {
        if (seat !in 0..3) return
        tempFuriten[seat] = true
        if (riichiDeclared[seat]) riichiFuriten[seat] = true
    }

    fun computeTsumo(seat: Int): RiichiScore = RiichiRules.bestScore(
        hands[seat], drawn[seat].let { if (it >= 0) it else hands[seat].lastOrNull() ?: 0 },
        melds[seat], tsumo = true, riichi = riichiDeclared[seat], ippatsu = ippatsu[seat],
        seatWind = seat, prevalentWind = 0,
        doraIndicators = doraIndicators, uraIndicators = uraIndicators,
        rinshan = afterKong, haitei = lastDrawWasWallLast
    )

    fun computeRon(seat: Int, tile: Int, isChankan: Boolean = false, loserSeat: Int = -1): RiichiScore {
        // 振听对荣和一律生效：抢杠同样属于荣和，不能绕过振听
        if (isFuriten(seat)) {
            return RiichiScore(false, 0, 0, emptyList(), 0, IntArray(4), "", "振听中，不能荣和")
        }
        val handFull = ArrayList(hands[seat]).also { it.add(tile) }
        return RiichiRules.bestScore(
            handFull, tile, melds[seat], tsumo = false, riichi = riichiDeclared[seat], ippatsu = ippatsu[seat] && !isChankan,
            seatWind = seat, prevalentWind = 0,
            doraIndicators = doraIndicators, uraIndicators = uraIndicators,
            chankan = isChankan, houtei = !isChankan && wall.isEmpty(),
            loserSeat = loserSeat
        )
    }

    fun declareWin(seat: Int, tile: Int, selfDrawn: Boolean, loserSeat: Int = -1, isChankan: Boolean = false): RiichiScore {
        val score = if (selfDrawn) computeTsumo(seat) else computeRon(seat, tile, isChankan, loserSeat)
        if (!score.valid) return score
        val (deltas, label) = RiichiRules.settle(score, seat, selfDrawn, loserSeat)
        for (s in 0..3) scores[s] += deltas[s]
        scores[seat] += kyotaku * 1000
        val stickText = if (kyotaku > 0) "（含立直棒 ${kyotaku * 1000} 点）" else ""
        kyotaku = 0
        phase = OVER
        winner = seat
        winTile = tile
        winSelfDraw = selfDrawn
        winLoser = loserSeat
        winScore = score
        val yakus = score.yaku.joinToString("、") { "${it.name}${it.han}番" }
        roundOverText = buildString {
            append("${seatName(seat)} ${if (selfDrawn) "自摸" else "荣和"} ${MahjongTiles.name(tile)}：${score.han}番 ${score.fu}符$stickText\n")
            append("$label\n")
            append(yakus)
        }
        lastActionNote = "${seatName(seat)} ${if (selfDrawn) "自摸" else "荣和"}！"
        return score
    }

    fun finishDraw() {
        if (phase != PLAYING) return
        val tenpai = BooleanArray(4)
        var tenpaiCount = 0
        for (s in 0..3) {
            tenpai[s] = RiichiRules.isTenpai(hands[s], melds[s])
            if (tenpai[s]) tenpaiCount++
        }
        if (tenpaiCount in 1..3) {
            val notenCount = 4 - tenpaiCount
            val total = 3000
            val gainEach = total / tenpaiCount
            val payEach = total / notenCount
            for (s in 0..3) {
                if (tenpai[s]) scores[s] += gainEach else scores[s] -= payEach
            }
        }
        phase = OVER
        winner = -1
        val names = (0..3).filter { tenpai[it] }.joinToString("、") { seatName(it) }
        roundOverText = if (tenpaiCount == 0) "流局：无人听牌"
        else "流局：听牌者 $names（$tenpaiCount 人听牌，已结算听牌罚符）"
        lastActionNote = "流局"
    }

    /** 场上已经发生的杠总数；日麻一局最多 4 杠，之后不能再开第 5 杠。 */
    fun totalKans(): Int = melds.sumOf { list ->
        list.count { it.kind == RiichiRules.KAN_CLOSED || it.kind == RiichiRules.KAN_ADD || it.kind == RiichiRules.KAN_OPEN }
    }

    fun canPon(seat: Int, tile: Int): Boolean =
        wall.isNotEmpty() && !riichiDeclared[seat] && hands[seat].count { it == tile } >= 2

    fun canDaiminkan(seat: Int, tile: Int): Boolean =
        wall.isNotEmpty() && totalKans() < 4 && !riichiDeclared[seat] && hands[seat].count { it == tile } >= 3

    fun canChi(seat: Int, tile: Int): List<List<Int>> {
        // 牌墙摸空后的最后一张弃牌只能荣和，不能再吃碰杠
        if (wall.isEmpty()) return emptyList()
        if (seat == lastDiscarder) return emptyList()
        if ((lastDiscarder + 1) % 4 != seat) return emptyList()
        if (riichiDeclared[seat]) return emptyList()
        return McrRules.chiOptions(hands[seat], tile)
    }

    /** 立直后暗杠限制：必须是刚摸到的牌，且暗杠前后听牌张完全不变。 */
    private fun canRiichiAnGang(seat: Int, tile: Int): Boolean {
        if (drawn[seat] != tile) return false
        val beforeHand = ArrayList(hands[seat]).also { it.remove(tile) }
        val before = RiichiRules.waitTiles(beforeHand, melds[seat]).toSet()
        if (before.isEmpty()) return false
        val afterHand = ArrayList(hands[seat])
        repeat(4) { afterHand.remove(tile) }
        val afterMelds = ArrayList(melds[seat]).also { it.add(RiichiMeld(RiichiRules.KAN_CLOSED, tile)) }
        val after = RiichiRules.waitTiles(afterHand, afterMelds).toSet()
        return before == after
    }

    fun canAnGang(seat: Int, tile: Int): Boolean {
        if (phase != PLAYING || wall.isEmpty() || drawn[seat] < 0) return false
        if (totalKans() >= 4) return false
        if (tile !in 0..33 || hands[seat].count { it == tile } < 4) return false
        if (riichiDeclared[seat] && !canRiichiAnGang(seat, tile)) return false
        return true
    }

    fun findAnGang(seat: Int): Int? {
        if (wall.isEmpty()) return null
        for (t in 0 until 34) if (canAnGang(seat, t)) return t
        return null
    }

    private fun canKakan(seat: Int, tile: Int): Boolean {
        if (phase != PLAYING || wall.isEmpty() || totalKans() >= 4 || riichiDeclared[seat] || drawn[seat] < 0) return false
        return melds[seat].any { it.kind == RiichiRules.PON && it.tile == tile } && hands[seat].any { it == tile }
    }

    fun findKakan(seat: Int): Int? {
        if (phase != PLAYING || wall.isEmpty() || totalKans() >= 4 || riichiDeclared[seat] || drawn[seat] < 0) return null
        for (m in melds[seat]) if (canKakan(seat, m.tile)) return m.tile
        return null
    }

    private fun takeClaimedDiscard(fromSeat: Int) {
        if (fromSeat in 0..3 && rivers[fromSeat].isNotEmpty()) {
            rivers[fromSeat].removeAt(rivers[fromSeat].lastIndex)
        }
        lastDiscard = -1
        lastDiscarder = -1
    }

    fun doPon(seat: Int, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || seat == fromSeat || lastDiscard != tile || lastDiscarder != fromSeat) return
        if (!canPon(seat, tile)) return
        ippatsu.fill(false)
        repeat(2) { hands[seat].remove(tile) }
        takeClaimedDiscard(fromSeat)
        melds[seat].add(RiichiMeld(RiichiRules.PON, tile, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 碰 ${MahjongTiles.name(tile)}"
        appendEvent(
            JSONObject().put("type", "pon").put("actor", seat).put("target", fromSeat)
                .put("pai", mjaiTile(tile)).put("consumed", JSONArray(listOf(mjaiTile(tile), mjaiTile(tile))))
        )
    }

    fun doDaiminkan(seat: Int, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || seat == fromSeat || lastDiscard != tile || lastDiscarder != fromSeat) return
        if (!canDaiminkan(seat, tile)) return
        ippatsu.fill(false)
        repeat(3) { hands[seat].remove(tile) }
        takeClaimedDiscard(fromSeat)
        melds[seat].add(RiichiMeld(RiichiRules.KAN_OPEN, tile, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 大明杠 ${MahjongTiles.name(tile)}"
        appendEvent(
            JSONObject().put("type", "daiminkan").put("actor", seat).put("target", fromSeat)
                .put("pai", mjaiTile(tile))
                .put("consumed", JSONArray(listOf(mjaiTile(tile), mjaiTile(tile), mjaiTile(tile))))
        )
        revealDora()
        draw(seat, replacement = true)
    }

    fun doAnGang(seat: Int, tile: Int) {
        if (!canAnGang(seat, tile)) return
        ippatsu.fill(false)
        repeat(4) { hands[seat].remove(tile) }
        melds[seat].add(RiichiMeld(RiichiRules.KAN_CLOSED, tile))
        lastActionNote = "${seatName(seat)} 暗杠 ${MahjongTiles.name(tile)}"
        appendEvent(
            JSONObject().put("type", "ankan").put("actor", seat)
                .put("consumed", JSONArray(listOf(mjaiTile(tile), mjaiTile(tile), mjaiTile(tile), mjaiTile(tile))))
        )
        revealDora()
        draw(seat, replacement = true)
    }

    fun doKakan(seat: Int, tile: Int) {
        if (!canKakan(seat, tile)) return
        val idx = melds[seat].indexOfFirst { it.kind == RiichiRules.PON && it.tile == tile }
        if (idx < 0 || hands[seat].indexOf(tile) < 0) return
        ippatsu.fill(false)
        hands[seat].remove(tile)
        val m = melds[seat][idx]
        melds[seat][idx] = RiichiMeld(RiichiRules.KAN_ADD, tile, m.fromSeat)
        lastActionNote = "${seatName(seat)} 加杠 ${MahjongTiles.name(tile)}"
        appendEvent(
            JSONObject().put("type", "kakan").put("actor", seat).put("pai", mjaiTile(tile))
                .put("consumed", JSONArray(listOf(mjaiTile(tile), mjaiTile(tile), mjaiTile(tile))))
        )
        revealDora()
        draw(seat, replacement = true)
    }

    fun doChi(seat: Int, option: List<Int>, tile: Int, fromSeat: Int) {
        if (phase != PLAYING || option.size != 3 || tile !in option) return
        if (seat == fromSeat || lastDiscard != tile || lastDiscarder != fromSeat) return
        if ((fromSeat + 1) % 4 != seat) return
        if (canChi(seat, tile).none { it.sorted() == option.sorted() }) return
        ippatsu.fill(false)
        val need = option.toMutableList()
        need.remove(tile)
        if (need.any { it !in hands[seat] }) return
        for (t in need) hands[seat].remove(t)
        takeClaimedDiscard(fromSeat)
        val low = option.minOrNull() ?: tile
        melds[seat].add(RiichiMeld(RiichiRules.CHI, low, fromSeat))
        pendingClaim = true
        drawn[seat] = -1
        lastActionNote = "${seatName(seat)} 吃 ${option.joinToString(" ") { MahjongTiles.name(it) }}"
        val consumed = JSONArray()
        for (t in need) consumed.put(mjaiTile(t))
        appendEvent(
            JSONObject().put("type", "chi").put("actor", seat).put("target", fromSeat)
                .put("pai", mjaiTile(tile)).put("consumed", consumed)
        )
    }

    fun saveState(): String {
        fun cards(list: List<Int>) = list.joinToString(",")
        fun bits(b: BooleanArray) = b.joinToString("") { if (it) "1" else "0" }
        fun bool(b: Boolean) = if (b) "1" else "0"
        val handsEnc = (0..3).joinToString(";") { cards(hands[it]) }
        val meldsEnc = (0..3).joinToString(";") { s ->
            melds[s].joinToString("+") { "${it.kind},${it.tile},${it.fromSeat}" }
        }
        val riversEnc = (0..3).joinToString(";") { cards(rivers[it]) }
        val chiEnc = if (humanChiOptions.isEmpty()) "-"
            else humanChiOptions.joinToString("+") { cards(it) }
        val wsEnc = winScore?.let { sc ->
            val o = JSONObject()
                .put("valid", sc.valid).put("han", sc.han).put("fu", sc.fu)
                .put("basePoints", sc.basePoints).put("label", sc.label).put("error", sc.error)
                .put("yaku", JSONArray().apply {
                    for (y in sc.yaku) put(JSONObject().put("name", y.name).put("han", y.han))
                })
                .put("deltas", JSONArray().apply { for (d in sc.deltas) put(d) })
            URLEncoder.encode(o.toString(), "UTF-8")
        } ?: "-"
        val eventsEnc = if (events.isEmpty()) "-"
            else events.joinToString(";") { URLEncoder.encode(it.toString(), "UTF-8") }
        return listOf(
            kyotaku.toString(), current.toString(), phase.toString(), winner.toString(),
            winTile.toString(), bool(winSelfDraw), winLoser.toString(), wsEnc,
            lastDiscard.toString(), lastDiscarder.toString(), bool(afterKong), bool(lastDrawWasWallLast),
            bool(pendingClaim), bool(awaitingHumanClaim), claimTile.toString(), claimFrom.toString(),
            bool(humanCanHu), bool(humanCanPeng), bool(humanCanGang), chiEnc, bool(humanJustDrew),
            roundOverText.replace("|", "｜"), lastActionNote.replace("|", "｜"),
            handsEnc, meldsEnc, riversEnc, cards(wall), cards(deadWall),
            cards(doraIndicators), cards(uraIndicators), scores.joinToString(","),
            bits(riichiDeclared), bits(riichiPending), bits(ippatsu), bits(tempFuriten), bits(riichiFuriten),
            drawn.joinToString(","), eventsEnc
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|", limit = 38)
            if (p.size < 38) return false
            fun intAt(i: Int): Int = p[i].toIntOrNull() ?: throw IllegalArgumentException()
            fun boolAt(i: Int) = p[i] == "1"
            fun parseCards(text: String): List<Int> {
                if (text.isBlank()) return emptyList()
                val out = ArrayList<Int>()
                for (tok in text.split(",")) {
                    val v = tok.toIntOrNull() ?: throw IllegalArgumentException()
                    if (v !in 0..33) throw IllegalArgumentException()
                    out.add(v)
                }
                return out
            }
            fun parseBits(text: String, n: Int): BooleanArray {
                if (text.length != n) throw IllegalArgumentException()
                return BooleanArray(n) { i -> when (text[i]) { '1' -> true; '0' -> false; else -> throw IllegalArgumentException() } }
            }
            val ky = intAt(0); val cur = intAt(1); val ph = intAt(2); val wn = intAt(3)
            val wt = intAt(4); val wl = intAt(6); val ld = intAt(8); val ldr = intAt(9)
            if (ky < 0 || cur !in 0..3 || ph !in 0..1 || wn !in -1..3) return false
            if (wt !in -1..33 || wl !in -1..3 || ld !in -1..33 || ldr !in -1..3) return false
            val ct = intAt(14); val cf = intAt(15)
            if (ct !in -1..33 || cf !in -1..3) return false
            val newChi = if (p[19] == "-") emptyList() else p[19].split("+").map { parseCards(it) }
            val ws: RiichiScore? = if (p[7] == "-") null else {
                val o = JSONObject(URLDecoder.decode(p[7], "UTF-8"))
                val yArr = o.optJSONArray("yaku") ?: JSONArray()
                val yaku = ArrayList<RiichiYaku>()
                for (i in 0 until yArr.length()) {
                    val yo = yArr.optJSONObject(i) ?: continue
                    yaku.add(RiichiYaku(yo.optString("name"), yo.optInt("han")))
                }
                val dArr = o.optJSONArray("deltas") ?: JSONArray()
                val deltas = IntArray(4) { i -> dArr.optInt(i, 0) }
                RiichiScore(o.optBoolean("valid"), o.optInt("han"), o.optInt("fu"), yaku,
                    o.optInt("basePoints"), deltas, o.optString("label"), o.optString("error"))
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
                    if (f.size != 3) throw IllegalArgumentException()
                    val kind = f[0].toIntOrNull() ?: throw IllegalArgumentException()
                    val tile = f[1].toIntOrNull() ?: throw IllegalArgumentException()
                    val from = f[2].toIntOrNull() ?: throw IllegalArgumentException()
                    if (kind !in 0..4 || tile !in 0..33 || from !in -1..3) throw IllegalArgumentException()
                    RiichiMeld(kind, tile, from)
                }
            }
            val newRivers = Array(4) { parseCards(riverParts[it]) }
            val newWall = parseCards(p[26]).toMutableList()
            val newDeadWall = parseCards(p[27]).toMutableList()
            val newDora = parseCards(p[28])
            val newUra = parseCards(p[29])
            val scoreParts = p[30].split(",")
            if (scoreParts.size != 4) return false
            val newScores = IntArray(4) { i -> scoreParts[i].toIntOrNull() ?: return false }
            val newRd = parseBits(p[31], 4); val newRp = parseBits(p[32], 4)
            val newIpp = parseBits(p[33], 4); val newTf = parseBits(p[34], 4)
            val newRf = parseBits(p[35], 4)
            val drParts = p[36].split(",")
            if (drParts.size != 4) return false
            val newDrawn = IntArray(4) { i ->
                val v = drParts[i].toIntOrNull() ?: return false
                if (v !in -1..33) return false
                v
            }
            val newEvents = ArrayList<JSONObject>()
            if (p[37] != "-" && p[37].isNotEmpty()) {
                for (part in p[37].split(";")) {
                    newEvents.add(JSONObject(URLDecoder.decode(part, "UTF-8")))
                }
            }
            for (seat in 0..3) {
                hands[seat].clear(); hands[seat].addAll(newHands[seat])
                melds[seat].clear(); melds[seat].addAll(newMelds[seat])
                rivers[seat].clear(); rivers[seat].addAll(newRivers[seat])
                scores[seat] = newScores[seat]
                riichiDeclared[seat] = newRd[seat]; riichiPending[seat] = newRp[seat]
                ippatsu[seat] = newIpp[seat]; tempFuriten[seat] = newTf[seat]
                riichiFuriten[seat] = newRf[seat]; drawn[seat] = newDrawn[seat]
            }
            wall.clear(); wall.addAll(newWall)
            deadWall.clear(); deadWall.addAll(newDeadWall)
            doraIndicators.clear(); doraIndicators.addAll(newDora)
            uraIndicators.clear(); uraIndicators.addAll(newUra)
            kyotaku = ky; current = cur; phase = ph; winner = wn
            winTile = wt; winSelfDraw = boolAt(5); winLoser = wl; winScore = ws
            lastDiscard = ld; lastDiscarder = ldr
            afterKong = boolAt(10); lastDrawWasWallLast = boolAt(11)
            pendingClaim = boolAt(12); awaitingHumanClaim = boolAt(13)
            claimTile = ct; claimFrom = cf
            humanCanHu = boolAt(16); humanCanPeng = boolAt(17); humanCanGang = boolAt(18)
            humanChiOptions = newChi; humanJustDrew = boolAt(20)
            roundOverText = p[21]; lastActionNote = p[22]
            events.clear(); events.addAll(newEvents)
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun riichiRequest(seat: Int): JSONObject = JSONObject()
        .put("seat", seat)
        .put("events", JSONArray(events))

    fun seatName(seat: Int): String = when (seat) {
        0 -> "你(东)"
        1 -> "电脑南家"
        2 -> "电脑西家"
        3 -> "电脑北家"
        else -> "玩家$seat"
    }
}