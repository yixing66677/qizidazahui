package com.example.xiangqi.games.rubik3d

import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/* ============================ 第三批公共多面体工具 ============================ */

private data class IcoMesh(val verts: List<V3>, val faces: List<IntArray>)

/** 正二十面体：12 个顶点归一化到单位球面，20 个三角面，顶点顺序按外法向逆时针排列。 */
private fun buildIcoMesh(): IcoMesh {
    val phi = (1f + sqrt(5f)) * 0.5f
    val raw = ArrayList<V3>()
    for (s1 in arrayOf(-1f, 1f)) for (s2 in arrayOf(-1f, 1f)) {
        raw.add(V3(0f, s1, s2 * phi))
        raw.add(V3(s1, s2 * phi, 0f))
        raw.add(V3(s1 * phi, 0f, s2))
    }
    val verts = raw.map { it.norm() }
    var minD = Float.MAX_VALUE
    for (i in 0 until verts.size) for (j in i + 1 until verts.size) {
        minD = min(minD, (verts[i] - verts[j]).length())
    }
    val faces = ArrayList<IntArray>()
    for (i in 0 until verts.size) for (j in i + 1 until verts.size) for (k in j + 1 until verts.size) {
        val dij = (verts[i] - verts[j]).length()
        val djk = (verts[j] - verts[k]).length()
        val dki = (verts[k] - verts[i]).length()
        if (abs(dij - minD) < 0.02f && abs(djk - minD) < 0.02f && abs(dki - minD) < 0.02f) {
            var b = j; var c = k
            var n = ((verts[b] - verts[i]) cross (verts[c] - verts[i])).norm()
            if ((n dot (verts[i] + verts[b] + verts[c])) < 0f) {
                val t = b; b = c; c = t
                n = -n
            }
            faces.add(intArrayOf(i, b, c))
        }
    }
    faces.sortBy { f ->
        val c = (verts[f[0]] + verts[f[1]] + verts[f[2]])
        c.x * 100f + c.y * 10f + c.z
    }
    return IcoMesh(verts, faces)
}

private fun insetPoly(pts: List<V3>, factor: Float, normal: V3, lift: Float): FloatArray {
    var cx = 0f; var cy = 0f; var cz = 0f
    for (p in pts) { cx += p.x; cy += p.y; cz += p.z }
    val inv = 1f / pts.size
    val c = V3(cx * inv, cy * inv, cz * inv)
    val out = pts.map { c + (it - c) * factor + normal * lift }
    return flatVertsArr(out)
}

private fun flatVertsArr(pts: List<V3>): FloatArray {
    val out = FloatArray(pts.size * 3)
    for ((i, p) in pts.withIndex()) {
        out[i * 3] = p.x; out[i * 3 + 1] = p.y; out[i * 3 + 2] = p.z
    }
    return out
}

private fun faceSticker(color: Int, normal: V3, pts: List<V3>, factor: Float = 0.88f, lift: Float = 0.012f): Sticker3D {
    val v = insetPoly(pts, factor, normal, lift)
    return Sticker3D(color, false, normal, v, normal)
}

private fun thresholdByRank(pieces: List<Piece3D>, axis: V3, selectedCount: Int): Float {
    val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
    val k = selectedCount.coerceIn(1, dots.size - 1)
    return (dots[k - 1] + dots[k]) * 0.5f
}

private fun cubeFaces(): Array<V3> = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)

private fun cubeFaceColors(): IntArray = intArrayOf(
    CubeColors.RED, CubeColors.ORANGE, CubeColors.WHITE,
    CubeColors.YELLOW, CubeColors.GREEN, CubeColors.BLUE
)

private fun cubeEdgeAxes(): List<V3> {
    val out = ArrayList<V3>()
    for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) {
        out.add(V3(sx, sy, 0f).norm())
        out.add(V3(sx, 0f, sy).norm())
        out.add(V3(0f, sx, sy).norm())
    }
    return out
}

/** 选一个最贴近触摸点、且确实包含所点块的 180° 转棱动作。 */
private fun pickEdgeMove180(p: Puzzle3D, hit: PickHit, moves: List<MoveSpec>): MoveSpec {
    var best: MoveSpec? = null
    var bestScore = -Float.MAX_VALUE
    for (m in moves) {
        if (!p.matches(hit.piece, m)) continue
        val score = abs(m.axis dot hit.point.norm())
        if (score > bestScore) { bestScore = score; best = m }
    }
    if (best != null) return best
    return moves.maxByOrNull { abs(it.axis dot hit.point.norm()) } ?: moves[0]
}

/* ============================ 1. Helicopter Cube ============================ */

/**
 * Helicopter Cube 直升机魔方：8 个三色角块 + 24 个单色中心三角块，共 32 块、48 张贴纸。
 * 12 条棱中点轴，每次绕轴 180°，选中 2 个角块 + 4 个中心块。
 */
class HelicopterCubePuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val moves180 = ArrayList<MoveSpec>()

    init {
        val faces = cubeFaces()
        val colors = cubeFaceColors()
        faceNormals = faces.toList()
        for (fi in 0 until 6) {
            val n = faces[fi]
            val u = if (abs(n.x) > 0.5f) V3.Z else V3.X
            val v = if (abs(n.x) > 0.5f) V3.Y else if (abs(n.z) > 0.5f) V3.Y else V3.Z
            addQuadBody(staticBody, n * 0.97f, u, v, 0.97f, 0.97f, n)
        }

        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f
        for (fi in 0 until 6) {
            val n = faces[fi]
            for (sa in arrayOf(-1f, 1f)) for (sb in arrayOf(-1f, 1f)) {
                fun P(a: Float, b: Float): V3 {
                    return when {
                        abs(n.x) > 0.5f -> V3(n.x, b, a)
                        abs(n.y) > 0.5f -> V3(a, n.y, b)
                        else -> V3(a, b, n.z)
                    }
                }
                // 角贴纸：面角处三角形（面角、两条邻边中点）
                val cornerPts = listOf(P(sa, sb), P(sa, 0f), P(0f, sb))
                val v3 = P(sa, sb)
                val cornerKey = "c:${if (v3.x >= 0) 1 else 0}:${if (v3.y >= 0) 1 else 0}:${if (v3.z >= 0) 1 else 0}"
                groups.getOrPut(cornerKey) { ArrayList() }.add(
                    faceSticker(colors[fi], n, cornerPts, 0.84f, lift)
                )
                // 中心三角块：面心 + 两条邻边中点
                val centerPts = listOf(P(0f, 0f), P(sa, 0f), P(0f, sb))
                val centerKey = "m:$fi:${if (sa > 0) 1 else 0}:${if (sb > 0) 1 else 0}"
                groups.getOrPut(centerKey) { ArrayList() }.add(
                    faceSticker(colors[fi], n, centerPts, 0.84f, lift)
                )
            }
        }
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()

        for (axis in cubeEdgeAxes()) {
            val threshold = thresholdByRank(pieces, axis, 6)
            moves180.add(MoveSpec(axis, 180f, SelectMode.DOT_ABOVE, threshold))
        }
    }

    override fun suggestedScrambleCount(): Int = 64

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val i = rnd.nextInt(moves180.size)
            if (i == last) continue
            out.add(moves180[i])
            last = i
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        return pickEdgeMove180(this, hit, moves180)
    }
}

/* ============================ 2. Curvy Copter ============================ */

/**
 * Curvy Copter 曲线直升机魔方：8 角块 + 24 中心花瓣 + 12 个跨棱双色棱块，共 44 块、72 张贴纸。
 * 切面用折线花瓣近似曲线；12 条棱轴 180° 转动，选中 11 块、20 张贴纸。
 */
class CurvyCopterPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val moves180 = ArrayList<MoveSpec>()

    init {
        val faces = cubeFaces()
        val colors = cubeFaceColors()
        faceNormals = faces.toList()
        for (fi in 0 until 6) {
            val n = faces[fi]
            val u = if (abs(n.x) > 0.5f) V3.Z else V3.X
            val v = if (abs(n.x) > 0.5f) V3.Y else if (abs(n.z) > 0.5f) V3.Y else V3.Z
            addQuadBody(staticBody, n * 0.97f, u, v, 0.97f, 0.97f, n)
        }

        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f
        for (fi in 0 until 6) {
            val n = faces[fi]
            fun P(a: Float, b: Float): V3 {
                return when {
                    abs(n.x) > 0.5f -> V3(n.x, b, a)
                    abs(n.y) > 0.5f -> V3(a, n.y, b)
                    else -> V3(a, b, n.z)
                }
            }
            // 四个角贴纸
            for (sa in arrayOf(-1f, 1f)) for (sb in arrayOf(-1f, 1f)) {
                val pts = listOf(P(sa, sb), P(sa, 0.46f * sb), P(0.46f * sa, sb))
                val v3 = P(sa, sb)
                val key = "c:${if (v3.x >= 0) 1 else 0}:${if (v3.y >= 0) 1 else 0}:${if (v3.z >= 0) 1 else 0}"
                groups.getOrPut(key) { ArrayList() }.add(faceSticker(colors[fi], n, pts, 0.90f, lift))
            }
            // 四条边中点的跨棱棱块贴纸（相邻两面共享同一个 piece key）
            class Side(val a: Float, val b: Float, val mid: V3)
            val sides = listOf(
                Side(0f, 1f, P(0f, 1f)), Side(0f, -1f, P(0f, -1f)),
                Side(1f, 0f, P(1f, 0f)), Side(-1f, 0f, P(-1f, 0f))
            )
            for (side in sides) {
                val along = if (abs(side.a) > 0.5f) 1f else 0f // 沿 u 还是 v 展开
                val apexScale = 0.32f
                val pts: List<V3>
                if (along > 0.5f) {
                    // 右边/左边：沿 b 方向展开
                    pts = listOf(P(side.a, -0.48f), P(side.a, 0.48f), P(0.32f * side.a, 0f))
                } else {
                    // 上边/下边：沿 a 方向展开
                    pts = listOf(P(-0.48f, side.b), P(0.48f, side.b), P(0f, 0.32f * side.b))
                }
                val m = side.mid
                val key = "e:${(m.x * 1.01f).toInt()}:${(m.y * 1.01f).toInt()}:${(m.z * 1.01f).toInt()}"
                groups.getOrPut(key) { ArrayList() }.add(faceSticker(colors[fi], n, pts, 0.90f, lift))
            }
            // 面内四片中心花瓣
            for (sa in arrayOf(-1f, 1f)) for (sb in arrayOf(-1f, 1f)) {
                val pts = listOf(
                    P(0f, 0f),
                    P(0f, 0.32f * sb),
                    P(0.48f * sa, sb),
                    P(sa, 0.48f * sb),
                    P(0.32f * sa, 0f)
                )
                val key = "p:$fi:${if (sa > 0) 1 else 0}:${if (sb > 0) 1 else 0}"
                groups.getOrPut(key) { ArrayList() }.add(faceSticker(colors[fi], n, pts, 0.90f, lift))
            }
        }
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()

        for (axis in cubeEdgeAxes()) {
            val threshold = thresholdByRank(pieces, axis, 11)
            moves180.add(MoveSpec(axis, 180f, SelectMode.DOT_ABOVE, threshold))
        }
    }

    override fun suggestedScrambleCount(): Int = 72

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val i = rnd.nextInt(moves180.size)
            if (i == last) continue
            out.add(moves180[i])
            last = i
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        return pickEdgeMove180(this, hit, moves180)
    }
}

/* ============================ 3. Dogic ============================ */

/**
 * Dogic 二十面体魔方（20 色面配色）：20 个正三角面，每面分成 3 个角尖三角 + 1 个中心三角，
 * 共 80 块、80 张贴纸。支持两种转动：
 *  - 浅转（绕顶点 72°）：只转该顶点周围 5 个角尖块；
 *  - 深转（绕顶点 72°）：转该顶点周围 5 个整面（20 块）。
 */
class DogicPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class VertexMove(val axis: V3, val shallowThreshold: Float, val deepThreshold: Float)

    private val vertexMoves: List<VertexMove>
    private val mesh = buildIcoMesh()
    private val faceColorList = ArrayList<Int>()

    init {
        val verts = mesh.verts
        val faces = mesh.faces
        val palette = intArrayOf(
            0xE53935, 0xFB8C00, 0xFDD835, 0x7CB342, 0x43A047, 0x00ACC1,
            0x1E88E5, 0x3949AB, 0x8E24AA, 0xD81B60, 0xF4511E, 0xFFB300,
            0xC0CA33, 0x00897B, 0x039BE5, 0x5E35B1, 0xEC407A, 0x6D4C41,
            0x90A4AE, 0xFFFFFF
        )
        val normals = ArrayList<V3>()
        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f
        for ((fi, f) in faces.withIndex()) {
            val a = verts[f[0]]; val b = verts[f[1]]; val c = verts[f[2]]
            val n = ((b - a) cross (c - a)).norm()
            normals.add(n)
            val color = palette[fi % palette.size]
            faceColorList.add(color)
            val mab = (a + b) * 0.5f
            val mbc = (b + c) * 0.5f
            val mca = (c + a) * 0.5f
            // 3 个角尖三角：各自独立成块（浅转时 5 个角尖循环）
            val tips = listOf(
                Pair(f[0], listOf(a, mab, mca)),
                Pair(f[1], listOf(b, mbc, mab)),
                Pair(f[2], listOf(c, mca, mbc))
            )
            for ((vi, pts) in tips) {
                groups.getOrPut("t:$fi:$vi") { ArrayList() }.add(faceSticker(color, n, pts, 0.86f, lift))
            }
            // 中心三角
            groups.getOrPut("c:$fi") { ArrayList() }.add(
                faceSticker(color, n, listOf(mab, mbc, mca), 0.86f, lift)
            )
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(a, b, c), n))
        }
        faceNormals = normals
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()

        vertexMoves = ArrayList<VertexMove>().apply {
            for (v in verts) {
                add(
                    VertexMove(
                        v,
                        thresholdByRank(pieces, v, 5),
                        thresholdByRank(pieces, v, 20)
                    )
                )
            }
        }
    }

    override fun isSolved(): Boolean {
        // 20 色方案下每个面有唯一目标色：既要各面纯色，也要回到正确的面（整面帽转动会交换面颜色）。
        for ((fi, n) in faceNormals.withIndex()) {
            val target = faceColorList[fi]
            var count = 0
            for (p in pieces) for (s in p.stickers) {
                if ((s.logicalNormal dot n) > 0.92f) {
                    if (s.color != target) return false
                    count++
                }
            }
            if (count == 0) return false
        }
        return true
    }

    override fun suggestedScrambleCount(): Int = 96

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val vi = rnd.nextInt(vertexMoves.size)
            if (vi == last) continue
            val vm = vertexMoves[vi]
            val angle = if (rnd.nextBoolean()) 72f else -72f
            val shallow = rnd.nextInt(4) == 0
            val threshold = if (shallow) vm.shallowThreshold else vm.deepThreshold
            out.add(MoveSpec(vm.axis, angle, SelectMode.DOT_ABOVE, threshold))
            last = vi
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var best = vertexMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (vm in vertexMoves) {
            val d = vm.axis dot hit.point
            if (d > bestDot) { bestDot = d; best = vm }
        }
        // 角尖块中心离顶点近（dot 高）→ 浅转；中心三角块 dot 较低 → 深转整个五面帽。
        val shallow = (hit.piece.center dot best.axis) > 0.74f
        val threshold = if (shallow) best.shallowThreshold else best.deepThreshold
        val ang = signedAngle(best.axis, hit.point, 72f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, threshold)
    }
}

/* ============================ 4. Impossiball ============================ */

/**
 * Impossiball 球形二十面体魔方：20 个三角块，每块 3 个角贴着三色贴纸（共 60 张）。
 * 12 个顶点轴，每次绕顶点 72°，选中 5 块、15 张贴纸；目标每个顶点周围 5 个角贴同色。
 */
class ImpossiballPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val mesh = buildIcoMesh()
    private val vertexAxes = mesh.verts
    private val vertexColor = IntArray(12)
    private val moves = ArrayList<MoveSpec>()

    init {
        val faces = mesh.faces
        val palette = intArrayOf(
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.RED,
            CubeColors.ORANGE, CubeColors.GREEN, CubeColors.BLUE
        )
        // 6 对对角顶点同色，共 6 色
        val paired = BooleanArray(12)
        var colorIdx = 0
        for (i in 0 until 12) {
            if (paired[i]) continue
            var opp = -1
            var minDot = 1f
            for (j in 0 until 12) {
                if (j == i) continue
                val d = vertexAxes[i] dot vertexAxes[j]
                if (d < minDot) { minDot = d; opp = j }
            }
            val col = palette[colorIdx % palette.size]
            vertexColor[i] = col
            if (opp >= 0) {
                vertexColor[opp] = col
                paired[i] = true; paired[opp] = true
            }
            colorIdx++
        }

        val normals = ArrayList<V3>()
        val lift = 0.02f
        for (f in faces) {
            val a = vertexAxes[f[0]]; val b = vertexAxes[f[1]]; val c = vertexAxes[f[2]]
            val n = ((b - a) cross (c - a)).norm()
            normals.add(n)
            val pts = arrayOf(a, b, c)
            val group = ArrayList<Sticker3D>()
            val t = 0.50f
            for (k in 0 until 3) {
                val p0 = pts[k]
                val p1 = pts[(k + 1) % 3]
                val p2 = pts[(k + 2) % 3]
                val patch = listOf(p0, V3.lerp(p0, p1, t), V3.lerp(p0, p2, t))
                val col = vertexColor[f[k]]
                group.add(faceSticker(col, n, patch, 0.86f, lift))
            }
            makePieceFromStickers(group)
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(a, b, c), n))
        }
        faceNormals = normals
        computeHalfExtent()

        for (v in vertexAxes) {
            moves.add(MoveSpec(v, 72f, SelectMode.DOT_ABOVE, thresholdByRank(pieces, v, 5)))
        }
    }

    override fun isSolved(): Boolean {
        // 按顶点统计 12 个圆形五色区：每个顶点周围 5 张角贴必须同色。
        val capColor = IntArray(12) { -1 }
        val capCount = IntArray(12)
        for (p in pieces) for (s in p.stickers) {
            val c = s.centroid()
            var best = 0
            var bestDot = -Float.MAX_VALUE
            for (i in 0 until 12) {
                val d = vertexAxes[i] dot c
                if (d > bestDot) { bestDot = d; best = i }
            }
            if (capColor[best] == -1) capColor[best] = s.color
            else if (capColor[best] != s.color) return false
            capCount[best]++
        }
        return capCount.all { it == 5 }
    }

    override fun suggestedScrambleCount(): Int = 88

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val i = rnd.nextInt(moves.size)
            if (i == last) continue
            val m = moves[i]
            out.add(m.copy(angleDeg = if (rnd.nextBoolean()) 72f else -72f))
            last = i
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var bestAxis = moves[0].axis
        var bestDot = -Float.MAX_VALUE
        for (m in moves) {
            val d = m.axis dot hit.point
            if (d > bestDot) { bestDot = d; bestAxis = m.axis }
        }
        val ang = signedAngle(bestAxis, hit.point, 72f, dragScreen, projectDelta)
        val base = moves.first { (it.axis dot bestAxis) > 0.99f }
        return MoveSpec(bestAxis, ang, SelectMode.DOT_ABOVE, base.value)
    }
}

/* ============================ 5. Alexander's Star ============================ */

/**
 * Alexander's Star 亚历山大之星（大十二面体）：30 个双色棱块、60 张贴纸。
 * 12 个星形顶点轴，每次绕顶点 72° 转动该顶点周围 5 条星臂（5 块）；
 * 还原目标：大十二面体 12 个五角星面各自同色（对面同色，共 6 色）。
 */
class AlexandersStarPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val mesh = buildIcoMesh()
    private val starAxes = mesh.verts
    private val moves = ArrayList<MoveSpec>()

    init {
        val verts = mesh.verts
        val faces = mesh.faces
        // 6 色分配给 12 个大十二面体面（对顶面同色）
        val palette = intArrayOf(
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.RED,
            CubeColors.ORANGE, CubeColors.GREEN, CubeColors.BLUE
        )
        val faceColor = IntArray(12)
        val paired = BooleanArray(12)
        var ci = 0
        for (i in 0 until 12) {
            if (paired[i]) continue
            var opp = -1; var minDot = 1f
            for (j in 0 until 12) {
                if (j == i) continue
                val d = verts[i] dot verts[j]
                if (d < minDot) { minDot = d; opp = j }
            }
            val col = palette[ci++ % palette.size]
            faceColor[i] = col
            if (opp >= 0) { faceColor[opp] = col; paired[i] = true; paired[opp] = true }
        }

        // 短边相邻距离 ~1.051；次近（大十二面体边）距离 ~1.701。
        val dist = Array(12) { i -> FloatArray(12) { j -> (verts[i] - verts[j]).length() } }
        val edgeLen = 1.701f

        // 深色内核：缩小版正二十面体，避免镂空透明。
        for (f in faces) {
            val a = verts[f[0]] * 0.72f; val b = verts[f[1]] * 0.72f; val c = verts[f[2]] * 0.72f
            val n = ((b - a) cross (c - a)).norm()
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(a, b, c), n))
        }

        var pieceCount = 0
        val lift = 0.01f
        val width = 0.20f
        for (i in 0 until 12) for (j in i + 1 until 12) {
            if (abs(dist[i][j] - edgeLen) > 0.05f) continue
            val A = verts[i]; val B = verts[j]
            // 两个共同相邻顶点 = 共用该棱的两个大十二面体面（五角星）
            val common = ArrayList<Int>()
            for (k in 0 until 12) {
                if (k == i || k == j) continue
                if (dist[i][k] < 1.2f && dist[j][k] < 1.2f) common.add(k)
            }
            if (common.size != 2) continue
            val group = ArrayList<Sticker3D>()
            val M = (A + B) * 0.5f
            val e = (B - A).norm()
            for (k in common) {
                val N = verts[k]
                val h = A dot N
                val faceCenter = N * h
                var d = M - faceCenter
                d = d - e * (d dot e)
                d = d.norm()
                val tip = M + d * width
                var p0 = A; var p1 = B; val p2 = tip
                var triNorm = ((p1 - p0) cross (p2 - p0)).norm()
                if ((triNorm dot N) < 0f) { val t = p0; p0 = p1; p1 = t; triNorm = -triNorm }
                val pts = listOf(p0, p1, p2)
                val st = faceSticker(faceColor[k], N, pts, 0.96f, lift)
                st.logicalNormal = N
                group.add(st)
            }
            val piece = makePieceFromStickers(group)
            // center 保留几何中心即可；匹配逻辑由 matches() 按是否接触顶点判断。
            pieceCount++
        }
        faceNormals = starAxes
        computeHalfExtent()
        // 理论上应有 30 块；若几何因数值误差漏掉则保持构建结果供单测暴露。
        if (pieceCount != 30) {
            // no-op; tests assert count
        }
        for (v in starAxes) {
            moves.add(MoveSpec(v, 72f, SelectMode.DOT_ABOVE, 0f))
        }
    }

    /** 星形转动只选“当前位于该顶点处的 5 条星臂”。块的两端是顶点，检查贴纸顶点是否贴住转轴顶点。 */
    override fun matches(piece: Piece3D, move: MoveSpec): Boolean {
        var vi = 0
        var bestDot = -Float.MAX_VALUE
        for (i in starAxes.indices) {
            val d = starAxes[i] dot move.axis
            if (d > bestDot) { bestDot = d; vi = i }
        }
        val target = starAxes[vi]
        for (s in piece.stickers) {
            val v = s.verts
            var idx = 0
            while (idx + 2 < v.size) {
                val dx = v[idx] - target.x
                val dy = v[idx + 1] - target.y
                val dz = v[idx + 2] - target.z
                if (dx * dx + dy * dy + dz * dz < 0.02f) return true
                idx += 3
            }
        }
        return false
    }

    override fun suggestedScrambleCount(): Int = 96

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val i = rnd.nextInt(moves.size)
            if (i == last) continue
            val m = moves[i]
            out.add(m.copy(angleDeg = if (rnd.nextBoolean()) 72f else -72f))
            last = i
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in starAxes.indices) {
            val d = (hit.point - starAxes[i]).length()
            if (d < bestDist) { bestDist = d; bestIdx = i }
        }
        val axis = starAxes[bestIdx]
        val ang = signedAngle(axis, hit.point, 72f, dragScreen, projectDelta)
        return MoveSpec(axis, ang, SelectMode.DOT_ABOVE, 0f)
    }
}