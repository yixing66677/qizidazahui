package com.example.xiangqi.games.rubik3d

import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Bump Cube 凹凸魔方：3×3 彩色异形，面心凸起、棱角高低错落。 */
class BumpCubePuzzle(key: String, title: String) :
    CubeLikePuzzle(key, title, 3, 3, 3, CubeShape.BUMP, listOf(0, 1, 2))

/**
 * Rex Cube 雷克斯魔方：6 个面心 + 12 个棱块 + 24 个角区面块，共 42 块、54 张贴纸。
 * 绕 8 个顶角轴 120° 转动，每次切转 15 块、18 张贴纸。
 */
class RexCubePuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class CornerMove(val axis: V3, val threshold: Float)

    private val cornerMoves: List<CornerMove>

    init {
        val faces = intArrayOf(0, 1, 2, 3, 4, 5)
        val normals = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
        val colors = intArrayOf(
            CubeColors.RED, CubeColors.ORANGE, CubeColors.WHITE,
            CubeColors.YELLOW, CubeColors.GREEN, CubeColors.BLUE
        )
        faceNormals = normals.toList()
        addQuadBody(staticBody, V3(0.96f, 0f, 0f), V3.Z, V3.Y, 0.96f, 0.96f, V3.X)
        addQuadBody(staticBody, V3(-0.96f, 0f, 0f), V3.Z, V3.Y, 0.96f, 0.96f, -V3.X)
        addQuadBody(staticBody, V3(0f, 0.96f, 0f), V3.X, V3.Z, 0.96f, 0.96f, V3.Y)
        addQuadBody(staticBody, V3(0f, -0.96f, 0f), V3.X, V3.Z, 0.96f, 0.96f, -V3.Y)
        addQuadBody(staticBody, V3(0f, 0f, 0.96f), V3.X, V3.Y, 0.96f, 0.96f, V3.Z)
        addQuadBody(staticBody, V3(0f, 0f, -0.96f), V3.X, V3.Y, 0.96f, 0.96f, -V3.Z)

        fun V3.comp(i: Int): Float = when (i) { 0 -> x; 1 -> y; else -> z }
        fun faceAxisIndex(n: V3): Int = when {
            abs(n.x) > 0.5f -> 0
            abs(n.y) > 0.5f -> 1
            else -> 2
        }
        fun sign(i: Int, v: Float): Int = if (v >= 0f) 1 else -1
        fun edgeKey(ax1: Int, s1: Int, ax2: Int, s2: Int): String {
            val a = if (ax1 < ax2) ax1 to s1 else ax2 to s2
            val b = if (ax1 < ax2) ax2 to s2 else ax1 to s1
            return "E${a.first}${a.second}_${b.first}${b.second}"
        }

        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val pitch = 0.62f
        val cellHalf = 0.285f
        val lift = 0.012f
        for (fi in 0 until 6) {
            val n = normals[fi]
            val fa = faceAxisIndex(n)
            val (u, v, ra, rb) = when (fa) {
                0 -> Tuple4(V3.Z, V3.Y, 2, 1)
                1 -> Tuple4(V3.X, V3.Z, 0, 2)
                else -> Tuple4(V3.X, V3.Y, 0, 1)
            }
            val sa = sign(fa, n.comp(fa))
            val faceCenter = n * 1.0f
            for (a in -1..1) for (b in -1..1) {
                val c = faceCenter + u * (a * pitch) + v * (b * pitch)
                val key = when {
                    a == 0 && b == 0 -> "C$fi"
                    a == 0 -> {
                        val vb = sign(rb, b * v.comp(rb))
                        edgeKey(fa, sa, rb, vb)
                    }
                    b == 0 -> {
                        val uaSign = sign(ra, a * u.comp(ra))
                        edgeKey(fa, sa, ra, uaSign)
                    }
                    else -> "F${fi}_${a}_${b}"
                }
                val base = c + n * lift
                val p0 = base - u * cellHalf - v * cellHalf
                val p1 = base + u * cellHalf - v * cellHalf
                val p2 = base + u * cellHalf + v * cellHalf
                val p3 = base - u * cellHalf + v * cellHalf
                val s = Sticker3D(colors[fi], false, n, flatVerts(p0, p1, p2, p3), n)
                groups.getOrPut(key) { ArrayList() }.add(s)
            }
        }
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()

        cornerMoves = ArrayList<CornerMove>().apply {
            for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
                val axis = V3(sx, sy, sz).norm()
                val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
                val threshold = (dots[14] + dots[15]) * 0.5f
                add(CornerMove(axis, threshold))
            }
        }
    }

    private data class Tuple4(val u: V3, val v: V3, val ra: Int, val rb: Int)

    override fun suggestedScrambleCount(): Int = 56

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val ai = rnd.nextInt(cornerMoves.size)
            if (ai == last) continue
            val cm = cornerMoves[ai]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(cm.axis, angle, SelectMode.DOT_ABOVE, cm.threshold))
            last = ai
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val p = hit.point
        val target = V3(
            if (p.x >= 0f) 1f else -1f,
            if (p.y >= 0f) 1f else -1f,
            if (p.z >= 0f) 1f else -1f
        ).norm()
        var best = cornerMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (cm in cornerMoves) {
            val d = cm.axis dot target
            if (d > bestDot) { bestDot = d; best = cm }
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}

/**
 * FTO 八面体魔方（Face-Turning Octahedron）：8 个三角面，每面 3×3 小三角，共 72 张贴纸。
 * 6 个四色角块 + 12 个双色棱块 + 24 个单色中心小三角；每个面绕外法向 120° 转动。
 */
class FtoPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class FaceMove(val axis: V3, val threshold: Float)

    private val faceMoves: List<FaceMove>

    init {
        val A = V3(1f, 0f, 0f); val B = V3(-1f, 0f, 0f)
        val C = V3(0f, 1f, 0f); val D = V3(0f, -1f, 0f)
        val E = V3(0f, 0f, 1f); val F = V3(0f, 0f, -1f)
        val oct = arrayOf(A, B, C, D, E, F)
        fun vid(p: V3): Int = when {
            abs(p.x) > 0.5f -> if (p.x > 0f) 0 else 1
            abs(p.y) > 0.5f -> if (p.y > 0f) 2 else 3
            else -> if (p.z > 0f) 4 else 5
        }

        val palette = intArrayOf(
            CubeColors.RED, CubeColors.ORANGE, CubeColors.GREEN, CubeColors.BLUE,
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.CYAN, CubeColors.PINK
        )
        val normals = ArrayList<V3>()
        val faceVertices = ArrayList<Triple<V3, V3, V3>>()
        for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
            val n = V3(sx, sy, sz).norm()
            var p0 = V3(sx, 0f, 0f)
            var p1 = V3(0f, sy, 0f)
            var p2 = V3(0f, 0f, sz)
            if ((((p1 - p0) cross (p2 - p0)) dot n) < 0f) {
                val tmp = p1; p1 = p2; p2 = tmp
            }
            normals.add(n)
            faceVertices.add(Triple(p0, p1, p2))
        }
        faceNormals = normals

        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val capKeys = Array(8) { ArrayList<String>() }
        val lift = 0.012f
        fun addTri(fi: Int, key: String, a: V3, b: V3, c: V3, n: V3) {
            val cen = (a + b + c) * (1f / 3f)
            fun pt(p: V3) = cen + (p - cen) * 0.87f + n * lift
            val color = palette[fi]
            val s = Sticker3D(color, false, n, flatVerts(pt(a), pt(b), pt(c)), n)
            groups.getOrPut(key) { ArrayList() }.add(s)
            if (key !in capKeys[fi]) capKeys[fi].add(key)
        }

        for (fi in 0 until 8) {
            val n = normals[fi]
            val (p0, p1, p2) = faceVertices[fi]
            val vids = intArrayOf(vid(p0), vid(p1), vid(p2))
            fun grid(i: Int, j: Int): V3 = p0 + (p1 - p0) * (i / 3f) + (p2 - p0) * (j / 3f)
            fun edgeKey(la: Int, lb: Int): String {
                val lo = min(vids[la], vids[lb]); val hi = max(vids[la], vids[lb])
                return "E${lo}_$hi"
            }

            var centerIdx = 0
            for (i in 0..2) for (j in 0..(2 - i)) {
                val key = when {
                    i == 0 && j == 0 -> "V${vids[0]}"
                    i == 2 && j == 0 -> "V${vids[1]}"
                    i == 0 && j == 2 -> "V${vids[2]}"
                    i == 1 && j == 0 -> edgeKey(0, 1)
                    i == 0 && j == 1 -> edgeKey(0, 2)
                    i == 1 && j == 1 -> edgeKey(1, 2)
                    else -> "C${fi}_${centerIdx++}"
                }
                addTri(fi, key, grid(i, j), grid(i + 1, j), grid(i, j + 1), n)
            }
            for (i in 0..1) for (j in 0..(1 - i)) {
                val key = "C${fi}_${centerIdx++}"
                addTri(fi, key, grid(i + 1, j), grid(i, j + 1), grid(i + 1, j + 1), n)
            }
            staticBody.add(
                BodyPoly(
                    CubeColors.DARK_BODY,
                    flatVerts(p0 + n * 0.002f, p1 + n * 0.002f, p2 + n * 0.002f),
                    n
                )
            )
        }
        val pieceByKey = HashMap<String, Piece3D>()
        for ((key, list) in groups) pieceByKey[key] = makePieceFromStickers(list)
        computeHalfExtent()

        faceMoves = ArrayList<FaceMove>().apply {
            for (fi in 0 until 8) {
                val axis = normals[fi]
                val capSet = capKeys[fi].toHashSet()
                var minCap = Float.MAX_VALUE
                var maxBelow = -Float.MAX_VALUE
                for ((key, p) in pieceByKey) {
                    val d = p.initCenter dot axis
                    if (key in capSet) minCap = min(minCap, d)
                    else maxBelow = max(maxBelow, d)
                }
                val threshold = if (maxBelow < minCap - 0.002f) (minCap + maxBelow) * 0.5f else minCap - 0.02f
                add(FaceMove(axis, threshold))
            }
        }
    }

    override fun suggestedScrambleCount(): Int = 52

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val fi = rnd.nextInt(faceMoves.size)
            if (fi == last) continue
            val fm = faceMoves[fi]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(fm.axis, angle, SelectMode.DOT_ABOVE, fm.threshold))
            last = fi
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val ln = hit.logicalNormal
        var best = faceMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (fm in faceMoves) {
            val d = fm.axis dot ln
            if (d > bestDot) { bestDot = d; best = fm }
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}

/** Ivy Cube 常春藤魔方：4 个可转三色角块 + 6 个单色叶片中心，共 10 块、18 张贴纸。 */
class IvyCubePuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class CornerMove(val axis: V3, val threshold: Float)

    private val cornerMoves: List<CornerMove>

    init {
        val faces = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
        val colors = intArrayOf(
            CubeColors.RED, CubeColors.ORANGE, CubeColors.WHITE,
            CubeColors.YELLOW, CubeColors.GREEN, CubeColors.BLUE
        )
        faceNormals = faces.toList()
        val movableVerts = arrayOf(
            V3(1f, 1f, 1f), V3(1f, -1f, -1f),
            V3(-1f, 1f, -1f), V3(-1f, -1f, 1f)
        )
        val movableSet = movableVerts.toHashSet()
        val cornerStickers = Array(4) { ArrayList<Sticker3D>() }
        val leafStickers = Array(6) { ArrayList<Sticker3D>() }
        val lift = 0.012f

        // 深色底壳
        addQuadBody(staticBody, V3(0.97f, 0f, 0f), V3.Z, V3.Y, 0.97f, 0.97f, V3.X)
        addQuadBody(staticBody, V3(-0.97f, 0f, 0f), V3.Z, V3.Y, 0.97f, 0.97f, -V3.X)
        addQuadBody(staticBody, V3(0f, 0.97f, 0f), V3.X, V3.Z, 0.97f, 0.97f, V3.Y)
        addQuadBody(staticBody, V3(0f, -0.97f, 0f), V3.X, V3.Z, 0.97f, 0.97f, -V3.Y)
        addQuadBody(staticBody, V3(0f, 0f, 0.97f), V3.X, V3.Y, 0.97f, 0.97f, V3.Z)
        addQuadBody(staticBody, V3(0f, 0f, -0.97f), V3.X, V3.Y, 0.97f, 0.97f, -V3.Z)

        for (fi in 0 until 6) {
            val n = faces[fi]
            val (u, v) = when {
                abs(n.x) > 0.5f -> V3.Z to V3.Y
                abs(n.y) > 0.5f -> V3.X to V3.Z
                else -> V3.X to V3.Y
            }
            val faceC = n
            val plane = faceC + n * lift
            // 叶片中心：沿该面两个可动角块的对角线方向铺一片圆润叶形。
            val faceAllCorners = buildList {
                for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
                    val p = V3(sx, sy, sz)
                    if (abs((p dot n) - 1f) < 0.1f) add(p)
                }
            }
            val faceCorners = faceAllCorners.filter { it in movableSet }
            var axis1 = u
            if (faceCorners.size == 2) {
                val d = faceCorners[0] - faceCorners[1]
                val inPlane = d - n * (d dot n)
                if (inPlane.length() > 0.3f) axis1 = inPlane.norm()
            }
            val axis2 = (n cross axis1).norm()
            val leafPts = ArrayList<V3>()
            val steps = 14
            for (k in 0 until steps) {
                val t = (k.toFloat() / steps) * (2f * Math.PI.toFloat())
                val ru = 0.56f
                val rv = 0.30f
                val cu = cos(t); val sv = sin(t)
                val width = rv * (0.55f + 0.45f * (1f - abs(cu)))
                leafPts.add(plane + axis1 * (cu * ru) + axis2 * (sv * width))
            }
            val ls = Sticker3D(colors[fi], false, n, flatVerts(*leafPts.toTypedArray()), n)
            leafStickers[fi].add(ls)

            // 两个可动角块在该面上的三角贴纸
            for (corner in faceCorners) {
                val vi = movableVerts.indexOf(corner)
                if (vi < 0) continue
                val others = faceAllCorners.filter { abs((it - corner).length() - 2f) < 0.2f }
                val e1 = if (others.isNotEmpty()) (others[0] - corner) else u
                val e2 = if (others.size > 1) (others[1] - corner) else v
                val pA = corner
                val pB = corner + e1 * 0.58f
                val pC = corner + e2 * 0.58f
                val cen = (pA + pB + pC) * (1f / 3f)
                fun inset3(p: V3) = cen + (p - cen) * 0.86f + n * lift
                val s = Sticker3D(
                    colors[fi], false, n,
                    flatVerts(inset3(pA), inset3(pB), inset3(pC)), n
                )
                cornerStickers[vi].add(s)
            }
        }
        for (i in 0 until 4) makePieceFromStickers(cornerStickers[i])
        for (i in 0 until 6) makePieceFromStickers(leafStickers[i])
        computeHalfExtent()

        cornerMoves = ArrayList<CornerMove>().apply {
            for (v in movableVerts) {
                val axis = v.norm()
                val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
                val threshold = (dots[3] + dots[4]) * 0.5f
                add(CornerMove(axis, threshold))
            }
        }
    }

    override fun suggestedScrambleCount(): Int = 32

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val ai = rnd.nextInt(cornerMoves.size)
            if (ai == last) continue
            val cm = cornerMoves[ai]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(cm.axis, angle, SelectMode.DOT_ABOVE, cm.threshold))
            last = ai
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var best = cornerMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (cm in cornerMoves) {
            val d = cm.axis dot hit.point
            if (d > bestDot) { bestDot = d; best = cm }
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}

/**
 * Mastermorphix（大师变形金字塔 / Master Pyramorphix）：3×3×3 的四面体变形，每面 3×3 三角网格共 36 张贴纸。
 * 它是“沿棱转动”的形状变化魔方：6 条转轴分别穿过四面体三组对棱的中点（±X/±Y/±Z）。
 * 沿轴把某个半区转 180° 会保持四面体形状，每次移动该半区的 9 块可见零件（14 张贴纸）；
 * 90° 转动会改变整体外形（shape shift），当前固定四面体渲染只开放保持形状的 180° 翻转。
 */
class MastermorphixPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val edgeAxes: List<V3> = listOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
    private val halfThresholds: FloatArray = FloatArray(6)

    init {
        val verts = arrayOf(
            V3(1f, 1f, 1f),
            V3(1f, -1f, -1f),
            V3(-1f, 1f, -1f),
            V3(-1f, -1f, 1f)
        )
        val colors = intArrayOf(CubeColors.RED, CubeColors.GREEN, CubeColors.BLUE, CubeColors.YELLOW)
        val normals = ArrayList<V3>()
        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f
        for (k in 0 until 4) {
            val ids = (0 until 4).filter { it != k }
            var g0 = ids[0]; var g1 = ids[1]; var g2 = ids[2]
            var p0 = verts[g0]; var p1 = verts[g1]; var p2 = verts[g2]
            var n = ((p1 - p0) cross (p2 - p0)).norm()
            val cen = (p0 + p1 + p2) * (1f / 3f)
            if ((n dot cen) < 0f) {
                val tp = p1; p1 = p2; p2 = tp
                val tg = g1; g1 = g2; g2 = tg
                n = -n
            }
            normals.add(n)
            val gv = intArrayOf(g0, g1, g2)
            fun grid(i: Int, j: Int): V3 = p0 + (p1 - p0) * (i / 3f) + (p2 - p0) * (j / 3f)
            fun addTri(a: V3, b: V3, c: V3, key: String) {
                val cc = (a + b + c) * (1f / 3f)
                fun pt(p: V3) = cc + (p - cc) * 0.86f + n * lift
                val s = Sticker3D(colors[k], false, n, flatVerts(pt(a), pt(b), pt(c)), n)
                groups.getOrPut(key) { ArrayList() }.add(s)
            }
            fun edgeKey(la: Int, lb: Int): String {
                val lo = min(gv[la], gv[lb]); val hi = max(gv[la], gv[lb])
                return "e${lo}_$hi"
            }
            var centerIdx = 0
            for (i in 0..2) for (j in 0..(2 - i)) {
                val key = when {
                    i == 0 && j == 0 -> "c${gv[0]}"
                    i == 2 && j == 0 -> "c${gv[1]}"
                    i == 0 && j == 2 -> "c${gv[2]}"
                    i == 1 && j == 0 -> edgeKey(0, 1)
                    i == 0 && j == 1 -> edgeKey(0, 2)
                    i == 1 && j == 1 -> edgeKey(1, 2)
                    else -> "f${k}_${centerIdx++}"
                }
                addTri(grid(i, j), grid(i + 1, j), grid(i, j + 1), key)
            }
            for (i in 0..1) for (j in 0..(1 - i)) {
                val key = "f${k}_${centerIdx++}"
                addTri(grid(i + 1, j), grid(i, j + 1), grid(i + 1, j + 1), key)
            }
            staticBody.add(
                BodyPoly(
                    CubeColors.DARK_BODY,
                    flatVerts(p0 + n * 0.002f, p1 + n * 0.002f, p2 + n * 0.002f),
                    n
                )
            )
        }
        faceNormals = normals
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()
        // 3×3 有中间层：四面体斜面上的中间层贴纸投影也会略大于 0，不能直接拿 0 当切面。
        // 真正的 +X 外层恰好有 9 块可见零件，取第 9/10 块投影的中间值作为切面最稳。
        for (i in edgeAxes.indices) {
            val dots = pieces.map { it.initCenter dot edgeAxes[i] }.sortedDescending()
            halfThresholds[i] = (dots[8] + dots[9]) * 0.5f
        }
    }

    override fun suggestedScrambleCount(): Int = 56

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastLine = -1
        while (out.size < count) {
            val ai = rnd.nextInt(edgeAxes.size)
            if (ai / 2 == lastLine) continue
            out.add(MoveSpec(edgeAxes[ai], 180f, SelectMode.DOT_ABOVE, halfThresholds[ai]))
            lastLine = ai / 2
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        // 按手指拖动方向，在当前块所属的候选外层（通常 1~3 个）里选最匹配的一条棱轴翻 180°；
        // 这样往下拖时块会沿近侧切面翻过去，不会因固定先选 +X 而突然换到背面隐藏面。
        val candidates = ArrayList<Int>()
        for (i in edgeAxes.indices) {
            if ((hit.piece.center dot edgeAxes[i]) > halfThresholds[i]) candidates.add(i)
        }
        if (candidates.isEmpty()) return null
        var bestIdx = candidates[0]
        var bestScore = -Float.MAX_VALUE
        for (i in candidates) {
            val a = edgeAxes[i]
            val vel = (a cross hit.point) * 0.25f
            val sv = projectDelta(hit.point, vel)
            val score = sv dot dragScreen
            if (score > bestScore) { bestScore = score; bestIdx = i }
        }
        return MoveSpec(edgeAxes[bestIdx], 180f, SelectMode.DOT_ABOVE, halfThresholds[bestIdx])
    }
}

/**
 * Gigaminx 五阶五魔方：正十二面体，每个面 31 张贴纸：
 * 1 固定中心 + 10 中心环块 + 15 棱块（每条棱 3 块）+ 5 角块。
 * 共 242 块、372 张贴纸，12 个面各绕法向 72° 转动。
 */
class GigaminxPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class FaceInfo(val normal: V3, val ids: IntArray, val points: Array<V3>)
    private data class FaceMove(val axis: V3, val threshold: Float)

    private val faceMoves: List<FaceMove>

    init {
        val phi = (1f + sqrt(5f)) * 0.5f
        val ip = 1f / phi
        val dVertices = ArrayList<V3>()
        for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
            dVertices.add(V3(sx, sy, sz))
        }
        for (s1 in arrayOf(-1f, 1f)) for (s2 in arrayOf(-1f, 1f)) {
            dVertices.add(V3(0f, s1 * ip, s2 * phi))
            dVertices.add(V3(s1 * ip, s2 * phi, 0f))
            dVertices.add(V3(s2 * phi, 0f, s1 * ip))
        }
        val normalsRaw = ArrayList<V3>()
        for (s1 in arrayOf(-1f, 1f)) for (s2 in arrayOf(-1f, 1f)) {
            normalsRaw.add(V3(0f, s1 * phi, s2))
            normalsRaw.add(V3(s1, 0f, s2 * phi))
            normalsRaw.add(V3(s1 * phi, s2, 0f))
        }
        val facesList = ArrayList<FaceInfo>()
        for (nr in normalsRaw) {
            val n = nr.norm()
            val dots = dVertices.map { it dot n }
            val maxDot = dots.maxOrNull() ?: continue
            val topIds = dots.indices.filter { abs(dots[it] - maxDot) < 0.02f }
            if (topIds.size != 5) continue
            val center = topIds.map { dVertices[it] }.reduce { a, b -> a + b } * (1f / 5f)
            var ref = dVertices[topIds[0]] - center
            ref = ref - n * (ref dot n)
            val e1 = ref.norm()
            val e2 = n cross e1
            val sorted = topIds.sortedBy { id ->
                val d = dVertices[id] - center
                atan2((d dot e2).toDouble(), (d dot e1).toDouble())
            }
            facesList.add(FaceInfo(n, sorted.toIntArray(), sorted.map { dVertices[it] }.toTypedArray()))
        }
        facesList.sortBy { it.normal.x * 100f + it.normal.y * 10f + it.normal.z }
        val palette = intArrayOf(
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.RED, CubeColors.ORANGE,
            CubeColors.GREEN, CubeColors.BLUE, CubeColors.CYAN, CubeColors.PINK,
            CubeColors.PURPLE, CubeColors.LIME, CubeColors.GOLD, CubeColors.BROWN
        )
        faceNormals = facesList.map { it.normal }

        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val capKeys = Array(12) { ArrayList<String>() }
        val lift = 0.016f
        val scaleInner = 0.58f
        val scaleCenter = 0.22f

        for ((fi, face) in facesList.withIndex()) {
            val n = face.normal
            val P = face.points
            val C = P.reduce { a, b -> a + b } * (1f / 5f)
            val color = palette[fi % palette.size]
            fun sc(p: V3, s: Float): V3 = C + (p - C) * s
            fun addSticker(key: String, points: List<V3>) {
                val cen = points.reduce { a, b -> a + b } * (1f / points.size)
                val pts = points.map { cen + (it - cen) * 0.87f + n * lift }
                val s = Sticker3D(color, false, n, flatVerts(*pts.toTypedArray()), n)
                groups.getOrPut(key) { ArrayList() }.add(s)
                if (key !in capKeys[fi]) capKeys[fi].add(key)
            }
            val t0 = 0.14f; val t1 = 0.38f; val t2 = 0.62f; val t3 = 0.86f
            val cuts = floatArrayOf(t0, t1, t2, t3)
            for (i in 0 until 5) {
                val a = face.ids[i]
                val b = face.ids[(i + 1) % 5]
                val pi = P[i]; val pj = P[(i + 1) % 5]
                // 每条棱分成 wing / middle / wing 三块，跨两个相邻面共享同一 piece key。
                for (k in 0 until 3) {
                    val ta = cuts[k]; val tb = cuts[k + 1]
                    val qa = V3.lerp(pi, pj, ta)
                    val qb = V3.lerp(pi, pj, tb)
                    val qai = sc(qa, scaleInner)
                    val qbi = sc(qb, scaleInner)
                    val lo = min(a, b); val hi = max(a, b)
                    val seg = if (a < b) k else 2 - k
                    addSticker("E${lo}_${hi}_$seg", listOf(qa, qb, qbi, qai))
                }
                // 角块贴纸（顶点处四边形）
                val prevP = P[(i + 4) % 5]
                val nextP = P[(i + 1) % 5]
                val nearPrev = V3.lerp(prevP, pi, 0.86f)
                val nearNext = V3.lerp(pi, nextP, 0.14f)
                val vin = sc(pi, scaleInner)
                addSticker("C$a", listOf(nearPrev, pi, nearNext, vin))
            }
            // 中心环 10 块（外十边形到内十边形之间的 10 个环带块）
            val outer = ArrayList<V3>()
            val inner = ArrayList<V3>()
            for (i in 0 until 5) {
                val p0 = P[i]; val p1 = P[(i + 1) % 5]
                val mid = (p0 + p1) * 0.5f
                outer.add(sc(p0, scaleInner))
                outer.add(sc(mid, scaleInner))
                inner.add(sc(p0, scaleCenter))
                inner.add(sc(mid, scaleCenter))
            }
            for (k in 0 until 10) {
                val k2 = (k + 1) % 10
                addSticker("M${fi}_$k", listOf(outer[k], outer[k2], inner[k2], inner[k]))
            }
            // 固定中心小五边形
            addSticker("F$fi", (0 until 5).map { sc(P[it], scaleCenter) })

            staticBody.add(
                BodyPoly(CubeColors.DARK_BODY, flatVerts(*P), n)
            )
        }

        val pieceByKey = HashMap<String, Piece3D>()
        for ((k, list) in groups) pieceByKey[k] = makePieceFromStickers(list)
        computeHalfExtent()

        faceMoves = ArrayList<FaceMove>().apply {
            for (fi in 0 until 12) {
                val axis = facesList[fi].normal
                val capSet = capKeys[fi].toHashSet()
                var minCap = Float.MAX_VALUE
                var maxBelow = -Float.MAX_VALUE
                for ((k, p) in pieceByKey) {
                    val d = p.initCenter dot axis
                    if (k in capSet) minCap = min(minCap, d)
                    else maxBelow = max(maxBelow, d)
                }
                val threshold = if (maxBelow < minCap - 0.002f) {
                    (minCap + maxBelow) * 0.5f
                } else {
                    minCap - 0.02f
                }
                add(FaceMove(axis, threshold))
            }
        }
    }

    override fun suggestedScrambleCount(): Int = 120

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var last = -1
        while (out.size < count) {
            val fi = rnd.nextInt(faceMoves.size)
            if (fi == last) continue
            val fm = faceMoves[fi]
            val angle = if (rnd.nextBoolean()) 72f else -72f
            out.add(MoveSpec(fm.axis, angle, SelectMode.DOT_ABOVE, fm.threshold))
            last = fi
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val ln = hit.logicalNormal
        var best = faceMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (fm in faceMoves) {
            val d = fm.axis dot ln
            if (d > bestDot) { bestDot = d; best = fm }
        }
        val ang = signedAngle(best.axis, hit.point, 72f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}