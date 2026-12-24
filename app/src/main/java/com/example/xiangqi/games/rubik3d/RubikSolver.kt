package com.example.xiangqi.games.rubik3d

import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 3D 魔方的真正状态求解器：只读取当前几何/贴纸状态计算还原步骤，不依赖操作历史倒放。
 *
 * 目前已覆盖：
 *  - 2×2、3×3 以及 3×3 异形（Fisher/Axis/风车）的层先求解器（底层十字查表 + 角块/中层公式 + 顶层宏搜索）
 *  - 单轴长方体（2×2×3、3×3×5）：逐层独立求 90° 旋转次数
 * 其他高复杂度魔方（4 阶以上、镜面/Ghost、Pyraminx、Skewb、Megaminx、Square-1）
 * 暂时返回 null，由渲染层保留原有动画逻辑。
 */
internal object RubikSolver {

    private val FACE_DIRS: Map<Char, V3> = linkedMapOf(
        'U' to V3(0f, 1f, 0f),
        'D' to V3(0f, -1f, 0f),
        'R' to V3(1f, 0f, 0f),
        'L' to V3(-1f, 0f, 0f),
        'F' to V3(0f, 0f, 1f),
        'B' to V3(0f, 0f, -1f)
    )

    internal data class Move(val face: Char, val turns: Int) {
        fun token(): String = when (turns) {
            1 -> face.toString()
            -1 -> "$face'"
            2 -> "${face}2"
            else -> face.toString()
        }
    }

    internal class Piece(var x: Int, var y: Int, var z: Int, val cols: MutableMap<Char, Char>) {
        fun copy(): Piece = Piece(x, y, z, HashMap(cols))
    }

    internal class State(val pieces: MutableList<Piece>) {
        fun copy(): State = State(pieces.map { it.copy() }.toMutableList())

        fun apply(m: Move) {
            applyMove(m.face, m.turns)
        }

        fun apply(seq: List<Move>) {
            for (m in seq) applyMove(m.face, m.turns)
        }

        private fun applyMove(face: Char, turns: Int) {
            val axis = when (face) {
                'R', 'L' -> 0
                'U', 'D' -> 1
                else -> 2
            }
            val positive = face == 'R' || face == 'U' || face == 'F'
            val target = if (positive) 1 else -1
            val deg = (if (positive) -90 else 90) * turns
            applySliceLayer(axis, target, deg)
        }

        fun applySlice(axis: Int, deg: Int) {
            applySliceLayer(axis, 0, deg)
        }

        private fun applySliceLayer(axis: Int, target: Int, deg: Int) {
            for (p in pieces) {
                val coord = when (axis) { 0 -> p.x; 1 -> p.y; else -> p.z }
                if (coord != target) continue
                val rp = rotateIntVec(V3(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()), axis, deg)
                p.x = rp.x.roundToInt(); p.y = rp.y.roundToInt(); p.z = rp.z.roundToInt()
                val nm = HashMap<Char, Char>(p.cols.size * 2)
                for ((f, c) in p.cols) {
                    val d = FACE_DIRS[f]!!
                    val rd = rotateIntVec(d, axis, deg)
                    nm[vecToFace(rd)] = c
                }
                p.cols.clear()
                p.cols.putAll(nm)
            }
        }

        fun isSolved(): Boolean {
            for (p in pieces) for ((f, c) in p.cols) if (f != c) return false
            return true
        }

        fun isCornersSolved(): Boolean {
            for (p in pieces) {
                if (p.cols.size != 3) continue
                for ((f, c) in p.cols) if (f != c) return false
            }
            return true
        }
    }

    // ------------------------------------------------------------ rotation helpers

    private fun rotateIntVec(v: V3, axis: Int, deg: Int): V3 {
        var d = deg % 360
        if (d < 0) d += 360
        val x = v.x.roundToInt(); val y = v.y.roundToInt(); val z = v.z.roundToInt()
        return when (axis) {
            0 -> {
                // (x, y*c - z*s, y*s + z*c)
                val c = when (d) { 0 -> 1; 90 -> 0; 180 -> -1; else -> 0 }
                val s = when (d) { 90 -> 1; 270 -> -1; else -> 0 }
                V3(x.toFloat(), (y * c - z * s).toFloat(), (y * s + z * c).toFloat())
            }
            1 -> {
                val c = when (d) { 0 -> 1; 90 -> 0; 180 -> -1; else -> 0 }
                val s = when (d) { 90 -> 1; 270 -> -1; else -> 0 }
                V3((x * c + z * s).toFloat(), y.toFloat(), (-x * s + z * c).toFloat())
            }
            else -> {
                val c = when (d) { 0 -> 1; 90 -> 0; 180 -> -1; else -> 0 }
                val s = when (d) { 90 -> 1; 270 -> -1; else -> 0 }
                V3((x * c - y * s).toFloat(), (x * s + y * c).toFloat(), z.toFloat())
            }
        }
    }

    private fun vecToFace(v: V3): Char {
        var best = 'U'
        var bd = -Float.MAX_VALUE
        for ((f, d) in FACE_DIRS) {
            val dot = v dot d
            if (dot > bd) { bd = dot; best = f }
        }
        return best
    }

    private fun faceVec(f: Char): V3 = FACE_DIRS[f]!!

    private fun posKey(x: Int, y: Int, z: Int): Int = (x + 1) * 9 + (y + 1) * 3 + (z + 1)

    private fun posAtIndex(i: Int): IntArray {
        val z = i % 3 - 1
        val y = (i / 3) % 3 - 1
        val x = i / 9 - 1
        return intArrayOf(x, y, z)
    }

    private fun findPos(st: State, x: Int, y: Int, z: Int): Piece? =
        st.pieces.firstOrNull { it.x == x && it.y == y && it.z == z }

    private fun findPiece(st: State, colors: Set<Char>): Piece? =
        st.pieces.firstOrNull { it.cols.size == colors.size && it.cols.values.toSet() == colors }

    private fun findPiece3(st: State, a: Char, b: Char, c: Char): Piece? =
        findPiece(st, setOf(a, b, c))

    // ------------------------------------------------------------ public entry

    /**
     * 根据当前魔方状态计算还原步骤。返回 null 表示该魔方暂未接入真求解器。
     */
    fun solve(puzzle: Puzzle3D): List<MoveSpec>? {
        if (puzzle !is CubeLikePuzzle) return IrregularSolver.solve(puzzle)
        if (puzzle.allowedAxes.isEmpty()) return null
        if (puzzle.allowedAxes.size == 1) {
            return solveSingleAxis(puzzle)
        }
        val is3 = puzzle.nx == 3 && puzzle.ny == 3 && puzzle.nz == 3
        val is2 = puzzle.nx == 2 && puzzle.ny == 2 && puzzle.nz == 2
        if (is3) {
            val homeFace = puzzle.shape == CubeShape.MIRROR || puzzle.shape == CubeShape.GHOST
            if (homeFace) return solve3x3HomeFace(puzzle)
            val st = buildColoredState(puzzle, is2 = false, useHomeFace = false) ?: return null
            val moves = solve3x3State(st) ?: return null
            return toMoveSpecsColored(moves, puzzle, 3)
        }
        if (is2) {
            val homeFace = puzzle.shape == CubeShape.MIRROR || puzzle.shape == CubeShape.GHOST
            val st = buildColoredState(puzzle, is2 = true, useHomeFace = homeFace) ?: return null
            val moves = solve2x2State(st) ?: return null
            return toMoveSpecsColored(moves, puzzle, 2)
        }
        // 4×4～32×32 普通正方体：按当前状态用降阶法真实求解（角/中棱 → 翼块 → 中心块）。
        if (puzzle.nx == puzzle.ny && puzzle.ny == puzzle.nz && puzzle.nx >= 4 &&
            puzzle.shape == CubeShape.NORMAL && puzzle.allowedAxes.size == 3) {
            return BigCubeSolver.solve(puzzle)
        }
        if (IrregularSolver.supports(puzzle.key)) return IrregularSolver.solve(puzzle)
        return null
    }

    // ------------------------------------------------------------ snapshot from geometry

    private fun buildColoredState(
        puzzle: CubeLikePuzzle,
        is2: Boolean,
        useHomeFace: Boolean = false
    ): State? {
        val colorToFace = HashMap<Int, Char>()
        if (!useHomeFace) {
            if (is2) {
                // 2×2 没有中心块，按初始配色方案映射颜色到目标面。
                colorToFace[CubeColors.RED] = 'R'
                colorToFace[CubeColors.ORANGE] = 'L'
                colorToFace[CubeColors.WHITE] = 'U'
                colorToFace[CubeColors.YELLOW] = 'D'
                colorToFace[CubeColors.GREEN] = 'F'
                colorToFace[CubeColors.BLUE] = 'B'
            } else {
                for ((f, dir) in FACE_DIRS) {
                    var col: Int? = null
                    for (p in puzzle.pieces) {
                        val c = p.center
                        if ((c - dir).length() < 0.35f) {
                            val s = p.stickers.firstOrNull { (it.logicalNormal dot dir) > 0.8f }
                            if (s != null) col = s.color
                        }
                    }
                    if (col == null) return null
                    colorToFace[col] = f
                }
                if (colorToFace.size < 6) return null
            }
        }

        val out = ArrayList<Piece>()
        for (p in puzzle.pieces) {
            if (p.stickers.size < 2) continue
            val sx = if (is2) (if (p.center.x >= 0f) 1 else -1) else p.center.x.roundToInt()
            val sy = if (is2) (if (p.center.y >= 0f) 1 else -1) else p.center.y.roundToInt()
            val sz = if (is2) (if (p.center.z >= 0f) 1 else -1) else p.center.z.roundToInt()
            val cols = HashMap<Char, Char>()
            for (s in p.stickers) {
                val pf = vecToFace(s.logicalNormal)
                val sym = if (useHomeFace) {
                    vecToFace(s.initLogicalNormal)
                } else {
                    colorToFace[s.color] ?: return null
                }
                cols[pf] = sym
            }
            if (cols.size != p.stickers.size) return null
            out.add(Piece(sx, sy, sz, cols))
        }
        if (out.size != (if (is2) 8 else 20)) return null
        // 位置不能重复
        if (out.map { posKey(it.x, it.y, it.z) }.toSet().size != out.size) return null
        return State(out)
    }

    private data class CenterSliceMove(val axis: Int, val deg: Int)

    private val CENTER_SLOTS = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)

    private fun centerSlotIndex(v: V3): Int {
        var best = -1
        var bd = 0.5f
        for (i in CENTER_SLOTS.indices) {
            val d = v dot CENTER_SLOTS[i]
            if (d > bd) { bd = d; best = i }
        }
        return best
    }

    private fun sliceCenterPerm(axis: Int, deg: Int): IntArray {
        val rad = Math.toRadians(deg.toDouble()).toFloat()
        val cosA = kotlin.math.cos(rad)
        val sinA = kotlin.math.sin(rad)
        val axisVec = V3.axis(axis)
        return IntArray(6) { i -> centerSlotIndex(rotateVec(CENTER_SLOTS[i], axisVec, cosA, sinA)) }
    }

    private fun encodeCenterState(s: IntArray): Int {
        var code = 0
        for (i in 0 until 6) code = code * 6 + s[i]
        return code
    }

    private fun decodeCenterState(code: Int): IntArray {
        val s = IntArray(6)
        var t = code
        for (i in 5 downTo 0) {
            s[i] = t % 6
            t /= 6
        }
        return s
    }

    /** 镜面/Ghost 的 3×3 模型把中层切转（layer=0，类似 M/E/S）也作为合法操作：它会同时移动面心和 4 个中层棱块。
     *  先用纯中层切转把面心转回原位（这会顺带修正中层棱块，使角块/棱块回到标准三阶可解状态），再用普通外层三阶求解。 */
    private fun solve3x3HomeFace(puzzle: CubeLikePuzzle): List<MoveSpec>? {
        val st = buildColoredState(puzzle, is2 = false, useHomeFace = true) ?: return null
        val centerFix = mirrorCenterFixMoves(puzzle) ?: return null
        val sliceSpecs = ArrayList<MoveSpec>(centerFix.size)
        for (cm in centerFix) {
            st.applySlice(cm.axis, cm.deg)
            sliceSpecs.add(MoveSpec(V3.axis(cm.axis), cm.deg.toFloat(), SelectMode.LAYER, 0f))
        }
        val moves = solve3x3State(st) ?: return null
        val outer = toMoveSpecsColored(moves, puzzle, 3)
        return sliceSpecs + outer
    }

    private fun mirrorCenterFixMoves(puzzle: CubeLikePuzzle): List<CenterSliceMove>? {
        val state = IntArray(6) { -1 }
        for (p in puzzle.pieces) {
            if (p.stickers.size != 1) continue
            if (abs(p.initCenter.length() - 1f) > 0.2f) continue
            val home = centerSlotIndex(p.initCenter)
            val cur = centerSlotIndex(p.center)
            if (home < 0 || cur < 0) continue
            state[home] = cur
        }
        if (state.any { it < 0 }) return null
        val identity = IntArray(6) { it }
        val startKey = encodeCenterState(state)
        val targetKey = encodeCenterState(identity)
        if (startKey == targetKey) return emptyList()

        val moveTypes = listOf(
            CenterSliceMove(0, 90), CenterSliceMove(0, -90),
            CenterSliceMove(1, 90), CenterSliceMove(1, -90),
            CenterSliceMove(2, 90), CenterSliceMove(2, -90)
        )
        val perms = moveTypes.map { sliceCenterPerm(it.axis, it.deg) }
        val queue = ArrayDeque<Int>()
        val parent = HashMap<Int, Pair<Int, Int>>()
        queue.add(startKey)
        parent[startKey] = -1 to -1
        while (queue.isNotEmpty()) {
            val key = queue.removeFirst()
            if (key == targetKey) break
            val s = decodeCenterState(key)
            for (mi in moveTypes.indices) {
                val g = perms[mi]
                val ns = IntArray(6) { h -> g[s[h]] }
                val nk = encodeCenterState(ns)
                if (!parent.containsKey(nk)) {
                    parent[nk] = key to mi
                    queue.add(nk)
                }
            }
        }
        if (!parent.containsKey(targetKey)) return null
        val rev = ArrayList<CenterSliceMove>()
        var cur = targetKey
        while (cur != startKey) {
            val (prev, mi) = parent[cur] ?: return null
            rev.add(moveTypes[mi])
            cur = prev
        }
        rev.reverse()
        return rev
    }

    private fun toMoveSpecsColored(moves: List<Move>, puzzle: CubeLikePuzzle, order: Int): List<MoveSpec> {
        val maxCoord = if (order == 2) 0.5f else 1f
        return moves.map { m ->
            val axisIdx = when (m.face) { 'R', 'L' -> 0; 'U', 'D' -> 1; else -> 2 }
            val positive = m.face == 'R' || m.face == 'U' || m.face == 'F'
            val layer = if (positive) maxCoord else -maxCoord
            val angle = (if (positive) -90f else 90f) * m.turns
            MoveSpec(V3.axis(axisIdx), normalizeAngle(angle), SelectMode.LAYER, layer)
        }
    }

    // ------------------------------------------------------------ single-axis cuboids

    private fun solveSingleAxis(puzzle: CubeLikePuzzle): List<MoveSpec>? {
        val axisIdx = puzzle.allowedAxes[0]
        val axisVec = V3.axis(axisIdx)
        // 按沿轴坐标分层
        val layerValues = ArrayList<Float>()
        for (p in puzzle.pieces) {
            val d = p.center dot axisVec
            if (layerValues.none { abs(it - d) < 0.05f }) layerValues.add(d)
        }
        layerValues.sort()
        val nLayers = layerValues.size
        if (nLayers == 0 || nLayers > 8) return null
        val layerOfPiece = IntArray(puzzle.pieces.size)
        for ((pi, p) in puzzle.pieces.withIndex()) {
            val d = p.center dot axisVec
            var best = 0
            var bd = Float.MAX_VALUE
            for ((li, lv) in layerValues.withIndex()) {
                val diff = abs(lv - d)
                if (diff < bd) { bd = diff; best = li }
            }
            layerOfPiece[pi] = best
        }
        val total = Math.pow(4.0, nLayers.toDouble()).toLong()
        val digits = IntArray(nLayers)
        for (combo in 0 until total) {
            var t = combo
            for (li in 0 until nLayers) {
                digits[li] = (t % 4).toInt()
                t /= 4
            }
            val faceColor = HashMap<Char, Int>()
            var ok = true
            for ((pi, p) in puzzle.pieces.withIndex()) {
                val k = digits[layerOfPiece[pi]]
                if (k == 0) {
                    for (s in p.stickers) {
                        val f = vecToFace(s.logicalNormal)
                        val old = faceColor[f]
                        if (old == null) faceColor[f] = s.color
                        else if (old != s.color) { ok = false; break }
                    }
                } else {
                    val deg = 90 * k
                    for (s in p.stickers) {
                        val rv = rotateFloatVec(s.logicalNormal, axisIdx, deg)
                        val f = vecToFace(rv)
                        val old = faceColor[f]
                        if (old == null) faceColor[f] = s.color
                        else if (old != s.color) { ok = false; break }
                    }
                }
                if (!ok) break
            }
            if (!ok || faceColor.size < 6) continue
            val out = ArrayList<MoveSpec>()
            for (li in 0 until nLayers) {
                val k = digits[li]
                if (k == 0) continue
                val angle = when (k) { 1 -> 90f; 2 -> 180f; else -> -90f }
                out.add(MoveSpec(axisVec, angle, SelectMode.LAYER, layerValues[li]))
            }
            return out
        }
        return null
    }

    private fun rotateFloatVec(v: V3, axis: Int, deg: Int): V3 {
        var d = deg % 360
        if (d < 0) d += 360
        val c = when (d) { 0 -> 1f; 90 -> 0f; 180 -> -1f; else -> 0f }
        val s = when (d) { 90 -> 1f; 270 -> -1f; else -> 0f }
        return when (axis) {
            0 -> V3(v.x, v.y * c - v.z * s, v.y * s + v.z * c)
            1 -> V3(v.x * c + v.z * s, v.y, -v.x * s + v.z * c)
            else -> V3(v.x * c - v.y * s, v.x * s + v.y * c, v.z)
        }
    }

    // ------------------------------------------------------------ 3×3 solver: cross BFS table

    private val EDGE_POS: List<IntArray> = buildList {
        for (x in -1..1) for (y in -1..1) for (z in -1..1) {
            if (abs(x) + abs(y) + abs(z) == 2) add(intArrayOf(x, y, z))
        }
    }
    private val EDGE_INDEX: Map<Int, Int> = EDGE_POS.withIndex().associate { (i, p) -> posKey(p[0], p[1], p[2]) to i }

    private val EDGE_FACES: List<Array<Char>> = EDGE_POS.map { p ->
        val list = ArrayList<Char>()
        if (p[0] == 1) list.add('R') else if (p[0] == -1) list.add('L')
        if (p[1] == 1) list.add('U') else if (p[1] == -1) list.add('D')
        if (p[2] == 1) list.add('F') else if (p[2] == -1) list.add('B')
        list.toTypedArray()
    }

    private val ALL_MOVES: List<Move> = buildList {
        for (f in "UDRLFB") for (t in intArrayOf(1, 2, 3)) add(Move(f, t))
    }

    private fun invMoveIndex(i: Int): Int {
        val m = ALL_MOVES[i]
        val invTurns = if (m.turns == 2) 2 else 4 - m.turns
        // 同一面三个 turn 连续排列
        val base = i - (m.turns - 1)
        val invPos = when (invTurns) { 1 -> 0; 2 -> 1; else -> 2 }
        return base + invPos
    }

    private val TRANS24: Array<IntArray> by lazy { buildTrans24() }
    private val CROSS_GOAL: IntArray = intArrayOf(17, 10, 1, 8)
    private val CROSS_GOAL_CODE: Int = encode4(CROSS_GOAL)

    private fun buildTrans24(): Array<IntArray> {
        val out = Array(18) { IntArray(24) }
        for ((mi, m) in ALL_MOVES.withIndex()) {
            val axis = when (m.face) { 'R', 'L' -> 0; 'U', 'D' -> 1; else -> 2 }
            val positive = m.face == 'R' || m.face == 'U' || m.face == 'F'
            val target = if (positive) 1 else -1
            val deg = (if (positive) -90 else 90) * m.turns
            for (pi in EDGE_POS.indices) {
                val p = EDGE_POS[pi]
                for (which in 0..1) {
                    val oldFace = EDGE_FACES[pi][which]
                    val coord = p[axis]
                    val sx: Int; val sy: Int; val sz: Int
                    val newFace: Char
                    if (coord == target) {
                        val rp = rotateIntVec(V3(p[0].toFloat(), p[1].toFloat(), p[2].toFloat()), axis, deg)
                        sx = rp.x.roundToInt(); sy = rp.y.roundToInt(); sz = rp.z.roundToInt()
                        val rf = rotateIntVec(FACE_DIRS[oldFace]!!, axis, deg)
                        newFace = vecToFace(rf)
                    } else {
                        sx = p[0]; sy = p[1]; sz = p[2]; newFace = oldFace
                    }
                    val npi = EDGE_INDEX[posKey(sx, sy, sz)]!!
                    val nw = if (EDGE_FACES[npi][0] == newFace) 0 else 1
                    out[mi][pi * 2 + which] = npi * 2 + nw
                }
            }
        }
        return out
    }

    private val crossBest: ByteArray by lazy { buildCrossTable() }

    private fun encode4(ids: IntArray): Int =
        ((ids[3] * 24 + ids[2]) * 24 + ids[1]) * 24 + ids[0]

    private fun decode4(code: Int): IntArray {
        val ids = IntArray(4)
        var c = code
        for (i in 0..3) { ids[i] = c % 24; c /= 24 }
        return ids
    }

    private fun buildCrossTable(): ByteArray {
        val n = 24 * 24 * 24 * 24
        val best = ByteArray(n)
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        var visited = 0
        queue[tail++] = CROSS_GOAL_CODE
        best[CROSS_GOAL_CODE] = 0
        val trans = TRANS24
        while (head < tail) {
            val code = queue[head++]
            val ids = decode4(code)
            for (mi in 0 until 18) {
                val tr = trans[mi]
                val n0 = tr[ids[0]]; val n1 = tr[ids[1]]; val n2 = tr[ids[2]]; val n3 = tr[ids[3]]
                val nc = ((n3 * 24 + n2) * 24 + n1) * 24 + n0
                if (best[nc].toInt() == 0 && nc != CROSS_GOAL_CODE) {
                    best[nc] = (invMoveIndex(mi) + 1).toByte()
                    queue[tail++] = nc
                    visited++
                }
            }
        }
        return best
    }

    private fun crossStateIds(st: State): IntArray {
        val out = IntArray(4)
        val others = charArrayOf('R', 'F', 'L', 'B')
        for (i in 0..3) {
            val p = findPiece(st, setOf('D', others[i])) ?: return IntArray(0)
            val pi = EDGE_INDEX[posKey(p.x, p.y, p.z)] ?: return IntArray(0)
            var dFace = '?'
            for ((f, c) in p.cols) if (c == 'D') dFace = f
            val which = if (EDGE_FACES[pi][0] == dFace) 0 else 1
            out[i] = pi * 2 + which
        }
        return out
    }

    private fun solveCross(st: State): List<Move> {
        val moves = ArrayList<Move>()
        val best = crossBest
        for (step in 0 until 32) {
            val ids = crossStateIds(st)
            if (ids.isEmpty()) break
            val code = encode4(ids)
            if (code == CROSS_GOAL_CODE) break
            val mvCode = best[code].toInt()
            if (mvCode <= 0) break
            val m = ALL_MOVES[mvCode - 1]
            val actual = Move(m.face, if (m.turns == 3) -1 else m.turns)
            st.apply(actual)
            moves.add(actual)
        }
        return moves
    }

    // ------------------------------------------------------------ 3×3 solver: corners

    private data class CornerSlot(
        val name: String,
        val target: IntArray,
        val above: IntArray,
        val colors: Set<Char>,
        val trig: String
    )

    private val CORNER_SLOTS: List<CornerSlot> = listOf(
        CornerSlot("DFR", intArrayOf(1, -1, 1), intArrayOf(1, 1, 1), setOf('D', 'F', 'R'), "R U R' U'"),
        CornerSlot("DLF", intArrayOf(-1, -1, 1), intArrayOf(-1, 1, 1), setOf('D', 'F', 'L'), "L' U' L U"),
        CornerSlot("DBL", intArrayOf(-1, -1, -1), intArrayOf(-1, 1, -1), setOf('D', 'B', 'L'), "L U L' U'"),
        CornerSlot("DRB", intArrayOf(1, -1, -1), intArrayOf(1, 1, -1), setOf('D', 'B', 'R'), "R' U' R U")
    )

    private fun dSlotTrig(x: Int, y: Int, z: Int): String? = when (posKey(x, y, z)) {
        posKey(1, -1, 1) -> "R U R' U'"
        posKey(-1, -1, 1) -> "L' U' L U"
        posKey(-1, -1, -1) -> "L U L' U'"
        posKey(1, -1, -1) -> "R' U' R U"
        else -> null
    }

    private fun cornerSlotSolved(st: State, slot: CornerSlot): Boolean {
        val p = findPos(st, slot.target[0], slot.target[1], slot.target[2]) ?: return false
        if (p.cols.size != 3) return false
        for ((f, c) in p.cols) if (f != c) return false
        return true
    }

    private fun parseTokens(seq: String): List<Move> {
        if (seq.isBlank()) return emptyList()
        return seq.trim().split(Regex("\\s+")).map { tok ->
            val face = tok[0]
            val turns = when {
                tok.endsWith("'") -> -1
                tok.endsWith("2") -> 2
                else -> 1
            }
            Move(face, turns)
        }
    }

    private fun solveCorners(st: State): List<Move> {
        val moves = ArrayList<Move>()
        for (slot in CORNER_SLOTS) {
            if (cornerSlotSolved(st, slot)) continue
            var p = findPiece(st, slot.colors) ?: return moves
            var guard = 0
            while (p.y < 0 && guard < 24) {
                guard++
                val trig = dSlotTrig(p.x, p.y, p.z) ?: break
                val ms = parseTokens(trig)
                st.apply(ms); moves.addAll(ms)
                p = findPiece(st, slot.colors) ?: return moves
            }
            guard = 0
            while ((p.x != slot.above[0] || p.y != slot.above[1] || p.z != slot.above[2]) && guard < 4) {
                guard++
                val m = Move('U', 1)
                st.apply(m); moves.add(m)
                p = findPiece(st, slot.colors) ?: return moves
            }
            if (p.x != slot.above[0] || p.z != slot.above[2]) continue
            val trigMoves = parseTokens(slot.trig)
            var inserted = false
            for (k in 0 until 6) {
                if (cornerSlotSolved(st, slot)) { inserted = true; break }
                st.apply(trigMoves); moves.addAll(trigMoves)
            }
            if (!inserted && !cornerSlotSolved(st, slot)) return moves
        }
        return moves
    }

    // ------------------------------------------------------------ 3×3 solver: middle layer

    private val RIGHT_OF: Map<Char, Char> = mapOf('F' to 'R', 'R' to 'B', 'B' to 'L', 'L' to 'F')
    private val FRONT_ORDER = charArrayOf('F', 'R', 'B', 'L')

    private fun abovePos(f: Char): IntArray = when (f) {
        'F' -> intArrayOf(0, 1, 1)
        'R' -> intArrayOf(1, 1, 0)
        'B' -> intArrayOf(0, 1, -1)
        else -> intArrayOf(-1, 1, 0)
    }

    private fun slotEdgePos(f: Char): IntArray {
        val r = RIGHT_OF[f]!!
        val a = faceVec(f); val b = faceVec(r)
        return intArrayOf(
            (a.x + b.x).roundToInt(),
            (a.y + b.y).roundToInt(),
            (a.z + b.z).roundToInt()
        )
    }

    private fun middleSlotSolved(st: State, f: Char): Boolean {
        val r = RIGHT_OF[f]!!
        val pos = slotEdgePos(f)
        val p = findPos(st, pos[0], pos[1], pos[2]) ?: return false
        return p.cols.size == 2 && p.cols[f] == f && p.cols[r] == r
    }

    private fun middleSolved(st: State): Boolean = FRONT_ORDER.all { middleSlotSolved(st, it) }

    private fun insertAlgo(f: Char): List<Move> {
        val r = RIGHT_OF[f]!!
        return parseTokens("U $r U' $r' U' $f' U $f")
    }

    private fun solveMiddle(st: State): List<Move> {
        val moves = ArrayList<Move>()
        var guard = 0
        while (!middleSolved(st) && guard < 80) {
            guard++
            var found = false
            var tried = 0
            while (tried < 4 && !found) {
                for (f in FRONT_ORDER) {
                    val r = RIGHT_OF[f]!!
                    val ap = abovePos(f)
                    val p = findPos(st, ap[0], ap[1], ap[2])
                    if (p != null && p.cols[f] == f && p.cols['U'] == r) {
                        val ms = insertAlgo(f)
                        st.apply(ms); moves.addAll(ms)
                        found = true
                        break
                    }
                }
                if (found) break
                val u = Move('U', 1)
                st.apply(u); moves.add(u)
                tried++
            }
            if (found) continue
            var ejected = false
            for (f in FRONT_ORDER) {
                if (!middleSlotSolved(st, f)) {
                    val ms = insertAlgo(f)
                    st.apply(ms); moves.addAll(ms)
                    ejected = true
                    break
                }
            }
            if (!ejected) break
        }
        return moves
    }

    // ------------------------------------------------------------ last layer macro search

    private val MACROS: Map<String, List<Move>> = mapOf(
        "U" to parseTokens("U"),
        "U'" to parseTokens("U'"),
        "U2" to parseTokens("U2"),
        "EO1" to parseTokens("F R U R' U' F'"),
        "EO2" to parseTokens("F U R U' R' F'"),
        "Sune" to parseTokens("R U R' U R U2 R'"),
        "AntiSune" to parseTokens("R U2 R' U' R U' R'"),
        "Uperm" to parseTokens("R U' R U R U R U' R' U' R2"),
        "Tperm" to parseTokens("R U R' U' R' F R2 U' R' U' R U R' F'"),
        "Aperm" to parseTokens("R' F R' B2 R F' R' B2 R2")
    )

    private fun stateKey(st: State): String {
        val sb = StringBuilder(128)
        val ups = st.pieces.filter { it.y == 1 }.sortedWith(compareBy({ it.x }, { it.z }))
        for (p in ups) {
            sb.append(p.x).append(',').append(p.z).append(':')
            for (f in "URFDLB") {
                val c = p.cols[f]
                if (c != null) sb.append(f).append(c)
            }
            sb.append(';')
        }
        return sb.toString()
    }

    private class SearchNode(val st: State, val path: List<String>)

    private fun searchMacros(
        st: State,
        macroNames: List<String>,
        goal: (State) -> Boolean,
        maxDepth: Int,
        maxNodes: Int = 120_000
    ): List<String>? {
        if (goal(st)) return emptyList()
        val q = ArrayDeque<SearchNode>()
        q.add(SearchNode(st.copy(), emptyList()))
        val seen = HashSet<String>()
        seen.add(stateKey(st))
        var nodes = 0
        while (q.isNotEmpty() && nodes < maxNodes) {
            val node = q.removeFirst()
            nodes++
            if (node.path.size >= maxDepth) continue
            for (name in macroNames) {
                if (node.path.isNotEmpty() && node.path.last() == name) continue
                val ns = node.st.copy()
                ns.apply(MACROS[name]!!)
                if (goal(ns)) return node.path + name
                val key = stateKey(ns)
                if (!seen.add(key)) continue
                q.add(SearchNode(ns, node.path + name))
            }
        }
        return null
    }

    private fun uCrossOk(st: State): Boolean {
        val positions = arrayOf(
            intArrayOf(1, 1, 0), intArrayOf(0, 1, 1),
            intArrayOf(-1, 1, 0), intArrayOf(0, 1, -1)
        )
        for (pos in positions) {
            val p = findPos(st, pos[0], pos[1], pos[2]) ?: return false
            if (p.cols['U'] != 'U') return false
        }
        return true
    }

    private fun uCornersOrientedOk(st: State): Boolean {
        if (!uCrossOk(st)) return false
        val positions = arrayOf(
            intArrayOf(1, 1, 1), intArrayOf(-1, 1, 1),
            intArrayOf(-1, 1, -1), intArrayOf(1, 1, -1)
        )
        for (pos in positions) {
            val p = findPos(st, pos[0], pos[1], pos[2]) ?: return false
            if (p.cols['U'] != 'U') return false
        }
        return true
    }

    private fun applyMacroNames(st: State, names: List<String>): List<Move> {
        val out = ArrayList<Move>()
        for (name in names) {
            val ms = MACROS[name]!!
            st.apply(ms)
            out.addAll(ms)
        }
        return out
    }

    // ------------------------------------------------------------ last layer precomputed table

    private data class LlSlot(val x: Int, val y: Int, val z: Int, val face: Char)

    private val LL_SLOTS: Array<LlSlot> = buildList {
        for (x in -1..1) for (z in -1..1) {
            if (x != 0 || z != 0) add(LlSlot(x, 1, z, 'U'))
        }
        for (x in -1..1) add(LlSlot(x, 1, 1, 'F'))
        for (z in -1..1) add(LlSlot(1, 1, z, 'R'))
        for (x in -1..1) add(LlSlot(x, 1, -1, 'B'))
        for (z in -1..1) add(LlSlot(-1, 1, z, 'L'))
    }.toTypedArray()

    private fun llSlotKey(x: Int, y: Int, z: Int, face: Char): Int =
        (posKey(x, y, z) shl 3) or when (face) {
            'U' -> 0; 'R' -> 1; 'F' -> 2; 'D' -> 3; 'L' -> 4; else -> 5
        }

    private val LL_SLOT_INDEX: Map<Int, Int> by lazy {
        val m = HashMap<Int, Int>(32)
        for ((i, s) in LL_SLOTS.withIndex()) m[llSlotKey(s.x, s.y, s.z, s.face)] = i
        m
    }

    private val LL_MACRO_NAMES = listOf(
        "U", "U'", "U2", "EO1", "EO2", "Sune", "AntiSune", "Uperm", "Tperm", "Aperm"
    )

    private fun llColorId(c: Char): Int = when (c) {
        'U' -> 0; 'R' -> 1; 'F' -> 2; 'D' -> 3; 'L' -> 4; 'B' -> 5; else -> -1
    }

    private val LL_MACRO_PERMS: Array<IntArray> by lazy {
        Array(LL_MACRO_NAMES.size) { mi ->
            val ms = MACROS[LL_MACRO_NAMES[mi]]!!
            IntArray(LL_SLOTS.size) { si ->
                val slot = LL_SLOTS[si]
                var x = slot.x; var y = slot.y; var z = slot.z
                var nf = slot.face
                for (m in ms) {
                    val axis = when (m.face) { 'R', 'L' -> 0; 'U', 'D' -> 1; else -> 2 }
                    val positive = m.face == 'R' || m.face == 'U' || m.face == 'F'
                    val target = if (positive) 1 else -1
                    val coord = when (axis) { 0 -> x; 1 -> y; else -> z }
                    if (coord == target) {
                        val deg = (if (positive) -90 else 90) * m.turns
                        val rp = rotateIntVec(V3(x.toFloat(), y.toFloat(), z.toFloat()), axis, deg)
                        x = rp.x.roundToInt(); y = rp.y.roundToInt(); z = rp.z.roundToInt()
                        val rf = rotateIntVec(FACE_DIRS[nf]!!, axis, deg)
                        nf = vecToFace(rf)
                    }
                }
                LL_SLOT_INDEX[llSlotKey(x, y, z, nf)] ?: -1
            }
        }
    }

    private val LL_GOAL_CODE: Long by lazy {
        var code = 0L
        for (i in LL_SLOTS.indices) {
            val id = llColorId(LL_SLOTS[i].face)
            code = code or (id.toLong() shl (3 * i))
        }
        code
    }

    private class LlTable(
        val idOf: HashMap<Long, Int>,
        val parent: IntArray,
        val action: ByteArray
    )

    private val llTable: LlTable by lazy { buildLlTable() }

    private fun buildLlTable(): LlTable {
        // 保持底层 + 中层的任意合法顶层状态共 24*24/2*27*8 = 62208 个。
        val cap = 62208
        val idOf = HashMap<Long, Int>(cap * 2)
        val queue = LongArray(cap)
        val parent = IntArray(cap) { -1 }
        val action = ByteArray(cap)
        val goal = LL_GOAL_CODE
        idOf[goal] = 0
        queue[0] = goal
        var head = 0
        var tail = 1
        val perms = LL_MACRO_PERMS
        while (head < tail) {
            val y = queue[head]
            for (mi in perms.indices) {
                val p = perms[mi]
                var x = 0L
                for (i in 0 until 20) {
                    val col = (y ushr (3 * p[i])) and 7L
                    x = x or (col shl (3 * i))
                }
                if (!idOf.containsKey(x) && tail < cap) {
                    idOf[x] = tail
                    queue[tail] = x
                    parent[tail] = head
                    action[tail] = mi.toByte()
                    tail++
                }
            }
            head++
        }
        return LlTable(idOf, parent.copyOf(tail), action.copyOf(tail))
    }

    private fun llStateCode(st: State): Long? {
        var code = 0L
        for (i in LL_SLOTS.indices) {
            val s = LL_SLOTS[i]
            val p = findPos(st, s.x, s.y, s.z) ?: return null
            val c = p.cols[s.face] ?: return null
            val id = llColorId(c)
            if (id < 0) return null
            code = code or (id.toLong() shl (3 * i))
        }
        return code
    }

    private fun solveLL(st: State): List<Move>? {
        val code = llStateCode(st) ?: return null
        val table = llTable
        var id = table.idOf[code] ?: return null
        val moves = ArrayList<Move>()
        while (table.parent[id] != -1) {
            val mi = table.action[id].toInt()
            val ms = MACROS[LL_MACRO_NAMES[mi]]!!
            st.apply(ms)
            moves.addAll(ms)
            id = table.parent[id]
        }
        if (!st.isSolved()) return null
        return moves
    }

    internal fun solve3x3State(st: State): List<Move>? {
        // 优先使用两阶段短解求解器（3×3 保证 ≤30 步，典型 20 步左右）；
        // 若遇到本求解器坐标不接受的异形面映射，再退回层先法，保证原有玩法不回归。
        val fast = Kociemba3x3.solve3x3(st)
        if (fast != null) return fast
        val work = st.copy()
        val moves = ArrayList<Move>()
        moves.addAll(solveCross(work))
        if (work.pieces.isEmpty()) return null
        moves.addAll(solveCorners(work))
        moves.addAll(solveMiddle(work))
        val ll = solveLL(work) ?: return null
        moves.addAll(ll)
        if (!work.isSolved()) return null
        return moves
    }

    // ------------------------------------------------------------ 2×2 (corners only)

    internal fun solve2x2State(st: State): List<Move>? {
        val fast = Kociemba3x3.solve2x2(st)
        if (fast != null) return fast
        val work = st.copy()
        val moves = ArrayList<Move>()
        moves.addAll(solveCorners(work))
        // 顶层角块朝向
        if (!work.isCornersSolved()) {
            val pOrient = searchMacros(
                work,
                listOf("U", "U'", "U2", "Sune", "AntiSune"),
                { s ->
                    // 只检查顶层角块朝向：每个 U 层角块都有 U 贴纸在 U 面
                    val ups = s.pieces.filter { it.cols.size == 3 && it.y == 1 }
                    ups.isNotEmpty() && ups.all { it.cols['U'] == 'U' }
                },
                8
            ) ?: return null
            moves.addAll(applyMacroNames(work, pOrient))
        }
        // 顶层角块归位
        if (!work.isCornersSolved()) {
            val pPerm = searchMacros(
                work,
                listOf("U", "U'", "U2", "Tperm", "Aperm"),
                { it.isCornersSolved() },
                7
            ) ?: return null
            moves.addAll(applyMacroNames(work, pPerm))
        }
        if (!work.isCornersSolved()) return null
        return moves
    }
}