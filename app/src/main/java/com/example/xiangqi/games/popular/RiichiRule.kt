package com.example.xiangqi.games.popular

/** 日本立直麻将副露。kind: 0 吃（tile=最小张）、1 碰、2 大明杠、3 加杠、4 暗杠。 */
data class RiichiMeld(val kind: Int, val tile: Int, val fromSeat: Int = -1) {
    val isKan: Boolean get() = kind >= 2
    val isOpen: Boolean get() = kind != 4
    fun tiles(): List<Int> = when (kind) {
        0 -> listOf(tile, tile + 1, tile + 2)
        1 -> listOf(tile, tile, tile)
        else -> listOf(tile, tile, tile, tile)
    }
}

data class RiichiYaku(val name: String, val han: Int)

data class RiichiScore(
    val valid: Boolean,
    val han: Int,
    val fu: Int,
    val yaku: List<RiichiYaku>,
    val basePoints: Int,
    val deltas: IntArray,
    val label: String,
    val error: String = ""
)

/** 日本立直麻将规则：和牌分解、役种、符数、点数、听牌判定。 */
object RiichiRules {
    const val CHI = 0
    const val PON = 1
    const val KAN_OPEN = 2
    const val KAN_ADD = 3
    const val KAN_CLOSED = 4

    private data class DecMeld(val type: Int, val tile: Int, val kan: Boolean = false) // type 0 刻/杠, 1 顺
    private data class OpenMeld(val type: Int, val tile: Int, val kan: Boolean, val concealed: Boolean)
    private data class Decomp(
        val melds: List<DecMeld>,
        val pair: Int,
        val chiitoi: Boolean = false,
        val kokushi: Boolean = false
    )

    private fun countsOf(tiles: List<Int>): IntArray {
        val c = IntArray(34)
        for (t in tiles) if (t in 0 until 34) c[t]++
        return c
    }

    private fun allZero(c: IntArray): Boolean {
        for (x in c) if (x > 0) return false
        return true
    }

    private fun decomposeMelds(c: IntArray, need: Int, cur: MutableList<DecMeld>, out: MutableList<List<DecMeld>>) {
        if (cur.size == need) {
            if (allZero(c)) out.add(cur.toList())
            return
        }
        var first = -1
        for (i in 0 until 34) if (c[i] > 0) { first = i; break }
        if (first < 0) return
        // 刻子
        if (c[first] >= 3) {
            c[first] -= 3
            cur.add(DecMeld(0, first))
            decomposeMelds(c, need, cur, out)
            cur.removeAt(cur.size - 1)
            c[first] += 3
        }
        // 顺子
        if (first < 27 && first % 9 <= 6 && c[first + 1] > 0 && c[first + 2] > 0) {
            c[first]--; c[first + 1]--; c[first + 2]--
            cur.add(DecMeld(1, first))
            decomposeMelds(c, need, cur, out)
            cur.removeAt(cur.size - 1)
            c[first]++; c[first + 1]++; c[first + 2]++
        }
    }

    private val orphanIds = intArrayOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33)

    private fun decompositions(handFull: List<Int>, openMelds: List<RiichiMeld>): List<Decomp> {
        val out = ArrayList<Decomp>()
        if (handFull.size + openMelds.size * 3 != 14) return out
        val c = countsOf(handFull)
        val need = 4 - openMelds.size
        if (need < 0) return out
        // 七对子 / 国士无双（门清）
        if (openMelds.isEmpty() && handFull.size == 14) {
            if (c.count { it == 2 } == 7) out.add(Decomp(emptyList(), -1, chiitoi = true))
            var kok = true
            var seenPair = false
            for (t in 0 until 34) {
                if (t in orphanIds) {
                    if (c[t] < 1 || c[t] > 2) { kok = false; break }
                    if (c[t] == 2) {
                        if (seenPair) { kok = false; break }
                        seenPair = true
                    }
                } else if (c[t] != 0) { kok = false; break }
            }
            if (kok && seenPair) out.add(Decomp(emptyList(), -1, kokushi = true))
        }
        // 标准型：枚举雀头
        for (p in 0 until 34) {
            if (c[p] < 2) continue
            c[p] -= 2
            val meldLists = ArrayList<List<DecMeld>>()
            decomposeMelds(c, need, ArrayList(), meldLists)
            for (ml in meldLists) out.add(Decomp(ml, p))
            c[p] += 2
        }
        return out
    }

    private fun convertOpen(openMelds: List<RiichiMeld>): List<OpenMeld> = openMelds.map { m ->
        when (m.kind) {
            0 -> OpenMeld(1, m.tile, false, false)
            1 -> OpenMeld(0, m.tile, false, false)
            KAN_CLOSED -> OpenMeld(0, m.tile, true, true)
            else -> OpenMeld(0, m.tile, true, false)
        }
    }

    private fun waitTypesFor(d: Decomp, winTile: Int): List<String> {
        if (d.kokushi) return listOf("tanki")
        if (d.chiitoi) return listOf("tanki")
        val out = ArrayList<String>()
        if (d.pair == winTile) out.add("tanki")
        for (m in d.melds) {
            if (m.type == 0) {
                if (!m.kan && m.tile == winTile) out.add("shanpon")
            } else {
                val s = m.tile
                if (winTile in s..(s + 2)) {
                    when {
                        winTile == s + 1 -> out.add("kanchan")
                        (winTile == s + 2 && s % 9 == 0) || (winTile == s && s % 9 == 6) -> out.add("penchan")
                        else -> out.add("ryanmen")
                    }
                }
            }
        }
        if (out.isEmpty()) out.add("tanki")
        return out
    }

    fun doraFromIndicator(ind: Int): Int = when {
        ind < 27 -> {
            val s = ind / 9
            val r = ind % 9
            s * 9 + (r + 1) % 9
        }
        ind < 31 -> 27 + (ind - 27 + 1) % 4
        // 三元牌编号：31 中 / 32 发 / 33 白；日麻宝牌顺序为 白→发→中→白。
        // 因此指示牌 中(31) → 宝牌 白(33)，发(32) → 中(31)，白(33) → 发(32)。
        ind == 31 -> 33
        ind == 32 -> 31
        ind == 33 -> 32
        else -> ind
    }

    private fun scoreToDeltas(base: Int, han: Int, tsumo: Boolean, winnerSeat: Int, loserSeat: Int): Pair<IntArray, String> {
        val deltas = IntArray(4)
        val dealer = winnerSeat == 0
        fun ceil100(x: Int): Int = ((x + 99) / 100) * 100
        if (tsumo) {
            if (dealer) {
                val each = ceil100(base * 2)
                for (s in 0..3) if (s != winnerSeat) {
                    deltas[s] -= each
                    deltas[winnerSeat] += each
                }
                return deltas to "自摸每家 $each 点（共 ${each * 3} 点）"
            } else {
                val fromDealer = ceil100(base * 2)
                val fromOther = ceil100(base)
                var total = 0
                for (s in 0..3) if (s != winnerSeat) {
                    val pay = if (s == 0) fromDealer else fromOther
                    deltas[s] -= pay
                    total += pay
                }
                deltas[winnerSeat] += total
                return deltas to "自摸 庄家 $fromDealer / 闲家 $fromOther（共 $total 点）"
            }
        } else {
            val pay = ceil100(if (dealer) base * 6 else base * 4)
            // 未指定放铳者时不做无对手方的凭空加分，保证四家分差始终零和
            if (loserSeat in 0..3 && loserSeat != winnerSeat) {
                deltas[winnerSeat] += pay
                deltas[loserSeat] -= pay
            }
            return deltas to "荣和 $pay 点"
        }
    }

    private fun basePoints(han: Int, fu: Int): Int {
        if (han >= 13) return 8000
        if (han >= 11) return 6000
        if (han >= 8) return 4000
        if (han >= 6) return 3000
        if (han >= 5) return 2000
        val b = fu shl (han + 2)
        return if (b >= 2000) 2000 else b
    }

    private fun isValuePair(pair: Int, seatWind: Int, prevalentWind: Int): Boolean {
        if (pair >= 31) return true
        if (pair == 27 + seatWind) return true
        if (pair == 27 + prevalentWind) return true
        return false
    }

    private fun evaluate(
        d: Decomp,
        wt: String,
        handFull: List<Int>,
        winTile: Int,
        openMelds: List<RiichiMeld>,
        tsumo: Boolean,
        riichi: Boolean,
        ippatsu: Boolean,
        seatWind: Int,
        prevalentWind: Int,
        doraIndicators: List<Int>,
        uraIndicators: List<Int>,
        chankan: Boolean = false,
        rinshan: Boolean = false,
        haitei: Boolean = false,
        houtei: Boolean = false,
        loserSeat: Int = -1
    ): RiichiScore? {
        val opens = convertOpen(openMelds)
        val closed = opens.all { it.concealed }
        val allTiles = ArrayList<Int>(handFull)
        for (m in openMelds) allTiles.addAll(m.tiles())
        val yaku = ArrayList<RiichiYaku>()
        var allMeldsSeqTriplet = ArrayList<Pair<Boolean, Int>>() // (isSequence, tile)
        for (m in opens) allMeldsSeqTriplet.add((m.type == 1) to m.tile)
        for (m in d.melds) allMeldsSeqTriplet.add((m.type == 1) to m.tile)

        // 役满判定
        if (d.kokushi) {
            yaku.add(RiichiYaku("国士无双", 13))
        }
        var concealedTripletCount = opens.count { it.concealed && it.type == 0 }
        // 统计暗刻：门清手牌中的刻子；荣和双碰完成的那组刻子算明刻
        if (!d.chiitoi && !d.kokushi) {
            for (m in d.melds) {
                if (m.type == 0) {
                    val ronShanpon = !tsumo && wt == "shanpon" && m.tile == winTile
                    if (!ronShanpon) concealedTripletCount++
                }
            }
        }
        val kanCount = opens.count { it.kan }
        val allTriplets = allMeldsSeqTriplet.all { !it.first }
        val allSequences = allMeldsSeqTriplet.all { it.first }

        if (!d.kokushi) {
            // 四暗刻
            if (!d.chiitoi && allTriplets && closed && concealedTripletCount == 4) {
                // 荣和单骑可以，双碰荣和时上面已把完成刻子排除，所以只有 3 组暗刻
                yaku.add(RiichiYaku("四暗刻", 13))
            }
            // 大三元
            if (!d.chiitoi) {
                val dragonTriplets = allMeldsSeqTriplet.count { (seq, tile) -> !seq && tile in 31..33 }
                if (dragonTriplets >= 3) yaku.add(RiichiYaku("大三元", 13))
                val windTriplets = allMeldsSeqTriplet.count { (seq, tile) -> !seq && tile in 27..30 }
                if (windTriplets >= 4) yaku.add(RiichiYaku("大四喜", 13))
                else if (windTriplets == 3 && d.pair in 27..30) yaku.add(RiichiYaku("小四喜", 13))
            }
            // 字一色
            if (allTiles.all { it >= 27 }) yaku.add(RiichiYaku("字一色", 13))
            // 清老头
            if (allTiles.all { MahjongTiles.isTerminal(it) }) yaku.add(RiichiYaku("清老头", 13))
            // 绿一色：2s3s4s6s8s + 发（本 App 编号中 9..17 为条子，所以 2s=10）
            val green = setOf(10, 11, 12, 14, 16, 32)
            if (allTiles.all { it in green }) yaku.add(RiichiYaku("绿一色", 13))
            // 四杠子
            if (kanCount == 4) yaku.add(RiichiYaku("四杠子", 13))
            // 九莲宝灯
            if (closed && openMelds.isEmpty() && allTiles.size == 14) {
                val suits = allTiles.map { it / 9 }.toSet()
                if (allTiles.all { it < 27 } && suits.size == 1) {
                    val c = countsOf(allTiles)
                    val base = suits.first() * 9
                    var ok = c[base] >= 3 && c[base + 8] >= 3
                    for (r in 1..7) if (c[base + r] < 1) ok = false
                    if (ok) yaku.add(RiichiYaku("九莲宝灯", 13))
                }
            }
        }

        var isYakuman = yaku.any { it.han >= 13 }
        var fu = 0
        var isPinfu = false
        var normalYaku = ArrayList<RiichiYaku>()

        if (isYakuman) {
            // 役满不叠加常规役与宝牌
            val hanY = yaku.sumOf { it.han }
            val baseY = 8000 * yaku.size
            val (deltasY, labelY) = scoreToDeltas(baseY, hanY, tsumo, seatWind, -1)
            return RiichiScore(true, hanY, 0, yaku, baseY, deltasY, labelY + "（役满）")
        }

        // ---------- 常规役 ----------
        if (riichi && closed) normalYaku.add(RiichiYaku("立直", 1))
        if (riichi && ippatsu && closed) normalYaku.add(RiichiYaku("一发", 1))
        if (closed && tsumo) normalYaku.add(RiichiYaku("门前清自摸和", 1))
        if (chankan) normalYaku.add(RiichiYaku("抢杠", 1))
        if (rinshan) normalYaku.add(RiichiYaku("岭上开花", 1))
        if (haitei) normalYaku.add(RiichiYaku("海底摸月", 1))
        if (houtei) normalYaku.add(RiichiYaku("河底捞鱼", 1))

        if (d.chiitoi) {
            normalYaku.add(RiichiYaku("七对子", 2))
            fu = 25
            // 七对子也可与混老头复合（例如 1m1m9m9m1p1p9p9p东东南南西西）
            if (allTiles.all { MahjongTiles.isTerminalOrHonor(it) } && allTiles.any { it >= 27 }) {
                normalYaku.add(RiichiYaku("混老头", 2))
            }
        } else {
            val pinfu = closed && allSequences && !isValuePair(d.pair, seatWind, prevalentWind) && wt == "ryanmen"
            isPinfu = pinfu
            if (pinfu) normalYaku.add(RiichiYaku("平和", 1))
            if (allTriplets) normalYaku.add(RiichiYaku("对对和", 2))
            if (concealedTripletCount >= 3) normalYaku.add(RiichiYaku("三暗刻", 2))
        }

        if (allTiles.all { MahjongTiles.isSimple(it) }) normalYaku.add(RiichiYaku("断幺九", 1))

        // 役牌
        if (!d.chiitoi && !d.kokushi) {
            var yakuhaiHan = 0
            for ((seq, tile) in allMeldsSeqTriplet) {
                if (seq) continue
                if (tile in 31..33) yakuhaiHan += 1
                if (tile == 27 + seatWind) yakuhaiHan += 1
                if (tile == 27 + prevalentWind) yakuhaiHan += 1
            }
            if (yakuhaiHan > 0) normalYaku.add(RiichiYaku("役牌", yakuhaiHan))
        }

        // 一杯口 / 二杯口
        if (closed && !d.chiitoi && !d.kokushi) {
            val seqCounts = IntArray(27)
            for (m in d.melds) if (m.type == 1) seqCounts[m.tile]++
            val pairs = seqCounts.count { it >= 2 }
            if (pairs >= 2) normalYaku.add(RiichiYaku("二杯口", 3))
            else if (pairs == 1) normalYaku.add(RiichiYaku("一杯口", 1))
        }

        // 混一色 / 清一色
        if (!d.kokushi) {
            val nums = allTiles.filter { it < 27 }
            val hasHonor = allTiles.any { it >= 27 }
            val suits = nums.map { it / 9 }.toSet()
            if (nums.isNotEmpty() && suits.size == 1) {
                if (hasHonor) normalYaku.add(RiichiYaku("混一色", if (closed) 3 else 2))
                else normalYaku.add(RiichiYaku("清一色", if (closed) 6 else 5))
            }
        }

        if (!d.chiitoi && !d.kokushi) {
            // 三色同顺 / 一气通贯
            val seqs = allMeldsSeqTriplet.filter { it.first }.map { it.second }
            val seqRanks = seqs.map { it % 9 to it / 9 }
            for (rank in 0..6) {
                if ((0..2).all { s -> seqRanks.any { it.first == rank && it.second == s } }) {
                    normalYaku.add(RiichiYaku("三色同顺", if (closed) 2 else 1))
                    break
                }
            }
            for (s in 0..2) {
                if (seqs.any { it == s * 9 } && seqs.any { it == s * 9 + 3 } && seqs.any { it == s * 9 + 6 }) {
                    normalYaku.add(RiichiYaku("一气通贯", if (closed) 2 else 1))
                    break
                }
            }
            // 三色同刻
            val tripRanks = allMeldsSeqTriplet.filter { !it.first && it.second < 27 }.map { it.second % 9 to it.second / 9 }
            for (rank in 0..8) {
                if ((0..2).all { s -> tripRanks.any { it.first == rank && it.second == s } }) {
                    normalYaku.add(RiichiYaku("三色同刻", 2))
                    break
                }
            }
            // 三杠子
            if (kanCount == 3) normalYaku.add(RiichiYaku("三杠子", 2))
            // 小三元
            val dragonTrip = allMeldsSeqTriplet.count { (seq, tile) -> !seq && tile in 31..33 }
            if (dragonTrip == 2 && d.pair in 31..33) normalYaku.add(RiichiYaku("小三元", 2))

            // 混老头 / 混全带幺九 / 纯全带幺九
            val allGroups = allMeldsSeqTriplet.map { (seq, tile) ->
                if (seq) (tile % 9 == 0 || tile % 9 == 6) else MahjongTiles.isTerminalOrHonor(tile)
            } + listOf(MahjongTiles.isTerminalOrHonor(d.pair))
            val allTerminalHonorGroups = allGroups.all { it }
            val hasSeq = allMeldsSeqTriplet.any { it.first }
            val hasHonorTile = allTiles.any { it >= 27 }
            if (allTerminalHonorGroups) {
                if (!hasSeq && !hasHonorTile) {
                    // 清老头已在役满；这里略
                } else if (!hasSeq && hasHonorTile) {
                    normalYaku.add(RiichiYaku("混老头", 2))
                } else if (hasSeq && !hasHonorTile) {
                    normalYaku.add(RiichiYaku("纯全带幺九", if (closed) 3 else 2))
                } else if (hasSeq) {
                    normalYaku.add(RiichiYaku("混全带幺九", if (closed) 2 else 1))
                }
            }
        }

        // 是否有役（宝牌不算役）
        if (normalYaku.isEmpty()) return null

        // 宝牌
        var dora = 0
        for (ind in doraIndicators) {
            val dTile = doraFromIndicator(ind)
            dora += allTiles.count { it == dTile }
        }
        if (riichi) {
            for (ind in uraIndicators) {
                val dTile = doraFromIndicator(ind)
                dora += allTiles.count { it == dTile }
            }
        }
        val allYaku = ArrayList(normalYaku)
        if (dora > 0) allYaku.add(RiichiYaku("宝牌", dora))
        val han = normalYaku.sumOf { it.han } + dora

        // 符数
        if (d.chiitoi) {
            fu = 25
        } else if (isPinfu) {
            // 平和自摸固定 20 符（不向上进位），平和荣和 30 符
            fu = if (tsumo) 20 else 30
        } else {
            var f = 20
            if (closed && !tsumo) f += 10
            if (tsumo) f += 2
            // 雀头
            if (d.pair >= 31) f += 2
            if (d.pair == 27 + seatWind) f += 2
            if (d.pair == 27 + prevalentWind) f += 2
            // 副露（含暗杠）
            for (m in opens) {
                if (m.type == 1) continue
                val th = MahjongTiles.isTerminalOrHonor(m.tile)
                val open = !m.concealed
                f += when {
                    open && m.kan -> if (th) 16 else 8
                    open && !m.kan -> if (th) 4 else 2
                    !open && m.kan -> if (th) 32 else 16
                    else -> if (th) 8 else 4
                }
            }
            // 暗刻与暗杠
            for (m in d.melds) {
                if (m.type == 0) {
                    val th = MahjongTiles.isTerminalOrHonor(m.tile)
                    f += if (th) 8 else 4
                }
            }
            // 门清刻子（手牌暗刻）已包含；荣和双碰完成的那组刻子应按明刻（少算 2/4 符）
            if (!tsumo && wt == "shanpon") {
                val m = d.melds.firstOrNull { it.type == 0 && it.tile == winTile }
                if (m != null) {
                    val th = MahjongTiles.isTerminalOrHonor(winTile)
                    f -= if (th) 4 else 2 // 暗刻 8/4 -> 明刻 4/2
                }
            }
            // 听牌形
            if (wt == "kanchan" || wt == "penchan" || wt == "tanki") f += 2
            // 副露平和形荣和最低 30 符
            if (!closed && !tsumo && f == 20) f = 30
            if (closed && !tsumo && f < 30) f = 30
            fu = ((f + 9) / 10) * 10
        }

        val base = basePoints(han, fu)
        val (deltas, label) = scoreToDeltas(base, han, tsumo, seatWind, loserSeat)
        return RiichiScore(true, han, fu, allYaku, base, deltas, label)
    }

    /** 手牌（含和牌张）是否成和（只看牌型，不要求役）。 */
    fun hasWinningShape(handFull: List<Int>, openMelds: List<RiichiMeld>): Boolean =
        decompositions(handFull, openMelds).isNotEmpty()

    /** 计算最佳役种/点数。handFull 为门清手牌（含和牌张），副露由 openMelds 传入。 */
    fun bestScore(
        handFull: List<Int>,
        winTile: Int,
        openMelds: List<RiichiMeld>,
        tsumo: Boolean,
        riichi: Boolean = false,
        ippatsu: Boolean = false,
        seatWind: Int = 0,
        prevalentWind: Int = 0,
        doraIndicators: List<Int> = emptyList(),
        uraIndicators: List<Int> = emptyList(),
        chankan: Boolean = false,
        rinshan: Boolean = false,
        haitei: Boolean = false,
        houtei: Boolean = false,
        loserSeat: Int = -1
    ): RiichiScore {
        val decomps = decompositions(handFull, openMelds)
        if (decomps.isEmpty()) return RiichiScore(false, 0, 0, emptyList(), 0, IntArray(4), "", "牌型不成和")
        var best: RiichiScore? = null
        for (d in decomps) {
            for (wt in waitTypesFor(d, winTile).distinct()) {
                val r = evaluate(
                    d, wt, handFull, winTile, openMelds, tsumo, riichi, ippatsu,
                    seatWind, prevalentWind, doraIndicators, uraIndicators,
                    chankan, rinshan, haitei, houtei, loserSeat
                ) ?: continue
                if (best == null || r.han > best!!.han || (r.han == best!!.han && r.fu > best!!.fu)) {
                    best = r
                }
            }
        }
        return best ?: RiichiScore(false, 0, 0, emptyList(), 0, IntArray(4), "", "没有役，不能和牌")
    }

    /** 立直麻将点数结算（seat 为和牌者座位 0 东 / 1 南 / 2 西 / 3 北）。 */
    fun settle(score: RiichiScore, winnerSeat: Int, tsumo: Boolean, loserSeat: Int): Pair<IntArray, String> =
        scoreToDeltas(score.basePoints, score.han, tsumo, winnerSeat, loserSeat)

    /** 13 张手牌（含副露）的听牌牌列表。 */
    fun waitTiles(hand13: List<Int>, openMelds: List<RiichiMeld>): List<Int> {
        val out = ArrayList<Int>()
        for (t in 0 until 34) {
            if (hand13.count { it == t } >= 4) continue
            val full = ArrayList(hand13).also { it.add(t) }
            if (hasWinningShape(full, openMelds)) out.add(t)
        }
        return out
    }

    fun isTenpai(hand13: List<Int>, openMelds: List<RiichiMeld>): Boolean =
        waitTiles(hand13, openMelds).isNotEmpty()

    /** 立直是否合法：门清、听牌、点数≥1000、牌墙至少剩 4 张。 */
    fun canRiichi(hand13: List<Int>, openMelds: List<RiichiMeld>, points: Int, wallRemaining: Int): Boolean =
        openMelds.all { !it.isOpen } && points >= 1000 && wallRemaining >= 4 && isTenpai(hand13, openMelds)
}