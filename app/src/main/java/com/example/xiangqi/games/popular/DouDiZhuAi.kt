package com.example.xiangqi.games.popular

/**
 * 当前牌局上下文（供本地 AI 判断阵营、队友、对手剩余牌数与末手归属）。
 * 不传 context 时仍按纯牌型最优出牌，兼容旧调用。
 */
data class DDZContext(
    val seat: Int,
    val landlord: Int,
    val lastPlayer: Int,
    val handSizes: IntArray
)

/**
 * 斗地主本地 AI。
 *
 * 旧版只会“能出最小牌就出最小牌”，经常拆散顺子/连对、乱交炸弹、农民互相顶牌。
 * 新版在完整候选生成的基础上加入：
 *  - 手牌拆牌估算（顺子、连对、飞机、三带、对子、单张、炸弹）与剩余手数评分；
 *  - 领出时选择“出完后剩余手数最少、牌点代价最低”的组合，残局对手只剩 1 张时优先出高单/多张组合；
 *  - 跟牌时比较所有可压牌型（含三带一/二、飞机带翅、四带二、炸弹），优先保留好牌型；
 *  - 农民配合：队友出牌时除一手走完外不压；对手剩 1~2 张时果断用炸弹/火箭拦截；
 *  - 对手仅剩 1 张时领出优先出对子/顺子/连对等单张压不住的组合。
 */
object DDZBot {

    private fun addBombs(cands: ArrayList<List<Int>>, counts: IntArray, mode: DDZMode) {
        for (r in 3..15) {
            if (counts[r] >= 4) {
                if (mode == DDZMode.FOUR_PLAYER) {
                    for (size in 4..counts[r]) cands.add(List(size) { r })
                } else {
                    cands.add(List(4) { r })
                }
            }
        }
    }

    private fun isSpecial(type: DDZType): Boolean =
        type == DDZType.BOMB || type == DDZType.ROCKET

    /** 斗地主手牌估算：需要多少手才能出完（越少越好）。仅用于比较候选，不追求精确最优。 */
    fun estimateTurns(input: IntArray, mode: DDZMode): Int {
        // 贪心拆牌对“先抽飞机/顺子”很敏感，这里同时跑“飞机优先”和“顺子优先”两种方案取更优。
        return minOf(greedyTurnsAirplaneFirst(input, mode), greedyTurnsStraightFirst(input, mode))
    }

    /** 顺子/连对优先的拆牌估算，和飞机优先方案取最小值，避免为了凑飞机把顺子拆烂。 */
    private fun greedyTurnsStraightFirst(input: IntArray, mode: DDZMode): Int {
        val c = input.copyOf()
        var turns = 0
        if (mode == DDZMode.FOUR_PLAYER) {
            if (c[16] >= 2 && c[17] >= 2) { turns++; c[16] -= 2; c[17] -= 2 }
        } else if (c[16] >= 1 && c[17] >= 1) {
            turns++; c[16]--; c[17]--
        }
        for (r in 3..15) if (c[r] >= 4) { turns++; c[r] = 0 }
        // 顺子
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 1) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 1) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 5) break
            for (r in bestStart until bestStart + bestLen) c[r]--
            turns++
        }
        // 连对
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 2) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 2) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 3) break
            for (r in bestStart until bestStart + bestLen) c[r] -= 2
            turns++
        }
        // 飞机（剩下的三张）
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 3) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 3) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 2) break
            for (r in bestStart until bestStart + bestLen) c[r] -= 3
            turns++
            if (mode != DDZMode.FOUR_PLAYER) {
                var wings = bestLen
                for (r in 3..17) while (wings > 0 && c[r] > 0) { c[r]--; wings-- }
            } else {
                var wingPairs = bestLen
                for (r in 3..17) if (wingPairs > 0 && c[r] >= 2) { c[r] -= 2; wingPairs-- }
            }
        }
        // 三带
        for (r in 3..15) if (c[r] >= 3) {
            c[r] -= 3
            turns++
            if (mode != DDZMode.FOUR_PLAYER) {
                for (x in 3..17) if (c[x] > 0) { c[x]--; break }
            } else {
                for (x in 3..17) if (c[x] >= 2) { c[x] -= 2; break }
            }
        }
        for (r in 3..17) {
            while (c[r] >= 2) { c[r] -= 2; turns++ }
            turns += c[r]
        }
        return turns
    }

    private fun greedyTurnsAirplaneFirst(input: IntArray, mode: DDZMode): Int {
        val c = input.copyOf()
        var turns = 0
        // 火箭
        if (mode == DDZMode.FOUR_PLAYER) {
            if (c[16] >= 2 && c[17] >= 2) { turns++; c[16] -= 2; c[17] -= 2 }
        } else if (c[16] >= 1 && c[17] >= 1) {
            turns++; c[16]--; c[17]--
        }
        // 炸弹
        for (r in 3..15) {
            if (c[r] >= 4) { turns++; c[r] = 0 }
        }
        // 飞机（连续三张，尽量长）
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 3) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 3) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 2) break
            for (r in bestStart until bestStart + bestLen) c[r] -= 3
            turns++
            // 经典/二人：飞机顺带单翅；四人：顺带对翅
            if (mode != DDZMode.FOUR_PLAYER) {
                var wings = bestLen
                for (r in 3..17) while (wings > 0 && c[r] > 0) { c[r]--; wings-- }
            } else {
                var wingPairs = bestLen
                for (r in 3..17) if (wingPairs > 0 && c[r] >= 2) { c[r] -= 2; wingPairs-- }
            }
        }
        // 顺子（最长优先）
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 1) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 1) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 5) break
            for (r in bestStart until bestStart + bestLen) c[r]--
            turns++
        }
        // 连对（最长优先）
        while (true) {
            var bestStart = -1; var bestLen = 0
            var i = 3
            while (i <= 14) {
                if (c[i] >= 2) {
                    var j = i
                    while (j + 1 <= 14 && c[j + 1] >= 2) j++
                    val len = j - i + 1
                    if (len > bestLen) { bestLen = len; bestStart = i }
                    i = j + 1
                } else i++
            }
            if (bestLen < 3) break
            for (r in bestStart until bestStart + bestLen) c[r] -= 2
            turns++
        }
        // 三张（经典：带一张；四人：带一对；二人同经典）
        for (r in 3..15) {
            if (c[r] >= 3) {
                c[r] -= 3
                turns++
                if (mode != DDZMode.FOUR_PLAYER) {
                    for (x in 3..17) if (c[x] > 0) { c[x]--; break }
                } else {
                    for (x in 3..17) if (c[x] >= 2) { c[x] -= 2; break }
                }
            }
        }
        // 对子
        for (r in 3..17) {
            while (c[r] >= 2) { c[r] -= 2; turns++ }
        }
        // 单张
        for (r in 3..17) turns += c[r]
        return turns
    }

    private fun subtract(counts: IntArray, cards: List<Int>): IntArray {
        val c = counts.copyOf()
        for (x in cards) if (x in c.indices) c[x]--
        return c
    }

    private fun lowestSingles(rem: IntArray, need: Int, exclude: Set<Int>): List<Int>? {
        val c = rem.copyOf()
        val out = ArrayList<Int>(need)
        var left = need
        for (r in 3..17) {
            if (r in exclude) continue
            while (left > 0 && c[r] > 0) { out.add(r); c[r]--; left-- }
        }
        return if (left == 0) out else null
    }

    private fun lowestDistinctSingles(rem: IntArray, need: Int, exclude: Set<Int>): List<Int>? {
        val out = ArrayList<Int>(need)
        for (r in 3..17) {
            if (out.size >= need) break
            if (r in exclude) continue
            if (rem[r] > 0) out.add(r)
        }
        return if (out.size == need) out else null
    }

    private fun lowestPairs(rem: IntArray, need: Int, exclude: Set<Int>): List<Int>? {
        val out = ArrayList<Int>(need * 2)
        for (r in 3..17) {
            if (out.size >= need * 2) break
            if (r in exclude) continue
            if (rem[r] >= 2) { out.add(r); out.add(r) }
        }
        return if (out.size == need * 2) out else null
    }

    /** 生成所有可压过 last 的候选（尚未经 analyze 校验，由调用方统一过滤）。 */
    private fun generateBeating(counts: IntArray, last: DDZCombo, mode: DDZMode): ArrayList<List<Int>> {
        val cands = ArrayList<List<Int>>()
        addBombs(cands, counts, mode)
        val hasRocket = if (mode == DDZMode.FOUR_PLAYER) counts[16] >= 2 && counts[17] >= 2
        else counts[16] >= 1 && counts[17] >= 1
        if (hasRocket) {
            if (mode == DDZMode.FOUR_PLAYER) cands.add(listOf(16, 16, 17, 17)) else cands.add(listOf(16, 17))
        }
        when (last.type) {
            DDZType.SINGLE -> for (r in (last.main + 1)..17) if (counts[r] >= 1) cands.add(listOf(r))
            DDZType.PAIR -> for (r in (last.main + 1)..17) if (counts[r] >= 2) cands.add(listOf(r, r))
            DDZType.TRIPLE -> for (r in (last.main + 1)..15) if (counts[r] >= 3) cands.add(listOf(r, r, r))
            DDZType.TRIPLE_SINGLE -> if (mode != DDZMode.FOUR_PLAYER) {
                for (r in (last.main + 1)..15) if (counts[r] >= 3) {
                    val rem = counts.copyOf(); rem[r] -= 3
                    val body = listOf(r, r, r)
                    lowestSingles(rem, 1, setOf(r))?.let { cands.add(body + it) }
                    lowestDistinctSingles(rem, 1, setOf(r))?.let { cands.add(body + it) }
                }
            }
            DDZType.TRIPLE_PAIR -> for (r in (last.main + 1)..15) if (counts[r] >= 3) {
                val rem = counts.copyOf(); rem[r] -= 3
                for (k in 3..17) {
                    if (k == r || rem[k] < 2) continue
                    cands.add(listOf(r, r, r, k, k))
                }
            }
            DDZType.STRAIGHT -> {
                val len = last.len
                for (start in (last.main + 1)..(15 - len)) {
                    val seq = (start until start + len).toList()
                    if (seq.all { it in 3..14 && counts[it] >= 1 }) cands.add(seq)
                }
            }
            DDZType.PAIR_STRAIGHT -> {
                val len = last.len
                for (start in (last.main + 1)..(15 - len)) {
                    val seq = (start until start + len).toList()
                    if (seq.all { it in 3..14 && counts[it] >= 2 }) {
                        val c = ArrayList<Int>(); seq.forEach { repeat(2) { c.add(it) } }; cands.add(c)
                    }
                }
            }
            DDZType.AIRPLANE, DDZType.AIRPLANE_SINGLE, DDZType.AIRPLANE_PAIR -> {
                val blen = last.len
                for (start in (last.main + 1)..(15 - blen)) {
                    val seq = (start until start + blen).toList()
                    if (seq.any { it !in 3..14 } || !seq.all { counts[it] >= 3 }) continue
                    val body = ArrayList<Int>()
                    seq.forEach { repeat(3) { body.add(it) } }
                    val exclude = seq.toSet()
                    when (last.type) {
                        DDZType.AIRPLANE -> cands.add(body)
                        DDZType.AIRPLANE_SINGLE -> if (mode != DDZMode.FOUR_PLAYER) {
                            val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                            lowestSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                            lowestDistinctSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                        }
                        DDZType.AIRPLANE_PAIR -> {
                            val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                            lowestPairs(rem, blen, exclude)?.let { cands.add(body + it) }
                        }
                        else -> {}
                    }
                }
            }
            DDZType.FOUR_TWO_SINGLE -> if (mode != DDZMode.FOUR_PLAYER) {
                for (r in (last.main + 1)..15) if (counts[r] >= 4) {
                    val rem = counts.copyOf(); rem[r] -= 4
                    val body = List(4) { r }
                    lowestSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                    lowestDistinctSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                }
            }
            DDZType.FOUR_TWO_PAIR -> if (mode != DDZMode.FOUR_PLAYER) {
                for (r in (last.main + 1)..15) if (counts[r] >= 4) {
                    val rem = counts.copyOf(); rem[r] -= 4
                    val pairRanks = (3..17).filter { it != r && rem[it] >= 2 }
                    for (i in pairRanks.indices) for (j in i + 1 until pairRanks.size) {
                        val a = pairRanks[i]; val b = pairRanks[j]
                        cands.add(listOf(r, r, r, r, a, a, b, b))
                    }
                }
            }
            else -> {}
        }
        return cands
    }

    /** 生成领出（自由出牌）的所有候选组合。 */
    private fun generateLeads(counts: IntArray, mode: DDZMode): ArrayList<List<Int>> {
        val cands = ArrayList<List<Int>>()
        for (r in 3..17) if (counts[r] >= 1) cands.add(listOf(r))
        for (r in 3..17) if (counts[r] >= 2) cands.add(listOf(r, r))
        for (r in 3..15) if (counts[r] >= 3) {
            cands.add(listOf(r, r, r))
            val rem = counts.copyOf(); rem[r] -= 3
            if (mode != DDZMode.FOUR_PLAYER) {
                lowestSingles(rem, 1, setOf(r))?.let { cands.add(listOf(r, r, r) + it) }
                lowestDistinctSingles(rem, 1, setOf(r))?.let { cands.add(listOf(r, r, r) + it) }
            }
            for (k in 3..17) if (k != r && rem[k] >= 2) cands.add(listOf(r, r, r, k, k))
        }
        addBombs(cands, counts, mode)
        if (mode == DDZMode.FOUR_PLAYER) {
            if (counts[16] >= 2 && counts[17] >= 2) cands.add(listOf(16, 16, 17, 17))
        } else if (counts[16] >= 1 && counts[17] >= 1) {
            cands.add(listOf(16, 17))
        }
        // 顺子（所有长度 >=5）
        for (start in 3..10) {
            var end = start
            while (end + 1 <= 14 && counts[end + 1] >= 1) {
                end++
                if (end - start + 1 >= 5) cands.add((start..end).toList())
            }
        }
        // 连对（所有长度 >=3）
        for (start in 3..12) {
            var end = start
            while (end + 1 <= 14 && counts[end + 1] >= 2) {
                end++
                if (end - start + 1 >= 3) {
                    val c = ArrayList<Int>(); (start..end).forEach { repeat(2) { c.add(it) } }; cands.add(c)
                }
            }
        }
        // 飞机（所有长度 >=2）
        for (start in 3..13) {
            var end = start
            while (end + 1 <= 14 && counts[end + 1] >= 3) {
                end++
                val blen = end - start + 1
                if (blen < 2) continue
                val seq = (start..end).toList()
                val body = ArrayList<Int>(); seq.forEach { repeat(3) { body.add(it) } }
                val exclude = seq.toSet()
                val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                cands.add(body)
                if (mode != DDZMode.FOUR_PLAYER) {
                    lowestSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                }
                lowestPairs(rem, blen, exclude)?.let { cands.add(body + it) }
            }
        }
        // 四带二（经典/二人）
        if (mode != DDZMode.FOUR_PLAYER) {
            for (r in 3..15) if (counts[r] >= 4) {
                val rem = counts.copyOf(); rem[r] -= 4
                val body = List(4) { r }
                lowestSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                lowestDistinctSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                val pairs = (3..17).filter { it != r && rem[it] >= 2 }
                for (i in pairs.indices) for (j in i + 1 until pairs.size) {
                    val a = pairs[i]; val b = pairs[j]
                    cands.add(body + listOf(a, a, b, b))
                }
            }
        }
        return cands
    }

    private fun evaluate(
        counts: IntArray,
        cand: List<Int>,
        cb: DDZCombo,
        mode: DDZMode,
        lead: Boolean,
        oppOneCard: Boolean,
        oppTwoCards: Boolean,
        nextTeammateOne: Boolean,
        nextTeammateTwo: Boolean = false
    ): Long {
        val rem = subtract(counts, cand)
        val turns = estimateTurns(rem, mode)
        var cost = turns * 100L
        val main = cb.main
        // 尽量不拆炸弹/火箭；手里保留的炸弹也有残局价值。
        if (!isSpecial(cb.type)) {
            for (r in 3..15) {
                if (counts[r] >= 4) {
                    val used = cand.count { it == r }
                    if (used in 1..3) cost += 140L
                }
            }
            if (counts[16] >= 1 && counts[17] >= 1 && cand.any { it == 16 || it == 17 }) cost += 55L
        }
        for (r in 3..15) if (rem[r] >= 4) cost -= 28L
        cost += when (cb.type) {
            DDZType.SINGLE -> if (lead && oppOneCard) (17 - main) * 6L else main * 3L
            DDZType.PAIR -> main * 3L + (if (lead && oppTwoCards) 30L else 0L)
            DDZType.TRIPLE, DDZType.TRIPLE_SINGLE, DDZType.TRIPLE_PAIR -> main * 3L
            DDZType.STRAIGHT, DDZType.PAIR_STRAIGHT,
            DDZType.AIRPLANE, DDZType.AIRPLANE_SINGLE, DDZType.AIRPLANE_PAIR -> main * 2L
            DDZType.FOUR_TWO_SINGLE, DDZType.FOUR_TWO_PAIR -> 60L + main * 3L
            DDZType.BOMB, DDZType.ROCKET -> 800L + main * 3L
        }
        if (lead && oppOneCard && !isSpecial(cb.type) && cb.type != DDZType.SINGLE) {
            // 对手只剩一张：领出对子/顺子等它压不住，优于单张
            cost -= 260L
        }
        if (lead && nextTeammateOne) {
            // 下家队友只剩一张：领小单张助攻，别把大牌顶给队友。
            cost -= 55L + (16 - main).coerceAtLeast(0) * 2L
            if (cb.type == DDZType.PAIR) cost -= 18L
        } else if (lead && nextTeammateTwo) {
            // 下家队友剩两张：优先送小单/小对，帮助队友尽快走完。
            cost -= when (cb.type) {
                DDZType.SINGLE -> 35L + (16 - main).coerceAtLeast(0) * 2L
                DDZType.PAIR -> 45L
                DDZType.TRIPLE, DDZType.TRIPLE_SINGLE, DDZType.TRIPLE_PAIR -> 22L
                else -> 0L
            }
        }
        // 对手只剩一张时跟牌：单张/对子尽量用更大的牌压住，避免被对手最后一张反压。
        if (!lead && oppOneCard && !isSpecial(cb.type)) {
            when (cb.type) {
                DDZType.SINGLE -> cost += (17 - main) * 6L
                DDZType.PAIR -> cost += (17 - main) * 2L
                else -> {}
            }
        }
        // 尽量别把 2 / 王 当普通单张/对子打出去
        if (cb.type == DDZType.SINGLE && main >= 15) cost += 28L
        if (cb.type == DDZType.PAIR && main >= 15) cost += 12L
        return cost
    }

    fun chooseMove(
        hand: List<Int>,
        last: DDZCombo?,
        mode: DDZMode = DDZMode.CLASSIC,
        context: DDZContext? = null
    ): List<Int>? {
        if (last == null) return chooseLead(hand, mode, context)
        if (hand.isEmpty()) return null
        val counts = IntArray(18)
        for (c in hand) counts[c]++

        val pc = context?.handSizes?.size ?: when (mode) {
            DDZMode.CLASSIC -> 3; DDZMode.TWO_PLAYER -> 2; DDZMode.FOUR_PLAYER -> 4
        }
        val isFarmer = context != null && context.seat != context.landlord
        val lastIsTeammate = context != null && isFarmer &&
            context.lastPlayer != context.landlord && context.lastPlayer >= 0 && context.lastPlayer != context.seat
        val opponentSeats = if (context == null) emptyList() else (0 until pc).filter {
            if (isFarmer) it == context.landlord else it != context.landlord && it != context.seat
        }
        val minOpp = opponentSeats.mapNotNull { context?.handSizes?.getOrNull(it) }.minOrNull() ?: 99
        val lastOppLeft = if (context != null && context.lastPlayer in 0 until pc) context.handSizes[context.lastPlayer] else 99
        val urgent = minOpp <= 2 || lastOppLeft <= 2

        val cands = generateBeating(counts, last, mode)
        val valid = LinkedHashMap<String, Pair<List<Int>, DDZCombo>>()
        for (c in cands) {
            val cb = DDZRules.analyze(c, mode) ?: continue
            if (!DDZRules.beats(cb, last, mode)) continue
            valid.putIfAbsent(c.sorted().toString(), c.sorted() to cb)
        }
        if (valid.isEmpty()) return null

        // 队友出的牌：除了一手能走完，一律让牌，不抢队友牌权
        if (lastIsTeammate) {
            return valid.values.firstOrNull { it.first.size == hand.size }?.first
        }
        // 能一手出完直接出
        valid.values.firstOrNull { it.first.size == hand.size }?.let { return it.first }
        // 刚刚出牌的对手只剩最后一张：用炸弹/火箭强制拦截，避免普通牌被其最后一张反压走完。
        // （一手走完的情况上面已经处理；队友出牌的情况也已提前让牌。）
        if (lastOppLeft <= 1) {
            val specialNow = valid.values.filter { isSpecial(it.second.type) }
            if (specialNow.isNotEmpty()) {
                return specialNow.minByOrNull { (c, cb) ->
                    evaluate(
                        counts, c, cb, mode, lead = false,
                        oppOneCard = true, oppTwoCards = false, nextTeammateOne = false
                    )
                }?.first
            }
        }

        val normal = valid.values.filter { !isSpecial(it.second.type) }
        val special = valid.values.filter { isSpecial(it.second.type) }
        val pool = if (normal.isNotEmpty()) normal else {
            // 只剩炸弹/火箭可压：不是紧急残局时先留着炸弹
            if (!urgent) return null
            special
        }
        return pool.minWithOrNull(compareBy { (c, cb) ->
            evaluate(
                counts, c, cb, mode, lead = false,
                oppOneCard = minOpp <= 1, oppTwoCards = minOpp == 2,
                nextTeammateOne = false
            ) + (if (isSpecial(cb.type)) 500L else 0L)
        })?.first
    }

    fun chooseLead(hand: List<Int>, mode: DDZMode = DDZMode.CLASSIC, context: DDZContext? = null): List<Int>? {
        if (hand.isEmpty()) return null
        val full = DDZRules.analyze(hand, mode)
        if (full != null) return hand.sorted()

        val counts = IntArray(18)
        for (c in hand) counts[c]++
        val cands = generateLeads(counts, mode)
        val valid = LinkedHashMap<String, Pair<List<Int>, DDZCombo>>()
        for (c in cands) {
            val cb = DDZRules.analyze(c, mode) ?: continue
            valid.putIfAbsent(c.sorted().toString(), c.sorted() to cb)
        }
        if (valid.isEmpty()) return listOf(hand.min())

        val pc = context?.handSizes?.size ?: when (mode) {
            DDZMode.CLASSIC -> 3; DDZMode.TWO_PLAYER -> 2; DDZMode.FOUR_PLAYER -> 4
        }
        val isFarmer = context != null && context.seat != context.landlord
        val opponentSeats = if (context == null) emptyList() else (0 until pc).filter {
            if (isFarmer) it == context.landlord else it != context.landlord && it != context.seat
        }
        val minOpp = opponentSeats.mapNotNull { context?.handSizes?.getOrNull(it) }.minOrNull() ?: 99
        val nextSeat = context?.let { (it.seat + 1) % pc } ?: -1
        val nextTeammateOne = context != null && isFarmer && nextSeat != context.landlord &&
            nextSeat != context.seat && context.handSizes.getOrNull(nextSeat) == 1
        val nextTeammateTwo = context != null && isFarmer && nextSeat != context.landlord &&
            nextSeat != context.seat && context.handSizes.getOrNull(nextSeat) == 2

        val normal = valid.values.filter { !isSpecial(it.second.type) }
        val special = valid.values.filter { isSpecial(it.second.type) }
        val pool = if (normal.isNotEmpty()) normal else special
        return pool.minWithOrNull(compareBy { (c, cb) ->
            evaluate(
                counts, c, cb, mode, lead = true,
                oppOneCard = minOpp <= 1, oppTwoCards = minOpp == 2,
                nextTeammateOne = nextTeammateOne,
                nextTeammateTwo = nextTeammateTwo
            ) + (if (isSpecial(cb.type)) 600L else 0L)
        })?.first
    }

    fun strength(hand: List<Int>): Int {
        val counts = IntArray(18)
        for (c in hand) counts[c]++
        var s = 0
        if (counts[16] > 0) s += 7
        if (counts[17] > 0) s += 8
        if (counts[16] > 0 && counts[17] > 0) s += 4
        s += counts[15] * 4
        s += counts[14] * 2
        for (r in 3..15) if (counts[r] == 4) s += 11
        val turns = estimateTurns(counts, DDZMode.CLASSIC)
        s += (10 - turns).coerceAtLeast(0) * 2
        return s
    }
}