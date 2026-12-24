package com.example.xiangqi.games.other

/**
 * 飞行棋（Aeroplane Chess）内置 AI。
 *
 * 本轮在旧版“当前落子 + 对手一步期望”的基础上继续加深：
 *  1. 候选落子评估 = 即时收益 + 对手下一回合的随机骰面应手 + 我方再下一回合的最优骰面期望；
 *     掷出 6 点获得再掷一次时，直接按我方下一掷的期望评估，避免把连掷机会当成换手；
 *  2. 叠加飞机风险显式加大（己方叠子会被一锅端），同时把对手叠子视为机会；
 *  3. 强化进入跑道/精确到达终点的价值梯度、撞回奖励、捷径与同色跳格收益；
 *  4. 四色模式同样接入期望应手与己方下一掷期望，并考虑其余对手夹在中间的折损。
 */
object AeroplaneAi {
    private const val HANGAR = AeroplaneRules.HANGAR

    private fun pieceValue(pos: Int): Int = when {
        pos == AeroplaneRules.GOAL -> 3400
        pos == HANGAR -> 0
        pos >= AeroplaneRules.RUNWAY_START -> 1400 + (pos - AeroplaneRules.RUNWAY_START) * 230
        else -> 70 + pos * 20 + (pos / 13) * 20
    }

    /** 单步棋的附加战术分：撞子、到达终点、捷径、同色跳格、起飞。 */
    private fun moveBonus(out: AeroplaneRules.Outcome, from: Int): Int {
        var b = 0
        b += out.captured * 220
        if (out.finished) b += 3200
        if (out.blocked) b -= 420
        if (out.shortcut) b += 120
        if (out.jumped) b += 60
        if (from == HANGAR) b += 180
        return b
    }

    /** 两人模式静态盘面分（player 视角），不递归。 */
    private fun rawPosition(planes: Array<IntArray>, player: Int): Int {
        val opp = 1 - player
        var own = 0
        var enemy = 0
        for (i in 0..3) {
            own += pieceValue(planes[player][i])
            enemy += pieceValue(planes[opp][i])
        }
        var sc = own * 10 - enemy * 4
        // 己方同格叠子会被对手一次撞回多架，按叠加数量重罚。
        for (i in 0..3) {
            val p = planes[player][i]
            if (p in 0..49) {
                val abs = AeroplaneRules.absTrackIndex(player, p)
                for (j in 0 until i) {
                    val q = planes[player][j]
                    if (q in 0..49 && AeroplaneRules.absTrackIndex(player, q) == abs) sc -= 300
                }
            }
        }
        // 对手叠子对我方是机会（一次撞回多架）。
        for (i in 0..3) {
            val p = planes[opp][i]
            if (p in 0..49) {
                val abs = AeroplaneRules.absTrackIndex(opp, p)
                for (j in 0 until i) {
                    val q = planes[opp][j]
                    if (q in 0..49 && AeroplaneRules.absTrackIndex(opp, q) == abs) sc += 100
                }
            }
        }
        return sc
    }

    fun evaluatePosition(planes: Array<IntArray>, player: Int): Int =
        if (planes.size <= 2) rawPosition(planes, player) else rawPosition4(planes, player)

    /** 我方下一回合（6 个骰面平均）最佳落子的期望盘面分。 */
    private fun ownNextValue2(planes: Array<IntArray>, player: Int): Int {
        val base = rawPosition(planes, player)
        var total = 0
        for (die in 1..6) {
            var best = Int.MIN_VALUE
            for (i in 0..3) {
                val cp = Array(2) { planes[it].copyOf() }
                val out = AeroplaneRules.resolve(cp, player, i, die) ?: continue
                val sc = rawPosition(cp, player) + moveBonus(out, planes[player][i])
                if (sc > best) best = sc
            }
            if (best == Int.MIN_VALUE) best = base
            total += best
        }
        return total / 6
    }

    /**
     * 我方下完一步后的未来价值：
     * - 掷出 6 点：立即再掷一次，用我方下一掷的期望；
     * - 否则枚举对手 6 个骰面，对手按自己最优利益应手，再算我方下一回合期望；
     *   对手掷 6 时还会连掷，保守地只按对手落子后的静态分计。
     */
    private fun futureValue2(cp: Array<IntArray>, player: Int, rootDie: Int): Int {
        if (rootDie == 6) return ownNextValue2(cp, player)
        val opp = 1 - player
        var total = 0
        for (die in 1..6) {
            var bestOpp = Int.MIN_VALUE
            var bestChild: Array<IntArray>? = null
            for (i in 0..3) {
                val nc = Array(2) { cp[it].copyOf() }
                val out = AeroplaneRules.resolve(nc, opp, i, die) ?: continue
                val sc = rawPosition(nc, opp) + moveBonus(out, cp[opp][i])
                if (sc > bestOpp) {
                    bestOpp = sc
                    bestChild = nc
                }
            }
            val afterOpp = bestChild ?: cp
            total += if (die == 6) rawPosition(afterOpp, player) else ownNextValue2(afterOpp, player)
        }
        return total / 6
    }

    /** 返回当前骰面下最值得移动的飞机编号；无合法着法返回 null。 */
    fun bestPlane(planes: Array<IntArray>, player: Int, die: Int): Int? {
        if (player !in planes.indices || planes.size != 2) return null
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in 0..3) {
            val from = planes[player][i]
            val cp = Array(2) { planes[it].copyOf() }
            val out = AeroplaneRules.resolve(cp, player, i, die) ?: continue
            // 先忽略对手与机群静态分，用未来值增量叠加即时收益，避免重复计分。
            val afterBase = rawPosition(cp, player)
            val immediate = afterBase + moveBonus(out, from)
            val future = futureValue2(cp, player, die)
            var sc = immediate + (future - afterBase) * 85 / 100
            if (sc > bestScore) {
                bestScore = sc
                best = i
            }
        }
        return if (best >= 0) best else null
    }

    // ================= 经典四色飞行棋（4 人）AI =================

    private fun rawPosition4(planes: Array<IntArray>, player: Int): Int {
        var own = 0
        var enemy = 0
        for (i in 0..3) own += pieceValue(planes[player][i])
        for (p in planes.indices) {
            if (p == player) continue
            for (i in 0..3) enemy += pieceValue(planes[p][i])
        }
        var sc = own * 10 - enemy * 3
        // 己方叠子风险
        for (i in 0..3) {
            val p = planes[player][i]
            if (p in 0..49) {
                val abs = AeroplaneRules.absTrackIndex4(player, p)
                for (j in 0 until i) {
                    val q = planes[player][j]
                    if (q in 0..49 && AeroplaneRules.absTrackIndex4(player, q) == abs) sc -= 300
                }
            }
        }
        // 任意对手叠子都是可乘之机
        for (p in planes.indices) {
            if (p == player) continue
            for (i in 0..3) {
                val q = planes[p][i]
                if (q in 0..49) {
                    val abs = AeroplaneRules.absTrackIndex4(p, q)
                    for (j in 0 until i) {
                        val q2 = planes[p][j]
                        if (q2 in 0..49 && AeroplaneRules.absTrackIndex4(p, q2) == abs) sc += 90
                    }
                }
            }
        }
        return sc
    }

    private fun ownNextValue4(planes: Array<IntArray>, player: Int): Int {
        val n = planes.size
        val base = rawPosition4(planes, player)
        var total = 0
        for (die in 1..6) {
            var best = Int.MIN_VALUE
            for (i in 0..3) {
                val cp = Array(n) { planes[it].copyOf() }
                val out = AeroplaneRules.resolve4(cp, player, i, die) ?: continue
                val sc = rawPosition4(cp, player) + moveBonus(out, planes[player][i])
                if (sc > best) best = sc
            }
            if (best == Int.MIN_VALUE) best = base
            total += best
        }
        return total / 6
    }

    private fun futureValue4(planes: Array<IntArray>, player: Int, rootDie: Int): Int {
        val n = planes.size
        if (n <= 1) return rawPosition4(planes, player)
        if (rootDie == 6) return ownNextValue4(planes, player)
        val opp = (player + 1) % n
        val ownWeight = if (n >= 3) 55 else 85
        var total = 0
        for (die in 1..6) {
            var bestOpp = Int.MIN_VALUE
            var bestChild: Array<IntArray>? = null
            for (i in 0..3) {
                val nc = Array(n) { planes[it].copyOf() }
                val out = AeroplaneRules.resolve4(nc, opp, i, die) ?: continue
                val sc = rawPosition4(nc, opp) + moveBonus(out, planes[opp][i])
                if (sc > bestOpp) {
                    bestOpp = sc
                    bestChild = nc
                }
            }
            val afterOpp = bestChild ?: planes
            val base = rawPosition4(afterOpp, player)
            if (die == 6) {
                total += base
            } else {
                val next = ownNextValue4(afterOpp, player)
                // 四色模式中间还隔着其他对手，对我方下一回合的提升打折。
                total += base + (next - base) * ownWeight / 100
            }
        }
        return total / 6
    }

    /** 四色飞行棋：返回当前骰面下最值得移动的飞机编号；无合法着法返回 null。 */
    fun bestPlane4(planes: Array<IntArray>, player: Int, die: Int): Int? {
        if (player !in planes.indices) return null
        val n = planes.size
        if (n < 2) return null
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in 0..3) {
            val from = planes[player][i]
            val cp = Array(n) { planes[it].copyOf() }
            val out = AeroplaneRules.resolve4(cp, player, i, die) ?: continue
            val afterBase = rawPosition4(cp, player)
            val immediate = afterBase + moveBonus(out, from)
            val future = futureValue4(cp, player, die)
            var sc = immediate + (future - afterBase) * 85 / 100
            if (sc > bestScore) {
                bestScore = sc
                best = i
            }
        }
        return if (best >= 0) best else null
    }
}