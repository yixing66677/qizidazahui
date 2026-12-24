package com.example.xiangqi.games.popular

import kotlin.math.max
import kotlin.math.min

/** 麻将听牌信息：有效和牌张数、和牌种类数与按剩余枚数加权的平均和牌番数。 */
private data class MahjongTenpaiInfo(val outs: Int, val types: Int, val expectedFan: Double)

/** 中国麻将（简化四人麻将）公开牌局上下文：AI 只能看到牌河、副露与牌墙剩余张数。 */
data class MahjongContext(
    val seat: Int,
    val rivers: List<List<Int>>,
    val melds: List<List<List<Int>>>,
    val wallRemaining: Int,
    /** 各座位是否仍门清（暗杠不破门清）；旧调用方不传时按副露是否为空判断。 */
    val closedSeats: List<Boolean> = emptyList()
)

enum class MahjongClaimAction { PASS, CHI, PONG, KONG }

data class MahjongClaim(
    val action: MahjongClaimAction,
    val chiOption: List<Int>? = null
)

/**
 * 中国麻将本地 AI：
 *  - 速度：向听数 + 进张数（扣除牌河/副露已见牌）；
 *  - 打点：清一色/混一色/字一色/断幺/七对/碰碰和/混老头/大三元/小三元/十三幺/门前清/一气通贯/三色同顺等潜力评估；
 *  - 牌形：两面、嵌张、对子、刻子等复合形质量；
 *  - 防守：根据对手副露数、牌墙进度、牌河花色估算威胁；按绝张、已见张数、字牌/幺九/中张、
 *    对手弃牌与对手做牌花色计算危险度，多对手威胁取最高两家组合；落后且对手威胁大时转为弃和防守；
 *  - 鸣牌：吃/碰/杠前比较鸣牌后最优出牌的真实向听、进张、牌形与番型潜力，不做亏本鸣牌；
 *  - 自杠：暗杠/加杠前比较向听、番型与加杠被抢杠风险，不拆坏七对或顺子。
 */
object MahjongAi {

    private val ORPHANS = intArrayOf(0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33)

    fun chooseDiscard(
        hand: List<Int>,
        meldCount: Int = -1,
        visible: IntArray? = null,
        context: MahjongContext? = null
    ): Int {
        if (hand.isEmpty()) return 0
        if (context == null) return MahjongShanten.chooseDiscard(hand, meldCount, visible)
        val mc = if (meldCount in 0..4) meldCount else MahjongShanten.meldsFromHandSize(hand.size)
        val vis = visible ?: publicVisible(context)
        val ownMelds = context.melds.getOrNull(context.seat) ?: emptyList()
        val eval = evaluateDiscards(hand, mc, ownMelds, vis, context)
        if (eval.isEmpty()) return hand.first()
        return eval.minWithOrNull(compareByDescending<DiscardEval> { it.score }
            .thenBy { it.tile })?.tile ?: hand.first()
    }

    /** 对吃/碰/杠做统一评估，返回最值得的操作（没有则 PASS）。 */
    fun chooseClaim(
        hand: List<Int>,
        meldCount: Int,
        tile: Int,
        canPong: Boolean,
        canKong: Boolean,
        chiOptions: List<List<Int>>,
        visible: IntArray? = null,
        context: MahjongContext? = null
    ): MahjongClaim {
        if (hand.isEmpty() || tile !in 0..33) return MahjongClaim(MahjongClaimAction.PASS)
        if (!canPong && !canKong && chiOptions.isEmpty()) return MahjongClaim(MahjongClaimAction.PASS)
        val mc = meldCount.coerceIn(0, 4)
        val vis = visible ?: context?.let { publicVisible(it) } ?: IntArray(34)
        val ownMelds = context?.melds?.getOrNull(context.seat) ?: emptyList()
        val closedBefore = context?.closedSeats?.getOrNull(context.seat) ?: ownMelds.isEmpty()
        val base = baseState(hand, mc, ownMelds, vis, closedBefore)
        var best: MahjongClaim? = null
        var bestScore = Double.NEGATIVE_INFINITY
        var bestSh = 99

        fun consider(action: MahjongClaimAction, chi: List<Int>?, eval: StateEval) {
            val baseEff = base.effSh
            val evalEff = eval.effSh
            if (evalEff > baseEff) return
            val after = stateValue(eval)
            val before = stateValue(base)
            // 同一档位下杠有补牌红利；碰/杠优先于吃。
            val bonus = when (action) {
                MahjongClaimAction.KONG -> 420.0
                MahjongClaimAction.PONG -> 60.0
                else -> 0.0
            }
            val accept = if (evalEff < baseEff) true else if (evalEff >= 3) {
                // 远离听牌时，同向听鸣牌可固定面子并腾出废牌，接受不亏向听的吃碰杠。
                true
            } else {
                // 接近听牌时要求真实进张/打点/牌形净提升，避免拆坏好形与大牌。
                val margin = when {
                    evalEff == 2 -> -80.0
                    action == MahjongClaimAction.KONG -> 260.0
                    else -> 320.0
                }
                after + bonus >= before + margin
            }
            if (!accept) return
            val total = after + bonus + (if (evalEff < baseEff) (baseEff - evalEff) * 4000.0 else 0.0)
            val priority = when (action) {
                MahjongClaimAction.KONG -> 3
                MahjongClaimAction.PONG -> 2
                else -> 1
            }
            val bestPriority = when (best?.action) {
                MahjongClaimAction.KONG -> 3
                MahjongClaimAction.PONG -> 2
                MahjongClaimAction.CHI -> 1
                else -> 0
            }
            // 有效向听数优先；同向听时优先杠（多一次补牌与杠上开花机会），其次碰，再其次吃。
            val better = best == null || evalEff < bestSh ||
                (evalEff == bestSh && (priority > bestPriority || (priority == bestPriority && total > bestScore)))
            if (better) {
                bestSh = evalEff
                bestScore = total
                best = MahjongClaim(action, chi)
            }
        }

        val countTile = hand.count { it == tile }
        fun visibleAfter(addedMeld: List<Int>): IntArray {
            val v = vis.copyOf()
            if (tile in 0..33 && v[tile] > 0) v[tile]--
            for (t in addedMeld) if (t in 0..33) v[t]++
            return v
        }
        if (canKong && countTile >= 3) {
            val pool = handWithout(hand, tile, 3)
            val added = List(4) { tile }
            val newMelds = ownMelds + listOf(added)
            val vAfter = visibleAfter(added)
            // 对弃牌明杠属于副露，会失去门前清
            val eval = evalState(pool, mc + 1, newMelds, vAfter, closed = false)
            consider(MahjongClaimAction.KONG, null, eval)
        }
        if (canPong && countTile >= 2) {
            val pool = handWithout(hand, tile, 2)
            val added = List(3) { tile }
            val newMelds = ownMelds + listOf(added)
            bestAfterDiscard(pool, newMelds, visibleAfter(added), context)?.let { eval ->
                consider(MahjongClaimAction.PONG, null, eval)
            }
        }
        if (chiOptions.isNotEmpty()) {
            for (opt in chiOptions) {
                if (opt.size != 3 || tile !in opt) continue
                val sortedOpt = opt.sorted()
                val need = ArrayList(sortedOpt)
                need.remove(tile)
                if (need.size != 2) continue
                var pool = hand
                var ok = true
                for (x in need) {
                    val idx = pool.indexOf(x)
                    if (idx < 0) { ok = false; break }
                    pool = pool.toMutableList().also { it.removeAt(idx) }
                }
                if (!ok || pool.size != hand.size - 2) continue
                val newMelds = ownMelds + listOf(sortedOpt)
                bestAfterDiscard(pool, newMelds, visibleAfter(sortedOpt), context)?.let { eval ->
                    consider(MahjongClaimAction.CHI, sortedOpt, eval)
                }
            }
        }
        return best ?: MahjongClaim(MahjongClaimAction.PASS)
    }

    /** 番型潜力估算（不是最终计番，只用于方向性比较）。 */
    fun estimateFanPotential(
        concealed: List<Int>,
        melds: List<List<Int>>,
        closed: Boolean = melds.isEmpty()
    ): Double {
        val all = ArrayList<Int>()
        for (t in concealed) if (t in 0..33) all.add(t)
        for (m in melds) for (t in m) if (t in 0..33) all.add(t)
        if (all.isEmpty()) return 0.0
        val total = all.size
        val cnt = IntArray(34)
        for (t in all) cnt[t]++
        val allMeldsTriplets = melds.all { it.isNotEmpty() && it.size in 3..4 && it.distinct().size == 1 }
        val honorCnt = (27..33).sumOf { cnt[it] }
        val suitCnt = IntArray(3) { s -> (0 until 9).sumOf { cnt[s * 9 + it] } }
        val numSuits = suitCnt.count { it > 0 }
        var fan = 0.0

        // 一色 / 字一色 / 混一色及其接近程度
        when {
            numSuits == 0 && honorCnt > 0 -> fan += 10.0
            numSuits == 1 -> fan += if (honorCnt == 0) 6.0 else {
                // 混一色基础上，字牌越少越接近清一色，给一个渐进潜力。
                3.0 + 3.0 * (1.0 - honorCnt / 4.0).coerceIn(0.0, 1.0)
            }
            numSuits >= 2 -> {
                val meldSuits = melds.flatten().filter { it in 0..26 }.map { it / 9 }.toSet()
                val suits = when {
                    meldSuits.size > 1 -> emptyList()
                    meldSuits.size == 1 -> meldSuits.toList()
                    else -> listOf(0, 1, 2)
                }
                var bestFlush = 0.0
                for (s in suits) {
                    if (suitCnt[s] + honorCnt < 9) continue
                    var outside = 0
                    for (t in 0..26) if (t / 9 != s) outside += cnt[t]
                    if (outside > 3) continue
                    val mixed = 3.0 * (1.0 - outside * 0.25)
                    val pure = if (suitCnt[s] >= 9) {
                        6.0 * (1.0 - (outside + honorCnt) * 0.14)
                    } else 0.0
                    bestFlush = max(bestFlush, max(mixed, pure).coerceAtLeast(0.0))
                }
                fan += bestFlush
            }
        }

        // 混老头（必须含数牌；全字牌是字一色，不应再叠加混老头）
        if (numSuits > 0 && honorCnt > 0 && all.all { MahjongTiles.isTerminalOrHonor(it) }) fan += 2.0

        // 断幺
        val simples = all.count { MahjongTiles.isSimple(it) }
        if (simples == total) fan += 1.0
        else if (total >= 8 && simples >= total - 2) fan += 0.35

        // 大四喜 / 小四喜及风牌刻子潜力
        val winds = (27..30).map { cnt[it] }
        val windTriplets = winds.count { it >= 3 }
        if (windTriplets == 4) fan += 13.0
        else if (windTriplets == 3 && winds.any { it == 2 }) fan += 6.0
        else if (windTriplets == 3) fan += 2.0

        // 大三元 / 小三元
        val dragons = listOf(cnt[31], cnt[32], cnt[33])
        val dragonTriplets = dragons.count { it >= 3 }
        if (dragonTriplets == 3) fan += 8.0
        else if (dragonTriplets == 2 && dragons.any { it == 2 }) fan += 4.0

        // 一气通贯 / 三色同顺的成组与接近程度（只在确实有相应牌形时给方向分）
        for (s in 0..2) {
            val sb = s * 9
            val completeGroups = listOf(0, 3, 6).count { start ->
                (0..2).all { cnt[sb + start + it] > 0 }
            }
            if (completeGroups == 3) fan += 2.0
            else if (completeGroups == 2 && total >= 10) fan += 0.3
        }
        var sanshokuComplete = false
        var sanshokuNear = 0
        for (pos in 0..6) {
            val fullSuits = (0..2).count { s ->
                (0..2).all { cnt[s * 9 + pos + it] > 0 }
            }
            if (fullSuits == 3) { sanshokuComplete = true; break }
            if (fullSuits == 2) {
                val missingSuit = (0..2).firstOrNull { s ->
                    (0..2).any { cnt[s * 9 + pos + it] == 0 }
                }
                if (missingSuit != null && (0..2).count { cnt[missingSuit * 9 + pos + it] > 0 } >= 2) {
                    sanshokuNear++
                }
            }
        }
        if (sanshokuComplete) fan += 2.0
        else if (sanshokuNear > 0 && total >= 10) fan += min(0.5, sanshokuNear * 0.25)

        // 碰碰和（所有副露均为刻/杠，且暗牌能按刻子+将牌拆完）
        if (allMeldsTriplets) {
            val need = 4 - melds.size
            val cc = cnt.copyOf()
            for (m in melds) for (t in m) cc[t]--
            var complete = false
            if (need in 0..4) {
                for (p in 0..33) {
                    if (cc[p] < 2) continue
                    cc[p] -= 2
                    var ok = true
                    var groups = 0
                    for (k in 0..33) {
                        if (cc[k] % 3 != 0) { ok = false; break }
                        groups += cc[k] / 3
                    }
                    cc[p] += 2
                    if (ok && groups == need) { complete = true; break }
                }
            }
            if (complete) {
                fan += 2.0
            } else if (need in 1..4) {
                // 对子/刻子越多越接近碰碰和，给少量方向性潜力，避免把成对好牌随手拆散。
                val triplets = (0..33).count { cc[it] >= 3 }
                val pairs = (0..33).count { cc[it] >= 2 }
                val units = minOf(need, triplets) + 0.5 * (minOf(need, pairs) - minOf(need, triplets))
                fan += (units / need).coerceIn(0.0, 1.0) * 1.0
            }
        }

        // 七对（简化规则允许四张算两对；有副露则不可能）
        if (closed) {
            val pairUnits = (0..33).sumOf { cnt[it] / 2 }
            val evenAll = (0..33).all { cnt[it] % 2 == 0 } && pairUnits == 7
            if (evenAll) fan += 2.0
            else if (pairUnits >= 4) fan += min(2.0, (pairUnits - 3) * 0.45)
        }

        // 十三幺潜力：必须门清且手里几乎全是幺九字牌
        if (closed) {
            val orphanTiles = ORPHANS.sumOf { cnt[it] }
            val unique = ORPHANS.count { cnt[it] > 0 }
            if (unique >= 9 && orphanTiles >= total - 1) {
                fan += 13.0 * ((unique - 8) / 5.0).coerceIn(0.0, 1.0) * 0.92
            }
        }

        // 门前清（鸣牌会失去，因此鸣牌决策会自然权衡）
        if (closed) fan += 0.7
        return fan
    }

    /** 计算对某一对手打出一张牌的危险度（0 安全 .. 1 很危险）。 */
    fun dangerAgainst(tile: Int, hand: List<Int>, visible: IntArray, context: MahjongContext, oppSeat: Int): Double {
        if (tile !in 0..33 || oppSeat == context.seat) return 0.0
        val ownCount = hand.count { it == tile }
        val seenPublic = visible.getOrNull(tile) ?: 0
        val remainingOpp = 4 - seenPublic - ownCount
        if (remainingOpp < 0) return 0.0
        val pos = tile % 9
        var base = when {
            tile >= 27 -> 0.46
            pos == 0 || pos == 8 -> 0.38
            pos == 1 || pos == 7 -> 0.72
            else -> 1.0
        }
        val remainFactor = when (remainingOpp) {
            // 字牌待牌必须手里有同牌（单骑/双碰），四张全在明面和自己手里时绝对安全；
            // 但数牌可以靠两面/嵌张/边张等顺子形待牌，绝张放铳仍可能成立，不能当 0。
            0 -> if (tile >= 27) return 0.0 else 0.16
            1 -> 0.30
            2 -> 0.56
            3 -> 0.80
            else -> 1.0
        }
        base *= remainFactor

        val oppRiver = context.rivers.getOrNull(oppSeat) ?: emptyList()
        if (oppRiver.count { it == tile } >= 1) base *= 0.55
        if (tile < 27) {
            // 温和的“筋”修正：对手打过同花色相隔 3 的牌，两面等待的概率略降。
            // 简化麻将没有振听规则，因此这里只做小幅折减，不把筋牌当成绝对安全。
            val suitBase = tile - pos
            val sujiLow = pos >= 3 && oppRiver.any { it == suitBase + pos - 3 }
            val sujiHigh = pos <= 5 && oppRiver.any { it == suitBase + pos + 3 }
            if (sujiLow || sujiHigh) base *= 0.90
        }
        val riverSuitCount = if (tile < 27) oppRiver.count { it in 0..26 && it / 9 == tile / 9 } else oppRiver.count { it >= 27 }
        if (riverSuitCount >= 3) base *= 0.85

        val oppMelds = context.melds.getOrNull(oppSeat) ?: emptyList()
        if (oppMelds.isNotEmpty()) {
            val meldSuits = oppMelds.flatMap { it }.filter { it in 0..26 }.map { it / 9 }.groupingBy { it }.eachCount()
            if (meldSuits.isNotEmpty()) {
                val focusSuit = meldSuits.maxByOrNull { it.value }?.key
                if (focusSuit != null) {
                    val focusCount = meldSuits[focusSuit] ?: 0
                    val focusStrong = focusCount >= 2 || (oppMelds.size == 1 && meldSuits.size == 1)
                    if (focusStrong && tile < 27) {
                        base *= if (tile / 9 == focusSuit) 1.35 else 0.78
                    } else if (tile >= 27 && oppMelds.size >= 2) {
                        base *= 1.08
                    }
                }
            }
            if (oppMelds.size >= 3 && tile >= 27) base *= 1.12
        }
        return base.coerceIn(0.0, 1.5)
    }

    private data class StateEval(
        val tile: Int,
        val sh: Int,
        val uk: Int,
        val fan: Double,
        val shape: Double,
        val winFan: Double = 0.0,
        val winTypes: Int = 0,
        val danger: Double = 0.0
    ) {
        /** 死听（听牌但所有和牌张都已绝张）视为“无进张的一向听”，避免 AI 守着一个永远和不了的听牌。 */
        val effSh: Int get() = if (sh == 0 && uk == 0) 1 else sh
        /** 听牌时用实际和牌张的加权平均番数，比 13 张牌的潜力估算更贴近最终打点。 */
        val valueFan: Double get() = if (sh == 0 && uk > 0 && winFan > 0.0) winFan else fan
    }

    private data class DiscardEval(
        val tile: Int,
        val left: List<Int>,
        val sh: Int,
        val uk: Int,
        val fan: Double,
        val shape: Double,
        val danger: Double,
        val score: Double
    )

    private fun fanWeight(sh: Int): Double = when (sh) {
        0 -> 4200.0
        1 -> 1600.0
        2 -> 550.0
        else -> 150.0
    }

    private fun stateValue(e: StateEval): Double {
        val eff = e.effSh
        val waitBonus = if (e.sh == 0 && e.uk > 0) (e.winTypes - 1).coerceAtLeast(0) * 180.0 else 0.0
        return e.uk * 900.0 + e.valueFan * fanWeight(eff) + e.shape * 25.0 + waitBonus - e.danger * 1600.0
    }

    /**
     * 枚举 3n+1 张手牌的有效和牌张：同时给出剩余枚数、种类数，以及按剩余枚数加权的平均和牌番数。
     * 听牌选择会据此偏向“剩余张数多、和牌番数高、多面听”的牌姿。
     */
    private fun tenpaiInfo(
        hand: List<Int>,
        meldCount: Int,
        melds: List<List<Int>>,
        visible: IntArray,
        closed: Boolean = melds.isEmpty()
    ): MahjongTenpaiInfo {
        val counts = IntArray(34)
        for (t in hand) if (t in 0..33) counts[t]++
        val next = ArrayList<Int>(hand.size + 1)
        next.addAll(hand)
        var outs = 0
        var types = 0
        var fanSum = 0.0
        for (t in 0..33) {
            val vis = if (t in visible.indices) visible[t] else 0
            val remaining = (4 - counts[t] - vis).coerceAtLeast(0)
            if (remaining <= 0) continue
            next.add(t)
            val isWin = MahjongShanten.shanten(next, meldCount, true) == -1
            if (isWin) {
                outs += remaining
                types++
                fanSum += remaining * MahjongScoring.score(next, melds, false, closed).total
            }
            next.removeAt(next.size - 1)
        }
        return MahjongTenpaiInfo(outs, types, if (outs > 0) fanSum / outs else 0.0)
    }

    private fun evalState(
        hand: List<Int>,
        meldCount: Int,
        melds: List<List<Int>>,
        visible: IntArray,
        tile: Int = -1,
        danger: Double = 0.0,
        closed: Boolean = melds.isEmpty()
    ): StateEval {
        val sh = MahjongShanten.shanten(hand, meldCount, true)
        val fan = estimateFanPotential(hand, melds, closed)
        val shape = shapeQuality(hand)
        if (sh == 0) {
            val info = tenpaiInfo(hand, meldCount, melds, visible, closed)
            return StateEval(tile, 0, info.outs, fan, shape, info.expectedFan, info.types, danger)
        }
        val uk = MahjongShanten.ukeire(hand, meldCount, visible, true)
        return StateEval(tile, sh, uk, fan, shape, danger = danger)
    }

    /** 多对手综合危险度：最高威胁 + 次高威胁的 45%，避免只顾一家而忽略另一家已听牌/大牌。 */
    private fun combinedDanger(dangers: DoubleArray): Double {
        var first = 0.0
        var second = 0.0
        for (d in dangers) {
            if (d >= first) { second = first; first = d }
            else if (d > second) { second = d }
        }
        return first + second * 0.45
    }

    /**
     * 是否值得声明暗杠/加杠：不增加向听数；同向听时要求番型潜力不明显变差。
     * 加杠额外参考对手威胁与该牌危险度，危险度太高时宁可不杠，避免被抢杠。
     */
    fun shouldSelfKong(
        hand: List<Int>,
        meldCount: Int,
        melds: List<List<Int>>,
        visible: IntArray,
        tile: Int,
        added: Boolean,
        context: MahjongContext? = null
    ): Boolean {
        if (tile !in 0..33 || meldCount !in 0..4) return false
        if (added) {
            if (meldCount >= 4) return false
            val idx = melds.indexOfFirst { it.size == 3 && it.all { x -> x == tile } }
            if (idx < 0 || !hand.contains(tile)) return false
            if (context != null) {
                var risk = 0.0
                for (s in 0..3) {
                    if (s == context.seat) continue
                    val d = dangerAgainst(tile, hand, visible, context, s) * opponentThreat(context, s)
                    if (d > risk) risk = d
                }
                if (risk >= 0.62) return false
            }
            val pool = ArrayList(hand).also { it.remove(tile) }
            val newMelds = ArrayList(melds).also { it[idx] = listOf(tile, tile, tile, tile) }
            val afterSh = MahjongShanten.shanten(pool, meldCount, true)
            val beforeSh = MahjongShanten.shanten(hand, meldCount, true)
            if (afterSh > beforeSh) return false
            if (afterSh < beforeSh) return true
            // 加杠前后都按当前真实门清状态计（本来已碰过则仍是副露，藏有暗杠则仍门清）。
            val closedNow = context?.closedSeats?.getOrNull(context.seat) ?: melds.isEmpty()
            return estimateFanPotential(pool, newMelds, closedNow) + 0.8 >= estimateFanPotential(hand, melds, closedNow)
        } else {
            if (meldCount >= 4 || hand.count { it == tile } < 4) return false
            val pool = ArrayList(hand)
            repeat(4) { pool.remove(tile) }
            val newMelds = ArrayList(melds).also { it.add(listOf(tile, tile, tile, tile)) }
            val afterSh = MahjongShanten.shanten(pool, meldCount + 1, true)
            val beforeSh = MahjongShanten.shanten(hand, meldCount, true)
            if (afterSh > beforeSh) return false
            if (afterSh < beforeSh) return true
            // 暗杠仍保留门前清（真实计番由座位 open 标记决定），潜力估算这里允许门前清估算差值。
            // 暗杠仍保留门前清（真实计番由座位 open 标记决定）。
            val closedNow = context?.closedSeats?.getOrNull(context.seat) ?: melds.isEmpty()
            return estimateFanPotential(pool, newMelds, closedNow) + 0.8 >= estimateFanPotential(hand, melds, closedNow)
        }
    }

    private fun baseState(
        hand: List<Int>,
        mc: Int,
        melds: List<List<Int>>,
        visible: IntArray? = null,
        closed: Boolean = melds.isEmpty()
    ): StateEval =
        evalState(hand, mc, melds, visible ?: IntArray(34), closed = closed)

    private fun bestAfterDiscard(
        pool: List<Int>,
        melds: List<List<Int>>,
        visible: IntArray,
        context: MahjongContext?,
        closed: Boolean = melds.isEmpty()
    ): StateEval? {
        if (pool.isEmpty()) return null
        val mc = melds.size
        val uniq = pool.filter { it in 0..33 }.distinct().sorted()
        if (uniq.isEmpty()) return null
        val threats = DoubleArray(4)
        if (context != null) {
            for (s in 0..3) if (s != context.seat) threats[s] = opponentThreat(context, s)
        }
        var best: StateEval? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (t in uniq) {
            val left = removeOne(pool, t) ?: continue
            val perSeat = DoubleArray(4)
            if (context != null) {
                for (s in 0..3) {
                    if (s == context.seat) continue
                    perSeat[s] = dangerAgainst(t, pool, visible, context, s) * threats[s]
                }
            }
            val danger = combinedDanger(perSeat)
            val st = evalState(left, mc, melds, visible, t, danger, closed)
            val score = stateValue(st)
            if (score > bestScore) {
                bestScore = score
                best = st
            }
        }
        return best
    }

    private fun evaluateDiscards(
        hand: List<Int>,
        mc: Int,
        ownMelds: List<List<Int>>,
        visible: IntArray,
        context: MahjongContext
    ): List<DiscardEval> {
        val uniq = hand.filter { it in 0..33 }.distinct().sorted()
        if (uniq.isEmpty()) return emptyList()
        val raw = ArrayList<Pair<Int, List<Int>>>(uniq.size)
        for (t in uniq) {
            val left = removeOne(hand, t) ?: continue
            raw.add(t to left)
        }
        if (raw.isEmpty()) return emptyList()
        val threats = DoubleArray(4)
        var maxThreat = 0.0
        for (s in 0..3) {
            if (s == context.seat) continue
            threats[s] = opponentThreat(context, s)
            if (threats[s] > maxThreat) maxThreat = threats[s]
        }
        var minSh = 99
        val shCache = ArrayList<Int>(raw.size)
        val ukCache = ArrayList<Int>(raw.size)
        val infoCache = ArrayList<MahjongTenpaiInfo?>(raw.size)
        val closed = context.closedSeats.getOrNull(context.seat) ?: ownMelds.isEmpty()
        for ((_, left) in raw) {
            val sh = MahjongShanten.shanten(left, mc, true)
            val info = if (sh == 0) tenpaiInfo(left, mc, ownMelds, visible, closed) else null
            val uk = info?.outs ?: MahjongShanten.ukeire(left, mc, visible, true)
            shCache.add(sh)
            ukCache.add(uk)
            infoCache.add(info)
            if (sh < minSh) minSh = sh
        }
        val fold = minSh >= 2 && (
            (maxThreat >= 0.72 && context.wallRemaining <= 36) ||
                (maxThreat >= 0.58 && context.wallRemaining <= 20) ||
                (maxThreat >= 0.85 && context.wallRemaining <= 50)
            )
        val out = ArrayList<DiscardEval>(raw.size)
        for ((idx, pair) in raw.withIndex()) {
            val (tile, left) = pair
            val sh = shCache[idx]
            val uk = ukCache[idx]
            val info = infoCache[idx]
            val effSh = if (sh == 0 && uk == 0) 1 else sh
            val fanBase = estimateFanPotential(left, ownMelds, closed)
            val fanVal = if (sh == 0 && uk > 0 && info != null && info.expectedFan > 0.0) info.expectedFan else fanBase
            val shape = shapeQuality(left)
            val perSeat = DoubleArray(4)
            for (s in 0..3) {
                if (s == context.seat) continue
                perSeat[s] = dangerAgainst(tile, hand, visible, context, s) * threats[s]
            }
            val danger = combinedDanger(perSeat)
            val score = if (fold) {
                -danger * 45000.0 - effSh * 2600.0 + uk * 3.0 + shape * 2.0 - fanVal * 40.0
            } else {
                val defenseWeight = when {
                    effSh <= 0 -> 2400.0
                    effSh == 1 -> 4200.0
                    else -> 6200.0
                } * (1.0 + maxThreat * 2.2)
                val waitBonus = if (sh == 0 && uk > 0 && info != null) {
                    (info.types - 1).coerceAtLeast(0) * 180.0
                } else 0.0
                -effSh * 2_000_000.0 + uk * 650.0 + fanVal * fanWeight(effSh) +
                    shape * 22.0 - danger * defenseWeight + waitBonus
            }
            out.add(DiscardEval(tile, left, sh, uk, fanVal, shape, danger, score))
        }
        return out
    }

    private fun opponentThreat(context: MahjongContext, seat: Int): Double {
        val meldCount = context.melds.getOrNull(seat)?.size ?: 0
        val discards = context.rivers.getOrNull(seat)?.size ?: 0
        val base = when (meldCount) {
            0 -> 0.10
            1 -> 0.28
            2 -> 0.52
            3 -> 0.78
            else -> 0.92
        }
        val wallFactor = when {
            context.wallRemaining > 55 -> 0.65
            context.wallRemaining > 40 -> 0.80
            context.wallRemaining > 25 -> 0.95
            context.wallRemaining > 12 -> 1.08
            else -> 1.20
        }
        val discardFactor = when {
            discards >= 8 -> 1.08
            discards >= 5 -> 1.0
            else -> 0.9
        }
        var t = base * wallFactor * discardFactor
        if (meldCount == 0 && context.wallRemaining <= 16 && discards >= 7) t += 0.08
        return t.coerceIn(0.0, 1.0)
    }

    private fun publicVisible(context: MahjongContext): IntArray {
        val v = IntArray(34)
        for (river in context.rivers) for (t in river) if (t in 0..33) v[t]++
        for (melds in context.melds) for (m in melds) for (t in m) if (t in 0..33) v[t]++
        return v
    }

    private fun handWithout(hand: List<Int>, tile: Int, count: Int): List<Int> {
        val out = ArrayList<Int>(hand.size)
        var remove = count
        for (x in hand) {
            if (x == tile && remove > 0) remove-- else out.add(x)
        }
        return out
    }

    private fun removeOne(hand: List<Int>, tile: Int): List<Int>? {
        val idx = hand.indexOf(tile)
        if (idx < 0) return null
        val out = ArrayList<Int>(hand.size - 1)
        for (i in hand.indices) if (i != idx) out.add(hand[i])
        return out
    }

    /** 牌形分：顺子、两面、嵌张、对子、刻子越多越容易继续改良。 */
    private fun shapeQuality(hand: List<Int>): Double {
        val c = IntArray(34)
        for (t in hand) if (t in 0..33) c[t]++
        var score = 0.0
        for (s in 0..2) {
            val base = s * 9
            for (i in 0..8) {
                val t = base + i
                if (c[t] >= 2) score += 3.0
                if (c[t] >= 3) score += 5.0
                if (i <= 7 && c[t] > 0 && c[t + 1] > 0) score += 4.0
                if (i <= 6 && c[t] > 0 && c[t + 2] > 0) score += 2.0
            }
        }
        for (t in 27..33) {
            if (c[t] >= 2) score += 2.5
            if (c[t] >= 3) score += 5.0
        }
        return score
    }
}