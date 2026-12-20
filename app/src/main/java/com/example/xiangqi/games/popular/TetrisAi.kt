package com.example.xiangqi.games.popular

import kotlin.math.abs
import kotlin.math.min

/**
 * 俄罗斯方块内置 AI：
 * 枚举每个旋转形态与所有合法落点，模拟锁定/消行后用完整版块面评估
 * （消行奖励、落点高度、空洞及深度、行列转换、井、平整度、最大高度、顶出风险），
 * 再对排名靠前的候选做“下一块”前瞻，选择更稳健的落点。
 */
object TetrisAi {
    const val COLS = 10
    const val ROWS = 20

    data class Plan(
        val rotateSteps: Int,
        val targetX: Int,
        val targetY: Int,
        val linesCleared: Int,
        val score: Double,
        val shape: List<Pair<Int, Int>>
    )

    private data class Candidate(
        val rotateSteps: Int,
        val targetX: Int,
        val targetY: Int,
        val linesCleared: Int,
        val baseScore: Double,
        val shape: List<Pair<Int, Int>>,
        val after: Array<IntArray>
    )

    private val NEXT_SHAPES: List<Pair<List<Pair<Int, Int>>, Int>> = listOf(
        listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1) to 1,          // I
        listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1) to 2,          // O
        listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1) to 3,          // T
        listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1) to 4,          // S
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1) to 5,          // Z
        listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1) to 6           // J
    )

    private fun rotateOnce(shape: List<Pair<Int, Int>>, pieceColor: Int): List<Pair<Int, Int>> {
        val box = if (pieceColor == 1) 4 else 3
        return shape.map { (x, y) -> (box - 1 - y) to x }
    }

    /** 与 View.rotate() 的顺时针旋转方向保持一致（保留方块在旋转盒内的原始坐标）。 */
    fun rawRotated(shape: List<Pair<Int, Int>>, pieceColor: Int, turns: Int): List<Pair<Int, Int>> {
        if (pieceColor == 2) return shape
        var s = shape
        repeat(((turns % 4) + 4) % 4) { s = rotateOnce(s, pieceColor) }
        return s
    }

    fun rotatedShape(shape: List<Pair<Int, Int>>, pieceColor: Int, turns: Int): List<Pair<Int, Int>> =
        normalize(rawRotated(shape, pieceColor, turns))

    private fun normalize(shape: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val minX = shape.minOfOrNull { it.first } ?: 0
        val minY = shape.minOfOrNull { it.second } ?: 0
        return shape.map { (x, y) -> (x - minX) to (y - minY) }
    }

    private fun collides(board: Array<IntArray>, nx: Int, ny: Int, shape: List<Pair<Int, Int>>): Boolean {
        for ((x, y) in shape) {
            val bx = nx + x; val by = ny + y
            if (bx !in 0 until COLS || by >= ROWS) return true
            if (by >= 0 && board[by][bx] != 0) return true
        }
        return false
    }

    /** 落子并消行，返回消行数与消行后的棋盘。 */
    private fun settle(board: Array<IntArray>, tx: Int, ty: Int, shape: List<Pair<Int, Int>>): Pair<Int, Array<IntArray>> {
        val nb = Array(ROWS) { board[it].copyOf() }
        for ((x, y) in shape) {
            val bx = tx + x; val by = ty + y
            if (by in 0 until ROWS && bx in 0 until COLS) nb[by][bx] = 1
        }
        var cleared = 0
        val remaining = ArrayList<IntArray>()
        for (r in 0 until ROWS) {
            if ((0 until COLS).all { nb[r][it] != 0 }) cleared++ else remaining.add(nb[r])
        }
        if (cleared > 0) {
            val fresh = Array(ROWS) { IntArray(COLS) }
            val offset = ROWS - remaining.size
            for (i in remaining.indices) fresh[offset + i] = remaining[i]
            return cleared to fresh
        }
        return 0 to nb
    }

    private fun evaluateBoard(board: Array<IntArray>, cleared: Int, landingHeight: Double): Double {
        val heights = IntArray(COLS)
        var holes = 0
        var holeDepth = 0
        for (c in 0 until COLS) {
            var first = -1
            for (r in 0 until ROWS) {
                if (board[r][c] != 0) { first = r; break }
            }
            if (first >= 0) {
                heights[c] = ROWS - first
                var depth = 0
                for (r in first + 1 until ROWS) {
                    if (board[r][c] == 0) {
                        holes++
                        depth++
                        holeDepth += depth
                    } else depth = 0
                }
            }
        }
        val agg = heights.sum()
        val maxH = heights.maxOrNull() ?: 0
        var bump = 0
        for (c in 1 until COLS) bump += abs(heights[c] - heights[c - 1])

        // 行转换：左右边界视为有方块；消除后棋盘顶部整行为空是正常的，统一计入。
        var rowTrans = 0
        for (r in 0 until ROWS) {
            var prev = 1
            for (c in 0 until COLS) {
                val filled = if (board[r][c] != 0) 1 else 0
                if (filled != prev) rowTrans++
                prev = filled
            }
            if (prev != 1) rowTrans++
        }
        // 列转换：上方视为空，底部视为有方块。
        var colTrans = 0
        for (c in 0 until COLS) {
            var prev = 0
            for (r in 0 until ROWS) {
                val filled = if (board[r][c] != 0) 1 else 0
                if (filled != prev) colTrans++
                prev = filled
            }
            if (prev != 1) colTrans++
        }
        // 井：左右两侧都被封住的竖向深槽，越深越难消。
        var wells = 0.0
        for (c in 0 until COLS) {
            var depth = 0
            for (r in 0 until ROWS) {
                val leftFilled = c == 0 || board[r][c - 1] != 0
                val rightFilled = c == COLS - 1 || board[r][c + 1] != 0
                if (board[r][c] == 0 && leftFilled && rightFilled) {
                    depth++
                    wells += depth
                } else depth = 0
            }
        }
        var topRisk = 0
        for (c in 0 until COLS) if (heights[c] >= ROWS - 1) topRisk++
        var buried = 0
        for (c in 0 until COLS) if (heights[c] >= ROWS - 4) buried++

        val lineReward = when (cleared) {
            0 -> 0.0
            1 -> 120.0
            2 -> 330.0
            3 -> 580.0
            4 -> 920.0
            else -> cleared * 120.0
        }
        var score = lineReward + cleared * 30.0
        score -= landingHeight * 4.5
        score -= agg * 0.35
        score -= maxH * 2.0
        score -= bump * 2.2
        score -= holes * 28.0
        score -= holeDepth * 5.0
        score -= rowTrans * 2.8
        score -= colTrans * 2.8
        score -= wells * 3.2
        score -= topRisk * 450.0
        score -= buried * 18.0
        return score
    }

    private fun staticScore(board: Array<IntArray>, tx: Int, ty: Int, cleared: Int, shape: List<Pair<Int, Int>>): Double {
        val maxY = shape.maxOfOrNull { it.second } ?: 0
        val landingHeight = ROWS - ty - (maxY + 1) / 2.0
        return evaluateBoard(board, cleared, landingHeight)
    }

    /** 不做前瞻，快速找出某一块棋在给定棋盘上的最佳静态得分。 */
    private fun bestStaticScore(board: Array<IntArray>, shape: List<Pair<Int, Int>>, pieceColor: Int): Double {
        var best = -1e18
        val seen = HashSet<List<Pair<Int, Int>>>()
        for (r in 0..3) {
            if (pieceColor == 2 && r > 0) break
            val s = rotatedShape(shape, pieceColor, r)
            val key = s.sortedWith(compareBy({ it.first }, { it.second }))
            if (!seen.add(key)) continue
            val w = (s.maxOfOrNull { it.first } ?: 0) + 1
            if (w > COLS) continue
            for (tx in 0..(COLS - w)) {
                if (collides(board, tx, 0, s)) continue
                var ty = 0
                while (!collides(board, tx, ty + 1, s)) ty++
                val (cleared, after) = settle(board, tx, ty, s)
                val sc = staticScore(after, tx, ty, cleared, s)
                if (sc > best) best = sc
            }
        }
        return best
    }

    private fun lookaheadScore(after: Array<IntArray>): Double {
        var sum = 0.0
        var count = 0
        for ((shape, color) in NEXT_SHAPES) {
            val s = bestStaticScore(after, shape, color)
            if (s > -1e17) { sum += s; count++ }
        }
        return if (count > 0) sum / count else 0.0
    }

    fun bestPlacement(board: Array<IntArray>, shape: List<Pair<Int, Int>>, pieceColor: Int, currentPx: Int = 3): Plan? {
        val seen = HashSet<List<Pair<Int, Int>>>()
        val candidates = ArrayList<Candidate>(64)
        for (r in 0..3) {
            if (pieceColor == 2 && r > 0) break
            val s = rotatedShape(shape, pieceColor, r)
            val minRot = min(r, (4 - r) % 4) // 同形态优先少转
            val key = s.sortedWith(compareBy({ it.first }, { it.second }))
            if (!seen.add(key)) continue
            val w = (s.maxOfOrNull { it.first } ?: 0) + 1
            if (w > COLS) continue
            val h = (s.maxOfOrNull { it.second } ?: 0) + 1
            if (h > ROWS) continue
            for (tx in 0..(COLS - w)) {
                if (collides(board, tx, 0, s)) continue
                var ty = 0
                while (!collides(board, tx, ty + 1, s)) ty++
                val (cleared, after) = settle(board, tx, ty, s)
                val base = staticScore(after, tx, ty, cleared, s)
                val distPenalty = abs(tx - currentPx) * 0.02 + minRot * 0.02
                candidates.add(Candidate(r, tx, ty, cleared, base - distPenalty, s, after))
            }
        }
        if (candidates.isEmpty()) return null
        candidates.sortByDescending { it.baseScore }
        val topK = min(6, candidates.size)
        var best: Plan? = null
        var bestScore = -1e18
        for (i in 0 until topK) {
            val c = candidates[i]
            // 对前几名做下一块前瞻，避免为了眼前小利把局面做死。
            val nextAvg = if (c.linesCleared >= 1) {
                // 已消行时仍做前瞻，但降低权重，确保消行优先于花哨摆放
                lookaheadScore(c.after) * 0.12
            } else {
                lookaheadScore(c.after) * 0.24
            }
            val finalScore = c.baseScore + nextAvg
            if (finalScore > bestScore) {
                bestScore = finalScore
                best = Plan(c.rotateSteps, c.targetX, c.targetY, c.linesCleared, finalScore, c.shape)
            }
        }
        return best
    }
}