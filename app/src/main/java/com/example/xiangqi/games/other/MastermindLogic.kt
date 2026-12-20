package com.example.xiangqi.games.other

/** Mastermind / 猜数字：反馈计算 + 极小化最坏情况的猜解器（Knuth 五猜法思路）。 */
object MastermindRules {
    /** 返回 (黑钉数 << 4) | 白钉数；黑=位置和颜色都对，白=颜色对位置错。 */
    fun feedback(secret: IntArray, guess: IntArray): Int {
        val n = minOf(secret.size, guess.size)
        var black = 0
        val sc = IntArray(16)
        val gc = IntArray(16)
        for (i in 0 until n) {
            if (secret[i] == guess[i]) black++ else { sc[secret[i].coerceIn(0, 15)]++; gc[guess[i].coerceIn(0, 15)]++ }
        }
        var common = 0
        for (i in 0 until 16) common += minOf(sc[i], gc[i])
        return (black shl 4) or (common.coerceAtLeast(0))
    }

    fun black(fb: Int): Int = (fb ushr 4) and 15
    fun white(fb: Int): Int = fb and 15

    fun encode(digits: IntArray, colors: Int): Int {
        var code = 0
        for (d in digits) code = code * colors + d
        return code
    }

    fun decode(code: Int, colors: Int, slots: Int): IntArray {
        val out = IntArray(slots)
        var v = code
        for (i in slots - 1 downTo 0) { out[i] = v % colors; v /= colors }
        return out
    }
}

class MastermindSolver(val slots: Int = 4, val colors: Int = 6) {
    val total: Int = run {
        var n = 1
        repeat(slots) { n *= colors }
        n
    }
    val codes: Array<IntArray> = Array(total) { MastermindRules.decode(it, colors, slots) }
    /** fb[guess][secret]，反馈值与先后顺序无关，因此对称。 */
    private val fb: Array<ByteArray> = Array(total) { g ->
        ByteArray(total) { s -> MastermindRules.feedback(codes[s], codes[g]).toByte() }
    }

    fun feedbackOf(guessCode: Int, secretCode: Int): Int = fb[guessCode][secretCode].toInt() and 255

    fun consistent(history: List<Pair<Int, Int>>): List<Int> {
        val out = ArrayList<Int>()
        for (s in 0 until total) {
            var ok = true
            for ((g, r) in history) {
                if (((fb[g][s].toInt() and 255)) != r) { ok = false; break }
            }
            if (ok) out.add(s)
        }
        return out
    }

    /**
     * mode 0：快速（直接猜第一个候选）；1：只在候选里选最坏情况最小的；2：全空间极小化（更强，稍慢）。
     * 第一次没有历史时固定猜 1122（4 格 6 色经典首猜 [0,0,1,1]）。
     */
    fun bestGuess(history: List<Pair<Int, Int>>, mode: Int = 2): Int {
        val cands = consistent(history)
        if (cands.isEmpty()) return 0
        if (cands.size == 1) return cands[0]
        if (history.isEmpty()) {
            val first = if (slots == 4) intArrayOf(0, 0, 1, 1) else IntArray(slots) { i -> if (i == 0) 0 else 1 }
            val fixed = MastermindRules.encode(first, colors)
            if (fixed in 0 until total) return fixed
        }
        if (mode == 0) return cands[0]
        val inCands = BooleanArray(total)
        for (c in cands) inCands[c] = true
        val pool: List<Int> = if (mode == 1) cands else (0 until total).toList()
        var best = cands[0]
        var bestWorst = Int.MAX_VALUE
        var bestIsCand = false
        val buckets = IntArray(25)
        for (g in pool) {
            java.util.Arrays.fill(buckets, 0)
            var worst = 0
            for (s in cands) {
                val b = fb[g][s].toInt() and 255
                val idx = ((b ushr 4) and 15) * 5 + (b and 15)
                val cnt = ++buckets[idx]
                if (cnt > worst) worst = cnt
                if (worst > bestWorst) break
            }
            if (worst < bestWorst || (worst == bestWorst && inCands[g] && !bestIsCand)) {
                bestWorst = worst; best = g; bestIsCand = inCands[g]
            }
        }
        return best
    }
}