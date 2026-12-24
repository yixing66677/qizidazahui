package com.example.xiangqi.games.popular

import kotlin.math.abs
import kotlin.math.min

/**
 * 俄罗斯方块内置 AI（位棋盘 + 3 预览 Beam Search + 未知块期望前瞻）。
 *
 * 主要强化点：
 * - 内部把 10×20 棋盘压缩成 20 个 10 位行掩码，落点模拟/消行/评估都用整数位运算；
 * - 修复旋转步数：旋转方向与 View 的顺时针 rotate() 完全一致（3 次顺时针就是 3，不是 1）；
 * - 使用经过大量对局验证的 Dellacherie / El-Tetris 特征：落点高度、行列转换、空洞及深度、井、
 *   平整度、总高度、顶出风险，并给 4 行 Tetris 更高奖励；
 * - 提示与自动操作会读取最多 4 个后续预览块，按真实顺序做 4 步 Beam Search；
 *   暂存为空时，暂存路线用 preview[0] + preview[1..3]，不暂存路线用当前块 + preview[0..2]，
 *   两条路线评估同样 4 块（右侧界面仍只显示 3 个预览）；
 *   叶节点再对 7 种未知下一块逐一求最优落点做期望评估，降低“这一步好看、下一步被堵死”的概率；
 * - 战术规划：T 块从标准出生点时用与 View 一致的顺时针旋转/踢墙 BFS 寻找可执行的 3 角 T-spin 路线，
 *   并把 T-spin、连击（Combo）、连续难消行（B2B）、全清（Perfect Clear）的计分收益纳入落点与 Beam 评估；
 * - 不传预览队列时保留 7 种下一块的通用期望前瞻，兼容原有调用方式。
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
        val shape: List<Pair<Int, Int>>,
        /** true 表示先暂存当前块，再按本计划的旋转/平移/落点执行换出来的块。 */
        val useHold: Boolean = false,
        /** true 表示该落点按 3 角规则构成 T-spin。 */
        val tSpin: Boolean = false,
        /** true 表示落子消行后棋盘全空（Perfect Clear）。 */
        val perfectClear: Boolean = false,
        /**
         * T-spin 专用操作路径（见 TetrisRules.SPIN_STEP_*，正数 N 表示非锁定下落 N 格）。
         * 非空时 View 自动操作会逐条执行该路径，而不是走“顶部旋转+平移+直落”。
         */
        val spinActions: List<Int> = emptyList()
    )

    private class Orientation(
        val turns: Int,
        val rowMasks: IntArray,
        val width: Int,
        val height: Int,
        val shape: List<Pair<Int, Int>>
    )

    private class Candidate(
        val turns: Int,
        val tx: Int,
        val ty: Int,
        val cleared: Int,
        val eval: Double,
        val after: IntArray,
        val shape: List<Pair<Int, Int>>,
        val tSpin: Boolean = false,
        val perfectClear: Boolean = false,
        val spinActions: List<Int> = emptyList(),
        val nextCombo: Int = 0,
        val nextB2b: Boolean = false
    ) {
        fun toPlan(score: Double = eval): Plan =
            Plan(turns, tx, ty, cleared, score, shape, tSpin = tSpin,
                perfectClear = perfectClear, spinActions = spinActions)
    }

    private class PathNode(
        val first: Candidate,
        val board: IntArray,
        val total: Double,
        val lastEval: Double,
        val comboAfter: Int,
        val b2bAfter: Boolean
    ) {
        fun toPlan(score: Double = total): Plan = first.toPlan(score)
    }

    private class SpinNode(
        val px: Int,
        val py: Int,
        val rot: Int,
        val lastRot: Boolean,
        val parent: Int,
        val action: Int
    )

    private data class SearchOutcome(val plan: Plan, val terminalScore: Double)

    private const val FULL_ROW = (1 shl COLS) - 1
    private const val DEATH_PENALTY = 45000.0
    private const val NEG_INF = -1e18
    private const val BRANCH_PER_NODE = 10
    private const val ROOT_LIMIT = 40
    private const val BEAM_1 = 40
    private const val BEAM_2 = 30
    private const val BEAM_3 = 20
    private const val LEAF_FINALISTS = 12
    private const val LEAF_LOOKAHEAD_WEIGHT = 0.7
    private const val EMPTY_QUEUE_TOP_K = 16
    private const val HOLD_GAIN_MARGIN = 18.0

    /** 标准 Guideline 七种方块基础形态（下标 0..6，对应 I/O/T/S/Z/J/L）。 */
    private val SHAPES: List<List<Pair<Int, Int>>> = listOf(
        listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1),          // I
        listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1),          // O
        listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1),          // T
        listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1),          // S
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1),          // Z
        listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1),          // J
        listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1)           // L
    )

    /** 预先算好七种标准方块的所有不重复旋转形态，供 beam / 未知块前瞻复用。 */
    private val STANDARD_ORIENTATIONS: List<List<Orientation>> =
        SHAPES.mapIndexed { type, shape -> buildOrientations(shape, type + 1) }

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

    private fun buildOrientations(shape: List<Pair<Int, Int>>, pieceColor: Int): List<Orientation> {
        val result = ArrayList<Orientation>(4)
        val seen = HashSet<List<Pair<Int, Int>>>()
        for (r in 0..3) {
            if (pieceColor == 2 && r > 0) break
            val normalized = rotatedShape(shape, pieceColor, r)
            val key = normalized.sortedWith(compareBy({ it.first }, { it.second }))
            if (!seen.add(key)) continue
            val w = (normalized.maxOfOrNull { it.first } ?: 0) + 1
            val h = (normalized.maxOfOrNull { it.second } ?: 0) + 1
            val masks = IntArray(h)
            for ((x, y) in normalized) masks[y] = masks[y] or (1 shl x)
            // View 只能顺时针旋转，因此到达第 r 个朝向必须顺时针转 r 次。
            result.add(Orientation(r, masks, w, h, normalized))
        }
        return result
    }

    private fun toRows(board: Array<IntArray>): IntArray {
        val rows = IntArray(ROWS)
        for (r in 0 until ROWS) {
            var mask = 0
            for (c in 0 until COLS) if (board[r][c] != 0) mask = mask or (1 shl c)
            rows[r] = mask
        }
        return rows
    }

    private fun collides(rows: IntArray, tx: Int, ty: Int, o: Orientation): Boolean {
        if (tx < 0 || tx + o.width > COLS || ty < 0 || ty + o.height > ROWS) return true
        for (dy in 0 until o.height) {
            if ((rows[ty + dy] and (o.rowMasks[dy] shl tx)) != 0) return true
        }
        return false
    }

    /** 落子并原地消行，返回消行数；rows 会被修改。 */
    private fun settle(rows: IntArray, tx: Int, ty: Int, o: Orientation): Int {
        for (dy in 0 until o.height) rows[ty + dy] = rows[ty + dy] or (o.rowMasks[dy] shl tx)
        var cleared = 0
        var r = ROWS - 1
        while (r >= 0) {
            if (rows[r] == FULL_ROW) {
                cleared++
                for (k in r downTo 1) rows[k] = rows[k - 1]
                rows[0] = 0
            } else {
                r--
            }
        }
        return cleared
    }

    /**
     * 局面评估（分数越高越好）。
     * 参考 El-Tetris / Dellacherie 权重并按 10 倍缩放，另加入 4 行 Tetris 奖励与顶出危险区惩罚。
     */
    private fun evaluate(rows: IntArray, cleared: Int, landingHeight: Double): Double {
        val heights = IntArray(COLS)
        var holes = 0
        var holeDepth = 0
        var agg = 0
        var maxH = 0
        for (c in 0 until COLS) {
            var top = ROWS
            for (r in 0 until ROWS) {
                if ((rows[r] ushr c) and 1 != 0) { top = r; break }
            }
            val h = ROWS - top
            heights[c] = h
            agg += h
            if (h > maxH) maxH = h
            if (top < ROWS) {
                var covered = false
                var depth = 0
                for (r in top + 1 until ROWS) {
                    if ((rows[r] ushr c) and 1 != 0) {
                        covered = true
                        depth = 0
                    } else if (covered) {
                        holes++
                        depth++
                        holeDepth += depth
                    }
                }
            }
        }
        var bump = 0
        for (c in 1 until COLS) bump += abs(heights[c] - heights[c - 1])

        // 行转换：左右边界视为有方块。
        var rowTrans = 0
        for (r in 0 until ROWS) {
            val mask = rows[r]
            var prev = 1
            for (c in 0 until COLS) {
                val filled = (mask ushr c) and 1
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
                val filled = (rows[r] ushr c) and 1
                if (filled != prev) colTrans++
                prev = filled
            }
            if (prev != 1) colTrans++
        }
        // 井：左右两侧都被封住的竖向空槽，越深越难消。
        var wells = 0.0
        for (c in 0 until COLS) {
            var depth = 0
            for (r in 0 until ROWS) {
                val empty = ((rows[r] ushr c) and 1) == 0
                val leftFilled = c == 0 || ((rows[r] ushr (c - 1)) and 1) != 0
                val rightFilled = c == COLS - 1 || ((rows[r] ushr (c + 1)) and 1) != 0
                if (empty && leftFilled && rightFilled) {
                    depth++
                    wells += depth
                } else {
                    depth = 0
                }
            }
        }

        val lineReward = when (cleared) {
            0 -> 0.0
            1 -> 35.0
            2 -> 140.0
            3 -> 340.0
            4 -> 850.0
            else -> 850.0 + (cleared - 4) * 120.0
        }
        // El-Tetris / Dellacherie 特征（×10）
        var score = lineReward
        score -= landingHeight * 45.0
        score -= rowTrans * 32.0
        score -= colTrans * 93.0
        score -= holes * 79.0
        score -= holeDepth * 12.0
        score -= wells * 34.0
        // 少量辅助特征：平整度、总高度与顶出危险区
        score -= bump * 6.0
        score -= agg * 3.0
        if (maxH > 14) {
            val over = maxH - 14
            score -= over * over * 180.0
        }
        if (maxH >= ROWS) score -= 8000.0
        return score
    }

    private fun staticScore(after: IntArray, tx: Int, ty: Int, cleared: Int, o: Orientation): Double {
        val landingHeight = ROWS - ty - (o.height - 1) / 2.0
        return evaluate(after, cleared, landingHeight)
    }

    /** T-spin / Combo / B2B / 全清在 AI 评估里的额外收益（在原有盘面评估之外叠加）。 */
    private fun eventBonus(
        cleared: Int,
        tSpin: Boolean,
        perfectClear: Boolean,
        comboBefore: Int,
        b2bBefore: Boolean
    ): Double {
        var bonus = 0.0
        if (tSpin) {
            bonus += when (cleared) {
                0 -> 160.0
                1 -> 280.0
                2 -> 400.0
                3 -> 480.0
                else -> 520.0
            }
        }
        val difficult = cleared == 4 || (tSpin && cleared > 0)
        if (difficult && b2bBefore) bonus += 180.0
        if (perfectClear && cleared > 0) bonus += 650.0 + cleared * 130.0
        if (cleared > 0 && comboBefore > 0) bonus += minOf(comboBefore, 8) * 30.0
        return bonus
    }

    private fun collidesRaw(rows: IntArray, px: Int, py: Int, rawShape: List<Pair<Int, Int>>): Boolean {
        for ((x, y) in rawShape) {
            val bx = px + x
            val by = py + y
            if (bx !in 0 until COLS || by >= ROWS) return true
            if (by >= 0 && ((rows[by] ushr bx) and 1) != 0) return true
        }
        return false
    }

    private fun spinKey(px: Int, py: Int, rot: Int, lastRot: Boolean): Int =
        ((((py + 20) * 40 + (px + 10)) * 4 + rot) * 2 + if (lastRot) 1 else 0)

    private fun reconstructSpinSteps(nodes: List<SpinNode>, endIndex: Int): List<Int> {
        val reversed = ArrayList<Int>()
        var cur = endIndex
        while (cur >= 0) {
            val node = nodes[cur]
            if (node.parent < 0) break
            reversed.add(node.action)
            cur = node.parent
        }
        reversed.reverse()
        // BFS 里的原始下落是单格动作 1，这里把连续下落合并成正数 N，交给 View 一次落 N 格。
        val result = ArrayList<Int>(reversed.size)
        var i = 0
        while (i < reversed.size) {
            val a = reversed[i]
            if (a == 1) {
                var n = 0
                while (i < reversed.size && reversed[i] == 1) { n++; i++ }
                result.add(n)
            } else {
                result.add(a)
                i++
            }
        }
        return result
    }

    /**
     * 用与 View 完全一致的顺时针旋转、踢墙表、左右移动和非锁定下落做 BFS，
     * 枚举所有“最后一步是旋转并卡住”的 3 角 T-spin 落点，同时记录可执行动作路径。
     * 仅从标准出生点（第 3 列、第 0 行、初始朝向）出发，因此路径可直接由 View 自动模式逐步执行。
     */
    private fun generateSpinCandidates(
        rows: IntArray,
        movePenalty: Double,
        comboBefore: Int,
        b2bBefore: Boolean
    ): List<Candidate> {
        val rawShapes = Array(4) { r -> rawRotated(SHAPES[2], 3, r) }
        if (collidesRaw(rows, 3, 0, rawShapes[0])) return emptyList()
        val kicks = listOf(0 to 0, -1 to 0, 1 to 0, -2 to 0, 2 to 0, 0 to -1)
        val nodes = ArrayList<SpinNode>()
        val seen = HashMap<Int, Int>()
        nodes.add(SpinNode(3, 0, 0, false, -1, 0))
        seen[spinKey(3, 0, 0, false)] = 0
        val results = ArrayList<Candidate>()
        val seenPlacements = HashSet<String>()
        var qi = 0
        while (qi < nodes.size) {
            val idx = qi
            val node = nodes[qi++]
            val raw = rawShapes[node.rot]
            if (node.lastRot && collidesRaw(rows, node.px, node.py + 1, raw) &&
                TetrisRules.isTSpinOnRows(node.px, node.py, raw, rows)
            ) {
                val minX = raw.minOf { it.first }
                val minY = raw.minOf { it.second }
                val norm = normalize(raw)
                val tx = node.px + minX
                val ty = node.py + minY
                val key = "$tx:$ty:$node.rot"
                if (seenPlacements.add(key)) {
                    val w = (norm.maxOfOrNull { it.first } ?: 0) + 1
                    val h = (norm.maxOfOrNull { it.second } ?: 0) + 1
                    val masks = IntArray(h)
                    for ((x, y) in norm) masks[y] = masks[y] or (1 shl x)
                    val o = Orientation(0, masks, w, h, norm)
                    val after = rows.copyOf()
                    val cleared = settle(after, tx, ty, o)
                    val perfect = cleared > 0 && TetrisRules.isPerfectClearRows(after)
                    val actions = reconstructSpinSteps(nodes, idx)
                    val eval = staticScore(after, tx, ty, cleared, o) +
                        eventBonus(cleared, true, perfect, comboBefore, b2bBefore) -
                        actions.size * movePenalty * 0.05
                    val nextCombo = if (cleared > 0) comboBefore + 1 else 0
                    val nextB2b = if (cleared == 0) b2bBefore else true
                    results.add(
                        Candidate(
                            0, tx, ty, cleared, eval, after, norm,
                            tSpin = true, perfectClear = perfect, spinActions = actions,
                            nextCombo = nextCombo, nextB2b = nextB2b
                        )
                    )
                }
            }

            // 左右平移
            if (!collidesRaw(rows, node.px - 1, node.py, raw)) {
                val k = spinKey(node.px - 1, node.py, node.rot, false)
                if (k !in seen) {
                    seen[k] = nodes.size
                    nodes.add(SpinNode(node.px - 1, node.py, node.rot, false, idx, TetrisRules.SPIN_STEP_LEFT))
                }
            }
            if (!collidesRaw(rows, node.px + 1, node.py, raw)) {
                val k = spinKey(node.px + 1, node.py, node.rot, false)
                if (k !in seen) {
                    seen[k] = nodes.size
                    nodes.add(SpinNode(node.px + 1, node.py, node.rot, false, idx, TetrisRules.SPIN_STEP_RIGHT))
                }
            }
            // 非锁定下落一格
            if (!collidesRaw(rows, node.px, node.py + 1, raw)) {
                val k = spinKey(node.px, node.py + 1, node.rot, false)
                if (k !in seen) {
                    seen[k] = nodes.size
                    nodes.add(SpinNode(node.px, node.py + 1, node.rot, false, idx, 1))
                }
            }
            // 顺时针旋转 + 与 View.rotate() 相同的踢墙顺序
            val nextRot = (node.rot + 1) % 4
            val nextRaw = rawShapes[nextRot]
            for ((kx, ky) in kicks) {
                val npx = node.px + kx
                val npy = node.py + ky
                if (!collidesRaw(rows, npx, npy, nextRaw)) {
                    val k = spinKey(npx, npy, nextRot, true)
                    if (k !in seen) {
                        seen[k] = nodes.size
                        nodes.add(SpinNode(npx, npy, nextRot, true, idx, TetrisRules.SPIN_STEP_ROTATE))
                    }
                    break
                }
            }
        }
        return results
    }

    private fun generateCandidates(
        rows: IntArray,
        orientations: List<Orientation>,
        currentPx: Int,
        movePenalty: Double,
        pieceType: Int = -1,
        comboBefore: Int = 0,
        b2bBefore: Boolean = false,
        includeSpin: Boolean = false
    ): ArrayList<Candidate> {
        val candidates = ArrayList<Candidate>(36)
        for (o in orientations) {
            if (o.width > COLS || o.height > ROWS) continue
            for (tx in 0..(COLS - o.width)) {
                if (collides(rows, tx, 0, o)) continue
                var ty = 0
                while (!collides(rows, tx, ty + 1, o)) ty++
                val after = rows.copyOf()
                val cleared = settle(after, tx, ty, o)
                val perfect = cleared > 0 && TetrisRules.isPerfectClearRows(after)
                val eval = staticScore(after, tx, ty, cleared, o) +
                    eventBonus(cleared, false, perfect, comboBefore, b2bBefore) -
                    (abs(tx - currentPx) * movePenalty + o.turns * 0.35 * movePenalty)
                val nextCombo = if (cleared > 0) comboBefore + 1 else 0
                val nextB2b = when {
                    cleared == 0 -> b2bBefore
                    cleared == 4 -> true
                    else -> false
                }
                candidates.add(
                    Candidate(
                        o.turns, tx, ty, cleared, eval, after, o.shape,
                        perfectClear = perfect, nextCombo = nextCombo, nextB2b = nextB2b
                    )
                )
            }
        }
        if (includeSpin && pieceType == 2) {
            candidates.addAll(generateSpinCandidates(rows, movePenalty, comboBefore, b2bBefore))
        }
        candidates.sortByDescending { it.eval }
        return candidates
    }

    /** 指定标准方块类型在局面上的最佳静态评估；无处可放返回 NEG_INF。 */
    private fun bestStaticScore(rows: IntArray, type: Int): Double {
        val orientations = STANDARD_ORIENTATIONS[type]
        var best = NEG_INF
        for (o in orientations) {
            if (o.width > COLS || o.height > ROWS) continue
            for (tx in 0..(COLS - o.width)) {
                if (collides(rows, tx, 0, o)) continue
                var ty = 0
                while (!collides(rows, tx, ty + 1, o)) ty++
                val after = rows.copyOf()
                val cleared = settle(after, tx, ty, o)
                val sc = staticScore(after, tx, ty, cleared, o)
                if (sc > best) best = sc
            }
        }
        return best
    }

    /** 下一块七种方块的平均 + 最差情况前瞻；任意一种下一块无处可放都视为严重死亡风险。 */
    private fun lookaheadScore(rows: IntArray): Double {
        var sum = 0.0
        var alive = 0
        var dead = 0
        var worst = 1e18
        for (type in 0..6) {
            val s = bestStaticScore(rows, type)
            if (s <= NEG_INF / 2) {
                dead++
            } else {
                sum += s
                alive++
                if (s < worst) worst = s
            }
        }
        if (dead > 0) {
            val aliveAvg = if (alive > 0) sum / alive else 0.0
            return -DEATH_PENALTY * dead + aliveAvg * 0.15
        }
        return (sum / 7.0) * 0.55 + worst * 0.45
    }

    /**
     * 对指定当前块形态和预览队列做 Beam 搜索。
     * 返回首选方案，以及用于比较不同决策（是否 Hold）的终局评估值。
     */
    private fun searchPlacement(
        rows: IntArray,
        shape: List<Pair<Int, Int>>,
        pieceColor: Int,
        currentPx: Int,
        upcoming: List<Int>,
        comboBefore: Int = 0,
        b2bBefore: Boolean = false,
        currentPy: Int = 0
    ): SearchOutcome? {
        val orientations = buildOrientations(shape, pieceColor)
        val pieceType = pieceColor - 1
        // T-spin 路径从标准出生点出发最稳妥；玩家若已手动旋转/平移/下落当前 T 块，则本次先走普通落点搜索。
        val allowSpin = pieceType == 2 && currentPx == 3 && currentPy == 0 && shape == SHAPES[2]
        val candidates = generateCandidates(
            rows, orientations, currentPx, 0.02,
            pieceType, comboBefore, b2bBefore, includeSpin = allowSpin
        )
        if (candidates.isEmpty()) return null

        val queue = upcoming.filter { it in 0..6 }.take(3)
        if (queue.isEmpty()) {
            val topK = min(EMPTY_QUEUE_TOP_K, candidates.size)
            var best = candidates[0]
            var bestScore = NEG_INF
            var bestTerminal = NEG_INF
            for (i in 0 until topK) {
                val c = candidates[i]
                val weight = if (c.cleared >= 1 || c.tSpin) 0.28 else 0.52
                val look = lookaheadScore(c.after)
                val finalScore = c.eval + look * weight
                if (finalScore > bestScore) {
                    bestScore = finalScore
                    best = c
                    bestTerminal = c.eval + look * 0.52
                }
            }
            return SearchOutcome(best.toPlan(bestScore).copy(useHold = false), bestTerminal)
        }

        // 第一层保留较宽的合法落点，后续按预览顺序做 Beam Search。
        var beam: List<PathNode> = candidates.take(ROOT_LIMIT).map {
            PathNode(it, it.after, it.eval, it.eval, it.nextCombo, it.nextB2b)
        }
        var bestDead: PathNode? = null
        for ((level, type) in queue.withIndex()) {
            val nextLevel = ArrayList<PathNode>(beam.size * BRANCH_PER_NODE)
            val orientations2 = STANDARD_ORIENTATIONS[type]
            for (node in beam) {
                val moves = generateCandidates(
                    node.board, orientations2, 0, 0.0,
                    type, node.comboAfter, node.b2bAfter, includeSpin = false
                )
                if (moves.isEmpty()) {
                    val dead = PathNode(
                        node.first, node.board, node.total - DEATH_PENALTY, node.lastEval,
                        node.comboAfter, node.b2bAfter
                    )
                    if (bestDead == null || dead.total > bestDead!!.total) bestDead = dead
                    continue
                }
                val take = min(BRANCH_PER_NODE, moves.size)
                for (i in 0 until take) {
                    val m = moves[i]
                    nextLevel.add(
                        PathNode(
                            node.first, m.after, node.total + m.eval, m.eval,
                            m.nextCombo, m.nextB2b
                        )
                    )
                }
            }
            if (nextLevel.isEmpty()) {
                val fallback = bestDead ?: beam[0]
                return SearchOutcome(fallback.toPlan(bestDead?.total ?: fallback.total).copy(useHold = false), NEG_INF)
            }
            nextLevel.sortByDescending { it.total }
            val keep = when (level) {
                0 -> BEAM_1
                1 -> BEAM_2
                else -> BEAM_3
            }.coerceAtMost(nextLevel.size)
            beam = nextLevel.subList(0, keep)
        }

        // 叶节点前几名再叠加未知下一块（7 种）的期望评估，选出最稳健方案。
        val finalists = beam.sortedByDescending { it.total }.take(LEAF_FINALISTS)
        var bestNode = finalists[0]
        var bestScore = NEG_INF
        var bestTerminal = NEG_INF
        for (node in finalists) {
            val look = lookaheadScore(node.board)
            val finalScore = node.total + look * LEAF_LOOKAHEAD_WEIGHT
            if (finalScore > bestScore) {
                bestScore = finalScore
                bestNode = node
                bestTerminal = node.lastEval + look * LEAF_LOOKAHEAD_WEIGHT
            }
        }
        return SearchOutcome(bestNode.toPlan(bestScore).copy(useHold = false), bestTerminal)
    }

    /**
     * 为当前方块选择最佳落点。
     * [upcomingTypes] 为右侧预览的后续方块类型（0..6，按先后顺序），最多使用 4 个：
     * 普通路线用前 3 个预览；暂存为空时，先暂存再落 preview[0]，后续用 preview[1..3]，
     * 从而让“暂存/不暂存”两条路线都评估 4 块，避免视野长度不同造成误判。
     * [holdType] 为暂存区方块类型（-1 表示暂存为空），[canHold] 表示本块是否还能暂存。
     * [comboBefore]/[backToBackBefore] 为当前连击数与 B2B 状态，用于规划连击/B2B 路线；
     * [currentPy] 为当前方块在棋盘上的纵坐标，只有仍处于标准出生点（第 3 列、第 0 行、初始朝向）的 T 块
     * 才会额外搜索旋转踢墙的 T-spin 落点，避免方块已下落后路线与动作格数对不上。
     * 当 Hold 后的终局评估明显更优时，返回 [Plan.useHold] = true 的方案。
     */
    fun bestPlacement(
        board: Array<IntArray>,
        shape: List<Pair<Int, Int>>,
        pieceColor: Int,
        currentPx: Int = 3,
        upcomingTypes: List<Int> = emptyList(),
        holdType: Int = -1,
        canHold: Boolean = true,
        comboBefore: Int = 0,
        backToBackBefore: Boolean = false,
        currentPy: Int = 0
    ): Plan? {
        val rows = toRows(board)
        val queue = upcomingTypes.filter { it in 0..6 }.take(4)
        var bestOutcome = searchPlacement(
            rows, shape, pieceColor, currentPx, queue.take(3), comboBefore, backToBackBefore, currentPy
        )
        var bestUseHold = false

        if (canHold && queue.isNotEmpty()) {
            val holdPieceType: Int
            val holdShape: List<Pair<Int, Int>>
            val holdUpcoming: List<Int>
            var comparisonBase = bestOutcome
            if (holdType in 0..6) {
                holdPieceType = holdType
                holdShape = SHAPES[holdPieceType]
                // 换出暂存块后，右侧预览队列不变，后续依次是 queue[0]、queue[1]、queue[2]。
                holdUpcoming = queue.take(3)
            } else {
                // 暂存区为空：先把当前块存起来，立刻把 preview[0] 拿出来落子；
                // 后面的预览是 queue[1]、queue[2]、queue[3]（界面传 4 个预览时同理评估 4 块）。
                holdPieceType = queue[0]
                holdShape = SHAPES[holdPieceType]
                holdUpcoming = queue.drop(1).take(3)
                if (queue.size <= 3) {
                    // 兼容只传 3 个预览的旧调用：不暂存路线也用相同块数重新评估，避免视野更长而占便宜。
                    comparisonBase = searchPlacement(
                        rows, shape, pieceColor, currentPx, queue.take(queue.size - 1),
                        comboBefore, backToBackBefore, currentPy
                    )
                }
            }
            val holdOutcome = searchPlacement(
                rows, holdShape, holdPieceType + 1, 3, holdUpcoming,
                comboBefore, backToBackBefore, 0
            )
            if (holdOutcome != null &&
                (comparisonBase == null || holdOutcome.terminalScore > comparisonBase.terminalScore + HOLD_GAIN_MARGIN)
            ) {
                bestOutcome = holdOutcome
                bestUseHold = true
            }
        }

        val chosen = bestOutcome ?: return null
        return if (bestUseHold) chosen.plan.copy(useHold = true) else chosen.plan
    }
}