package com.example.xiangqi.games.other

/**
 * 飞行棋（Aeroplane Chess）内置 AI。
 *
 * 旧版只算“当前这步静态分 + 对手一次掷骰撞子概率”，对对手选择哪架飞机、下一步最优收益估计很粗。
 * 新版改为：
 *  1. 位置价值按外圈进度非线性增长，跑道（50..55）与终点（56）价值陡增；叠子暴露风险单独扣分；
 *  2. 对每个候选落点，枚举对手下一回合 6 个骰面 × 4 架飞机的最优单步应手（期望极大极小），
 *     以对手视角评估“对手下一步最多能赚多少”，按期望从候选分里扣除；
 *  3. 保留撞回多架、进终点、抄捷径、同色跳格、起飞等即时收益。
 */
object AeroplaneAi {
    private const val HANGAR = AeroplaneRules.HANGAR

    private fun pieceValue(pos: Int): Int = when {
        pos == AeroplaneRules.GOAL -> 3000
        pos == HANGAR -> 0
        pos >= AeroplaneRules.RUNWAY_START -> 1280 + (pos - AeroplaneRules.RUNWAY_START) * 210
        else -> 70 + pos * 20 + (pos / 13) * 18
    }

    /** 纯静态盘面分（player 视角），不递归。 */
    private fun rawPosition(planes: Array<IntArray>, player: Int): Int {
        val opp = 1 - player
        var own = 0
        var enemy = 0
        for (i in 0..3) {
            own += pieceValue(planes[player][i])
            enemy += pieceValue(planes[opp][i])
        }
        var sc = own * 10 - enemy * 4
        // 同一外圈格叠子会被对手一次撞回多架，按叠加数量扣风险分。
        val counts = HashMap<Int, Int>()
        for (i in 0..3) {
            val p = planes[player][i]
            if (p in 0..49) {
                val abs = AeroplaneRules.absTrackIndex(player, p)
                val n = (counts[abs] ?: 0) + 1
                counts[abs] = n
                if (n >= 2) sc -= 30 * (n - 1)
            }
        }
        return sc
    }

    fun evaluatePosition(planes: Array<IntArray>, player: Int): Int = rawPosition(planes, player)

    /**
     * 对手下一回合的期望收益：枚举 6 个骰面，每个骰面对手从 4 架飞机里挑最优落点，
     * 取该骰面下对手盘面分增量（已包含撞回我方飞机的收益）的最大值，再对 6 个骰面求平均。
     */
    private fun opponentExpectedGain(planes: Array<IntArray>, opp: Int): Int {
        val baseOpp = rawPosition(planes, opp)
        var total = 0
        for (die in 1..6) {
            var bestGain = 0
            for (p in 0..3) {
                val cp = Array(2) { planes[it].copyOf() }
                AeroplaneRules.resolve(cp, opp, p, die) ?: continue
                val gain = rawPosition(cp, opp) - baseOpp
                if (gain > bestGain) bestGain = gain
            }
            total += bestGain
        }
        return total / 6
    }

    /** 返回当前骰面下最值得移动的飞机编号；无合法着法返回 null。 */
    fun bestPlane(planes: Array<IntArray>, player: Int, die: Int): Int? {
        var best = -1
        var bestScore = Int.MIN_VALUE
        val opp = 1 - player
        for (i in 0..3) {
            val from = planes[player][i]
            val cp = Array(2) { planes[it].copyOf() }
            val out = AeroplaneRules.resolve(cp, player, i, die) ?: continue
            var sc = rawPosition(cp, player)
            sc += out.captured * 140
            if (out.finished) sc += 5200
            if (out.blocked) sc -= 420
            if (out.shortcut) sc += 90
            if (out.jumped) sc += 45
            if (from == HANGAR) sc += 160
            // 对手下一步最优收益（期望），按 85% 折算进当前评分。
            sc -= opponentExpectedGain(cp, opp) * 85 / 100
            if (sc > bestScore) { bestScore = sc; best = i }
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
        val counts = HashMap<Int, Int>()
        for (i in 0..3) {
            val p = planes[player][i]
            if (p in 0..49) {
                val abs = AeroplaneRules.absTrackIndex4(player, p)
                val n = (counts[abs] ?: 0) + 1
                counts[abs] = n
                if (n >= 2) sc -= 30 * (n - 1)
            }
        }
        return sc
    }

    /** 下一位对手（按顺时针轮转）下一回合的期望收益。 */
    private fun nextOpponentExpectedGain4(planes: Array<IntArray>, player: Int): Int {
        val n = planes.size
        if (n <= 1) return 0
        val opp = (player + 1) % n
        val baseOpp = rawPosition4(planes, opp)
        var total = 0
        for (die in 1..6) {
            var bestGain = 0
            for (p in 0..3) {
                val cp = Array(n) { planes[it].copyOf() }
                AeroplaneRules.resolve4(cp, opp, p, die) ?: continue
                val gain = rawPosition4(cp, opp) - baseOpp
                if (gain > bestGain) bestGain = gain
            }
            total += bestGain
        }
        return total / 6
    }

    /** 四色飞行棋：返回当前骰面下最值得移动的飞机编号；无合法着法返回 null。 */
    fun bestPlane4(planes: Array<IntArray>, player: Int, die: Int): Int? {
        if (player !in planes.indices) return null
        val n = planes.size
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in 0..3) {
            val from = planes[player][i]
            val cp = Array(n) { planes[it].copyOf() }
            val out = AeroplaneRules.resolve4(cp, player, i, die) ?: continue
            var sc = rawPosition4(cp, player)
            sc += out.captured * 140
            if (out.finished) sc += 5200
            if (out.blocked) sc -= 420
            if (out.shortcut) sc += 90
            if (out.jumped) sc += 45
            if (from == AeroplaneRules.HANGAR) sc += 160
            sc -= nextOpponentExpectedGain4(cp, player) * 85 / 100
            if (sc > bestScore) {
                bestScore = sc
                best = i
            }
        }
        return if (best >= 0) best else null
    }
}