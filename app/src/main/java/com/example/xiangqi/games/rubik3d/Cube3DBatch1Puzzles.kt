package com.example.xiangqi.games.rubik3d

import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Floppy Cube：1×3×3 扁片，只能把四条外边所在的三块整体翻 180°。 */
class FloppyCubePuzzle(key: String, title: String) :
    CubeLikePuzzle(key, title, 3, 1, 3, CubeShape.NORMAL, listOf(0, 2)) {

    private val floppyMoves = listOf(
        MoveSpec(V3.X, 180f, SelectMode.LAYER, 1f),
        MoveSpec(V3.X, 180f, SelectMode.LAYER, -1f),
        MoveSpec(V3.Z, 180f, SelectMode.LAYER, 1f),
        MoveSpec(V3.Z, 180f, SelectMode.LAYER, -1f)
    )

    override fun suggestedScrambleCount(): Int = 26

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var guard = 0
        while (out.size < count && guard < count * 8 + 32) {
            guard++
            val m = floppyMoves[rnd.nextInt(floppyMoves.size)]
            if (out.lastOrNull()?.sameSelection(m) == true) continue
            out.add(m)
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val cx = hit.piece.center.x
        val cz = hit.piece.center.z
        val candidates = ArrayList<MoveSpec>()
        if (abs(cx) > 0.7f) {
            candidates.add(MoveSpec(V3.X, 180f, SelectMode.LAYER, if (cx > 0f) 1f else -1f))
        }
        if (abs(cz) > 0.7f) {
            candidates.add(MoveSpec(V3.Z, 180f, SelectMode.LAYER, if (cz > 0f) 1f else -1f))
        }
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates[0]
        var best = candidates[0]
        var bestScore = -1f
        for (m in candidates) {
            val vel = m.axis cross hit.point
            val screenVel = projectDelta(hit.point, vel * 0.25f)
            val score = abs(screenVel dot dragScreen)
            if (score > bestScore) {
                bestScore = score
                best = m
            }
        }
        return best
    }
}

/** 1×2×3 长方体：三边不等长，只能做 180° 外层翻转。 */
class Cuboid123Puzzle(key: String, title: String) :
    CubeLikePuzzle(key, title, 1, 2, 3, CubeShape.NORMAL, listOf(1, 2)) {

    private val halfTurnCells: List<Pair<Int, Float>> = listOf(
        1 to -0.5f, 1 to 0.5f,
        2 to -1f, 2 to 1f
    )

    override fun suggestedScrambleCount(): Int = 28

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        val bag = ArrayList(halfTurnCells)
        var pos = bag.size
        var guard = 0
        while (out.size < count && guard < count * 10 + 32) {
            guard++
            if (pos >= bag.size) {
                bag.clear()
                bag.addAll(halfTurnCells)
                bag.shuffle(rnd)
                pos = 0
            }
            val (ai, layer) = bag[pos++]
            val move = MoveSpec(V3.axis(ai), 180f, SelectMode.LAYER, layer)
            if (out.lastOrNull()?.sameSelection(move) == true) continue
            out.add(move)
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val candidates = ArrayList<MoveSpec>()
        candidates.add(MoveSpec(V3.Y, 180f, SelectMode.LAYER, hit.piece.center.y))
        val pz = hit.piece.center.z
        if (abs(pz) > 0.75f) {
            candidates.add(MoveSpec(V3.Z, 180f, SelectMode.LAYER, if (pz > 0f) 1f else -1f))
        }
        if (candidates.size == 1) return candidates[0]
        var best = candidates[0]
        var bestScore = -1f
        for (m in candidates) {
            val vel = m.axis cross hit.point
            val screenVel = projectDelta(hit.point, vel * 0.25f)
            val score = abs(screenVel dot dragScreen)
            if (score > bestScore) {
                bestScore = score
                best = m
            }
        }
        return best
    }
}

/**
 * Square-2：上下层各 12 个全等 30° 楔块，共 24 块。
 * 每层可 30° 步进旋转；所有块缝始终对齐，纵向拖动可把半边切片翻转 180°。
 */
class Square2Puzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val halfH = 0.68f
    private val layerGap = 0.032f

    init {
        faceNormals = listOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)

        fun boundary(thetaDeg: Float): V3 {
            val a = Math.toRadians(thetaDeg.toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val m = max(abs(c), abs(s))
            val r = if (m < 1e-5f) 0f else 1f / m
            return V3(c * r, 0f, s * r)
        }

        fun faceNormalAt(midDeg: Float): V3 {
            val p = boundary(midDeg)
            return if (abs(p.x) >= abs(p.z)) {
                if (p.x > 0f) V3.X else -V3.X
            } else {
                if (p.z > 0f) V3.Z else -V3.Z
            }
        }

        fun sideColor(n: V3): Int = when {
            n.x > 0.5f -> CubeColors.RED
            n.x < -0.5f -> CubeColors.ORANGE
            n.z > 0.5f -> CubeColors.GREEN
            else -> CubeColors.BLUE
        }

        fun insetPoints(points: List<V3>, factor: Float): List<V3> {
            var cx = 0f; var cy = 0f; var cz = 0f
            for (p in points) { cx += p.x; cy += p.y; cz += p.z }
            val n = max(1, points.size).toFloat()
            val c = V3(cx / n, cy / n, cz / n)
            return points.map { c + (it - c) * factor }
        }

        fun addLayerPiece(top: Boolean, centerDeg: Float) {
            val a0 = centerDeg - 15f
            val a1 = centerDeg + 15f
            val yOuter = if (top) halfH else -halfH
            val yInner = if (top) layerGap else -layerGap
            val yMin = min(yOuter, yInner)
            val yMax = max(yOuter, yInner)
            val p0 = boundary(a0)
            val p1 = boundary(a1)

            val stickers = ArrayList<Sticker3D>()
            val faceY = if (top) halfH + 0.012f else -halfH - 0.012f
            val faceNormal = if (top) V3.Y else -V3.Y
            val faceColor = if (top) CubeColors.WHITE else CubeColors.YELLOW
            val facePoly = listOf(V3(0f, faceY, 0f), V3(p0.x, faceY, p0.z), V3(p1.x, faceY, p1.z))
            val faceInset = insetPoints(facePoly, 0.925f)
            stickers.add(Sticker3D(faceColor, false, faceNormal, flatVerts(*faceInset.toTypedArray()), faceNormal))

            val n = faceNormalAt(centerDeg)
            val pA = boundary(a0)
            val pB = boundary(a1)
            val yA = if (top) layerGap + 0.075f else -halfH + 0.055f
            val yB = if (top) halfH - 0.055f else -layerGap - 0.075f
            val yLo = min(yA, yB)
            val yHi = max(yA, yB)
            val quad = listOf(
                V3(pA.x, yLo, pA.z),
                V3(pB.x, yLo, pB.z),
                V3(pB.x, yHi, pB.z),
                V3(pA.x, yHi, pA.z)
            )
            val inset = insetPoints(quad, 0.93f).map { it + n * 0.010f }
            stickers.add(Sticker3D(sideColor(n), false, n, flatVerts(*inset.toTypedArray()), n))

            val body = ArrayList<BodyPoly>()
            fun addBody(points: List<V3>, normal: V3) {
                body.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(*points.toTypedArray()), normal))
            }
            addBody(
                listOf(V3(0f, yMax, 0f), V3(p0.x, yMax, p0.z), V3(p1.x, yMax, p1.z)),
                V3.Y
            )
            addBody(
                listOf(V3(0f, yMin, 0f), V3(p0.x, yMin, p0.z), V3(p1.x, yMin, p1.z)),
                -V3.Y
            )
            addBody(
                listOf(
                    V3(p0.x, yMax, p0.z), V3(p1.x, yMax, p1.z),
                    V3(p1.x, yMin, p1.z), V3(p0.x, yMin, p0.z)
                ),
                n
            )
            for (ang in listOf(a0, a1)) {
                val p = boundary(ang)
                val rad = Math.toRadians(ang.toDouble()).toFloat()
                val cutNormal = V3(-sin(rad), 0f, cos(rad))
                addBody(
                    listOf(
                        V3(0f, yMax, 0f), V3(p.x, yMax, p.z),
                        V3(p.x, yMin, p.z), V3(0f, yMin, 0f)
                    ),
                    cutNormal
                )
            }

            val pieceCenter = V3(
                (p0.x + p1.x) / 3f,
                (yMin + yMax) * 0.5f,
                (p0.z + p1.z) / 3f
            )
            addPiece(pieceCenter, stickers, body)
        }

        for (k in 0 until 12) {
            val deg = k * 30f
            addLayerPiece(true, deg)
            addLayerPiece(false, deg)
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 64

    override fun isSolved(): Boolean = solvedByFaces()

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        val layerAngles = floatArrayOf(-90f, -60f, -30f, 30f, 60f, 90f)
        var guard = 0
        while (out.size < count && guard < count * 30) {
            guard++
            if (rnd.nextFloat() < 0.34f) {
                val slash = MoveSpec(Square1Puzzle.SLICE_AXIS, 180f, SelectMode.DOT_ABOVE, 0f)
                if (out.lastOrNull()?.sameSelection(slash) == true) continue
                out.add(slash)
            } else {
                val top = rnd.nextBoolean()
                val angle = layerAngles[rnd.nextInt(layerAngles.size)]
                val mode = if (top) SelectMode.DOT_ABOVE else SelectMode.DOT_BELOW
                val move = MoveSpec(V3.Y, angle, mode, 0f)
                val last = out.lastOrNull()
                if (last != null && last.sameSelection(move) &&
                    abs(normalizeAngle(last.angleDeg + angle)) < 0.02f
                ) continue
                out.add(move)
            }
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        if (abs(dragScreen.y) > abs(dragScreen.x) * 1.15f) {
            return MoveSpec(Square1Puzzle.SLICE_AXIS, 180f, SelectMode.DOT_ABOVE, 0f)
        }
        val top = hit.piece.center.y > 0f
        val raw = signedAngle(V3.Y, hit.point, 30f, dragScreen, projectDelta)
        return MoveSpec(V3.Y, raw, if (top) SelectMode.DOT_ABOVE else SelectMode.DOT_BELOW, 0f)
    }
}

/** Skewb Diamond：正八面体，6 个四色角块 + 8 个单色面心块，绕 8 个面法向 120° 切转。 */
class SkewbDiamondPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class FaceMove(val axis: V3, val threshold: Float)

    private val faceMoves: List<FaceMove>

    init {
        val oct = arrayOf(
            V3(1f, 0f, 0f), V3(-1f, 0f, 0f),
            V3(0f, 1f, 0f), V3(0f, -1f, 0f),
            V3(0f, 0f, 1f), V3(0f, 0f, -1f)
        )
        val palette = intArrayOf(
            CubeColors.RED, CubeColors.ORANGE, CubeColors.GREEN, CubeColors.BLUE,
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.CYAN, CubeColors.PINK
        )
        val vertexStickers = Array(6) { ArrayList<Sticker3D>() }
        val faceStickers = Array(8) { ArrayList<Sticker3D>() }
        val normals = ArrayList<V3>()
        val lift = 0.012f

        fun vertexId(p: V3): Int = when {
            abs(p.x) > 0.5f -> if (p.x > 0f) 0 else 1
            abs(p.y) > 0.5f -> if (p.y > 0f) 2 else 3
            else -> if (p.z > 0f) 4 else 5
        }

        fun addTri(list: MutableList<Sticker3D>, a: V3, b: V3, c: V3, n: V3, color: Int) {
            val cen = (a + b + c) * (1f / 3f)
            fun pt(p: V3) = cen + (p - cen) * 0.86f + n * lift
            list.add(Sticker3D(color, false, n, flatVerts(pt(a), pt(b), pt(c)), n))
        }

        for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
            val fi = faceStickers.indexOfFirst { it.isEmpty() }
            val n = V3(sx, sy, sz).norm()
            var A = V3(sx, 0f, 0f)
            var B = V3(0f, sy, 0f)
            var C = V3(0f, 0f, sz)
            if ((((B - A) cross (C - A)) dot n) < 0f) {
                val tmp = B; B = C; C = tmp
            }
            normals.add(n)
            val mAB = V3.lerp(A, B, 0.5f)
            val mBC = V3.lerp(B, C, 0.5f)
            val mCA = V3.lerp(C, A, 0.5f)
            val color = palette[fi % palette.size]
            addTri(vertexStickers[vertexId(A)], A, mAB, mCA, n, color)
            addTri(vertexStickers[vertexId(B)], B, mBC, mAB, n, color)
            addTri(vertexStickers[vertexId(C)], C, mCA, mBC, n, color)
            addTri(faceStickers[fi], mAB, mBC, mCA, n, color)
            staticBody.add(
                BodyPoly(
                    CubeColors.DARK_BODY,
                    flatVerts(A + n * 0.002f, B + n * 0.002f, C + n * 0.002f),
                    n
                )
            )
        }
        faceNormals = normals
        for (i in 0 until 6) makePieceFromStickers(vertexStickers[i])
        for (i in 0 until 8) makePieceFromStickers(faceStickers[i])
        computeHalfExtent()

        faceMoves = normals.map { n ->
            val dots = pieces.map { it.initCenter dot n }.sortedDescending()
            FaceMove(n, (dots[6] + dots[7]) * 0.5f)
        }
    }

    override fun suggestedScrambleCount(): Int = 52

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastAxis = -1
        while (out.size < count) {
            val ai = rnd.nextInt(faceMoves.size)
            if (ai == lastAxis) continue
            val fm = faceMoves[ai]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(fm.axis, angle, SelectMode.DOT_ABOVE, fm.threshold))
            lastAxis = ai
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

/**
 * Skewb Ultimate：正十二面体版 Skewb。
 * 8 个三色角块 + 6 个四色棱块（各 4 个面片），共 48 张贴纸；12 个面每面 4 片。
 * 几何按内接立方体的 12 条棱与正十二面体的 12 个面一一对应来切分，保证 120° 切转仍是封闭正十二面体。
 */
class SkewbUltimatePuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class FaceInfo(val normal: V3, val ids: IntArray, val points: Array<V3>)
    private data class PolyData(val faceIdx: Int, val pieceKey: String, val points: List<V3>, val colorKey: String)
    private data class AxisMove(val axis: V3, val threshold: Float)

    private val axisMoves: List<AxisMove>

    init {
        val phi = (1f + sqrt(5f)) * 0.5f
        val ip = 1f / phi
        val dv = ArrayList<V3>()
        for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
            dv.add(V3(sx, sy, sz))
        }
        for (s1 in arrayOf(-1f, 1f)) for (s2 in arrayOf(-1f, 1f)) {
            dv.add(V3(0f, s1 * ip, s2 * phi))
            dv.add(V3(s1 * ip, s2 * phi, 0f))
            dv.add(V3(s2 * phi, 0f, s1 * ip))
        }
        val cubeIds = (0 until 8).toHashSet()

        val normalsRaw = ArrayList<V3>()
        for (s1 in arrayOf(-1f, 1f)) for (s2 in arrayOf(-1f, 1f)) {
            normalsRaw.add(V3(0f, s1 * phi, s2))
            normalsRaw.add(V3(s1, 0f, s2 * phi))
            normalsRaw.add(V3(s1 * phi, s2, 0f))
        }
        val facesList = ArrayList<FaceInfo>()
        for (nr in normalsRaw) {
            val n = nr.norm()
            val dots = dv.map { it dot n }
            val maxDot = dots.maxOrNull() ?: continue
            val topIds = dots.indices.filter { abs(dots[it] - maxDot) < 0.02f }
            if (topIds.size != 5) continue
            val center = topIds.map { dv[it] }.reduce { a, b -> a + b } * (1f / 5f)
            var ref = dv[topIds[0]] - center
            ref = ref - n * (ref dot n)
            val e1 = ref.norm()
            val e2 = n cross e1
            val sorted = topIds.sortedBy { id ->
                val d = dv[id] - center
                atan2((d dot e2).toDouble(), (d dot e1).toDouble())
            }
            facesList.add(FaceInfo(n, sorted.toIntArray(), sorted.map { dv[it] }.toTypedArray()))
        }
        facesList.sortBy { it.normal.x * 100f + it.normal.y * 10f + it.normal.z }
        faceNormals = facesList.map { it.normal }

        fun centroid(poly: List<V3>): V3 = poly.reduce { a, b -> a + b } * (1f / poly.size)

        fun faceCenterIndex(axis: Int, sign: Int): Int = when (axis) {
            0 -> if (sign > 0) 0 else 1
            1 -> if (sign > 0) 2 else 3
            else -> if (sign > 0) 4 else 5
        }

        fun ckey(p1: V3, p2: V3): String {
            fun vk(p: V3) = "${p.x.toInt()},${p.y.toInt()},${p.z.toInt()}"
            val a = vk(p1); val b = vk(p2)
            val e = listOf(a, b).sorted().joinToString("|")
            val o = listOf(vk(p1 * -1f), vk(p2 * -1f)).sorted().joinToString("|")
            return if (e <= o) e else o
        }

        val polys = ArrayList<PolyData>()
        for ((fi, face) in facesList.withIndex()) {
            val ordered = face.ids
            var start = -1
            for (k in 0 until 5) {
                val a = ordered[k]
                val c = ordered[(k + 1) % 5]
                val b = ordered[(k + 2) % 5]
                val d = ordered[(k + 3) % 5]
                val e = ordered[(k + 4) % 5]
                if (a in cubeIds && b in cubeIds && c !in cubeIds && d !in cubeIds && e !in cubeIds) {
                    start = k
                    break
                }
            }
            if (start < 0) continue
            val g = IntArray(5) { ordered[(start + it) % 5] }
            val A = dv[g[0]]; val C = dv[g[1]]; val B = dv[g[2]]; val D = dv[g[3]]; val E = dv[g[4]]
            val mAC = V3.lerp(A, C, 0.5f)
            val mCB = V3.lerp(C, B, 0.5f)
            val mBD = V3.lerp(B, D, 0.5f)
            val mEA = V3.lerp(E, A, 0.5f)
            val Qa = V3.lerp(A, B, 0.35f)
            val Qb = V3.lerp(B, A, 0.35f)
            val polyA = listOf(A, mAC, Qa, mEA)
            val polyB = listOf(B, mBD, Qb, mCB)
            val polyC = listOf(mAC, C, mCB, Qb, Qa)
            val polyD = listOf(Qa, Qb, mBD, D, E, mEA)

            val shared = (0 until 3).filter { abs(A.get(it) - B.get(it)) < 0.1f }
            if (shared.size != 2) continue
            val f1 = faceCenterIndex(shared[0], if (A.get(shared[0]) > 0f) 1 else -1)
            val f2 = faceCenterIndex(shared[1], if (A.get(shared[1]) > 0f) 1 else -1)
            fun centerVec(idx: Int): V3 = when (idx) {
                0 -> V3.X; 1 -> -V3.X; 2 -> V3.Y; 3 -> -V3.Y; 4 -> V3.Z; else -> -V3.Z
            }
            val cC = centroid(polyC)
            val cD = centroid(polyD)
            val v1 = centerVec(f1); val v2 = centerVec(f2)
            val d1 = (cC dot v1) + (cD dot v2)
            val d2 = (cC dot v2) + (cD dot v1)
            val smallFace: Int
            val largeFace: Int
            if (d1 >= d2) { smallFace = f1; largeFace = f2 } else { smallFace = f2; largeFace = f1 }

            val colorKey = ckey(A, B)
            polys.add(PolyData(fi, "c${g[0]}", polyA, colorKey))
            polys.add(PolyData(fi, "c${g[2]}", polyB, colorKey))
            polys.add(PolyData(fi, "e$smallFace", polyC, colorKey))
            polys.add(PolyData(fi, "e$largeFace", polyD, colorKey))
        }

        val colorKeys = polys.map { it.colorKey }.distinct().sorted()
        val palette = intArrayOf(
            CubeColors.RED, CubeColors.ORANGE, CubeColors.WHITE,
            CubeColors.YELLOW, CubeColors.GREEN, CubeColors.BLUE
        )
        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f
        for (pd in polys) {
            val face = facesList[pd.faceIdx]
            val n = face.normal
            val cen = centroid(pd.points)
            val pts = pd.points.map { cen + (it - cen) * 0.94f + n * lift }
            val color = palette[colorKeys.indexOf(pd.colorKey) % palette.size]
            val s = Sticker3D(color, false, n, flatVerts(*pts.toTypedArray()), n)
            groups.getOrPut(pd.pieceKey) { ArrayList() }.add(s)
        }
        for (list in groups.values) makePieceFromStickers(list)

        for (face in facesList) {
            staticBody.add(
                BodyPoly(
                    CubeColors.DARK_BODY,
                    flatVerts(*face.points.map { it + face.normal * 0.002f }.toTypedArray()),
                    face.normal
                )
            )
        }
        computeHalfExtent()

        axisMoves = ArrayList<AxisMove>().apply {
            for (sx in arrayOf(-1f, 1f)) for (sy in arrayOf(-1f, 1f)) for (sz in arrayOf(-1f, 1f)) {
                val axis = V3(sx, sy, sz).norm()
                val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
                if (dots.size >= 8) add(AxisMove(axis, (dots[6] + dots[7]) * 0.5f))
            }
        }
    }

    private fun V3.get(i: Int): Float = when (i) { 0 -> x; 1 -> y; else -> z }

    override fun suggestedScrambleCount(): Int = 60

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastAxis = -1
        while (out.size < count) {
            val ai = rnd.nextInt(axisMoves.size)
            if (ai == lastAxis) continue
            val am = axisMoves[ai]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(am.axis, angle, SelectMode.DOT_ABOVE, am.threshold))
            lastAxis = ai
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val v = hit.point
        val target = V3(
            if (v.x >= 0f) 1f else -1f,
            if (v.y >= 0f) 1f else -1f,
            if (v.z >= 0f) 1f else -1f
        ).norm()
        var best = axisMoves[0]
        var bestDot = -Float.MAX_VALUE
        for (am in axisMoves) {
            val d = am.axis dot target
            if (d > bestDot) { bestDot = d; best = am }
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}

/**
 * Master Pyraminx 大师金字塔：四层正四面体，每面 16 块小三角贴纸，共 30 个可操作块、64 张贴纸。
 * 每个顶角可分别转 1 层（尖）、2 层（浅切）、3 层（宽切），各 120°。
 */
class MasterPyraminxPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class VertexMove(val axis: V3, val thresholds: FloatArray)

    private val vertexMoves: List<VertexMove>

    init {
        val verts = arrayOf(
            V3(1f, 1f, 1f),
            V3(1f, -1f, -1f),
            V3(-1f, 1f, -1f),
            V3(-1f, -1f, 1f)
        )
        val colors = intArrayOf(CubeColors.RED, CubeColors.GREEN, CubeColors.BLUE, CubeColors.YELLOW)
        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val normals = ArrayList<V3>()
        val lift = 0.012f

        fun edgeKey(prefix: String, a: Int, b: Int): String {
            val lo = min(a, b); val hi = max(a, b)
            return "${prefix}${lo}_$hi"
        }

        for (k in 0 until 4) {
            val ids = (0 until 4).filter { it != k }
            var g0 = ids[0]; var g1 = ids[1]; var g2 = ids[2]
            var p0 = verts[g0]; var p1 = verts[g1]; var p2 = verts[g2]
            var n = ((p1 - p0) cross (p2 - p0)).norm()
            val fc = (p0 + p1 + p2) * (1f / 3f)
            if ((n dot fc) < 0f) {
                val tp = p1; p1 = p2; p2 = tp
                val tg = g1; g1 = g2; g2 = tg
                n = -n
            }
            normals.add(n)
            val g = intArrayOf(g0, g1, g2)
            fun grid(i: Int, j: Int): V3 = p0 + (p1 - p0) * (i / 4f) + (p2 - p0) * (j / 4f)
            fun addTri(a: V3, b: V3, c: V3, groupKey: String) {
                val cen = (a + b + c) * (1f / 3f)
                fun pt(p: V3) = cen + (p - cen) * 0.86f + n * lift
                val s = Sticker3D(colors[k], false, n, flatVerts(pt(a), pt(b), pt(c)), n)
                groups.getOrPut(groupKey) { ArrayList() }.add(s)
            }
            fun wingKey(la: Int, lb: Int, lNear: Int): String =
                edgeKey("w", g[la], g[lb]) + "_" + g[lNear]
            fun midgeKey(la: Int, lb: Int): String = edgeKey("m", g[la], g[lb])

            // 朝上小三角
            for (i in 0..3) for (j in 0..(3 - i)) {
                val key = when {
                    i == 0 && j == 0 -> "t${g[0]}"
                    i == 3 && j == 0 -> "t${g[1]}"
                    i == 0 && j == 3 -> "t${g[2]}"
                    i == 1 && j == 0 -> wingKey(0, 1, 0)
                    i == 2 && j == 0 -> wingKey(0, 1, 1)
                    i == 0 && j == 1 -> wingKey(0, 2, 0)
                    i == 0 && j == 2 -> wingKey(0, 2, 2)
                    i == 2 && j == 1 -> wingKey(1, 2, 1)
                    i == 1 && j == 2 -> wingKey(1, 2, 2)
                    i == 1 && j == 1 -> "f$k"
                    else -> continue
                }
                addTri(grid(i, j), grid(i + 1, j), grid(i, j + 1), key)
            }
            // 朝下小三角
            for (i in 0..2) for (j in 0..(2 - i)) {
                val key = when {
                    i == 0 && j == 0 -> "c${g[0]}"
                    i == 2 && j == 0 -> "c${g[1]}"
                    i == 0 && j == 2 -> "c${g[2]}"
                    i == 1 && j == 0 -> midgeKey(0, 1)
                    i == 0 && j == 1 -> midgeKey(0, 2)
                    i == 1 && j == 1 -> midgeKey(1, 2)
                    else -> continue
                }
                addTri(grid(i + 1, j), grid(i, j + 1), grid(i + 1, j + 1), key)
            }
            staticBody.add(
                BodyPoly(CubeColors.DARK_BODY, flatVerts(p0 + n * 0.002f, p1 + n * 0.002f, p2 + n * 0.002f), n)
            )
        }
        faceNormals = normals
        for (list in groups.values) makePieceFromStickers(list)
        computeHalfExtent()

        vertexMoves = ArrayList<VertexMove>().apply {
            for (i in 0 until 4) {
                val axis = verts[i].norm()
                val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
                val thresholds = floatArrayOf(
                    (dots[0] + dots[1]) * 0.5f,
                    (dots[4] + dots[5]) * 0.5f,
                    (dots[13] + dots[14]) * 0.5f
                )
                add(VertexMove(axis, thresholds))
            }
        }
    }

    override fun suggestedScrambleCount(): Int = 72

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var guard = 0
        while (out.size < count && guard < count * 10 + 32) {
            guard++
            val vi = rnd.nextInt(vertexMoves.size)
            val depth = when (rnd.nextInt(5)) {
                0 -> 0
                1, 2 -> 1
                else -> 2
            }
            val vm = vertexMoves[vi]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            val move = MoveSpec(vm.axis, angle, SelectMode.DOT_ABOVE, vm.thresholds[depth])
            if (out.lastOrNull()?.sameSelection(move) == true) continue
            out.add(move)
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var best = vertexMoves[0]
        var bestScore = -Float.MAX_VALUE
        for (vm in vertexMoves) {
            val d = hit.point dot vm.axis
            if (d > bestScore) { bestScore = d; best = vm }
        }
        val d = hit.piece.center dot best.axis
        val threshold = when {
            d > best.thresholds[0] -> best.thresholds[0]
            d > best.thresholds[1] -> best.thresholds[1]
            else -> best.thresholds[2]
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, threshold)
    }
}