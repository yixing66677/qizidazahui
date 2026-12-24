package com.example.xiangqi.games.rubik3d

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 轻量三维向量工具（纯 Kotlin，便于单元测试与渲染、射线拾取共用）。 */
data class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = V3(x * s, y * s, z * s)
    operator fun unaryMinus() = V3(-x, -y, -z)
    infix fun dot(o: V3): Float = x * o.x + y * o.y + z * o.z
    infix fun cross(o: V3): V3 = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun norm(): V3 {
        val l = length()
        return if (l < 1e-7f) ZERO else V3(x / l, y / l, z / l)
    }

    companion object {
        val ZERO = V3(0f, 0f, 0f)
        val X = V3(1f, 0f, 0f)
        val Y = V3(0f, 1f, 0f)
        val Z = V3(0f, 0f, 1f)
        fun axis(i: Int) = when (i) { 0 -> X; 1 -> Y; else -> Z }
        fun lerp(a: V3, b: V3, t: Float) = a + (b - a) * t
    }
}

internal fun rotateVec(v: V3, axis: V3, cosA: Float, sinA: Float): V3 {
    val k = axis
    val cross = k cross v
    val dot = k dot v
    return V3(
        v.x * cosA + cross.x * sinA + k.x * dot * (1f - cosA),
        v.y * cosA + cross.y * sinA + k.y * dot * (1f - cosA),
        v.z * cosA + cross.z * sinA + k.z * dot * (1f - cosA)
    )
}

internal fun rotateVec(v: V3, axis: V3, angleRad: Float): V3 =
    rotateVec(v, axis, kotlin.math.cos(angleRad), kotlin.math.sin(angleRad))

internal fun rotateVerts(verts: FloatArray, axis: V3, cosA: Float, sinA: Float) {
    val kx = axis.x; val ky = axis.y; val kz = axis.z
    var i = 0
    while (i + 2 < verts.size) {
        val x = verts[i]; val y = verts[i + 1]; val z = verts[i + 2]
        val cx = ky * z - kz * y
        val cy = kz * x - kx * z
        val cz = kx * y - ky * x
        val d = kx * x + ky * y + kz * z
        verts[i] = x * cosA + cx * sinA + kx * d * (1f - cosA)
        verts[i + 1] = y * cosA + cy * sinA + ky * d * (1f - cosA)
        verts[i + 2] = z * cosA + cz * sinA + kz * d * (1f - cosA)
        i += 3
    }
}

internal fun normalizeAngle(a: Float): Float {
    var r = a % 360f
    if (r > 180f) r -= 360f
    if (r <= -180f) r += 360f
    if (abs(r) < 0.02f) return 0f
    return r
}

internal const val CAMERA_DRAG_RAD_PER_PX = 0.0055f
internal const val CAMERA_MAX_PITCH = 1.5508f // 约 88.85°，可看正上方/正下方但不翻过极点导致画面倒转
internal const val CAMERA_SNAP_STEP = 0.7853982f // 45°
internal const val CAMERA_SNAP_EPS = 0.105f // 接近标准角度约 6° 内自动吸附
internal const val CAMERA_PAN_LIMIT_FRACTION = 0.42f

/** 双指同向拖动的屏幕平移：像素偏移与手指同方向累加，并限制在画布内避免把魔方拖丢。 */
internal fun updateCameraPan(
    panXIn: Float, panYIn: Float,
    dx: Float, dy: Float,
    viewW: Int, viewH: Int
): Pair<Float, Float> {
    val maxX = max(1, viewW) * CAMERA_PAN_LIMIT_FRACTION
    val maxY = max(1, viewH) * CAMERA_PAN_LIMIT_FRACTION
    return (panXIn + dx).coerceIn(-maxX, maxX) to (panYIn + dy).coerceIn(-maxY, maxY)
}

/** 把屏幕像素平移换算成投影后的 NDC 平移（屏幕 y 向下，NDC y 向上）。 */
internal fun cameraPanNdc(panX: Float, panY: Float, viewW: Int, viewH: Int): Pair<Float, Float> =
    (2f * panX / max(1, viewW)) to (-2f * panY / max(1, viewH))

data class CameraOrbitAngles(val yaw: Float, val pitch: Float)

/**
 * 端正的球面轨道视角：水平只绕世界竖直轴转，垂直只改俯仰角，
 * 上方向始终是世界 Y，不再累积侧倾，所以怎么拖都不会把魔方转歪。
 */
internal fun orbitCameraAngles(yawIn: Float, pitchIn: Float, dx: Float, dy: Float): CameraOrbitAngles {
    val yaw = yawIn - dx * CAMERA_DRAG_RAD_PER_PX
    val pitch = (pitchIn + dy * CAMERA_DRAG_RAD_PER_PX).coerceIn(-CAMERA_MAX_PITCH, CAMERA_MAX_PITCH)
    return CameraOrbitAngles(yaw, pitch)
}

/** 接近 45° 整数倍时给出吸附目标，否则返回 null（保留任意喜欢角度）。 */
internal fun snapYawTarget(yaw: Float): Float? {
    val target = kotlin.math.round(yaw / CAMERA_SNAP_STEP) * CAMERA_SNAP_STEP
    return if (abs(yaw - target) <= CAMERA_SNAP_EPS) target else null
}

/** 俯仰角在水平 / ±45° / 正顶正底附近自动吸附。 */
internal fun snapPitchTarget(pitch: Float): Float? {
    if (abs(pitch) >= CAMERA_MAX_PITCH - 0.02f) return if (pitch >= 0f) CAMERA_MAX_PITCH else -CAMERA_MAX_PITCH
    val target = kotlin.math.round(pitch / CAMERA_SNAP_STEP) * CAMERA_SNAP_STEP
    return if (abs(pitch - target) <= CAMERA_SNAP_EPS) target else null
}

/** 计算从当前角转到目标角的最短水平路径，避免回正时绕远路。 */
internal fun shortestYawDelta(from: Float, to: Float): Float {
    var d = (to - from) % (2f * kotlin.math.PI.toFloat())
    if (d > kotlin.math.PI.toFloat()) d -= 2f * kotlin.math.PI.toFloat()
    if (d < -kotlin.math.PI.toFloat()) d += 2f * kotlin.math.PI.toFloat()
    return d
}

internal fun colorRgb(c: Int): FloatArray = floatArrayOf(
    ((c shr 16) and 0xFF) / 255f,
    ((c shr 8) and 0xFF) / 255f,
    (c and 0xFF) / 255f
)

/** 颜色表（0xRRGGBB）。 */
object CubeColors {
    const val WHITE = 0xF4F4F2
    const val YELLOW = 0xFFD32A
    const val RED = 0xE53935
    const val ORANGE = 0xFB8C00
    const val GREEN = 0x43A047
    const val BLUE = 0x1E88E5
    const val CYAN = 0x00ACC1
    const val PINK = 0xEC407A
    const val PURPLE = 0x8E24AA
    const val LIME = 0x7CB342
    const val GOLD = 0xE7B94B
    const val SILVER = 0xB9C2CE
    const val BROWN = 0x8D6E63
    const val DARK_BODY = 0x1A2230
    const val DARK_BACK = 0x0D121C
}

enum class SelectMode { LAYER, DOT_ABOVE, DOT_BELOW }

/** 一次合法转动：绕 world axis 旋转 angleDeg，选中方式由 mode/value 决定。 */
data class MoveSpec(
    val axis: V3,
    val angleDeg: Float,
    val mode: SelectMode,
    val value: Float
) {
    fun inverted(): MoveSpec = copy(angleDeg = normalizeAngle(-angleDeg))
    fun sameSelection(o: MoveSpec): Boolean =
        mode == o.mode && abs(value - o.value) < 1e-3f && (axis dot o.axis) > 0.9995f
}

private val SELECT_EPS = 1e-4f

class Sticker3D(
    val color: Int,
    val rounded: Boolean,
    logicalNormal: V3,
    verts: FloatArray,
    normal: V3,
    var pieceId: Int = -1
) {
    val initVerts: FloatArray = verts.copyOf()
    var verts: FloatArray = verts
    var normal: V3 = normal
    val initNormal: V3 = normal
    var logicalNormal: V3 = logicalNormal
    val initLogicalNormal: V3 = logicalNormal

    val vertexCount: Int get() = verts.size / 3

    fun centroid(): V3 {
        var x = 0f; var y = 0f; var z = 0f
        var i = 0
        while (i + 2 < verts.size) {
            x += verts[i]; y += verts[i + 1]; z += verts[i + 2]
            i += 3
        }
        val n = max(1, verts.size / 3).toFloat()
        return V3(x / n, y / n, z / n)
    }

    fun rotate(axis: V3, cosA: Float, sinA: Float) {
        rotateVerts(verts, axis, cosA, sinA)
        normal = rotateVec(normal, axis, cosA, sinA)
        logicalNormal = rotateVec(logicalNormal, axis, cosA, sinA)
    }

    fun reset() {
        verts = initVerts.copyOf()
        normal = initNormal
        logicalNormal = initLogicalNormal
    }
}

class BodyPoly(
    val color: Int,
    verts: FloatArray,
    normal: V3
) {
    val initVerts: FloatArray = verts.copyOf()
    var verts: FloatArray = verts
    var normal: V3 = normal
    val initNormal: V3 = normal

    fun rotate(axis: V3, cosA: Float, sinA: Float) {
        rotateVerts(verts, axis, cosA, sinA)
        normal = rotateVec(normal, axis, cosA, sinA)
    }

    fun reset() {
        verts = initVerts.copyOf()
        normal = initNormal
    }
}

class Piece3D(
    val id: Int,
    center: V3,
    val stickers: MutableList<Sticker3D> = ArrayList(),
    val body: MutableList<BodyPoly> = ArrayList()
) {
    var center: V3 = center
    val initCenter: V3 = center

    // 累计旋转四元数（x, y, z, w），用于退出后恢复几何状态。
    private var qx = 0f
    private var qy = 0f
    private var qz = 0f
    private var qw = 1f

    init {
        for (s in stickers) s.pieceId = id
    }

    fun rotationQuaternion(): FloatArray = floatArrayOf(qx, qy, qz, qw)

    fun rotate(axis: V3, cosA: Float, sinA: Float) {
        center = rotateVec(center, axis, cosA, sinA)
        for (s in stickers) s.rotate(axis, cosA, sinA)
        for (b in body) b.rotate(axis, cosA, sinA)

        // 四元数增量 (cos(θ/2), sin(θ/2)·axis) 左乘当前姿态。
        val halfCos = sqrt(((1f + cosA) * 0.5f).coerceIn(0f, 1f))
        val halfSin = if (halfCos > 1e-4f) sinA / (2f * halfCos)
        else if (sinA >= 0f) 1f else -1f
        val dx = axis.x * halfSin
        val dy = axis.y * halfSin
        val dz = axis.z * halfSin
        val nx = halfCos * qx + qw * dx + (dy * qz - dz * qy)
        val ny = halfCos * qy + qw * dy + (dz * qx - dx * qz)
        val nz = halfCos * qz + qw * dz + (dx * qy - dy * qx)
        val nw = halfCos * qw - (dx * qx + dy * qy + dz * qz)
        val len = sqrt(nx * nx + ny * ny + nz * nz + nw * nw)
        if (len > 1e-6f) {
            qx = nx / len; qy = ny / len; qz = nz / len; qw = nw / len
        } else {
            qx = 0f; qy = 0f; qz = 0f; qw = 1f
        }
    }

    /** 直接从四元数重建当前几何（初始几何按该姿态整体旋转）。 */
    fun restoreQuaternion(x: Float, y: Float, z: Float, w: Float) {
        val len = sqrt(x * x + y * y + z * z + w * w)
        if (len < 1e-6f) {
            qx = 0f; qy = 0f; qz = 0f; qw = 1f
        } else {
            qx = x / len; qy = y / len; qz = z / len; qw = w / len
        }
        val xx = qx * qx; val yy = qy * qy; val zz = qz * qz
        val xy = qx * qy; val xz = qx * qz; val yz = qy * qz
        val wx = qw * qx; val wy = qw * qy; val wz = qw * qz
        val m00 = 1f - 2f * (yy + zz); val m01 = 2f * (xy - wz); val m02 = 2f * (xz + wy)
        val m10 = 2f * (xy + wz); val m11 = 1f - 2f * (xx + zz); val m12 = 2f * (yz - wx)
        val m20 = 2f * (xz - wy); val m21 = 2f * (yz + wx); val m22 = 1f - 2f * (xx + yy)
        fun apply(v: V3) = V3(
            m00 * v.x + m01 * v.y + m02 * v.z,
            m10 * v.x + m11 * v.y + m12 * v.z,
            m20 * v.x + m21 * v.y + m22 * v.z
        )
        fun applyVerts(src: FloatArray) {
            var i = 0
            while (i + 2 < src.size) {
                val vx = src[i]; val vy = src[i + 1]; val vz = src[i + 2]
                src[i] = m00 * vx + m01 * vy + m02 * vz
                src[i + 1] = m10 * vx + m11 * vy + m12 * vz
                src[i + 2] = m20 * vx + m21 * vy + m22 * vz
                i += 3
            }
        }
        center = apply(initCenter)
        for (s in stickers) {
            val vs = s.initVerts.copyOf()
            applyVerts(vs)
            s.verts = vs
            s.normal = apply(s.initNormal)
            s.logicalNormal = apply(s.initLogicalNormal)
        }
        for (b in body) {
            val vs = b.initVerts.copyOf()
            applyVerts(vs)
            b.verts = vs
            b.normal = apply(b.initNormal)
        }
    }

    fun reset() {
        center = initCenter
        for (s in stickers) s.reset()
        for (b in body) b.reset()
        qx = 0f; qy = 0f; qz = 0f; qw = 1f
    }
}

data class PickHit(
    val piece: Piece3D,
    val sticker: Sticker3D,
    val point: V3,
    val logicalNormal: V3
)

abstract class Puzzle3D(val key: String, val title: String) {
    val pieces = ArrayList<Piece3D>()
    val staticBody = ArrayList<BodyPoly>()
    var faceNormals: List<V3> = emptyList()
    var solvedByPosition: Boolean = false

    /** 初始状态最大半边长（用于自动缩放渲染）。 */
    var halfExtent: Float = 1.5f
        protected set

    val renderScale: Float get() = 1.55f / halfExtent
    val boundsRadius: Float get() = halfExtent * 1.8f

    private var nextPieceId = 0
    protected var stickerColorMode: Boolean = true

    protected fun nextId(): Int = nextPieceId++

    protected fun addPiece(center: V3, stickers: MutableList<Sticker3D> = ArrayList(), body: MutableList<BodyPoly> = ArrayList()): Piece3D {
        val p = Piece3D(nextId(), center, stickers, body)
        pieces.add(p)
        return p
    }

    protected fun makePieceFromStickers(stickers: MutableList<Sticker3D>, body: MutableList<BodyPoly> = ArrayList()): Piece3D {
        var cx = 0f; var cy = 0f; var cz = 0f
        for (s in stickers) {
            val c = s.centroid(); cx += c.x; cy += c.y; cz += c.z
        }
        val n = max(1, stickers.size).toFloat()
        return addPiece(V3(cx / n, cy / n, cz / n), stickers, body)
    }

    open fun matches(piece: Piece3D, move: MoveSpec): Boolean {
        val d = piece.center dot move.axis
        return when (move.mode) {
            SelectMode.LAYER -> abs(d - move.value) < 0.28f
            SelectMode.DOT_ABOVE -> d > move.value
            SelectMode.DOT_BELOW -> d < move.value
        }
    }

    fun selectedPieceIds(move: MoveSpec): Set<Int> {
        val out = HashSet<Int>()
        for (p in pieces) if (matches(p, move)) out.add(p.id)
        return out
    }

    fun selectedStickerCount(move: MoveSpec): Int {
        var n = 0
        for (p in pieces) if (matches(p, move)) n += p.stickers.size
        return n
    }

    fun applyMove(move: MoveSpec) {
        val rad = Math.toRadians(move.angleDeg.toDouble()).toFloat()
        val c = kotlin.math.cos(rad)
        val s = kotlin.math.sin(rad)
        for (p in pieces) if (matches(p, move)) p.rotate(move.axis, c, s)
    }

    fun reset() {
        for (p in pieces) p.reset()
    }

    open fun randomMoves(rnd: java.util.Random, count: Int): List<MoveSpec> = emptyList()
    open fun suggestedScrambleCount(): Int = 16

    /** 让玩家手指拖动后决定怎么转一层；由各魔方子类实现。 */
    abstract fun touchMove(
        hit: PickHit,
        dragScreen: V3,
        projectDelta: (point: V3, delta: V3) -> V3
    ): MoveSpec?

    protected fun signedAngle(
        axis: V3,
        point: V3,
        baseAngle: Float,
        dragScreen: V3,
        projectDelta: (point: V3, delta: V3) -> V3
    ): Float {
        val vel = axis cross point
        val screenVel = projectDelta(point, vel * 0.25f)
        val s = screenVel dot dragScreen
        return if (s >= 0f) baseAngle else -baseAngle
    }

    fun solvedByFaces(): Boolean {
        if (faceNormals.isEmpty()) return false
        for (n in faceNormals) {
            var color = -1
            var count = 0
            for (p in pieces) {
                for (s in p.stickers) {
                    if ((s.logicalNormal dot n) > 0.55f) {
                        if (color == -1) color = s.color
                        else if (color != s.color) return false
                        count++
                    }
                }
            }
            if (count == 0) return false
        }
        return true
    }

    fun solvedByPositionCheck(): Boolean {
        for (p in pieces) {
            val d = p.center - p.initCenter
            if (d dot d > 1e-4f) return false
            for ((i, s) in p.stickers.withIndex()) {
                if ((s.logicalNormal dot s.initLogicalNormal) < 0.999f) return false
            }
            for (b in p.body) {
                // 单贴纸面心绕自身法线旋转 90° 时，镜面/Ghost 的方形面心外观与形状不变；
                // 只需校验多贴纸角块/棱块以及面心位置与贴纸朝向。
                if (p.stickers.size >= 2 && (b.normal dot b.initNormal) < 0.999f) return false
            }
        }
        return true
    }

    open fun isSolved(): Boolean {
        return if (solvedByPosition) solvedByPositionCheck() else solvedByFaces()
    }

    /** 用世界坐标射线（puzzle 本地单位）拾取最近的贴纸。 */
    fun pick(rayOrigin: V3, rayDir: V3): PickHit? {
        var bestT = Float.MAX_VALUE
        var best: PickHit? = null
        for (p in pieces) {
            for (s in p.stickers) {
                // 只接受朝向射线的贴纸；手指落在贴纸缝隙里时，不能穿透到背面误选另一块。
                if ((s.normal dot rayDir) >= -0.02f) continue
                val n = s.vertexCount
                if (n < 3) continue
                val c = s.centroid()
                // 稍微扩大命中范围，覆盖圆角贴纸之间的缝隙，避免缝隙里点空。
                val expand = 1.16f
                // 用第一点做扇形三角化，对每个三角形稍作扩展避免缝隙点不中
                var i = 1
                while (i + 1 < n) {
                    val a = localVert(s, 0, c, expand)
                    val b = localVert(s, i, c, expand)
                    val d = localVert(s, i + 1, c, expand)
                    val t = rayTriangle(rayOrigin, rayDir, a, b, d)
                    if (t > 0f && t < bestT) {
                        bestT = t
                        best = PickHit(p, s, rayOrigin + rayDir * t, s.logicalNormal)
                    }
                    i++
                }
            }
        }
        return best
    }

    private fun localVert(s: Sticker3D, idx: Int, c: V3, expand: Float): V3 {
        val x = s.verts[idx * 3]; val y = s.verts[idx * 3 + 1]; val z = s.verts[idx * 3 + 2]
        return V3(c.x + (x - c.x) * expand, c.y + (y - c.y) * expand, c.z + (z - c.z) * expand)
    }

    private fun rayTriangle(ro: V3, rd: V3, a: V3, b: V3, c: V3): Float {
        val e1 = b - a
        val e2 = c - a
        val p = rd cross e2
        val det = e1 dot p
        if (abs(det) < 1e-7f) return -1f
        val inv = 1f / det
        val tvec = ro - a
        val u = (tvec dot p) * inv
        if (u < -0.001f || u > 1.001f) return -1f
        val q = tvec cross e1
        val v = (rd dot q) * inv
        if (v < -0.001f || u + v > 1.001f) return -1f
        val t = (e2 dot q) * inv
        return if (t > 0.02f) t else -1f
    }

    protected fun computeHalfExtent() {
        var m = 0f
        fun scanVerts(v: FloatArray) {
            var i = 0
            while (i + 2 < v.size) {
                m = max(m, abs(v[i])); m = max(m, abs(v[i + 1])); m = max(m, abs(v[i + 2]))
                i += 3
            }
        }
        for (p in pieces) {
            for (s in p.stickers) scanVerts(s.initVerts)
            for (b in p.body) scanVerts(b.initVerts)
        }
        for (b in staticBody) scanVerts(b.initVerts)
        halfExtent = max(0.5f, m)
    }

    protected fun addQuadBody(
        target: MutableList<BodyPoly>,
        c: V3,
        u: V3,
        v: V3,
        halfU: Float,
        halfV: Float,
        normal: V3,
        color: Int = CubeColors.DARK_BODY
    ) {
        val p0 = c - u * halfU - v * halfV
        val p1 = c + u * halfU - v * halfV
        val p2 = c + u * halfU + v * halfV
        val p3 = c - u * halfU + v * halfV
        target.add(BodyPoly(color, flatVerts(p0, p1, p2, p3), normal))
    }

    protected fun flatVerts(vararg pts: V3): FloatArray {
        val out = FloatArray(pts.size * 3)
        for ((i, p) in pts.withIndex()) {
            out[i * 3] = p.x; out[i * 3 + 1] = p.y; out[i * 3 + 2] = p.z
        }
        return out
    }
}

data class RubikEntry(
    val key: String,
    val name: String,
    val desc: String,
    val irregular: Boolean
)

object RubikCatalog {
    /** 异形魔方暂时雪藏：源码、求解器与测试保留，后续重做完再改回 true 开放。 */
    const val SHOW_IRREGULAR = false

    val entries: List<RubikEntry> = buildList {
        for (n in 2..32) {
            val desc = when {
                n == 2 -> "2×2×2 · 结构简单，适合热身"
                n == 3 -> "3×3×3 · 经典三阶，拖动贴纸转层"
                n <= 5 -> "${n}×${n}×${n} · 常见竞速阶数 · 表面贴纸渲染"
                n <= 10 -> "${n}×${n}×${n} · 高阶挑战 · 任意内层可转"
                else -> "${n}×${n}×${n} · 超高阶 · 仅渲染表面贴纸，转动依然流畅"
            }
            add(RubikEntry("cube_$n", "${n}×${n}×${n} 魔方", desc, false))
        }
        add(RubikEntry("mirror", "镜面魔方（Mirror）", "3×3 异形 · 不规则台阶块面，金色贴纸", true))
        add(RubikEntry("fisher", "Fisher 渔夫魔方", "3×3 异形 · 上下层菱形切割", true))
        add(RubikEntry("axis", "Axis 轴心魔方", "3×3 异形 · 三轴错位拉伸块", true))
        add(RubikEntry("windmill", "风车魔方（Windmill）", "3×3 异形 · 中层斜切风车造型", true))
        add(RubikEntry("ghost", "Ghost 鬼魔方", "3×3 异形 · 不规则银灰块面，靠形状还原", true))
        add(RubikEntry("cuboid_335", "3×3×5 长方体魔方", "3×3×5 · 正方形层转 90°，长方形层可翻 180°", true))
        add(RubikEntry("cuboid_223", "2×2×3 长方体魔方", "2×2×3 · 正方形层转 90°，长方形层可翻 180°", true))
        add(RubikEntry("pyraminx", "Pyraminx 金字塔魔方", "正四面体 · 四个顶角 120° 转动", true))
        add(RubikEntry("skewb", "Skewb 斜转魔方", "斜转立方体 · 沿体对角线 120° 切转", true))
        add(RubikEntry("megaminx", "Megaminx 五魔方", "正十二面体 · 12 个面，72° 转动", true))
        add(RubikEntry("square1", "Square-1（SQ1）", "扇形切片 · 角块 60° / 棱块 30° · 30° 转层与切片翻转", true))
        add(RubikEntry("dino", "Dino Cube 恐龙魔方", "12 个棱块 · 绕 8 个顶角 120° 转动，相邻三块轮换", true))
        add(RubikEntry("pyramorphix", "Pyramorphix 变幻金字塔", "2×2 四面体变形 · 8 块，沿棱轴翻半边 180°，保持四面体形状", true))
        add(RubikEntry("kilominx", "Kilominx 二阶五魔方", "正十二面体 · 20 个角块，12 个面各转 72°", true))
        add(RubikEntry("cuboid_233", "2×3×3 长方体魔方", "2×3×3 · 3×3 截面层转 90°，长方形截面层可翻 180°", true))
        add(RubikEntry("cuboid_224", "2×2×4 长方体魔方", "2×2×4 · 2×2 截面层转 90°，长方形截面层可翻 180°", true))
        add(RubikEntry("cuboid_334", "3×3×4 长方体魔方", "3×3×4 · 3×3 截面层转 90°，长方形截面层可翻 180°", true))
        add(RubikEntry("cuboid_445", "4×4×5 长方体魔方", "4×4×5 · 4×4 截面逐层 90°，内层可转", true))
        add(RubikEntry("square2", "Square-2（SQ2）", "扇形全等切片 · 24 个 30° 楔块，30° 转层与切片翻转", true))
        add(RubikEntry("skewb_diamond", "Skewb Diamond 钻石斜转", "正八面体 · 6 个角块 + 8 个面心块，绕面轴 120° 转动", true))
        add(RubikEntry("skewb_ultimate", "Skewb Ultimate 终极斜转", "正十二面体 · 8 个角块 + 6 个四色棱块，120° 深层切转", true))
        add(RubikEntry("master_pyraminx", "Master Pyraminx 大师金字塔", "四层正四面体 · 每面 16 块贴纸，支持 1/2/3 层宽转", true))
        add(RubikEntry("mirror_2", "2×2 镜面魔方（Mirror）", "2×2 异形 · 不等厚台阶块面，金色贴纸", true))
        add(RubikEntry("axis_2", "2×2 Axis 轴心魔方", "2×2 异形 · 三轴错位拉伸块", true))
        add(RubikEntry("fisher_2", "2×2 Fisher 渔夫魔方", "2×2 异形 · 顶层菱形 45° 斜切", true))
        add(RubikEntry("floppy", "Floppy Cube 软体魔方", "1×3×3 扁片 · 四条边 180° 翻面，共 9 块", true))
        add(RubikEntry("cuboid_123", "1×2×3 长方体魔方", "1×2×3 · 三边不等长，外层按 180° 翻转", true))
        add(RubikEntry("rex", "Rex Cube 雷克斯魔方", "八轴角转 · 6 中心 + 12 棱块 + 24 面块，绕顶角 120° 转动", true))
        add(RubikEntry("mastermorphix", "Mastermorphix 大师变形金字塔", "3×3 四面体变形 · 每面 9 块贴纸，沿棱轴翻半边 180°", true))
        add(RubikEntry("bump", "Bump Cube 凹凸魔方", "3×3 凸块异形 · 六面彩色，块面高低起伏", true))
        add(RubikEntry("ivy", "Ivy Cube 常春藤魔方", "4 个角块 + 6 个叶片中心，绕四面体顶角 120° 转动", true))
        add(RubikEntry("gigaminx", "Gigaminx 五阶五魔方", "正十二面体五层 · 每面 31 张贴纸，72° 面转", true))
        add(RubikEntry("fto", "FTO 八面体魔方", "正八面体 · 8 面 × 9 贴纸，绕面轴 120° 转动", true))
        add(RubikEntry("helicopter", "Helicopter Cube 直升机魔方", "十二轴转棱 · 8 角块 + 24 中心三角块，棱轴 180° 转动", true))
        add(RubikEntry("curvy_copter", "Curvy Copter 曲线直升机魔方", "花瓣曲线切面 · 8 角 + 24 中心 + 12 跨棱块，棱轴 180° 转动", true))
        add(RubikEntry("dogic", "Dogic 二十面体魔方", "正二十面体 20 色 · 80 块，顶点浅转 5 角尖 / 深转 5 整面", true))
        add(RubikEntry("impossiball", "Impossiball 球形魔方", "20 个三色三角块 · 12 个顶点圆盘，绕顶点 72° 转动", true))
        add(RubikEntry("alexander_star", "Alexander's Star 亚历山大之星", "大十二面体星形 · 30 个双色棱块，绕 12 个星顶 72° 转动", true))
    }

    val visibleEntries: List<RubikEntry>
        get() = entries.filter { SHOW_IRREGULAR || !it.irregular }

    fun find(key: String): RubikEntry = entries.firstOrNull { it.key == key } ?: entries.first()
}