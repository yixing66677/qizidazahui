package com.example.xiangqi.games.popular

/**
 * 当前牌局上下文（供本地 AI 判断阵营、队友、对手剩余牌数与末手归属）。
 * 不传 context 时仍按纯牌型最优出牌，兼容旧调用。
 */
data class DDZContext(
    val seat: Int,
    val landlord: Int,
    val lastPlayer: Int,
    val handSizes: IntArray,
    /** 已公开打出的牌计数（下标 3..17），用于记牌推断对手可能持有的牌；不传则不做推断。 */
    val playedCounts: IntArray? = null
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

    /** 未公开的牌（对手+队友合计，按整副牌减去自己手牌与已出牌）——用于保守记牌推断。 */
    private fun unseenCounts(handCounts: IntArray, mode: DDZMode, context: DDZContext?): IntArray? {
        val played = context?.playedCounts ?: return null
        val unseen = IntArray(18)
        for (r in 3..17) {
            val total = when (mode) {
                DDZMode.CLASSIC -> if (r <= 15) 4 else 1
                DDZMode.TWO_PLAYER -> if (r <= 15) (if (r >= 5) 4 else 0) else 1
                DDZMode.FOUR_PLAYER -> if (r <= 15) 8 else 2
            }
            unseen[r] = (total - handCounts[r] - (played.getOrNull(r) ?: 0)).coerceAtLeast(0)
        }
        return unseen
    }

    private data class UnseenBeatInfo(
        val normal: Boolean = false,
        val bomb: Boolean = false,
        val rocket: Boolean = false,
        val minCards: Int = 99
    ) {
        val any: Boolean get() = normal || bomb || rocket
    }

    private fun seqExists(u: IntArray, need: Int, len: Int, lastMain: Int): Boolean {
        for (start in (lastMain + 1)..(15 - len)) {
            if (start < 3) continue
            var ok = true
            for (r in start until start + len) if (u[r] < need) { ok = false; break }
            if (ok) return true
        }
        return false
    }

    /**
     * 仅凭公开信息判断：把所有未见牌合并到假想对手手里，存在哪些合法牌型能压过 cb。
     * maxOppCards 为对手当前最大剩余手牌数——剩余 1 张的对手不可能掏出对子/顺子/炸弹，必须据此过滤。
     * 这是保守上界：返回 any=false 时一定无人能压；any=true 只表示“理论上可能”。
     */
    private fun beatInfo(cb: DDZCombo, u: IntArray, mode: DDZMode, maxOppCards: Int): UnseenBeatInfo {
        if (cb.type == DDZType.ROCKET || maxOppCards <= 0) return UnseenBeatInfo()
        val four = mode == DDZMode.FOUR_PLAYER
        var normal = false
        var bomb = false
        var rocket = false
        var minCards = 99
        fun markNormal(size: Int) {
            if (size > maxOppCards) return
            normal = true
            if (size < minCards) minCards = size
        }
        fun markBomb(size: Int) {
            if (size > maxOppCards) return
            bomb = true
            if (size < minCards) minCards = size
        }
        val rocketSize = if (four) 4 else 2
        val hasRocket = if (four) u[16] >= 2 && u[17] >= 2 else u[16] >= 1 && u[17] >= 1
        if (hasRocket && rocketSize <= maxOppCards) {
            rocket = true
            if (rocketSize < minCards) minCards = rocketSize
        }
        for (r in 3..15) {
            if (u[r] < 4) continue
            if (cb.type == DDZType.BOMB) {
                if (four) {
                    val maxSize = minOf(u[r], maxOppCards)
                    for (size in 4..maxSize) {
                        if (size > cb.size || (size == cb.size && r > cb.main)) {
                            markBomb(size)
                            break
                        }
                    }
                } else if (r > cb.main) {
                    markBomb(4)
                }
            } else {
                markBomb(4)
            }
        }
        if (cb.type == DDZType.BOMB) return UnseenBeatInfo(normal = false, bomb = bomb, rocket = rocket, minCards = minCards)
        when (cb.type) {
            DDZType.SINGLE -> for (r in (cb.main + 1)..17) if (u[r] >= 1) { markNormal(1); break }
            DDZType.PAIR -> for (r in (cb.main + 1)..17) if (u[r] >= 2) { markNormal(2); break }
            DDZType.TRIPLE -> for (r in (cb.main + 1)..15) if (u[r] >= 3) { markNormal(3); break }
            DDZType.TRIPLE_SINGLE -> if (!four && 4 <= maxOppCards) {
                for (r in (cb.main + 1)..15) if (u[r] >= 3) {
                    var rest = 0
                    for (k in 3..17) if (k != r) rest += u[k]
                    if (rest >= 1) { markNormal(4); break }
                }
            }
            DDZType.TRIPLE_PAIR -> if (5 <= maxOppCards) {
                for (r in (cb.main + 1)..15) if (u[r] >= 3) {
                    var ok = false
                    for (k in 3..17) if (k != r && u[k] >= 2) { ok = true; break }
                    if (ok) { markNormal(5); break }
                }
            }
            DDZType.STRAIGHT -> if (cb.len <= maxOppCards && seqExists(u, 1, cb.len, cb.main)) markNormal(cb.len)
            DDZType.PAIR_STRAIGHT -> if (cb.len * 2 <= maxOppCards && seqExists(u, 2, cb.len, cb.main)) markNormal(cb.len * 2)
            DDZType.AIRPLANE -> if (cb.len * 3 <= maxOppCards && seqExists(u, 3, cb.len, cb.main)) markNormal(cb.len * 3)
            DDZType.AIRPLANE_SINGLE -> if (!four && cb.len * 4 <= maxOppCards) {
                val len = cb.len
                for (start in (cb.main + 1)..(15 - len)) {
                    if (start < 3) continue
                    val end = start + len - 1
                    if (end > 14) continue
                    var bodyOk = true
                    for (r in start..end) if (u[r] < 3) { bodyOk = false; break }
                    if (!bodyOk) continue
                    var rest = 0
                    for (k in 3..17) if (k < start || k > end) rest += u[k]
                    if (rest >= len) { markNormal(len * 4); break }
                }
            }
            DDZType.AIRPLANE_PAIR -> if (cb.len * 5 <= maxOppCards) {
                val len = cb.len
                for (start in (cb.main + 1)..(15 - len)) {
                    if (start < 3) continue
                    val end = start + len - 1
                    if (end > 14) continue
                    var bodyOk = true
                    for (r in start..end) if (u[r] < 3) { bodyOk = false; break }
                    if (!bodyOk) continue
                    var pairs = 0
                    for (k in 3..17) if ((k < start || k > end) && u[k] >= 2) pairs++
                    if (pairs >= len) { markNormal(len * 5); break }
                }
            }
            DDZType.FOUR_TWO_SINGLE -> if (!four && 6 <= maxOppCards) {
                for (r in (cb.main + 1)..15) if (u[r] >= 4) {
                    var rest = 0
                    for (k in 3..17) if (k != r) rest += u[k]
                    if (rest >= 2) { markNormal(6); break }
                }
            }
            DDZType.FOUR_TWO_PAIR -> if (!four && 8 <= maxOppCards) {
                for (r in (cb.main + 1)..15) if (u[r] >= 4) {
                    var pairs = 0
                    for (k in 3..17) if (k != r && u[k] >= 2) pairs++
                    if (pairs >= 2) { markNormal(8); break }
                }
            }
            else -> {}
        }
        return UnseenBeatInfo(normal = normal, bomb = bomb, rocket = rocket, minCards = minCards)
    }

    /** 斗地主手牌估算：需要多少手才能出完（越少越好）。仅用于比较候选，不追求精确最优。 */
    fun estimateTurns(input: IntArray, mode: DDZMode): Int =
        estimateTurnsCached(input, mode, HashMap())

    private fun countsKey(c: IntArray): Long {
        var k = 0L
        for (r in 3..17) k = k or (c[r].coerceIn(0, 15).toLong() shl ((r - 3) * 4))
        return k
    }

    private fun cardTotal(c: IntArray): Int {
        var n = 0
        for (r in 3..17) n += c[r]
        return n
    }

    /** 贪心估算入口；8 张以内改用精确拆牌搜索（同一次决策内缓存）。 */
    private fun estimateTurnsCached(input: IntArray, mode: DDZMode, cache: MutableMap<Long, Int>): Int {
        val total = cardTotal(input)
        if (total == 0) return 0
        val key = countsKey(input)
        cache[key]?.let { return it }
        var best = minOf(greedyTurnsAirplaneFirst(input, mode), greedyTurnsStraightFirst(input, mode))
        if (total <= 8) {
            val exact = exactTurns(input, mode, cache)
            if (exact < best) best = exact
        }
        cache[key] = best
        return best
    }

    /** 小残局精确拆牌：枚举所有合法领出牌型，取“1 + 剩余最少手数”的最小值。 */
    private fun exactTurns(input: IntArray, mode: DDZMode, cache: MutableMap<Long, Int>): Int {
        val total = cardTotal(input)
        if (total == 0) return 0
        val key = countsKey(input)
        cache[key]?.let { return it }
        var best = minOf(greedyTurnsAirplaneFirst(input, mode), greedyTurnsStraightFirst(input, mode))
        if (cache.size < 40_000) {
            val seenRem = HashSet<Long>()
            for (cand in generateLeads(input, mode)) {
                if (cand.size > total) continue
                if (DDZRules.analyze(cand, mode) == null) continue
                val rem = subtract(input, cand)
                if (cardTotal(rem) != total - cand.size) continue
                val remKey = countsKey(rem)
                if (!seenRem.add(remKey)) continue
                val sub = 1 + exactTurns(rem, mode, cache)
                if (sub < best) best = sub
                if (best == 1) break
            }
        }
        cache[key] = best
        return best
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

    /** 剩余手牌能否一手出完（用于识别“先出必大牌、再一手走完”的两手必胜）。 */
    private fun isSingleComboLeft(rem: IntArray, mode: DDZMode): Boolean {
        val cards = ArrayList<Int>()
        for (r in 3..17) repeat(rem[r].coerceAtLeast(0)) { cards.add(r) }
        if (cards.isEmpty()) return true
        return DDZRules.analyze(cards, mode) != null
    }

    /**
     * 两手必胜：当前这一手对手压不住（王炸必然压不住；其他牌需记牌上界确认无人能压），
     * 且出完后剩下的牌恰好是一个合法牌型。拿到下一轮牌权后直接一手走完。
     */
    private fun isForcedTwoTurnWin(
        cb: DDZCombo,
        rem: IntArray,
        mode: DDZMode,
        unseen: IntArray?,
        maxOppCards: Int
    ): Boolean {
        if (!isSingleComboLeft(rem, mode)) return false
        if (cb.type == DDZType.ROCKET) return true
        if (unseen == null) return false
        return !beatInfo(cb, unseen, mode, maxOppCards).any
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

    /**
     * 带单翅候选：优先拿“只剩一张”的孤张，避免为了三带一/飞机翅膀把对子或三张拆烂。
     * 若孤张不够再按点数从小到大补齐；返回结果排序。
     */
    private fun lowestSinglesPreferLoose(rem: IntArray, need: Int, exclude: Set<Int>): List<Int>? {
        val out = ArrayList<Int>(need)
        val c = rem.copyOf()
        for (r in 3..17) {
            if (r in exclude) continue
            if (out.size < need && c[r] == 1) {
                out.add(r); c[r]--
            }
        }
        for (r in 3..17) {
            if (r in exclude) continue
            while (out.size < need && c[r] > 0) {
                out.add(r); c[r]--
            }
        }
        if (out.size != need) return null
        out.sort()
        return out
    }

    /** 带对翅候选：优先拿“刚好一对”的对子，避免拆三张或炸弹。 */
    private fun lowestPairsPreferPure(rem: IntArray, need: Int, exclude: Set<Int>): List<Int>? {
        val out = ArrayList<Int>(need * 2)
        val used = HashSet<Int>()
        for (r in 3..17) {
            if (out.size >= need * 2) break
            if (r in exclude) continue
            if (rem[r] == 2) {
                out.add(r); out.add(r); used.add(r)
            }
        }
        for (r in 3..17) {
            if (out.size >= need * 2) break
            if (r in exclude || r in used) continue
            if (rem[r] >= 2 && out.size + 2 <= need * 2) {
                out.add(r); out.add(r); used.add(r)
            }
        }
        if (out.size != need * 2) return null
        out.sort()
        return out
    }

    private fun comb(n: Int, k: Int): Double {
        if (k < 0 || n < 0 || k > n) return 0.0
        val kk = minOf(k, n - k)
        var res = 1.0
        for (i in 1..kk) res = res * (n - kk + i) / i
        return res
    }

    /**
     * 农民视角：地主手里还剩 oppCards 张时，至少有一张点数大于 main 的单牌的概率。
     * 未见牌池包含队友手牌，不能像地主视角那样简单用“存在即能压”，需要按超几何分布估算。
     */
    private fun chanceAnyHigherSingle(unseen: IntArray, oppCards: Int, main: Int): Double {
        if (oppCards <= 0) return 0.0
        var total = 0
        var higher = 0
        for (r in 3..17) {
            val n = unseen[r]
            if (n <= 0) continue
            total += n
            if (r > main) higher += n
        }
        if (total <= 0 || higher <= 0) return 0.0
        val k = oppCards.coerceAtMost(total)
        if (higher > total - k) return 1.0
        val den = comb(total, k)
        if (den <= 0.0) return 0.0
        return (1.0 - comb(total - higher, k) / den).coerceIn(0.0, 1.0)
    }

    /**
     * 农民视角：地主手里正好剩 2 张时，能掏出更大对子/王炸压住当前对子的概率。
     * 简化记牌：地主两张牌从未见牌池中随机取两张，按组合数精确计算。
     */
    private fun chanceHigherPairOrRocket(unseen: IntArray, oppCards: Int, main: Int, mode: DDZMode): Double {
        if (oppCards != 2) return 0.0
        var total = 0
        for (r in 3..17) total += unseen[r].coerceAtLeast(0)
        if (total < 2) return 0.0
        val den = comb(total, 2)
        if (den <= 0.0) return 0.0
        var favorable = 0.0
        val maxPairRank = if (mode == DDZMode.FOUR_PLAYER) 17 else 15
        for (r in (main + 1)..maxPairRank) {
            val n = unseen[r]
            if (n >= 2) favorable += comb(n, 2)
        }
        if (mode != DDZMode.FOUR_PLAYER) {
            // 单副牌王炸：一张小王 + 一张大王
            favorable += unseen[16].toDouble() * unseen[17].toDouble()
        }
        return (favorable / den).coerceIn(0.0, 1.0)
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
                    lowestSinglesPreferLoose(rem, 1, setOf(r))?.let { cands.add(body + it) }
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
                        val c = ArrayList<Int>(); seq.forEach { r -> repeat(2) { c.add(r) } }; cands.add(c)
                    }
                }
            }
            DDZType.AIRPLANE, DDZType.AIRPLANE_SINGLE, DDZType.AIRPLANE_PAIR -> {
                val blen = last.len
                for (start in (last.main + 1)..(15 - blen)) {
                    val seq = (start until start + blen).toList()
                    if (seq.any { it !in 3..14 } || !seq.all { counts[it] >= 3 }) continue
                    val body = ArrayList<Int>()
                    seq.forEach { r -> repeat(3) { body.add(r) } }
                    val exclude = seq.toSet()
                    when (last.type) {
                        DDZType.AIRPLANE -> cands.add(body)
                        DDZType.AIRPLANE_SINGLE -> if (mode != DDZMode.FOUR_PLAYER) {
                            val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                            lowestSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                            lowestDistinctSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                            lowestSinglesPreferLoose(rem, blen, exclude)?.let { cands.add(body + it) }
                        }
                        DDZType.AIRPLANE_PAIR -> {
                            val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                            lowestPairs(rem, blen, exclude)?.let { cands.add(body + it) }
                            lowestPairsPreferPure(rem, blen, exclude)?.let { cands.add(body + it) }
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
                    lowestSinglesPreferLoose(rem, 2, setOf(r))?.let { cands.add(body + it) }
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
                lowestSinglesPreferLoose(rem, 1, setOf(r))?.let { cands.add(listOf(r, r, r) + it) }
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
                    val c = ArrayList<Int>(); (start..end).forEach { r -> repeat(2) { c.add(r) } }; cands.add(c)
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
                val body = ArrayList<Int>(); seq.forEach { r -> repeat(3) { body.add(r) } }
                val exclude = seq.toSet()
                val rem = counts.copyOf(); seq.forEach { rem[it] -= 3 }
                cands.add(body)
                if (mode != DDZMode.FOUR_PLAYER) {
                    lowestSingles(rem, blen, exclude)?.let { cands.add(body + it) }
                    lowestSinglesPreferLoose(rem, blen, exclude)?.let { cands.add(body + it) }
                }
                lowestPairs(rem, blen, exclude)?.let { cands.add(body + it) }
                lowestPairsPreferPure(rem, blen, exclude)?.let { cands.add(body + it) }
            }
        }
        // 四带二（经典/二人）
        if (mode != DDZMode.FOUR_PLAYER) {
            for (r in 3..15) if (counts[r] >= 4) {
                val rem = counts.copyOf(); rem[r] -= 4
                val body = List(4) { r }
                lowestSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                lowestDistinctSingles(rem, 2, setOf(r))?.let { cands.add(body + it) }
                lowestSinglesPreferLoose(rem, 2, setOf(r))?.let { cands.add(body + it) }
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
        nextTeammateTwo: Boolean = false,
        unseen: IntArray? = null,
        isFarmer: Boolean = false,
        turnCache: MutableMap<Long, Int>? = null,
        maxOppCards: Int = 99
    ): Long {
        val rem = subtract(counts, cand)
        val turns = estimateTurnsCached(rem, mode, turnCache ?: HashMap())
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
            // 拆对子/三张的小惩罚：在剩余手数相近时优先保留完整牌组，避免随手拆牌。
            when (cb.type) {
                DDZType.SINGLE -> {
                    val n = counts[main]
                    if (n == 2) cost += 18L else if (n == 3) cost += 34L
                }
                DDZType.PAIR -> if (counts[main] == 3) cost += 26L
                else -> {}
            }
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
            // 下家队友只剩一张：只能靠单张接牌，因此只对单张助攻；别把对子/顺子误当成“喂牌”。
            if (cb.type == DDZType.SINGLE) {
                cost -= 55L + (16 - main).coerceAtLeast(0) * 2L
                if (unseen != null) {
                    var total = 0
                    var higher = 0
                    for (r in 3..17) {
                        total += unseen[r]
                        if (r > main) higher += unseen[r]
                    }
                    if (total > 0) {
                        // 队友最后一张牌若来自未见牌池，点数大于 main 的概率越高越值得领出。
                        cost -= (higher * 150L / total)
                    }
                }
            }
        } else if (lead && nextTeammateTwo) {
            // 下家队友剩两张：只有单张/对子能接，优先送小单/小对，帮助队友尽快走完。
            when (cb.type) {
                DDZType.SINGLE -> cost -= 35L + (16 - main).coerceAtLeast(0) * 2L
                DDZType.PAIR -> cost -= 45L
                else -> {}
            }
            if (cb.type == DDZType.PAIR && unseen != null) {
                var total = 0
                var higherPairs = 0
                for (r in 3..17) {
                    val n = unseen[r]
                    total += n
                    if (r > main && n >= 2) higherPairs += n * (n - 1) / 2
                }
                if (total >= 2) {
                    val allPairs = total * (total - 1) / 2
                    if (allPairs > 0) cost -= (higherPairs * 90L / allPairs)
                }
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

        // 炸弹/火箭：若交掉后自己只剩一手即可走完，价值大幅提升（拿到牌权后直接领出）。
        if (isSpecial(cb.type)) {
            if (turns <= 1) cost -= 380L
            else if (turns <= 2) cost -= 140L
        }
        // 记牌推断：用未公开牌 + 对手剩余手牌上限判断这一手是否“理论无人能压”，以及残局是否会送对手走完。
        if (unseen != null) {
            val info = beatInfo(cb, unseen, mode, maxOppCards)
            val safe = !info.any
            val onlyBomb = !info.normal && (info.bomb || info.rocket)
            if (!isSpecial(cb.type) && safe) {
                if (turns <= 1) cost -= if (lead) 150L else 100L
                else if (turns <= 2) cost -= if (lead) 40L else 20L
                else if (lead) cost -= 18L
            }
            // 地主面对多个农民时，若另一个农民仍有能力压牌，“对手只剩一张所以出多张安全”的优势要打折。
            if (lead && oppOneCard && !isFarmer && !safe && !isSpecial(cb.type) && cb.type != DDZType.SINGLE) {
                cost += 150L
            }
            // 对手只能靠炸弹/火箭才能压：领出这类牌可以逼迫对方交大牌，值得小额加分。
            if (lead && !isSpecial(cb.type) && onlyBomb) cost -= 28L
            if (oppOneCard) {
                if (lead && cb.type == DDZType.SINGLE) {
                    if (isFarmer) {
                        // 农民视角：未见牌池里混有队友的牌，用概率估算地主最后一张能压住的风险。
                        val p = chanceAnyHigherSingle(unseen, maxOppCards, main)
                        if (p <= 0.0) cost -= 130L else cost += (p * 260.0).toLong()
                    } else {
                        if (safe) cost -= 130L else cost += 170L
                    }
                } else if (!lead && cb.type == DDZType.SINGLE) {
                    if (isFarmer) {
                        // 跟地主单张时若地主只剩最后一张，点数越大越可能让其无法反压直接走完。
                        val p = chanceAnyHigherSingle(unseen, maxOppCards, main)
                        if (p <= 0.0) cost -= 50L else cost += (p * 220.0).toLong()
                    } else if (safe) {
                        cost -= 50L
                    }
                }
            }
            if (lead && oppTwoCards) {
                if (isFarmer) {
                    // 农民视角：地主只剩两张，按超几何概率评估其压牌/直接走完的风险。
                    when (cb.type) {
                        DDZType.SINGLE -> {
                            val p = chanceAnyHigherSingle(unseen, maxOppCards, main)
                            if (p <= 0.0) cost -= 40L else cost += (p * 180.0).toLong()
                        }
                        DDZType.PAIR -> {
                            val p = chanceHigherPairOrRocket(unseen, maxOppCards, main, mode)
                            if (p <= 0.0) cost -= 20L else cost += (p * 420.0).toLong()
                        }
                        DDZType.TRIPLE, DDZType.TRIPLE_SINGLE, DDZType.TRIPLE_PAIR,
                        DDZType.STRAIGHT, DDZType.PAIR_STRAIGHT,
                        DDZType.AIRPLANE, DDZType.AIRPLANE_SINGLE, DDZType.AIRPLANE_PAIR,
                        DDZType.FOUR_TWO_SINGLE, DDZType.FOUR_TWO_PAIR -> {
                            if (!info.any) cost -= 30L else cost += 60L
                        }
                        else -> {}
                    }
                } else {
                    // 地主视角：未见牌都是农民的手牌，存在性判断本身就是保守上界。
                    when (cb.type) {
                        DDZType.SINGLE -> {
                            // 对手剩两张：领单张若可能被其用一张压住，对方就会剩一张并拿到牌权，非常危险。
                            if (safe) cost -= 40L else cost += 130L
                        }
                        DDZType.PAIR -> {
                            // 对手剩两张时，领对子若理论可能被压完，容易直接送走对手。
                            if (safe) cost -= 20L else cost += 90L
                        }
                        DDZType.TRIPLE, DDZType.TRIPLE_SINGLE, DDZType.TRIPLE_PAIR,
                        DDZType.STRAIGHT, DDZType.PAIR_STRAIGHT,
                        DDZType.AIRPLANE, DDZType.AIRPLANE_SINGLE, DDZType.AIRPLANE_PAIR,
                        DDZType.FOUR_TWO_SINGLE, DDZType.FOUR_TWO_PAIR -> {
                            if (safe) cost -= 30L
                        }
                        else -> {}
                    }
                }
            }
        }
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
        val maxOpp = if (context != null) opponentSeats.mapNotNull { context.handSizes.getOrNull(it) }.maxOrNull() ?: 99 else 99
        val lastOppLeft = if (context != null && context.lastPlayer in 0 until pc) context.handSizes[context.lastPlayer] else 99
        val urgent = minOpp <= 2 || lastOppLeft <= 2
        val unseen = unseenCounts(counts, mode, context)
        val turnCache = HashMap<Long, Int>()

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
        // 两手必胜：出王炸/记牌确认无人能压的牌，剩余手牌正好一手走完。
        valid.values.firstOrNull { (c, cb) ->
            isForcedTwoTurnWin(cb, subtract(counts, c), mode, unseen, maxOpp)
        }?.let { return it.first }
        // 刚刚出牌的对手只剩最后一张：用炸弹/火箭强制拦截，避免普通牌被其最后一张反压走完。
        // （一手走完的情况上面已经处理；队友出牌的情况也已提前让牌。）
        if (lastOppLeft <= 1) {
            val specialNow = valid.values.filter { isSpecial(it.second.type) }
            if (specialNow.isNotEmpty()) {
                return specialNow.minByOrNull { (c, cb) ->
                    evaluate(
                        counts, c, cb, mode, lead = false,
                        oppOneCard = true, oppTwoCards = false, nextTeammateOne = false,
                        unseen = unseen, isFarmer = isFarmer, turnCache = turnCache,
                        maxOppCards = maxOpp
                    )
                }?.first
            }
        }

        val normal = valid.values.filter { !isSpecial(it.second.type) }
        val special = valid.values.filter { isSpecial(it.second.type) }
        val specialWinSetup = if (unseen == null) emptyList() else special.filter { (c, _) ->
            estimateTurnsCached(subtract(counts, c), mode, turnCache) <= 1
        }
        val pool = when {
            normal.isNotEmpty() -> normal
            // 只剩炸弹/火箭可压：若交出后自己只剩一手就能走完，可以果断炸；否则非紧急残局先留着。
            specialWinSetup.isNotEmpty() -> specialWinSetup
            urgent -> special
            else -> return null
        }
        return pool.minWithOrNull(compareBy { (c, cb) ->
            evaluate(
                counts, c, cb, mode, lead = false,
                oppOneCard = minOpp <= 1, oppTwoCards = minOpp == 2,
                nextTeammateOne = false,
                unseen = unseen, isFarmer = isFarmer, turnCache = turnCache,
                maxOppCards = maxOpp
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
        val maxOpp = if (context != null) opponentSeats.mapNotNull { context.handSizes.getOrNull(it) }.maxOrNull() ?: 99 else 99
        val teammateSeats = if (context != null && isFarmer) {
            (0 until pc).filter { it != context.seat && it != context.landlord }
        } else emptyList()
        val teammateOneCard = teammateSeats.any { context?.handSizes?.getOrNull(it) == 1 }
        val teammateTwoCards = teammateSeats.any { context?.handSizes?.getOrNull(it) == 2 }
        val nextTeammateOne = teammateOneCard
        // 有队友只剩 1 张时优先喂单张；否则再看是否有队友剩 2 张。
        val nextTeammateTwo = !teammateOneCard && teammateTwoCards
        val unseen = unseenCounts(counts, mode, context)
        val turnCache = HashMap<Long, Int>()
        // 两手必胜优先：比如手里是王炸 + 一手牌，先出王炸再一手走完，保证不被翻盘。
        valid.values.firstOrNull { (c, cb) ->
            isForcedTwoTurnWin(cb, subtract(counts, c), mode, unseen, maxOpp)
        }?.let { return it.first }

        val normal = valid.values.filter { !isSpecial(it.second.type) }
        val special = valid.values.filter { isSpecial(it.second.type) }
        val pool = if (normal.isNotEmpty()) normal else special
        return pool.minWithOrNull(compareBy { (c, cb) ->
            evaluate(
                counts, c, cb, mode, lead = true,
                oppOneCard = minOpp <= 1, oppTwoCards = minOpp == 2,
                nextTeammateOne = nextTeammateOne,
                nextTeammateTwo = nextTeammateTwo,
                unseen = unseen, isFarmer = isFarmer, turnCache = turnCache,
                maxOppCards = maxOpp
            ) + (if (isSpecial(cb.type)) 600L else 0L)
        })?.first
    }

    fun strength(hand: List<Int>, mode: DDZMode = DDZMode.CLASSIC): Int {
        val counts = IntArray(18)
        for (c in hand) counts[c]++
        var s = 0
        if (mode == DDZMode.FOUR_PLAYER) {
            // 四人局两副牌：王与 2 更多，炸弹允许 4~8 张，按张数累加并随之提高叫地主门槛。
            s += counts[16] * 3
            s += counts[17] * 4
            if (counts[16] >= 2 && counts[17] >= 2) s += 8
            s += counts[15] * 3
            s += counts[14] * 2
            for (r in 3..15) if (counts[r] >= 4) s += 8 + (counts[r] - 4) * 2
            val turns = estimateTurns(counts, DDZMode.FOUR_PLAYER)
            s += (15 - turns).coerceAtLeast(0) * 2
            return s
        }
        if (counts[16] > 0) s += 7
        if (counts[17] > 0) s += 8
        if (counts[16] > 0 && counts[17] > 0) s += 5
        s += counts[15] * 4
        s += counts[14] * 2
        s += counts[13]
        for (r in 3..14) if (counts[r] == 4) s += 11
        val turns = estimateTurns(counts, DDZMode.CLASSIC)
        // 手数越少越强：顺子/连对/飞机多、孤张少的牌更容易叫地主。
        s += (10 - turns).coerceAtLeast(0) * 3
        // 低点孤张过多会拖慢出牌，小幅扣分避免烂牌硬叫。
        val lowSingles = (3..8).count { counts[it] == 1 }
        if (lowSingles >= 4) s -= (lowSingles - 3)
        return s
    }
}