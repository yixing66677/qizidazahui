package com.example.xiangqi.games.rubik3d

import java.util.Random
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class CubeShape { NORMAL, MIRROR, FISHER, AXIS, WINDMILL, GHOST, BUMP }

private data class BoxSpec(val center: V3, val half: V3, val rotAxis: V3?, val rotDeg: Float)

open class CubeLikePuzzle(
    key: String,
    title: String,
    val nx: Int,
    val ny: Int,
    val nz: Int,
    val shape: CubeShape,
    val allowedAxes: List<Int>,
    private val uniformColor: Int? = null
) : Puzzle3D(key, title) {

    private data class FaceDef(val n: V3, val color: Int)

    private val faces: List<FaceDef> = listOf(
        FaceDef(V3.X, CubeColors.RED),
        FaceDef(-V3.X, CubeColors.ORANGE),
        FaceDef(V3.Y, CubeColors.WHITE),
        FaceDef(-V3.Y, CubeColors.YELLOW),
        FaceDef(V3.Z, CubeColors.GREEN),
        FaceDef(-V3.Z, CubeColors.BLUE)
    )

    private val layerValues: Map<Int, List<Float>>
    // 异形三阶的面心块固定在轴心上，中间层不该像普通立方那样连中心块一起搬走；
    // 只允许真正的外层转动（2×2 本来就没有中间层；3×3 的层坐标 0 即中间层）。
    val locksMiddleSlice: Boolean = shape != CubeShape.NORMAL

    init {
        val includeBody = nx * ny * nz <= 280
        for (ix in 0 until nx) for (iy in 0 until ny) for (iz in 0 until nz) {
            val onSurface = ix == 0 || ix == nx - 1 || iy == 0 || iy == ny - 1 || iz == 0 || iz == nz - 1
            if (!onSurface) continue
            val lc = V3(
                ix - (nx - 1) * 0.5f,
                iy - (ny - 1) * 0.5f,
                iz - (nz - 1) * 0.5f
            )
            val spec = boxSpec(ix, iy, iz, lc)
            val rad = Math.toRadians(spec.rotDeg.toDouble()).toFloat()
            val cosA = cos(rad)
            val sinA = sin(rad)
            fun toWorld(local: V3): V3 {
                val rotated = if (spec.rotAxis == null) local else rotateVec(local, spec.rotAxis, cosA, sinA)
                return rotated + spec.center
            }
            fun rotNormal(n: V3): V3 = if (spec.rotAxis == null) n else rotateVec(n, spec.rotAxis, cosA, sinA)

            val body = ArrayList<BodyPoly>()
            if (includeBody) {
                val hx = spec.half.x; val hy = spec.half.y; val hz = spec.half.z
                fun addBody(pts: Array<V3>, n: V3) {
                    val world = FloatArray(pts.size * 3)
                    for ((i, p) in pts.withIndex()) {
                        val w = toWorld(p)
                        world[i * 3] = w.x; world[i * 3 + 1] = w.y; world[i * 3 + 2] = w.z
                    }
                    body.add(BodyPoly(CubeColors.DARK_BODY, world, rotNormal(n)))
                }
                addBody(arrayOf(V3(hx, -hy, -hz), V3(hx, hy, -hz), V3(hx, hy, hz), V3(hx, -hy, hz)), V3.X)
                addBody(arrayOf(V3(-hx, -hy, hz), V3(-hx, hy, hz), V3(-hx, hy, -hz), V3(-hx, -hy, -hz)), -V3.X)
                addBody(arrayOf(V3(-hx, hy, -hz), V3(hx, hy, -hz), V3(hx, hy, hz), V3(-hx, hy, hz)), V3.Y)
                addBody(arrayOf(V3(-hx, -hy, hz), V3(hx, -hy, hz), V3(hx, -hy, -hz), V3(-hx, -hy, -hz)), -V3.Y)
                addBody(arrayOf(V3(-hx, -hy, hz), V3(hx, -hy, hz), V3(hx, hy, hz), V3(-hx, hy, hz)), V3.Z)
                addBody(arrayOf(V3(hx, -hy, -hz), V3(-hx, -hy, -hz), V3(-hx, hy, -hz), V3(hx, hy, -hz)), -V3.Z)
            }

            val stickers = ArrayList<Sticker3D>()
            val minHalf = min(spec.half.x, min(spec.half.y, spec.half.z))
            val margin = min(0.074f, minHalf * 0.14f)
            val lift = 0.012f

            fun addSticker(n: V3) {
                val (u, v, fullHu, fullHv, faceCenter) = when {
                    abs(n.x) > 0.5f -> FaceFrame(V3.Z, V3.Y, spec.half.z, spec.half.y, V3(n.x * spec.half.x, 0f, 0f))
                    abs(n.y) > 0.5f -> FaceFrame(V3.X, V3.Z, spec.half.x, spec.half.z, V3(0f, n.y * spec.half.y, 0f))
                    else -> FaceFrame(V3.X, V3.Y, spec.half.x, spec.half.y, V3(0f, 0f, n.z * spec.half.z))
                }
                val hu = fullHu - margin
                val hv = fullHv - margin
                val c = faceCenter + n * lift
                val p0 = c - u * hu - v * hv
                val p1 = c + u * hu - v * hv
                val p2 = c + u * hu + v * hv
                val p3 = c - u * hu + v * hv
                val w0 = toWorld(p0); val w1 = toWorld(p1); val w2 = toWorld(p2); val w3 = toWorld(p3)
                val verts = flatVerts(w0, w1, w2, w3)
                val color = uniformColor ?: faceColor(n)
                stickers.add(Sticker3D(color, true, n, verts, rotNormal(n)))

                if (!includeBody) {
                    // 高阶魔方没有逐块实体，只为每张贴纸补一块整格深色背板（与贴纸同属该零件，转动时一起走）。
                    // 背板铺到格子边界、贴在贴纸后方，封住相邻面之间的缝，避免俯视/仰视时从缝隙透出侧面贴纸颜色。
                    val b0 = toWorld(faceCenter - u * fullHu - v * fullHv)
                    val b1 = toWorld(faceCenter + u * fullHu - v * fullHv)
                    val b2 = toWorld(faceCenter + u * fullHu + v * fullHv)
                    val b3 = toWorld(faceCenter - u * fullHu + v * fullHv)
                    body.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(b0, b1, b2, b3), rotNormal(n)))
                }
            }

            if (ix == nx - 1) addSticker(V3.X)
            if (ix == 0) addSticker(-V3.X)
            if (iy == ny - 1) addSticker(V3.Y)
            if (iy == 0) addSticker(-V3.Y)
            if (iz == nz - 1) addSticker(V3.Z)
            if (iz == 0) addSticker(-V3.Z)

            addPiece(lc, stickers, body)
        }

        // 高阶只画贴纸，中间放一块略小的深色实体芯，转动时缝隙看起来是实心塑料。
        if (shape == CubeShape.NORMAL && !includeBody) {
            val hx = nx * 0.5f * 0.965f
            val hy = ny * 0.5f * 0.965f
            val hz = nz * 0.5f * 0.965f
            val c = V3.ZERO
            addQuadBody(staticBody, V3(hx, 0f, 0f), V3.Z, V3.Y, hz, hy, V3.X, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(-hx, 0f, 0f), V3.Z, V3.Y, hz, hy, -V3.X, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, hy, 0f), V3.X, V3.Z, hx, hz, V3.Y, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, -hy, 0f), V3.X, V3.Z, hx, hz, -V3.Y, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, 0f, hz), V3.X, V3.Y, hx, hy, V3.Z, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, 0f, -hz), V3.X, V3.Y, hx, hy, -V3.Z, CubeColors.DARK_BODY)
        }

        faceNormals = faces.map { it.n }
        solvedByPosition = shape == CubeShape.MIRROR || shape == CubeShape.GHOST
        computeHalfExtent()

        val values = HashMap<Int, MutableList<Float>>()
        for (a in allowedAxes) {
            val axis = V3.axis(a)
            val list = ArrayList<Float>()
            for (p in pieces) {
                val v = p.initCenter dot axis
                if (list.none { abs(it - v) < 0.05f }) list.add(v)
            }
            list.sort()
            values[a] = list
        }
        layerValues = values
    }

    private data class FaceFrame(val u: V3, val v: V3, val hu: Float, val hv: Float, val center: V3)

    private fun faceColor(n: V3): Int = when {
        n.x > 0.5f -> CubeColors.RED
        n.x < -0.5f -> CubeColors.ORANGE
        n.y > 0.5f -> CubeColors.WHITE
        n.y < -0.5f -> CubeColors.YELLOW
        n.z > 0.5f -> CubeColors.GREEN
        else -> CubeColors.BLUE
    }

    private fun hash01(seed: Int, k: Int): Float {
        var x = seed * 1103515245 + k * 12345
        x = x xor (x ushr 16)
        x *= 0x7feb352d
        x = x xor (x ushr 15)
        val m = (x and 0x7FFF)
        return m / 16383.5f - 1f
    }

    private fun boxSpec(ix: Int, iy: Int, iz: Int, lc: V3): BoxSpec {
        return when (shape) {
            CubeShape.NORMAL -> BoxSpec(lc, V3(0.5f, 0.5f, 0.5f), null, 0f)
            CubeShape.MIRROR -> {
                // 每个块的真实几何必须留在自己的逻辑格（±0.5）内：旋转层时格子互相交换，
                // 盒子一旦越界就会在转几步后穿进相邻块。用三档“厚薄”表现镜面块的大小差异。
                fun halfOf(idx: Int, n: Int): Float = if (n <= 2) {
                    if (idx == 0) 0.43f else 0.47f
                } else {
                    when (idx) {
                        0 -> 0.41f
                        1 -> 0.45f
                        else -> 0.48f
                    }
                }
                BoxSpec(
                    lc,
                    V3(halfOf(ix, nx), halfOf(iy, ny), halfOf(iz, nz)),
                    null, 0f
                )
            }
            CubeShape.FISHER -> {
                // 45° 旋转块的半对角线要严格小于 0.5，否则相邻两格会互相咬进去。
                if (nx == 2 && ny == 2 && nz == 2) {
                    if (iy == 1) BoxSpec(lc, V3(0.32f, 0.48f, 0.32f), V3.Y, 45f)
                    else BoxSpec(lc, V3(0.48f, 0.48f, 0.48f), null, 0f)
                } else {
                    if (iy != 1) BoxSpec(lc, V3(0.32f, 0.48f, 0.32f), V3.Y, 45f)
                    else BoxSpec(lc, V3(0.48f, 0.48f, 0.48f), null, 0f)
                }
            }
            CubeShape.WINDMILL -> {
                if (iy == 1) BoxSpec(lc, V3(0.32f, 0.48f, 0.32f), V3.Y, 45f)
                else BoxSpec(lc, V3(0.48f, 0.48f, 0.48f), null, 0f)
            }
            CubeShape.AXIS -> {
                val seed = ix * 73856093 xor iy * 19349663 xor iz * 83492791
                val offScale = 0.018f
                val half = V3(
                    0.37f + 0.07f * abs(hash01(seed, 1)),
                    0.37f + 0.07f * abs(hash01(seed, 2)),
                    0.37f + 0.07f * abs(hash01(seed, 3))
                )
                val off = V3(
                    hash01(seed, 4) * offScale,
                    hash01(seed, 5) * offScale,
                    hash01(seed, 6) * offScale
                )
                BoxSpec(lc + off, half, null, 0f)
            }
            CubeShape.GHOST -> {
                val seed = ix * 83492791 xor iy * 73856093 xor iz * 26544357
                val offScale = 0.018f
                val half = V3(
                    0.33f + 0.11f * abs(hash01(seed, 11)),
                    0.33f + 0.11f * abs(hash01(seed, 12)),
                    0.33f + 0.11f * abs(hash01(seed, 13))
                )
                val off = V3(
                    hash01(seed, 14) * offScale,
                    hash01(seed, 15) * offScale,
                    hash01(seed, 16) * offScale
                )
                BoxSpec(lc + off, half, null, 0f)
            }
            CubeShape.BUMP -> {
                val seed = ix * 26544357 xor iy * 83492791 xor iz * 73856093
                val lift = 0.030f * abs(hash01(seed, 31))
                var hx = 0.39f + lift * abs(hash01(seed, 32))
                var hy = 0.39f + lift * abs(hash01(seed, 33))
                var hz = 0.39f + lift * abs(hash01(seed, 34))
                // 面心比周围略凸，但半边长 + 偏移量仍不超过 0.48，避免不同格子互穿。
                val nonZero = abs(lc.x) + abs(lc.y) + abs(lc.z)
                if (nonZero < 1.5f) {
                    when {
                        abs(lc.x) > 0.5f -> hx = 0.47f
                        abs(lc.y) > 0.5f -> hy = 0.47f
                        else -> hz = 0.47f
                    }
                }
                val off = V3(
                    hash01(seed, 35) * 0.018f,
                    hash01(seed, 36) * 0.018f,
                    hash01(seed, 37) * 0.018f
                )
                BoxSpec(lc + off, V3(hx, hy, hz), null, 0f)
            }
        }
    }

    /** 当前轴允许的旋转步长：截面是正方形才能 90° 转，长方形截面只能翻 180°。 */
    fun maxAngleForAxis(ai: Int): Float {
        val dims = intArrayOf(nx, ny, nz)
        val a = dims[(ai + 1) % 3]
        val b = dims[(ai + 2) % 3]
        return if (a == b) 90f else 180f
    }

    override fun suggestedScrambleCount(): Int {
        val m = max(nx, max(ny, nz))
        if (shape != CubeShape.NORMAL) {
            // 3×3 异形与 3×3 同构；单轴长方体每层参与次数更多，避免只乱外层。
            return if (allowedAxes.size == 1) max(60, 20 * m) else 48
        }
        // 三阶及以上按 WCA 大魔方思路：阶数越高，打乱步数线性增加（32 阶 720 步）。
        return max(30, 24 * (m - 2))
    }

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        if (allowedAxes.isEmpty() || layerValues.isEmpty() || count <= 0) return out
        // 把每个轴上的每一层（含高阶的内层）放进一个袋子，每轮洗牌后依次取；
        // 这样打乱会均匀覆盖所有内层和外层，不会再只转外面几层。
        val cells = ArrayList<Pair<Int, Float>>()
        for (ai in allowedAxes) {
            val list = layerValues[ai] ?: continue
            for (v in list) {
                if (locksMiddleSlice && abs(v) < 0.05f) continue
                cells.add(ai to v)
            }
        }
        if (cells.isEmpty()) return out
        val bag = ArrayList<Pair<Int, Float>>(cells.size)
        var bagPos = 0
        fun nextCell(): Pair<Int, Float> {
            if (bagPos >= bag.size) {
                bag.clear()
                bag.addAll(cells)
                bag.shuffle(rnd)
                bagPos = 0
            }
            return bag[bagPos++]
        }
        var lastAi = -1
        var lastLayer = 0f
        var guard = 0
        while (out.size < count && guard < count * 8 + 32) {
            guard++
            val (ai, layer) = nextCell()
            if (ai == lastAi && abs(layer - lastLayer) < 1e-3f) continue
            val angle = if (maxAngleForAxis(ai) < 135f) {
                if (rnd.nextBoolean()) 90f else -90f
            } else {
                180f
            }
            out.add(MoveSpec(V3.axis(ai), angle, SelectMode.LAYER, layer))
            lastAi = ai
            lastLayer = layer
        }
        // 只有两层可转的长方体（如 2×3×3）：如果两层总转角相同，实际等于整块魔方整体旋转，
        // 六面仍各自纯色，看起来像没打乱。此时把最后一步反向，保证两层错开。
        if (allowedAxes.size == 1 && out.isNotEmpty()) {
            val ai = allowedAxes[0]
            val layers = layerValues[ai] ?: emptyList()
            if (layers.size == 2) {
                val totals = HashMap<Float, Float>()
                for (m in out) {
                    val key = layers.minByOrNull { abs(it - m.value) } ?: m.value
                    totals[key] = (totals[key] ?: 0f) + m.angleDeg
                }
                val t0 = normalizeAngle(totals[layers[0]] ?: 0f)
                val t1 = normalizeAngle(totals[layers[1]] ?: 0f)
                if (abs(normalizeAngle(t0 - t1)) < 0.02f) {
                    val last = out[out.lastIndex]
                    out[out.lastIndex] = last.copy(
                        angleDeg = if (last.angleDeg > 0f) -abs(last.angleDeg) else abs(last.angleDeg)
                    )
                }
            }
        }
        return out
    }

    override fun touchMove(
        hit: PickHit,
        dragScreen: V3,
        projectDelta: (point: V3, delta: V3) -> V3
    ): MoveSpec? {
        if (allowedAxes.isEmpty()) return null
        if (allowedAxes.size == 1) {
            val ai = allowedAxes[0]
            val axis = V3.axis(ai)
            val layer = hit.piece.center dot axis
            val ang = if (maxAngleForAxis(ai) > 135f) 180f
            else signedAngle(axis, hit.point, 90f, dragScreen, projectDelta)
            return MoveSpec(axis, ang, SelectMode.LAYER, layer)
        }
        val ln = hit.logicalNormal
        var bestAxis: V3? = null
        var bestAi = -1
        var bestScore = 0f
        for (ai in allowedAxes) {
            val a = V3.axis(ai)
            if (abs(a dot ln) > 0.45f) continue
            val vel = a cross hit.point
            val screenVel = projectDelta(hit.point, vel * 0.25f)
            val score = abs(screenVel dot dragScreen)
            if (score > bestScore) {
                bestScore = score
                bestAxis = a
                bestAi = ai
            }
        }
        if (bestAxis == null) {
            for (ai in allowedAxes) {
                val a = V3.axis(ai)
                if (abs(a dot ln) > 0.85f) continue
                val vel = a cross hit.point
                val screenVel = projectDelta(hit.point, vel * 0.25f)
                val score = abs(screenVel dot dragScreen)
                if (score > bestScore) {
                    bestScore = score
                    bestAxis = a
                    bestAi = ai
                }
            }
        }
        val axis = bestAxis ?: return null
        val layer = hit.piece.center dot axis
        if (locksMiddleSlice && abs(layer) < 0.05f) return null
        val ang = if (maxAngleForAxis(bestAi) > 135f) 180f
        else signedAngle(axis, hit.point, 90f, dragScreen, projectDelta)
        return MoveSpec(axis, ang, SelectMode.LAYER, layer)
    }
}

/**
 * Pyraminx 金字塔：正四面体，14 个真实零件：
 * 4 个尖角（3 贴纸）、4 个角轴中心块（3 贴纸，只能原地自转）、6 个棱块（2 贴纸）。
 * 每个面 9 个小三角 = 3 个尖角贴纸 + 3 个角轴中心贴纸 + 3 个棱贴纸。
 * 大转动绕某个顶角轴转 120°，一起带动该顶角的尖角、中心块和相邻 3 条棱；小转动只拧尖角。
 */
class PyraminxPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val vertexAxes: List<V3>
    private val capThresholds: FloatArray
    private val tipThresholds: FloatArray
    private val tipPieceIds: IntArray
    private val faceNormalsLocal = ArrayList<V3>()

    init {
        val verts = arrayOf(
            V3(1f, 1f, 1f),
            V3(1f, -1f, -1f),
            V3(-1f, 1f, -1f),
            V3(-1f, -1f, 1f)
        )
        val colors = intArrayOf(CubeColors.RED, CubeColors.GREEN, CubeColors.BLUE, CubeColors.YELLOW)
        val groups = LinkedHashMap<String, MutableList<Sticker3D>>()
        val lift = 0.012f

        fun edgeKey(a: Int, b: Int): String = "e${min(a, b)}_${max(a, b)}"

        for (k in 0 until 4) {
            val ids = (0 until 4).filter { it != k }
            val g = intArrayOf(ids[0], ids[1], ids[2])
            var p0 = verts[g[0]]; var p1 = verts[g[1]]; var p2 = verts[g[2]]
            var n = ((p1 - p0) cross (p2 - p0)).norm()
            val c = (p0 + p1 + p2) * (1f / 3f)
            if ((n dot c) < 0f) {
                val tp = p1; p1 = p2; p2 = tp
                val tg = g[1]; g[1] = g[2]; g[2] = tg
                n = -n
            }
            faceNormalsLocal.add(n)
            fun grid(i: Int, j: Int): V3 = p0 + (p1 - p0) * (i / 3f) + (p2 - p0) * (j / 3f)
            fun addTri(a: V3, b: V3, c0: V3, groupKey: String) {
                val cen = (a + b + c0) * (1f / 3f)
                fun inset(p: V3) = cen + (p - cen) * 0.84f + n * lift
                val s = Sticker3D(colors[k], false, n, flatVerts(inset(a), inset(b), inset(c0)), n)
                groups.getOrPut(groupKey) { ArrayList() }.add(s)
            }
            // 朝上小三角：3 个顶点尖角 + 3 条棱的中点
            for (i in 0..2) for (j in 0..(2 - i)) {
                val groupKey = when {
                    i == 0 && j == 0 -> "t${g[0]}"
                    i == 2 && j == 0 -> "t${g[1]}"
                    i == 0 && j == 2 -> "t${g[2]}"
                    i == 1 && j == 0 -> edgeKey(g[0], g[1])
                    i == 0 && j == 1 -> edgeKey(g[0], g[2])
                    i == 1 && j == 1 -> edgeKey(g[1], g[2])
                    else -> continue
                }
                addTri(grid(i, j), grid(i + 1, j), grid(i, j + 1), groupKey)
            }
            // 朝下小三角：每个顶点对应的角轴中心块贴纸
            for (i in 0..1) for (j in 0..(1 - i)) {
                val groupKey = when {
                    i == 0 && j == 0 -> "c${g[0]}"
                    i == 0 && j == 1 -> "c${g[2]}"
                    i == 1 && j == 0 -> "c${g[1]}"
                    else -> continue
                }
                addTri(grid(i + 1, j), grid(i, j + 1), grid(i + 1, j + 1), groupKey)
            }

            // 深色四面体底壳
            val darkPts = flatVerts(p0 + n * 0.002f, p1 + n * 0.002f, p2 + n * 0.002f)
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, darkPts, n))
        }
        faceNormals = faceNormalsLocal
        for ((_, list) in groups) makePieceFromStickers(list)

        vertexAxes = verts.map { it.norm() }
        capThresholds = FloatArray(4)
        tipThresholds = FloatArray(4)
        tipPieceIds = IntArray(4)
        for (k in 0 until 4) {
            val axis = vertexAxes[k]
            // 沿顶角轴从外到内：尖角、角轴中心块、3 条相邻棱；其余零件投影都为负。
            val ranked = pieces.sortedByDescending { it.initCenter dot axis }
            tipPieceIds[k] = ranked[0].id
            tipThresholds[k] = ((ranked[0].initCenter dot axis) + (ranked[1].initCenter dot axis)) * 0.5f
            capThresholds[k] = ((ranked[4].initCenter dot axis) + (ranked[5].initCenter dot axis)) * 0.5f
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 50

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var guard = 0
        while (out.size < count && guard < count * 12 + 32) {
            guard++
            val ai = rnd.nextInt(4)
            val tipOnly = rnd.nextInt(5) == 0
            val angle = if (rnd.nextBoolean()) 120f else -120f
            val threshold = if (tipOnly) tipThresholds[ai] else capThresholds[ai]
            val move = MoveSpec(vertexAxes[ai], angle, SelectMode.DOT_ABOVE, threshold)
            if (out.lastOrNull()?.sameSelection(move) == true) continue
            out.add(move)
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        var best = 0
        var bestScore = -Float.MAX_VALUE
        for (i in vertexAxes.indices) {
            val d = hit.point dot vertexAxes[i]
            if (d > bestScore) { bestScore = d; best = i }
        }
        val axis = vertexAxes[best]
        // 手指落在最尖的小角上才只拧尖角；落在中心块/棱块上则转整个顶角两层。
        val tipOnly = hit.piece.id == tipPieceIds[best]
        val threshold = if (tipOnly) tipThresholds[best] else capThresholds[best]
        val ang = signedAngle(axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(axis, ang, SelectMode.DOT_ABOVE, threshold)
    }
}

/** Skewb 斜转：8 个角块 + 6 个中心块，绕 4 条体对角线 120° 转动。 */
class SkewbPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val faceColors: Map<Int, Int> = mapOf(
        0 to CubeColors.RED, 1 to CubeColors.ORANGE,
        2 to CubeColors.WHITE, 3 to CubeColors.YELLOW,
        4 to CubeColors.GREEN, 5 to CubeColors.BLUE
    )
    private val faceNormalsList: List<V3>
    private val diagAxes: List<V3>

    init {
        val normals = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
        faceNormalsList = normals.toList()
        faceNormals = faceNormalsList
        val signs = arrayOf(-1f, 1f)

        fun addBoxShell(h: Float) {
            addQuadBody(staticBody, V3(h, 0f, 0f), V3.Z, V3.Y, h, h, V3.X, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(-h, 0f, 0f), V3.Z, V3.Y, h, h, -V3.X, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, h, 0f), V3.X, V3.Z, h, h, V3.Y, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, -h, 0f), V3.X, V3.Z, h, h, -V3.Y, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, 0f, h), V3.X, V3.Y, h, h, V3.Z, CubeColors.DARK_BODY)
            addQuadBody(staticBody, V3(0f, 0f, -h), V3.X, V3.Y, h, h, -V3.Z, CubeColors.DARK_BODY)
        }
        addBoxShell(0.97f)

        // 8 个角块，每个角块 3 张方形贴纸
        for (sx in signs) for (sy in signs) for (sz in signs) {
            val stickers = ArrayList<Sticker3D>()
            fun addCornerFace(fi: Int, n: V3, u: V3, v: V3, su: Float, sv: Float) {
                val hc = 0.31f
                val c = n * (1.012f) + u * (su * 0.57f) + v * (sv * 0.57f)
                val p0 = c - u * hc - v * hc
                val p1 = c + u * hc - v * hc
                val p2 = c + u * hc + v * hc
                val p3 = c - u * hc + v * hc
                stickers.add(Sticker3D(faceColors[fi]!!, true, n, flatVerts(p0, p1, p2, p3), n))
            }
            // +X / -X
            if (sx > 0) addCornerFace(0, V3.X, V3.Z, V3.Y, sz, sy)
            else addCornerFace(1, -V3.X, V3.Z, V3.Y, sz, sy)
            // +Y / -Y
            if (sy > 0) addCornerFace(2, V3.Y, V3.X, V3.Z, sx, sz)
            else addCornerFace(3, -V3.Y, V3.X, V3.Z, sx, sz)
            // +Z / -Z
            if (sz > 0) addCornerFace(4, V3.Z, V3.X, V3.Y, sx, sy)
            else addCornerFace(5, -V3.Z, V3.X, V3.Y, sx, sy)
            makePieceFromStickers(stickers)
        }

        // 6 个中心菱形贴纸
        for (fi in normals.indices) {
            val n = normals[fi]
            val (u, v) = when {
                abs(n.x) > 0.5f -> V3.Z to V3.Y
                abs(n.y) > 0.5f -> V3.X to V3.Z
                else -> V3.X to V3.Y
            }
            val c = n * 1.012f
            val r = 0.43f
            val p0 = c + u * r
            val p1 = c + v * r
            val p2 = c - u * r
            val p3 = c - v * r
            val s = Sticker3D(faceColors[fi]!!, true, n, flatVerts(p0, p1, p2, p3), n)
            makePieceFromStickers(arrayListOf(s))
        }

        diagAxes = ArrayList<V3>().apply {
            for (sx in signs) for (sy in signs) for (sz in signs) {
                add(V3(sx, sy, sz).norm())
            }
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 40

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        while (out.size < count) {
            val ai = rnd.nextInt(diagAxes.size)
            val angle = if (rnd.nextBoolean()) 120f else -120f
            val move = MoveSpec(diagAxes[ai], angle, SelectMode.DOT_ABOVE, 0f)
            if (out.lastOrNull()?.sameSelection(move) == true) continue
            out.add(move)
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val px = if (hit.point.x >= 0f) 1f else -1f
        val py = if (hit.point.y >= 0f) 1f else -1f
        val pz = if (hit.point.z >= 0f) 1f else -1f
        // 手指碰到哪个角，就绕指向那个角的体对角线切转它所在的半个魔方。
        val axis = V3(px, py, pz).norm()
        val ang = signedAngle(axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(axis, ang, SelectMode.DOT_ABOVE, 0f)
    }
}

/** Megaminx 五魔方：正十二面体，12 面 × 11 贴纸，每个面 72° 转动。 */
class MegaminxPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class FaceInfo(val normal: V3, val ids: IntArray, val points: Array<V3>)
    private data class FaceMove(val axis: V3, val threshold: Float)

    private val faceMoves: List<FaceMove>
    private val faceNormalsList: List<V3>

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
            var ref = (dVertices[topIds[0]] - center)
            ref = ref - n * (ref dot n)
            val e1 = ref.norm()
            val e2 = n cross e1
            val sorted = topIds.sortedBy { id ->
                val d = dVertices[id] - center
                atan2((d dot e2).toDouble(), (d dot e1).toDouble())
            }
            facesList.add(FaceInfo(n, sorted.toIntArray(), sorted.map { dVertices[it] }.toTypedArray()))
        }
        // 按法向排序，保证 12 个面稳定
        facesList.sortBy { it.normal.x * 100f + it.normal.y * 10f + it.normal.z }
        val palette = intArrayOf(
            CubeColors.WHITE, CubeColors.YELLOW, CubeColors.RED, CubeColors.ORANGE,
            CubeColors.GREEN, CubeColors.BLUE, CubeColors.CYAN, CubeColors.PINK,
            CubeColors.PURPLE, CubeColors.LIME, CubeColors.GOLD, CubeColors.BROWN
        )
        faceNormalsList = facesList.map { it.normal }
        faceNormals = faceNormalsList

        data class Acc(val key: String, val color: Int, val stickers: MutableList<Sticker3D> = ArrayList())
        val groups = LinkedHashMap<String, Acc>()
        val capKeys = ArrayList<MutableList<String>>()
        val rInner = 0.34f
        val lift = 0.016f

        fun inset(points: List<V3>, factor: Float): List<V3> {
            val c = points.reduce { a, b -> a + b } * (1f / points.size)
            return points.map { c + (it - c) * factor }
        }

        for ((fi, face) in facesList.withIndex()) {
            val n = face.normal
            val P = face.points
            val C = P.reduce { a, b -> a + b } * (1f / 5f)
            val Q = (0 until 5).map { C + (P[it] - C) * rInner }
            val A = (0 until 5).map { V3.lerp(P[it], P[(it + 1) % 5], 0.28f) }
            val B = (0 until 5).map { V3.lerp(P[it], P[(it + 1) % 5], 0.72f) }
            val color = palette[fi % palette.size]
            val cap = ArrayList<String>()

            fun addSticker(key: String, points: List<V3>) {
                val pts = inset(points, 0.90f).map { it + n * lift }
                val s = Sticker3D(color, false, n, flatVerts(*pts.toTypedArray()), n)
                val acc = groups.getOrPut(key) { Acc(key, color) }
                acc.stickers.add(s)
                if (key !in cap) cap.add(key)
            }

            // 中心五边形
            addSticker("f$fi", Q)
            for (i in 0 until 5) {
                val a = face.ids[i]
                val b = face.ids[(i + 1) % 5]
                val eKey = "e${min(a, b)}_${max(a, b)}"
                addSticker(eKey, listOf(A[i], B[i], Q[(i + 1) % 5], Q[i]))
                val cKey = "v$a"
                addSticker(cKey, listOf(B[(i + 4) % 5], P[i], A[i], Q[i]))
            }
            capKeys.add(cap)
        }

        val pieceByKey = HashMap<String, Piece3D>()
        for ((key, acc) in groups) {
            val p = makePieceFromStickers(acc.stickers)
            pieceByKey[key] = p
        }

        // 深色十二面体底壳
        for (face in facesList) {
            val P = face.points
            val n = face.normal
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(P[0], P[1], P[2], P[3], P[4]), n))
        }

        faceMoves = facesList.mapIndexed { fi, face ->
            val axis = face.normal
            val capSet = capKeys[fi].toHashSet()
            var minCap = Float.MAX_VALUE
            var maxBelow = -Float.MAX_VALUE
            for ((key, p) in pieceByKey) {
                val d = p.initCenter dot axis
                if (key in capSet) minCap = min(minCap, d)
                else maxBelow = max(maxBelow, d)
            }
            val threshold = if (maxBelow < minCap - 0.002f) (minCap + maxBelow) * 0.5f else minCap - 0.02f
            FaceMove(axis, threshold)
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 120

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastFace = -1
        while (out.size < count) {
            val fi = rnd.nextInt(faceMoves.size)
            if (fi == lastFace) continue
            val angle = if (rnd.nextBoolean()) 72f else -72f
            val fm = faceMoves[fi]
            out.add(MoveSpec(fm.axis, angle, SelectMode.DOT_ABOVE, fm.threshold))
            lastFace = fi
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val ln = hit.logicalNormal
        var best = 0
        var bestDot = -Float.MAX_VALUE
        for (i in faceMoves.indices) {
            val d = faceMoves[i].axis dot ln
            if (d > bestDot) { bestDot = d; best = i }
        }
        val fm = faceMoves[best]
        val ang = signedAngle(fm.axis, hit.point, 72f, dragScreen, projectDelta)
        return MoveSpec(fm.axis, ang, SelectMode.DOT_ABOVE, fm.threshold)
    }
}

/** Dino Cube 恐龙魔方：12 个棱块，每块两块三角贴纸，绕 8 个顶角轴 120° 转动。 */
class DinoCubePuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private data class CornerMove(val axis: V3, val threshold: Float)
    private val cornerMoves: List<CornerMove>

    init {
        val normals = arrayOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
        faceNormals = normals.toList()
        fun faceColor(n: V3): Int = when {
            n.x > 0.5f -> CubeColors.RED
            n.x < -0.5f -> CubeColors.ORANGE
            n.y > 0.5f -> CubeColors.WHITE
            n.y < -0.5f -> CubeColors.YELLOW
            n.z > 0.5f -> CubeColors.GREEN
            else -> CubeColors.BLUE
        }
        val shell = 0.965f
        addQuadBody(staticBody, V3(shell, 0f, 0f), V3.Z, V3.Y, shell, shell, V3.X)
        addQuadBody(staticBody, V3(-shell, 0f, 0f), V3.Z, V3.Y, shell, shell, -V3.X)
        addQuadBody(staticBody, V3(0f, shell, 0f), V3.X, V3.Z, shell, shell, V3.Y)
        addQuadBody(staticBody, V3(0f, -shell, 0f), V3.X, V3.Z, shell, shell, -V3.Y)
        addQuadBody(staticBody, V3(0f, 0f, shell), V3.X, V3.Y, shell, shell, V3.Z)
        addQuadBody(staticBody, V3(0f, 0f, -shell), V3.X, V3.Y, shell, shell, -V3.Z)

        fun axisVec(a: Int): V3 = when (a) { 0 -> V3.X; 1 -> V3.Y; else -> V3.Z }
        fun pointOn(a: Int, va: Float, b: Int, vb: Float, c: Int, vc: Float): V3 {
            val arr = FloatArray(3)
            arr[a] = va; arr[b] = vb; arr[c] = vc
            return V3(arr[0], arr[1], arr[2])
        }
        fun triangleSticker(a: V3, b: V3, c: V3, n: V3, color: Int): Sticker3D {
            val cen = (a + b + c) * (1f / 3f)
            fun pt(p: V3) = cen + (p - cen) * 0.88f + n * 0.013f
            return Sticker3D(color, false, n, flatVerts(pt(a), pt(b), pt(c)), n)
        }

        for (edgeAxis in 0..2) {
            val fixed = (0..2).filter { it != edgeAxis }
            val a = fixed[0]
            val b = fixed[1]
            for (sa in listOf(-1f, 1f)) {
                for (sb in listOf(-1f, 1f)) {
                    val p0 = pointOn(edgeAxis, -1f, a, sa, b, sb)
                    val p1 = pointOn(edgeAxis, 1f, a, sa, b, sb)
                    val nA = axisVec(a) * sa
                    val nB = axisVec(b) * sb
                    val stickers = arrayListOf(
                        triangleSticker(nA, p0, p1, nA, faceColor(nA)),
                        triangleSticker(nB, p0, p1, nB, faceColor(nB))
                    )
                    makePieceFromStickers(stickers)
                }
            }
        }

        cornerMoves = ArrayList<CornerMove>().apply {
            for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
                val axis = V3(sx, sy, sz).norm()
                val dots = pieces.map { it.initCenter dot axis }.sortedDescending()
                val threshold = (dots[2] + dots[3]) * 0.5f
                add(CornerMove(axis, threshold))
            }
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 50

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastAxis = -1
        while (out.size < count) {
            val ai = rnd.nextInt(cornerMoves.size)
            if (ai == lastAxis) continue
            val cm = cornerMoves[ai]
            val angle = if (rnd.nextBoolean()) 120f else -120f
            out.add(MoveSpec(cm.axis, angle, SelectMode.DOT_ABOVE, cm.threshold))
            lastAxis = ai
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val px = if (hit.point.x >= 0f) 1f else -1f
        val py = if (hit.point.y >= 0f) 1f else -1f
        val pz = if (hit.point.z >= 0f) 1f else -1f
        val axis = V3(px, py, pz).norm()
        var best = cornerMoves.first()
        var bestDot = -Float.MAX_VALUE
        for (cm in cornerMoves) {
            val d = cm.axis dot axis
            if (d > bestDot) { bestDot = d; best = cm }
        }
        val ang = signedAngle(best.axis, hit.point, 120f, dragScreen, projectDelta)
        return MoveSpec(best.axis, ang, SelectMode.DOT_ABOVE, best.threshold)
    }
}

/**
 * Pyramorphix 变幻金字塔：2×2×2 的四面体变形，共 8 块：4 个三贴纸尖角块 + 4 个单贴纸面心块。
 * 它是“沿棱转动”的魔方：6 条转轴穿过四面体三组对棱的中点（±X/±Y/±Z），
 * 每次把半个四面体转 180°，会交换 2 个尖角块和 2 个面心块（4 块、8 张贴纸）。
 * 真魔方还能转 90° 变成不规则形状；当前固定四面体渲染只开放保持形状的 180° 翻转。
 */
class PyramorphixPuzzle(key: String, title: String) : Puzzle3D(key, title) {
    private val edgeAxes: List<V3> = listOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)

    init {
        val verts = arrayOf(
            V3(1f, 1f, 1f),
            V3(1f, -1f, -1f),
            V3(-1f, 1f, -1f),
            V3(-1f, -1f, 1f)
        )
        val colors = intArrayOf(CubeColors.RED, CubeColors.GREEN, CubeColors.BLUE, CubeColors.YELLOW)
        val vertexStickers = Array(4) { ArrayList<Sticker3D>() }
        val faceStickers = Array(4) { ArrayList<Sticker3D>() }
        val faceNormalsLocal = ArrayList<V3>()

        fun addSticker(
            list: MutableList<Sticker3D>,
            a: V3, b: V3, c: V3,
            n: V3, color: Int
        ) {
            val cen = (a + b + c) * (1f / 3f)
            fun pt(p: V3) = cen + (p - cen) * 0.86f + n * 0.013f
            list.add(Sticker3D(color, false, n, flatVerts(pt(a), pt(b), pt(c)), n))
        }

        for (k in 0 until 4) {
            val ids = (0 until 4).filter { it != k }
            val id0 = ids[0]
            var id1 = ids[1]
            var id2 = ids[2]
            var p0 = verts[id0]; var p1 = verts[id1]; var p2 = verts[id2]
            var n = ((p1 - p0) cross (p2 - p0)).norm()
            val faceCenter = (p0 + p1 + p2) * (1f / 3f)
            if ((n dot faceCenter) < 0f) {
                val tmp = p1; p1 = p2; p2 = tmp
                val tmpId = id1; id1 = id2; id2 = tmpId
                n = -n
            }
            faceNormalsLocal.add(n)
            val m01 = V3.lerp(p0, p1, 0.5f)
            val m12 = V3.lerp(p1, p2, 0.5f)
            val m20 = V3.lerp(p2, p0, 0.5f)
            addSticker(vertexStickers[id0], p0, m01, m20, n, colors[k])
            addSticker(vertexStickers[id1], p1, m12, m01, n, colors[k])
            addSticker(vertexStickers[id2], p2, m20, m12, n, colors[k])
            addSticker(faceStickers[k], m01, m12, m20, n, colors[k])

            val shell = flatVerts(p0 + n * 0.002f, p1 + n * 0.002f, p2 + n * 0.002f)
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, shell, n))
        }

        for (i in 0 until 4) makePieceFromStickers(vertexStickers[i])
        for (k in 0 until 4) makePieceFromStickers(faceStickers[k])
        faceNormals = faceNormalsLocal
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 60

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastLine = -1
        while (out.size < count) {
            val ai = rnd.nextInt(edgeAxes.size)
            // +X/-X、+Y/-Y、+Z/-Z 分别是同一组对棱轴的左右半边，连续转同组会抵消或可交换。
            if (ai / 2 == lastLine) continue
            out.add(MoveSpec(edgeAxes[ai], 180f, SelectMode.DOT_ABOVE, 0f))
            lastLine = ai / 2
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        // 一个尖角/面心块同时属于 3 个外层（例如面心块是隐藏立方体的一个角），
        // 不能再按触点坐标随便挑第一个轴，否则手指往下拖，却把块翻到背面去。
        // 先在“当前块属于其转动半区”的候选轴里，选初始切线速度与手指方向最一致的那条棱轴。
        val candidates = ArrayList<Int>()
        for (i in edgeAxes.indices) {
            if ((hit.piece.center dot edgeAxes[i]) > 0f) candidates.add(i)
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
        return MoveSpec(edgeAxes[bestIdx], 180f, SelectMode.DOT_ABOVE, 0f)
    }
}

/** Kilominx 二阶五魔方：正十二面体 20 个角块，每块 3 张贴纸；12 个面各按 72° 转动。 */
class KilominxPuzzle(key: String, title: String) : Puzzle3D(key, title) {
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
        data class FaceInfo(val normal: V3, val ids: IntArray, val points: Array<V3>)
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

        val vertexStickers = Array(20) { ArrayList<Sticker3D>() }
        val lift = 0.014f
        for ((fi, face) in facesList.withIndex()) {
            val n = face.normal
            val color = palette[fi % palette.size]
            val P = face.points
            val C = P.reduce { a, b -> a + b } * (1f / 5f)
            val M = (0 until 5).map { V3.lerp(P[it], P[(it + 1) % 5], 0.5f) }
            for (i in 0 until 5) {
                val poly = listOf(P[i], M[i], C, M[(i + 4) % 5])
                val cen = poly.reduce { a, b -> a + b } * 0.25f
                val pts = poly.map { cen + (it - cen) * 0.90f + n * lift }
                val s = Sticker3D(color, false, n, flatVerts(*pts.toTypedArray()), n)
                vertexStickers[face.ids[i]].add(s)
            }
            val bodyPts = flatVerts(P[0], P[1], P[2], P[3], P[4])
            staticBody.add(BodyPoly(CubeColors.DARK_BODY, bodyPts, n))
        }

        val pieceByVertex = HashMap<Int, Piece3D>()
        for (vi in 0 until 20) {
            pieceByVertex[vi] = makePieceFromStickers(vertexStickers[vi])
        }

        faceMoves = facesList.map { face ->
            val axis = face.normal
            val selected = face.ids.toHashSet()
            var minSelected = Float.MAX_VALUE
            var maxOther = -Float.MAX_VALUE
            for ((vi, p) in pieceByVertex) {
                val d = p.initCenter dot axis
                if (vi in selected) minSelected = min(minSelected, d)
                else maxOther = max(maxOther, d)
            }
            val threshold = if (maxOther < minSelected - 0.002f) {
                (minSelected + maxOther) * 0.5f
            } else {
                minSelected - 0.02f
            }
            FaceMove(axis, threshold)
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 100

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val out = ArrayList<MoveSpec>()
        var lastFace = -1
        while (out.size < count) {
            val fi = rnd.nextInt(faceMoves.size)
            if (fi == lastFace) continue
            val angle = if (rnd.nextBoolean()) 72f else -72f
            val fm = faceMoves[fi]
            out.add(MoveSpec(fm.axis, angle, SelectMode.DOT_ABOVE, fm.threshold))
            lastFace = fi
        }
        return out
    }

    override fun touchMove(hit: PickHit, dragScreen: V3, projectDelta: (V3, V3) -> V3): MoveSpec? {
        val ln = hit.logicalNormal
        var best = 0
        var bestDot = -Float.MAX_VALUE
        for (i in faceMoves.indices) {
            val d = faceMoves[i].axis dot ln
            if (d > bestDot) { bestDot = d; best = i }
        }
        val fm = faceMoves[best]
        val ang = signedAngle(fm.axis, hit.point, 72f, dragScreen, projectDelta)
        return MoveSpec(fm.axis, ang, SelectMode.DOT_ABOVE, fm.threshold)
    }
}

/**
 * Square-1：真实 16 块结构（8 个 60° 角块 + 8 个 30° 棱块），每块都有顶/底色与侧面贴纸。
 * 上下层可绕竖轴按 30° 步进旋转；上下层缝隙与中层切口对齐时，纵向拖动可把半边切片翻转 180°。
 */
class Square1Puzzle(key: String, title: String) : Puzzle3D(key, title) {
    companion object {
        const val CUT_LINE_DEG = 15f
        // 切口沿 15° 半径方向，翻转轴是它的水平法线（105°）。绕该轴 180° 翻转半边切片。
        val SLICE_AXIS: V3 = V3(
            -sin(Math.toRadians(15.0)).toFloat(),
            0f,
            cos(Math.toRadians(15.0)).toFloat()
        ).norm()
    }

    private val halfH = 0.68f
    private val layerGap = 0.032f
    private val halfWidthById = HashMap<Int, Float>()

    private data class SimPiece(var centerDeg: Float, val halfWidthDeg: Float, var top: Boolean)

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

        fun normDeg(d: Float): Float {
            var r = d % 360f
            if (r < 0f) r += 360f
            return r
        }

        fun outerAngles(a0: Float, a1: Float): List<Float> {
            val span = a1 - a0
            val corners = listOf(45f, 135f, 225f, 315f)
            val inside = ArrayList<Pair<Float, Float>>()
            for (c in corners) {
                var d = c - a0
                while (d < -180f) d += 360f
                while (d >= 180f) d -= 360f
                if (d > 0.01f && d < span - 0.01f) inside.add(d to c)
            }
            inside.sortBy { it.first }
            val out = ArrayList<Float>()
            out.add(a0)
            for ((_, angle) in inside) out.add(angle)
            out.add(a1)
            return out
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

        fun addLayerPiece(top: Boolean, centerDeg: Float, widthDeg: Float) {
            val a0 = centerDeg - widthDeg * 0.5f
            val a1 = centerDeg + widthDeg * 0.5f
            val yOuter = if (top) halfH else -halfH
            val yInner = if (top) layerGap else -layerGap
            val yMin = min(yOuter, yInner)
            val yMax = max(yOuter, yInner)
            val angles = outerAngles(a0, a1)
            val outer = angles.map { boundary(it) }

            val stickers = ArrayList<Sticker3D>()
            // 顶面 / 底面贴纸
            val faceY = if (top) halfH + 0.012f else -halfH - 0.012f
            val faceNormal = if (top) V3.Y else -V3.Y
            val faceColor = if (top) CubeColors.WHITE else CubeColors.YELLOW
            val facePoly = ArrayList<V3>()
            facePoly.add(V3(0f, faceY, 0f))
            for (p in outer) facePoly.add(V3(p.x, faceY, p.z))
            val faceInset = insetPoints(facePoly, 0.925f)
            stickers.add(
                Sticker3D(
                    faceColor, false, faceNormal,
                    flatVerts(*faceInset.toTypedArray()), faceNormal
                )
            )

            // 侧面贴纸：角块两块（每块 30°），棱块一块（30°）
            val sideSegments = if (abs(widthDeg - 30f) < 1f) {
                listOf(a0 to a1)
            } else {
                listOf(a0 to centerDeg, centerDeg to a1)
            }
            for ((s0, s1) in sideSegments) {
                val n = faceNormalAt((s0 + s1) * 0.5f)
                val col = sideColor(n)
                val p0 = boundary(s0)
                val p1 = boundary(s1)
                val yA = if (top) layerGap + 0.075f else -halfH + 0.055f
                val yB = if (top) halfH - 0.055f else -layerGap - 0.075f
                val yLo = min(yA, yB)
                val yHi = max(yA, yB)
                val quad = listOf(
                    V3(p0.x, yLo, p0.z),
                    V3(p1.x, yLo, p1.z),
                    V3(p1.x, yHi, p1.z),
                    V3(p0.x, yHi, p0.z)
                )
                val inset = insetPoints(quad, 0.93f).map { it + n * 0.010f }
                stickers.add(
                    Sticker3D(
                        col, false, n,
                        flatVerts(*inset.toTypedArray()), n
                    )
                )
            }

            // 深色块体：顶底多边形 + 外侧面 + 两侧径向切面，转动时缝隙里看到实心塑料
            val body = ArrayList<BodyPoly>()
            fun addBody(points: List<V3>, normal: V3) {
                body.add(BodyPoly(CubeColors.DARK_BODY, flatVerts(*points.toTypedArray()), normal))
            }
            val topPoly = ArrayList<V3>()
            topPoly.add(V3(0f, yMax, 0f))
            for (p in outer) topPoly.add(V3(p.x, yMax, p.z))
            addBody(topPoly, V3.Y)
            val bottomPoly = ArrayList<V3>()
            bottomPoly.add(V3(0f, yMin, 0f))
            for (p in outer) bottomPoly.add(V3(p.x, yMin, p.z))
            addBody(bottomPoly, -V3.Y)
            for (i in 0 until outer.size - 1) {
                val p = outer[i]
                val q = outer[i + 1]
                val mid = (angles[i] + angles[i + 1]) * 0.5f
                addBody(
                    listOf(
                        V3(p.x, yMax, p.z), V3(q.x, yMax, q.z),
                        V3(q.x, yMin, q.z), V3(p.x, yMin, p.z)
                    ),
                    faceNormalAt(mid)
                )
            }
            for (ang in listOf(a0, a1)) {
                val p = boundary(ang)
                val rad = Math.toRadians(ang.toDouble()).toFloat()
                val normal = V3(-sin(rad), 0f, cos(rad))
                addBody(
                    listOf(
                        V3(0f, yMax, 0f), V3(p.x, yMax, p.z),
                        V3(p.x, yMin, p.z), V3(0f, yMin, 0f)
                    ),
                    normal
                )
            }

            var cx = 0f; var cz = 0f
            for (p in outer) { cx += p.x; cz += p.z }
            val sum = 1f + outer.size
            cx /= sum; cz /= sum
            val piece = addPiece(V3(cx, (yMin + yMax) * 0.5f, cz), stickers, body)
            halfWidthById[piece.id] = widthDeg * 0.5f
        }

        for (k in 0..3) {
            val base = k * 90f
            for (top in listOf(true, false)) {
                addLayerPiece(top, base, 30f)
                addLayerPiece(top, base + 45f, 60f)
            }
        }
        computeHalfExtent()
    }

    override fun suggestedScrambleCount(): Int = 60

    private fun normDeg(d: Float): Float {
        var r = d % 360f
        if (r < 0f) r += 360f
        return r
    }

    private fun angleDistance(a: Float, b: Float): Float {
        var d = abs(normDeg(a) - normDeg(b))
        if (d > 180f) d = 360f - d
        return d
    }

    private fun lineAngleDistance(centerDeg: Float, lineDeg: Float): Float {
        var d = normDeg(centerDeg - lineDeg)
        if (d > 180f) d = 360f - d
        if (d > 90f) d = 180f - d
        return d
    }

    private fun buildSimPieces(): ArrayList<SimPiece> {
        val sim = ArrayList<SimPiece>()
        for (k in 0..3) {
            val base = k * 90f
            sim.add(SimPiece(base, 15f, true))
            sim.add(SimPiece(base + 45f, 30f, true))
            sim.add(SimPiece(base, 15f, false))
            sim.add(SimPiece(base + 45f, 30f, false))
        }
        return sim
    }

    private fun simCanSlice(sim: List<SimPiece>): Boolean =
        sim.all { lineAngleDistance(it.centerDeg, CUT_LINE_DEG) >= it.halfWidthDeg - 0.2f }

    /** 当前所有块是否都没有跨过切口；只有对齐时才能做切片翻转。 */
    fun canSlice(): Boolean {
        if (pieces.isEmpty()) return false
        for (p in pieces) {
            val hw = halfWidthById[p.id] ?: return false
            val deg = Math.toDegrees(atan2(p.center.z.toDouble(), p.center.x.toDouble())).toFloat()
            if (lineAngleDistance(deg, CUT_LINE_DEG) < hw - 0.2f) return false
        }
        return true
    }

    private fun isCubeShape(): Boolean {
        if (pieces.size != 16) return false
        var topPieces = 0; var bottomPieces = 0
        var topCorners = 0; var bottomCorners = 0
        for (p in pieces) {
            val corner = p.stickers.size == 3
            val deg = Math.toDegrees(atan2(p.center.z.toDouble(), p.center.x.toDouble())).toFloat()
            val target = if (corner) 45f else 0f
            val k = Math.round((deg - target) / 90f)
            if (angleDistance(deg, target + 90f * k) > 6f) return false
            if (p.center.y > 0f) {
                topPieces++
                if (corner) topCorners++
            } else {
                bottomPieces++
                if (corner) bottomCorners++
            }
        }
        return topPieces == 8 && bottomPieces == 8 && topCorners == 4 && bottomCorners == 4
    }

    override fun isSolved(): Boolean = isCubeShape() && solvedByFaces()

    override fun randomMoves(rnd: Random, count: Int): List<MoveSpec> {
        val sim = buildSimPieces()
        val out = ArrayList<MoveSpec>()
        val layerAngles = floatArrayOf(-90f, -60f, -30f, 30f, 60f, 90f)
        var guard = 0
        while (out.size < count && guard < count * 30) {
            guard++
            val last = out.lastOrNull()
            if (simCanSlice(sim) && rnd.nextFloat() < 0.38f) {
                val slash = MoveSpec(SLICE_AXIS, 180f, SelectMode.DOT_ABOVE, 0f)
                if (last != null && last.sameSelection(slash) && abs(abs(last.angleDeg) - 180f) < 0.1f) {
                    continue
                }
                for (p in sim) {
                    if (cos(Math.toRadians((p.centerDeg - 105f).toDouble())) > 0.0) {
                        p.centerDeg = normDeg(210f - p.centerDeg)
                        p.top = !p.top
                    }
                }
                out.add(slash)
            } else {
                val top = rnd.nextBoolean()
                val angle = layerAngles[rnd.nextInt(layerAngles.size)]
                val mode = if (top) SelectMode.DOT_ABOVE else SelectMode.DOT_BELOW
                val move = MoveSpec(V3.Y, angle, mode, 0f)
                if (last != null && last.sameSelection(move) &&
                    abs(normalizeAngle(last.angleDeg + angle)) < 0.02f
                ) {
                    continue
                }
                for (p in sim) {
                    if (p.top == top) p.centerDeg = normDeg(p.centerDeg - angle)
                }
                out.add(move)
            }
        }
        return out
    }

    override fun touchMove(
        hit: PickHit,
        dragScreen: V3,
        projectDelta: (point: V3, delta: V3) -> V3
    ): MoveSpec? {
        if (abs(dragScreen.y) > abs(dragScreen.x) * 1.15f) {
            if (!canSlice()) return null
            val side = hit.piece.center dot SLICE_AXIS
            val mode = if (side >= 0f) SelectMode.DOT_ABOVE else SelectMode.DOT_BELOW
            return MoveSpec(SLICE_AXIS, 180f, mode, 0f)
        }
        val top = hit.piece.center.y > 0f
        val raw = signedAngle(V3.Y, hit.point, 30f, dragScreen, projectDelta)
        return MoveSpec(V3.Y, raw, if (top) SelectMode.DOT_ABOVE else SelectMode.DOT_BELOW, 0f)
    }
}

object RubikFactory {
    fun create(key: String): Puzzle3D {
        val entry = RubikCatalog.find(key)
        if (key.startsWith("cube_")) {
            val n = key.removePrefix("cube_").toIntOrNull()?.coerceIn(2, 32) ?: 3
            return CubeLikePuzzle(key, entry.name, n, n, n, CubeShape.NORMAL, listOf(0, 1, 2))
        }
        return when (key) {
            "mirror" -> CubeLikePuzzle(key, entry.name, 3, 3, 3, CubeShape.MIRROR, listOf(0, 1, 2), CubeColors.GOLD)
            "fisher" -> CubeLikePuzzle(key, entry.name, 3, 3, 3, CubeShape.FISHER, listOf(0, 1, 2))
            "axis" -> CubeLikePuzzle(key, entry.name, 3, 3, 3, CubeShape.AXIS, listOf(0, 1, 2))
            "windmill" -> CubeLikePuzzle(key, entry.name, 3, 3, 3, CubeShape.WINDMILL, listOf(0, 1, 2))
            "ghost" -> CubeLikePuzzle(key, entry.name, 3, 3, 3, CubeShape.GHOST, listOf(0, 1, 2), CubeColors.SILVER)
            "cuboid_335" -> CubeLikePuzzle(key, entry.name, 3, 3, 5, CubeShape.NORMAL, listOf(0, 1, 2))
            "cuboid_223" -> CubeLikePuzzle(key, entry.name, 2, 2, 3, CubeShape.NORMAL, listOf(0, 1, 2))
            "pyraminx" -> PyraminxPuzzle(key, entry.name)
            "skewb" -> SkewbPuzzle(key, entry.name)
            "megaminx" -> MegaminxPuzzle(key, entry.name)
            "square1" -> Square1Puzzle(key, entry.name)
            "dino" -> DinoCubePuzzle(key, entry.name)
            "pyramorphix" -> PyramorphixPuzzle(key, entry.name)
            "kilominx" -> KilominxPuzzle(key, entry.name)
            "cuboid_233" -> CubeLikePuzzle(key, entry.name, 2, 3, 3, CubeShape.NORMAL, listOf(0, 1, 2))
            "cuboid_224" -> CubeLikePuzzle(key, entry.name, 2, 2, 4, CubeShape.NORMAL, listOf(0, 1, 2))
            "cuboid_334" -> CubeLikePuzzle(key, entry.name, 3, 3, 4, CubeShape.NORMAL, listOf(0, 1, 2))
            "cuboid_445" -> CubeLikePuzzle(key, entry.name, 4, 4, 5, CubeShape.NORMAL, listOf(2))
            "square2" -> Square2Puzzle(key, entry.name)
            "skewb_diamond" -> SkewbDiamondPuzzle(key, entry.name)
            "skewb_ultimate" -> SkewbUltimatePuzzle(key, entry.name)
            "master_pyraminx" -> MasterPyraminxPuzzle(key, entry.name)
            "mirror_2" -> CubeLikePuzzle(key, entry.name, 2, 2, 2, CubeShape.MIRROR, listOf(0, 1, 2), CubeColors.GOLD)
            "axis_2" -> CubeLikePuzzle(key, entry.name, 2, 2, 2, CubeShape.AXIS, listOf(0, 1, 2))
            "fisher_2" -> CubeLikePuzzle(key, entry.name, 2, 2, 2, CubeShape.FISHER, listOf(0, 1, 2))
            "floppy" -> FloppyCubePuzzle(key, entry.name)
            "cuboid_123" -> Cuboid123Puzzle(key, entry.name)
            "rex" -> RexCubePuzzle(key, entry.name)
            "mastermorphix" -> MastermorphixPuzzle(key, entry.name)
            "bump" -> BumpCubePuzzle(key, entry.name)
            "ivy" -> IvyCubePuzzle(key, entry.name)
            "gigaminx" -> GigaminxPuzzle(key, entry.name)
            "fto" -> FtoPuzzle(key, entry.name)
            "helicopter" -> HelicopterCubePuzzle(key, entry.name)
            "curvy_copter" -> CurvyCopterPuzzle(key, entry.name)
            "dogic" -> DogicPuzzle(key, entry.name)
            "impossiball" -> ImpossiballPuzzle(key, entry.name)
            "alexander_star" -> AlexandersStarPuzzle(key, entry.name)
            else -> {
                val n = 3
                CubeLikePuzzle(key, entry.name, n, n, n, CubeShape.NORMAL, listOf(0, 1, 2))
            }
        }
    }
}