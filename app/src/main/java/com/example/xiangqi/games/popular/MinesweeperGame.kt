package com.example.xiangqi.games.popular

import kotlin.random.Random

/**
 * 扫雷纯规则状态（不依赖 Android，便于单元测试）。
 *
 * 规则要点：
 * - 第一次点击必安全；如果棋盘空间允许，首点及其 3×3 邻域都不放雷，
 *   这样首点一定是空白格，会像标准扫雷一样自动展开一片。
 * - 空白格（周围 0 雷）自动向 8 邻域连锁展开，数字格翻开后停止。
 * - 已翻开的数字格再次点击，若周围旗子数量与数字相等，则自动翻开其余邻格（和弦）。
 * - 踩雷后翻开所有地雷并结束；所有非雷格翻开即胜利。
 */
class MinesweeperGame(
    val cols: Int,
    val rows: Int,
    val totalMines: Int
) {
    val mine = Array(rows) { BooleanArray(cols) }
    val revealed = Array(rows) { BooleanArray(cols) }
    val flagged = Array(rows) { BooleanArray(cols) }

    var started = false
        private set
    var ended = false
        private set
    var won = false
        private set
    var revealedCount = 0
        private set
    var flagsLeft = totalMines
        private set
    var explodedR = -1
        private set
    var explodedC = -1
        private set

    fun inBounds(r: Int, c: Int): Boolean = r in 0 until rows && c in 0 until cols

    fun adjacentMines(r: Int, c: Int): Int {
        var n = 0
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (inBounds(nr, nc) && mine[nr][nc]) n++
        }
        return n
    }

    fun adjacentFlags(r: Int, c: Int): Int {
        var n = 0
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (inBounds(nr, nc) && flagged[nr][nc]) n++
        }
        return n
    }

    /**
     * 点击一个格子：
     * - 未翻开且未插旗：首点时布雷，然后翻开或踩雷；
     * - 已翻开的数字格：满足旗数条件时执行和弦。
     * 返回是否发生了变化。
     */
    fun tap(r: Int, c: Int, random: Random = Random.Default): Boolean {
        if (ended || !inBounds(r, c)) return false
        if (flagged[r][c]) return false
        if (!started) {
            started = true
            plantMines(r, c, random)
        }
        if (revealed[r][c]) {
            val num = adjacentMines(r, c)
            if (num > 0 && adjacentFlags(r, c) == num) {
                return chord(r, c)
            }
            return false
        }
        return openCell(r, c)
    }

    /** 兼容旧调用名：翻开（首次调用同样保证首点安全）。 */
    fun reveal(r: Int, c: Int, random: Random = Random.Default): Boolean = tap(r, c, random)

    private fun chord(r: Int, c: Int): Boolean {
        var changed = false
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (!inBounds(nr, nc) || revealed[nr][nc] || flagged[nr][nc]) continue
            changed = true
            if (mine[nr][nc]) {
                explode(nr, nc)
                return true
            }
            flood(nr, nc)
        }
        if (changed) checkWin()
        return changed
    }

    private fun openCell(r: Int, c: Int): Boolean {
        if (mine[r][c]) {
            explode(r, c)
            return true
        }
        flood(r, c)
        checkWin()
        return true
    }

    private fun explode(r: Int, c: Int) {
        ended = true
        won = false
        explodedR = r
        explodedC = c
        revealed[r][c] = true
        // 展示所有地雷；revealedCount 只统计安全格，不因展示雷而变化
        for (rr in 0 until rows) for (cc in 0 until cols) {
            if (mine[rr][cc]) revealed[rr][cc] = true
        }
    }

    private fun flood(startR: Int, startC: Int) {
        val stack = ArrayDeque<Int>()
        stack.add(startR * cols + startC)
        while (stack.isNotEmpty()) {
            val idx = stack.removeLast()
            val r = idx / cols
            val c = idx % cols
            if (r !in 0 until rows || c !in 0 until cols) continue
            if (revealed[r][c] || flagged[r][c] || mine[r][c]) continue
            revealed[r][c] = true
            revealedCount++
            if (adjacentMines(r, c) == 0) {
                for (dr in -1..1) for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val nr = r + dr; val nc = c + dc
                    if (inBounds(nr, nc) && !revealed[nr][nc] && !flagged[nr][nc] && !mine[nr][nc]) {
                        stack.add(nr * cols + nc)
                    }
                }
            }
        }
    }

    private fun checkWin() {
        if (ended) return
        if (revealedCount == rows * cols - totalMines) {
            ended = true
            won = true
            // 胜利后统一整理插旗：地雷全部标旗，之前标错的旗子清掉，
            // 否则“错旗仍保留 + 剩余旗数已被扣掉”会造成状态不一致。
            for (rr in 0 until rows) for (cc in 0 until cols) {
                flagged[rr][cc] = mine[rr][cc]
            }
            flagsLeft = 0
        }
    }

    /**
     * 首次点击布雷。若除首点 3×3 安全区外仍有足够格子放完所有雷，
     * 就整片安全区都不放雷（首点必为空白并连片展开）；
     * 否则退化为只排除首点自身（仍保证首点安全）。
     */
    private fun plantMines(safeR: Int, safeC: Int, random: Random) {
        val safeZone = HashSet<Int>()
        for (dr in -1..1) for (dc in -1..1) {
            val r = safeR + dr; val c = safeC + dc
            if (inBounds(r, c)) safeZone.add(r * cols + c)
        }
        val total = rows * cols
        val useSafeZone = totalMines <= total - safeZone.size
        val cand = ArrayList<Int>(total)
        for (r in 0 until rows) for (c in 0 until cols) {
            val id = r * cols + c
            if (useSafeZone) {
                if (id !in safeZone) cand.add(id)
            } else if (!(r == safeR && c == safeC)) {
                cand.add(id)
            }
        }
        cand.shuffle(random)
        val count = totalMines.coerceAtMost(cand.size)
        for (i in 0 until count) {
            val id = cand[i]
            mine[id / cols][id % cols] = true
        }
    }

    fun toggleFlag(r: Int, c: Int): Boolean {
        if (ended || !inBounds(r, c) || revealed[r][c]) return false
        if (!flagged[r][c]) {
            if (flagsLeft <= 0) return false
            flagged[r][c] = true
            flagsLeft--
        } else {
            flagged[r][c] = false
            flagsLeft++
        }
        return true
    }

    fun saveState(): String {
        fun grid(a: Array<BooleanArray>): String =
            a.joinToString("/") { row -> row.joinToString("") { if (it) "1" else "0" } }
        return listOf(
            if (started) "1" else "0", if (ended) "1" else "0", if (won) "1" else "0",
            revealedCount.toString(), flagsLeft.toString(), explodedR.toString(), explodedC.toString(),
            grid(mine), grid(revealed), grid(flagged)
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|")
            if (p.size < 10) return false
            val st = p[0] == "1"; val en = p[1] == "1"; val wn = p[2] == "1"
            val rc = p[3].toIntOrNull() ?: return false
            val fl = p[4].toIntOrNull() ?: return false
            val er = p[5].toIntOrNull() ?: return false
            val ec = p[6].toIntOrNull() ?: return false
            if (rc !in 0..rows * cols || fl !in 0..totalMines) return false
            if (er !in -1 until rows || ec !in -1 until cols) return false
            // 胜利必须已结束；未开始的对局不可能结束或胜利
            if (wn && !en) return false
            if (!st && (en || wn)) return false
            fun readGrid(part: String, target: Array<BooleanArray>): Boolean {
                val rr = part.split("/")
                if (rr.size != rows) return false
                for (r in 0 until rows) {
                    if (rr[r].length != cols) return false
                    for (c in 0 until cols) {
                        target[r][c] = when (rr[r][c]) {
                            '1' -> true
                            '0' -> false
                            else -> return false
                        }
                    }
                }
                return true
            }
            // 先完整解析到临时数组，任何一段损坏都不改动当前对局（避免半途污染）
            val newMine = Array(rows) { BooleanArray(cols) }
            val newRevealed = Array(rows) { BooleanArray(cols) }
            val newFlagged = Array(rows) { BooleanArray(cols) }
            if (!readGrid(p[7], newMine) || !readGrid(p[8], newRevealed) || !readGrid(p[9], newFlagged)) return false
            // 校验各计数与棋盘一致，避免损坏存档造成“瞬间胜利/无限旗子/已翻雷”等异常状态
            var mineCount = 0
            var flagCount = 0
            var revealedSafe = 0
            for (r in 0 until rows) for (c in 0 until cols) {
                if (newMine[r][c]) mineCount++
                if (newFlagged[r][c]) flagCount++
                if (newRevealed[r][c] && !newMine[r][c]) revealedSafe++
            }
            if (mineCount != (if (st) totalMines else 0)) return false
            if (fl != totalMines - flagCount) return false
            if (rc != revealedSafe) return false
            for (r in 0 until rows) {
                mine[r] = newMine[r]
                revealed[r] = newRevealed[r]
                flagged[r] = newFlagged[r]
            }
            started = st; ended = en; won = wn
            revealedCount = rc; flagsLeft = fl; explodedR = er; explodedC = ec
            return true
        } catch (_: Exception) {
            return false
        }
    }

    /**
     * 单元测试用：直接载入固定布雷布局（'*' 为雷），并视为已经开始。
     * 不触碰生产流程。
     */
    internal fun loadLayoutForTest(pattern: List<String>) {
        require(pattern.size == rows)
        var m = 0
        for (r in 0 until rows) {
            require(pattern[r].length == cols)
            for (c in 0 until cols) {
                val isMine = pattern[r][c] == '*'
                mine[r][c] = isMine
                if (isMine) m++
            }
        }
        require(m == totalMines) { "测试布局雷数 $m 与 totalMines=$totalMines 不一致" }
        started = true
    }
}