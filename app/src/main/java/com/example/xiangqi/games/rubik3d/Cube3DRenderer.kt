package com.example.xiangqi.games.rubik3d

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.ArrayDeque
import java.util.Random
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3D 魔方 OpenGL 渲染与交互控制器。
 * 魔方状态、动画队列、相机与触摸手势都在 GL 线程上处理；自动求解在独立后台线程计算，
 * 避免高阶魔方计算时卡住画面和触摸。Activity 只通过 queueEvent 发指令。
 */
class Cube3DRenderer(val puzzle: Puzzle3D) : GLSurfaceView.Renderer {

    companion object {
        private const val DEFAULT_YAW = 0.62f
        private const val DEFAULT_PITCH = 0.42f
        private const val DEFAULT_DISTANCE = 7.4f
        private val solverExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "rubik3d-solver").apply { isDaemon = true }
        }
    }

    interface Listener {
        fun onCubeMessage(message: String)
        fun onCubeBusyChanged(busy: Boolean)
        fun onCubeSolved()
        fun onCubeAutoSolveChanged(running: Boolean)
        fun onCubeAutoStageChanged(message: String)
    }

    @Volatile
    var busy: Boolean = false
        private set

    var listener: Listener? = null
    private var hostView: Cube3DView? = null

    fun attachView(view: Cube3DView) {
        hostView = view
    }

    private enum class HistoryAction { RECORD, POP, UNDO, AUTO }
    private data class MoveRequest(val move: MoveSpec, val durationMs: Int, val action: HistoryAction)
    private class ActiveMove(
        val req: MoveRequest,
        val selectedIds: Set<Int>,
        val startNs: Long,
        val staticBatch: Batch,
        val movingBatch: Batch
    )

    private val history = ArrayList<MoveSpec>()
    private var userMoveCount = 0
    private var autoSolving = false
    private var autoComputing = false
    private val solveGeneration = AtomicInteger(0)
    private val pending = ArrayDeque<MoveRequest>()
    private var active: ActiveMove? = null
    @Volatile
    private var cachedSnapshot: String? = null
    private var highlightIds: Set<Int>? = null
    private var hintMove: MoveSpec? = null
    private var fullDirty = true
    private var fullBatch: Batch? = null
    private var animStatic: Batch? = null
    private var animMoving: Batch? = null

    // camera：始终以世界 Y 为上方向做端正球面旋转，只改水平角和俯仰角，不累积侧倾。
    private var camYaw = DEFAULT_YAW
    private var camPitch = DEFAULT_PITCH
    private var distance = DEFAULT_DISTANCE
    private var panX = 0f
    private var panY = 0f
    private var cameraMoved = false
    private var camSnapActive = false
    private var camSnapStartNs = 0L
    private var camSnapDurationMs = 180f
    private var camSnapFromYaw = DEFAULT_YAW
    private var camSnapToYaw = DEFAULT_YAW
    private var camSnapFromPitch = DEFAULT_PITCH
    private var camSnapToPitch = DEFAULT_PITCH
    private var camSnapFromDistance = DEFAULT_DISTANCE
    private var camSnapToDistance = DEFAULT_DISTANCE
    private var camSnapFromPanX = 0f
    private var camSnapToPanX = 0f
    private var camSnapFromPanY = 0f
    private var camSnapToPanY = 0f
    private var viewW = 1
    private var viewH = 1
    private val viewM = FloatArray(16)
    private val projM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val panM = FloatArray(16)
    private val panProjM = FloatArray(16)
    private var eyeWorld = V3(0f, 0f, 7f)

    // touch
    private var touchMode = 0
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var turnHit: PickHit? = null
    var touchSlopPx: Float = 24f

    // GL
    private var mainProg = 0
    private var bgProg = 0
    private var shadowProg = 0
    private var aPos = 0
    private var aNormal = 0
    private var aUv = 0
    private var aColor = 0
    private var aRounded = 0
    private var aMat = 0
    private var aHi = 0
    private var uMVP = 0
    private var uModel = 0
    private var uNormalMat = 0
    private var uCamPos = 0
    private var uLightDir = 0
    private var uTime = 0
    private val bgVbo = IntArray(1)
    private val shadowVbo = IntArray(1)
    private var shadowUvp = -1
    private var bgAPos = -1
    private var shadowAPos = -1
    private var shadowAUv = -1
    private var arrowProg = 0
    private var arrowAPos = -1
    private var arrowCenterNdc = -1
    private var arrowNdcPerPx = -1
    private var arrowRot = -1
    private var arrowMode = -1
    private var arrowHalfPx = -1
    private var arrowRadius = -1
    private var arrowHalfWidth = -1
    private var arrowOutline = -1
    private var arrowStart = -1
    private var arrowSweep = -1
    private var arrowHead0 = -1
    private var arrowHead1 = -1
    private var arrowHead2 = -1
    private var arrowStraightHalfLen = -1
    private var arrowShaftEndX = -1
    private val arrowQuad: FloatBuffer = toFloatBuffer(
        floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, -1f, 1f, 1f, -1f, 1f, 1f)
    )
    private val bgVertices = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val shadowY = -1.62f
    private val shadowR = 1.95f
    private val shadowVertices = floatArrayOf(
        -shadowR, shadowY, -shadowR, 0f, 0f,
        shadowR, shadowY, -shadowR, 1f, 0f,
        shadowR, shadowY, shadowR, 1f, 1f,
        -shadowR, shadowY, -shadowR, 0f, 0f,
        shadowR, shadowY, shadowR, 1f, 1f,
        -shadowR, shadowY, shadowR, 0f, 1f
    )

    private val tmpM = FloatArray(16)
    private val modelM = FloatArray(16)
    private val mvpM = FloatArray(16)
    private val rotM = FloatArray(16)
    private val normal3 = FloatArray(9)

    private val identity3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val lightDir = V3(0.36f, 0.86f, 0.56f).norm()

    private fun post(fn: () -> Unit) {
        val v = hostView
        if (v != null) v.post(fn) else fn()
    }

    private fun notifyMessage(msg: String) {
        post { listener?.onCubeMessage(msg) }
    }

    private fun notifyAutoStage(msg: String) {
        post { listener?.onCubeAutoStageChanged(msg) }
    }

    private fun setBusy(b: Boolean) {
        if (busy == b) return
        busy = b
        post { listener?.onCubeBusyChanged(b) }
    }

    private fun setAutoSolving(b: Boolean) {
        if (autoSolving == b) return
        autoSolving = b
        post { listener?.onCubeAutoSolveChanged(b) }
    }

    private fun refreshSnapshot() {
        cachedSnapshot = Cube3DStateCodec.encode(puzzle, history, userMoveCount)
    }

    /** 主线程读取最近一次已编码的稳定状态；真正刷新在 GL 线程或生命周期同步时执行。 */
    fun currentSnapshot(): String? = cachedSnapshot

    fun restorePersistedProgress(saved: Cube3DSavedProgress?) {
        history.clear()
        if (saved != null) {
            history.addAll(saved.history)
            userMoveCount = saved.userMoveCount.coerceIn(0, history.size)
        } else {
            userMoveCount = 0
        }
        refreshSnapshot()
    }

    private fun finishActiveMove(a: ActiveMove) {
        active = null
        puzzle.applyMove(a.req.move)
        applyHistory(a.req.action, a.req.move)
        a.staticBatch.release()
        a.movingBatch.release()
        animStatic = null
        animMoving = null
    }

    /** 退出界面时在 GL 线程调用：停下未完成的自动还原，把当前已转到的状态落成快照。 */
    fun flushForPause() {
        val a = active
        if (a != null) finishActiveMove(a)
        if (autoSolving) {
            pending.clear()
            clearHint()
            solveGeneration.incrementAndGet()
            autoComputing = false
            setAutoSolving(false)
            setBusy(false)
        } else if (a != null) {
            pending.clear()
            setBusy(false)
        }
        fullDirty = true
        refreshSnapshot()
    }

    private fun stopAutoSolve(announce: Boolean = true) {
        if (!autoSolving) return
        val wasComputing = autoComputing
        autoComputing = false
        // 使还在后台跑的求解结果失效（真正耗时的那次计算会在完成后被丢弃）。
        solveGeneration.incrementAndGet()
        active?.let { finishActiveMove(it) }
        pending.clear()
        clearHint()
        setAutoSolving(false)
        setBusy(false)
        fullDirty = true
        refreshSnapshot()
        if (announce) {
            notifyMessage(if (wasComputing) "已取消自动还原计算" else "已停止自动还原")
            hostView?.requestRender()
        }
    }

    // ---------------------------------------------------------------- camera controls (GL thread)

    /** 右上角“回正”：平滑回到初始端正视角、默认缩放，并回到屏幕中央。 */
    fun requestCameraReset() {
        startCameraSnap(
            camYaw + shortestYawDelta(camYaw, DEFAULT_YAW),
            DEFAULT_PITCH,
            DEFAULT_DISTANCE,
            0f,
            0f,
            230f
        )
    }

    private fun startCameraSnap(
        toYaw: Float,
        toPitch: Float,
        toDistance: Float,
        toPanX: Float = panX,
        toPanY: Float = panY,
        durationMs: Float
    ) {
        camSnapFromYaw = camYaw
        camSnapFromPitch = camPitch
        camSnapFromDistance = distance
        camSnapFromPanX = panX
        camSnapFromPanY = panY
        camSnapToYaw = toYaw
        camSnapToPitch = toPitch
        camSnapToDistance = toDistance
        camSnapToPanX = toPanX
        camSnapToPanY = toPanY
        camSnapDurationMs = durationMs
        camSnapStartNs = System.nanoTime()
        camSnapActive = true
        hostView?.requestRender()
    }

    /** 松手时如果接近水平/45°标准角，就轻轻吸过去；其余角度和平移位置保持不动。 */
    private fun snapCameraIfClose() {
        val targetYaw = snapYawTarget(camYaw)
        val targetPitch = snapPitchTarget(camPitch)
        if (targetYaw == null && targetPitch == null) return
        startCameraSnap(
            targetYaw ?: camYaw,
            targetPitch ?: camPitch,
            distance,
            panX,
            panY,
            150f
        )
    }

    private fun advanceCameraSnap(now: Long) {
        if (!camSnapActive) return
        val t = ((now - camSnapStartNs) / 1_000_000f / camSnapDurationMs).coerceIn(0f, 1f)
        val eased = t * t * (3f - 2f * t)
        camYaw = camSnapFromYaw + (camSnapToYaw - camSnapFromYaw) * eased
        camPitch = camSnapFromPitch + (camSnapToPitch - camSnapFromPitch) * eased
        distance = camSnapFromDistance + (camSnapToDistance - camSnapFromDistance) * eased
        panX = camSnapFromPanX + (camSnapToPanX - camSnapFromPanX) * eased
        panY = camSnapFromPanY + (camSnapToPanY - camSnapFromPanY) * eased
        if (t >= 1f) {
            camYaw = camSnapToYaw
            camPitch = camSnapToPitch
            distance = camSnapToDistance
            panX = camSnapToPanX
            panY = camSnapToPanY
            camSnapActive = false
        }
    }

    // ---------------------------------------------------------------- buttons (call on GL thread)

    private fun clearHint() {
        highlightIds = null
        hintMove = null
    }

    fun requestScramble() {
        if (busy) {
            notifyMessage("正在转动，请稍候")
            return
        }
        val count = puzzle.suggestedScrambleCount()
        val moves = puzzle.randomMoves(Random(), count)
        if (moves.isEmpty()) return
        clearHint()
        setBusy(true)
        // 随机打乱总是从还原态生成一套全新的乱局，避免连续打乱把历史越堆越长。
        puzzle.reset()
        history.clear()
        userMoveCount = 0
        // 高阶魔方打乱有几百步，逐步动画既慢又没意义：直接算到最终乱局，再一次性重绘。
        for (m in moves) {
            puzzle.applyMove(m)
            appendHistory(m)
        }
        fullDirty = true
        refreshSnapshot()
        setBusy(false)
        notifyMessage("已随机打乱（共 ${moves.size} 步）")
        hostView?.requestRender()
    }

    fun requestReset() {
        pending.clear()
        active = null
        solveGeneration.incrementAndGet()
        autoComputing = false
        releaseAnimBatches()
        releaseFullBatch()
        puzzle.reset()
        history.clear()
        userMoveCount = 0
        clearHint()
        fullDirty = true
        setAutoSolving(false)
        setBusy(false)
        refreshSnapshot()
        post {
            listener?.onCubeMessage("已还原到最初形态")
        }
        hostView?.requestRender()
    }

    fun requestHint() {
        if (busy) {
            notifyMessage("正在转动，请稍候")
            return
        }
        // 优先根据当前真实状态求解下一步；未接入真求解器的魔方再退回历史逆推。
        val solvedMoves = RubikSolver.solve(puzzle)
        val next = when {
            solvedMoves != null && solvedMoves.isNotEmpty() -> solvedMoves.first()
            solvedMoves != null && solvedMoves.isEmpty() -> {
                notifyMessage("已经是最初形态啦")
                return
            }
            isOrdinaryCube() -> {
                notifyMessage("暂时算不出下一步，请稍后再试")
                return
            }
            else -> history.lastOrNull()?.inverted()
        }
        if (next == null) {
            notifyMessage("已经是最初形态啦")
            return
        }
        val sel = puzzle.selectedPieceIds(next)
        if (sel.isEmpty()) {
            notifyMessage("已经是最初形态啦")
            return
        }
        highlightIds = sel
        hintMove = next
        fullDirty = true
        notifyMessage("提示：顺着黄色箭头绕圈的方向，转动高亮的这一层")
        hostView?.requestRender()
    }

    fun requestUndo() {
        if (busy) {
            notifyMessage("正在转动，请稍候")
            return
        }
        if (userMoveCount <= 0 || history.isEmpty()) {
            notifyMessage("没有可撤销的步骤")
            return
        }
        val next = history.last().inverted()
        clearHint()
        pending.add(MoveRequest(next, 115, HistoryAction.UNDO))
        userMoveCount = max(0, userMoveCount - 1)
        setBusy(true)
        hostView?.requestRender()
    }

    private fun isOrdinaryCube(): Boolean {
        val p = puzzle as? CubeLikePuzzle ?: return false
        return p.nx == p.ny && p.ny == p.nz && p.nx >= 2 &&
            p.shape == CubeShape.NORMAL && p.allowedAxes.size == 3
    }

    fun requestAutoSolve() {
        // 自动还原计算或播放进行中：再点一次立刻停下/取消。
        if (autoSolving) {
            stopAutoSolve()
            return
        }
        if (busy) {
            notifyMessage("正在转动，请稍候")
            return
        }
        if (puzzle.isSolved()) {
            notifyMessage("已经是最初形态啦")
            return
        }
        clearHint()
        // 给后台求解线程拍一份独立快照，后台只操作克隆出来的魔方，绝不碰渲染线程里的正式状态。
        val snapshot = Cube3DStateCodec.encode(puzzle, history, userMoveCount)
        val savedHistory = ArrayList(history)
        val key = puzzle.key
        val ordinary = isOrdinaryCube()
        val token = solveGeneration.incrementAndGet()
        autoComputing = true
        setAutoSolving(true)
        setBusy(true)
        notifyAutoStage("正在后台计算还原步骤…")
        hostView?.requestRender()
        val view = hostView
        solverExecutor.execute solverTask@{
            if (solveGeneration.get() != token) return@solverTask
            var solution: List<MoveSpec>? = null
            try {
                val copy = RubikFactory.create(key)
                val restored = Cube3DStateCodec.restore(snapshot, copy)
                if (restored == null || solveGeneration.get() != token) return@solverTask
                solution = RubikSolver.solve(copy)
            } catch (_: Throwable) {
                solution = null
            }
            if (solveGeneration.get() != token) return@solverTask
            val callbackView = view ?: return@solverTask
            callbackView.post {
                callbackView.queueEvent {
                    onAutoSolutionReady(token, solution, savedHistory, ordinary)
                }
            }
        }
    }

    /** 后台求解完成（GL 线程）：校验这次结果仍有效后，才开始逐步播放还原动画。 */
    private fun onAutoSolutionReady(
        token: Int,
        solution: List<MoveSpec>?,
        savedHistory: List<MoveSpec>,
        ordinary: Boolean
    ) {
        if (token != solveGeneration.get() || !autoSolving) return
        autoComputing = false
        if (solution != null) {
            if (solution.isEmpty()) {
                finishAutoWithoutMoves("已经是最初形态啦")
                return
            }
            val dur = autoAnimationDuration(solution.size)
            history.clear()
            userMoveCount = 0
            pending.clear()
            for (m in solution) pending.add(MoveRequest(m, dur, HistoryAction.AUTO))
            refreshSnapshot()
            notifyAutoStage("自动还原中（共 ${solution.size} 步）…再点“停止还原”可停下")
            hostView?.requestRender()
            return
        }
        // 2×2～32×32 普通正方体必须按当前状态真求解，绝不退回历史倒放。
        if (ordinary) {
            finishAutoWithoutMoves("暂时算不出还原步骤，请稍后再试")
            return
        }
        // 未接入真求解器的复杂异形魔方：仍然一步一步动画，不再瞬回。
        if (savedHistory.isEmpty()) {
            finishAutoWithoutMoves("暂不支持该魔方的自动求解")
            return
        }
        val invs = savedHistory.asReversed().map { it.inverted() }
        val dur = fallbackAutoDuration(invs.size)
        userMoveCount = 0
        pending.clear()
        for (m in invs) pending.add(MoveRequest(m, dur, HistoryAction.POP))
        refreshSnapshot()
        notifyAutoStage("自动还原中（共 ${invs.size} 步）…再点“停止还原”可停下")
        hostView?.requestRender()
    }

    private fun finishAutoWithoutMoves(message: String) {
        setAutoSolving(false)
        setBusy(false)
        notifyMessage(message)
        hostView?.requestRender()
    }

    private fun autoAnimationDuration(size: Int): Int = when {
        // 高阶长解仍逐步执行每一步，但按总步数分档加速，避免 16×16/32×32 要播好几分钟。
        size > 6000 -> 6
        size > 3000 -> 8
        size > 1200 -> 10
        size > 700 -> 14
        size > 300 -> 18
        size > 160 -> 22
        size > 80 -> 30
        size > 40 -> 42
        size > 20 -> 58
        else -> 76
    }

    private fun fallbackAutoDuration(size: Int): Int = when {
        size > 300 -> 14
        size > 150 -> 20
        size > 80 -> 28
        size > 40 -> 38
        size > 18 -> 52
        else -> 72
    }

    private fun submitTouchMove(move: MoveSpec) {
        if (busy) return
        clearHint()
        pending.add(MoveRequest(move, 145, HistoryAction.RECORD))
        userMoveCount++
        setBusy(true)
        hostView?.requestRender()
    }

    private fun appendHistory(move: MoveSpec) {
        val a = normalizeAngle(move.angleDeg)
        if (abs(a) < 0.02f) return
        // 每一步都单独记下来，方便撤销只退回玩家自己的上一步。
        history.add(move.copy(angleDeg = a))
    }

    private fun applyHistory(action: HistoryAction, move: MoveSpec) {
        when (action) {
            HistoryAction.RECORD -> appendHistory(move)
            HistoryAction.POP, HistoryAction.UNDO -> if (history.isNotEmpty()) history.removeAt(history.size - 1)
            HistoryAction.AUTO -> Unit
        }
    }

    // ---------------------------------------------------------------- touch (queued to GL thread)

    fun onTouchQueued(action: Int, x0: Float, y0: Float, x1: Float, y1: Float, pointerCount: Int) {
        if (viewW <= 1 || viewH <= 1) return
        when (action) {
            android.view.MotionEvent.ACTION_DOWN -> {
                downX = x0; downY = y0; lastX = x0; lastY = y0
                turnHit = null
                cameraMoved = false
                if (camSnapActive) {
                    camYaw = camSnapToYaw
                    camPitch = camSnapToPitch
                    distance = camSnapToDistance
                    panX = camSnapToPanX
                    panY = camSnapToPanY
                    camSnapActive = false
                }
                if (busy) {
                    touchMode = 1
                } else {
                    val hit = pickAt(x0, y0)
                    if (hit != null) {
                        touchMode = 2
                        turnHit = hit
                    } else {
                        touchMode = 1
                    }
                }
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                touchMode = 4
                turnHit = null
                lastSpan = if (pointerCount >= 2) span(x0, y0, x1, y1) else 0f
                lastMidX = (x0 + x1) * 0.5f
                lastMidY = (y0 + y1) * 0.5f
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (pointerCount >= 2) {
                    val sp = span(x0, y0, x1, y1)
                    val midX = (x0 + x1) * 0.5f
                    val midY = (y0 + y1) * 0.5f
                    if (touchMode != 4) {
                        touchMode = 4
                        lastSpan = sp
                        lastMidX = midX
                        lastMidY = midY
                    } else {
                        var changed = false
                        // 两指张合 → 缩放
                        if (lastSpan > 1f && sp > 1f) {
                            val factor = (sp / lastSpan).coerceIn(0.7f, 1.4f)
                            distance = (distance / factor).coerceIn(4.2f, 13.5f)
                            lastSpan = sp
                            changed = true
                        }
                        // 两指整体同向滑 → 屏幕平移（与张合同时发生时两者互不干扰）
                        val pdx = midX - lastMidX
                        val pdy = midY - lastMidY
                        if (abs(pdx) + abs(pdy) > 0.01f) {
                            val movedPan = updateCameraPan(panX, panY, pdx, pdy, viewW, viewH)
                            panX = movedPan.first
                            panY = movedPan.second
                            changed = true
                        }
                        lastMidX = midX
                        lastMidY = midY
                        if (changed) hostView?.requestRender()
                    }
                    return
                }
                if (touchMode == 4) return
                val dx = x0 - lastX
                val dy = y0 - lastY
                when (touchMode) {
                    1 -> {
                        if (abs(x0 - downX) + abs(y0 - downY) > 2f) cameraMoved = true
                        val angles = orbitCameraAngles(camYaw, camPitch, dx, dy)
                        camYaw = angles.yaw
                        camPitch = angles.pitch
                        lastX = x0; lastY = y0
                        hostView?.requestRender()
                    }
                    2 -> {
                        val tx = x0 - downX
                        val ty = y0 - downY
                        if (tx * tx + ty * ty > touchSlopPx * touchSlopPx) {
                            val hit = turnHit
                            if (hit != null && !busy) {
                                updateCamera()
                                val move = computeTouchMove(hit, V3(tx, ty, 0f))
                                if (move != null) submitTouchMove(move)
                            }
                            touchMode = 3
                            turnHit = null
                        }
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP,
            android.view.MotionEvent.ACTION_CANCEL -> {
                if (action == android.view.MotionEvent.ACTION_UP && touchMode == 1 && cameraMoved) {
                    snapCameraIfClose()
                }
                touchMode = 0
                turnHit = null
                lastSpan = 0f
                cameraMoved = false
            }
            android.view.MotionEvent.ACTION_POINTER_UP -> {
                // 等全部手指抬起再重新开始手势，避免双指缩放后误转层。
                touchMode = 5
                turnHit = null
                lastSpan = 0f
            }
        }
    }

    private fun span(x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx = x1 - x0; val dy = y1 - y0
        return sqrt(dx * dx + dy * dy)
    }

    private fun updateCamera() {
        val cp = cos(camPitch)
        val ex = distance * cp * sin(camYaw)
        val ey = distance * sin(camPitch)
        val ez = distance * cp * cos(camYaw)
        eyeWorld = V3(ex, ey, ez)
        Matrix.setLookAtM(
            viewM, 0, ex, ey, ez,
            0f, 0f, 0f,
            0f, 1f, 0f
        )
        val aspect = viewW.toFloat() / max(1, viewH).toFloat()
        Matrix.perspectiveM(projM, 0, 45f, aspect, 0.1f, 100f)
        // 投影后统一叠加屏幕空间平移；渲染、提示箭头与点击拾取都使用这套 panProjM/vpM。
        val ndc = cameraPanNdc(panX, panY, viewW, viewH)
        Matrix.setIdentityM(panM, 0)
        Matrix.translateM(panM, 0, ndc.first, ndc.second, 0f)
        Matrix.multiplyMM(panProjM, 0, panM, 0, projM, 0)
        Matrix.multiplyMM(vpM, 0, panProjM, 0, viewM, 0)
    }

    private fun pickAt(sx: Float, sy: Float): PickHit? {
        updateCamera()
        val inv = FloatArray(16)
        Matrix.invertM(inv, 0, vpM, 0)
        val nx = (sx / viewW) * 2f - 1f
        val ny = 1f - (sy / viewH) * 2f
        val near = unproject(inv, nx, ny, -1f)
        val far = unproject(inv, nx, ny, 1f)
        val dir = (far - near).norm()
        val scale = puzzle.renderScale
        val ro = near * (1f / scale)
        return puzzle.pick(ro, dir)
    }

    private fun unproject(inv: FloatArray, nx: Float, ny: Float, nz: Float): V3 {
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, inv, 0, floatArrayOf(nx, ny, nz, 1f), 0)
        val w = if (abs(out[3]) < 1e-6f) 1e-6f else out[3]
        return V3(out[0] / w, out[1] / w, out[2] / w)
    }

    private fun computeTouchMove(hit: PickHit, drag: V3): MoveSpec? {
        val scale = puzzle.renderScale
        val clip = FloatArray(4)
        val point = FloatArray(4)
        val project: (V3) -> Pair<Float, Float> = { p ->
            point[0] = p.x * scale; point[1] = p.y * scale; point[2] = p.z * scale; point[3] = 1f
            Matrix.multiplyMV(clip, 0, vpM, 0, point, 0)
            val w = if (abs(clip[3]) < 1e-5f) 1e-5f else clip[3]
            val sx = (clip[0] / w * 0.5f + 0.5f) * viewW
            val sy = (1f - (clip[1] / w * 0.5f + 0.5f)) * viewH
            sx to sy
        }
        val projectDelta: (V3, V3) -> V3 = { p, d ->
            val p0 = project(p)
            val p1 = project(p + d)
            V3(p1.first - p0.first, p1.second - p0.second, 0f)
        }
        val move = puzzle.touchMove(hit, drag, projectDelta)
        if (move == null && puzzle is Square1Puzzle &&
            abs(drag.y) > abs(drag.x) * 1.15f && !puzzle.canSlice()
        ) {
            notifyMessage("切片缝隙没对齐：先把上下层的块缝转到切口处")
        } else if (move == null && puzzle is CubeLikePuzzle && puzzle.locksMiddleSlice) {
            notifyMessage("这种异形魔方只能转最外层，中间层是固定的")
        }
        return move
    }

    // ---------------------------------------------------------------- GL lifecycle

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.02f, 0.03f, 0.06f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        mainProg = buildMainProgram()
        bgProg = buildBgProgram()
        shadowProg = buildShadowProgram()
        arrowProg = buildArrowProgram()
        val posLoc = GLES20.glGetAttribLocation(mainProg, "aPos")
        aPos = posLoc
        aNormal = GLES20.glGetAttribLocation(mainProg, "aNormal")
        aUv = GLES20.glGetAttribLocation(mainProg, "aUv")
        aColor = GLES20.glGetAttribLocation(mainProg, "aColor")
        aRounded = GLES20.glGetAttribLocation(mainProg, "aRounded")
        aMat = GLES20.glGetAttribLocation(mainProg, "aMat")
        aHi = GLES20.glGetAttribLocation(mainProg, "aHi")
        uMVP = GLES20.glGetUniformLocation(mainProg, "uMVP")
        uModel = GLES20.glGetUniformLocation(mainProg, "uModel")
        uNormalMat = GLES20.glGetUniformLocation(mainProg, "uNormalMat")
        uCamPos = GLES20.glGetUniformLocation(mainProg, "uCamPos")
        uLightDir = GLES20.glGetUniformLocation(mainProg, "uLightDir")
        uTime = GLES20.glGetUniformLocation(mainProg, "uTime")
        bgAPos = GLES20.glGetAttribLocation(bgProg, "aPos")
        shadowUvp = GLES20.glGetUniformLocation(shadowProg, "uMVP")
        shadowAPos = GLES20.glGetAttribLocation(shadowProg, "aPos")
        shadowAUv = GLES20.glGetAttribLocation(shadowProg, "aUv")
        arrowAPos = GLES20.glGetAttribLocation(arrowProg, "aPos")
        arrowCenterNdc = GLES20.glGetUniformLocation(arrowProg, "uCenterNdc")
        arrowNdcPerPx = GLES20.glGetUniformLocation(arrowProg, "uNdcPerPx")
        arrowRot = GLES20.glGetUniformLocation(arrowProg, "uRot")
        arrowMode = GLES20.glGetUniformLocation(arrowProg, "uMode")
        arrowHalfPx = GLES20.glGetUniformLocation(arrowProg, "uHalfPx")
        arrowRadius = GLES20.glGetUniformLocation(arrowProg, "uRadius")
        arrowHalfWidth = GLES20.glGetUniformLocation(arrowProg, "uHalfWidth")
        arrowOutline = GLES20.glGetUniformLocation(arrowProg, "uOutline")
        arrowStart = GLES20.glGetUniformLocation(arrowProg, "uStart")
        arrowSweep = GLES20.glGetUniformLocation(arrowProg, "uSweep")
        arrowHead0 = GLES20.glGetUniformLocation(arrowProg, "uHead0")
        arrowHead1 = GLES20.glGetUniformLocation(arrowProg, "uHead1")
        arrowHead2 = GLES20.glGetUniformLocation(arrowProg, "uHead2")
        arrowStraightHalfLen = GLES20.glGetUniformLocation(arrowProg, "uStraightHalfLen")
        arrowShaftEndX = GLES20.glGetUniformLocation(arrowProg, "uShaftEndX")

        // context 重建后旧 VBO 已失效，只保留 CPU 逻辑状态，重新构建批次。
        fullBatch = null
        animStatic = null
        animMoving = null
        fullDirty = true
        val a = active
        if (a != null) {
            active = null
            puzzle.applyMove(a.req.move)
            applyHistory(a.req.action, a.req.move)
            if (pending.isEmpty()) {
                busy = false
            }
        }
        initStaticGlBuffers()
        hostView?.requestRender()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = max(1, width)
        viewH = max(1, height)
        GLES20.glViewport(0, 0, viewW, viewH)
        updateCamera()
        hostView?.requestRender()
    }

    override fun onDrawFrame(gl: GL10?) {
        if (mainProg == 0) return
        val now = System.nanoTime()
        advanceCameraSnap(now)
        if (active == null && pending.isNotEmpty()) startNextPending(now)

        val a = active
        if (a != null) {
            val elapsed = (now - a.startNs) / 1_000_000f
            val t = (elapsed / a.req.durationMs).coerceIn(0f, 1f)
            if (t >= 1f) {
                finishActiveMove(a)
                if (pending.isNotEmpty()) {
                    if (autoSolving && pending.size % 64 == 0) refreshSnapshot()
                    startNextPending(now)
                } else {
                    fullDirty = true
                    val solved = puzzle.isSolved()
                    val wasAuto = autoSolving
                    if (wasAuto) setAutoSolving(false)
                    setBusy(false)
                    refreshSnapshot()
                    if (solved) {
                        post { listener?.onCubeSolved() }
                    } else if (a.req.action == HistoryAction.UNDO) {
                        notifyMessage("已撤销一步")
                    }
                }
            }
        }
        if (active == null && fullDirty) buildFullBatch()
        updateCamera()
        drawScene(now)
        if (active != null || camSnapActive) hostView?.requestRender()
    }

    private fun startNextPending(now: Long) {
        val req = pending.removeFirst()
        val selected = puzzle.selectedPieceIds(req.move)
        releaseAnimBatches()
        releaseFullBatch()
        clearHint()
        fullDirty = false
        animStatic = buildBatch(includeStaticBody = true) { p -> p.id !in selected }
        animMoving = buildBatch(includeStaticBody = false) { p -> p.id in selected }
        active = ActiveMove(req, selected, now, animStatic!!, animMoving!!)
    }

    private fun releaseAnimBatches() {
        animStatic?.release(); animStatic = null
        animMoving?.release(); animMoving = null
    }

    private fun releaseFullBatch() {
        fullBatch?.release(); fullBatch = null
    }

    private fun buildFullBatch() {
        releaseFullBatch()
        fullBatch = buildBatch(includeStaticBody = true) { true }
        fullDirty = false
    }

    // ---------------------------------------------------------------- drawing

    private fun initStaticGlBuffers() {
        GLES20.glGenBuffers(1, bgVbo, 0)
        val bgBuf = ByteBuffer.allocateDirect(bgVertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        bgBuf.put(bgVertices).position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bgVbo[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bgVertices.size * 4, bgBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glGenBuffers(1, shadowVbo, 0)
        val shBuf = ByteBuffer.allocateDirect(shadowVertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        shBuf.put(shadowVertices).position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shadowVbo[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, shadowVertices.size * 4, shBuf, GLES20.GL_STATIC_DRAW)
    }

    private fun drawScene(now: Long) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        drawBackground()
        // 已取消地面假阴影，避免固定阴影块遮住魔方和背景。
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(mainProg)

        val scale = puzzle.renderScale
        val a = active
        if (a != null) {
            val elapsed = (now - a.startNs) / 1_000_000f
            val t = (elapsed / a.req.durationMs).coerceIn(0f, 1f)
            val angle = a.req.move.angleDeg * t
            drawBatchWithModel(a.staticBatch, identityModel = true, axis = null, angle = 0f, scale = scale, now = now)
            drawBatchWithModel(a.movingBatch, identityModel = false, axis = a.req.move.axis, angle = angle, scale = scale, now = now)
        } else {
            fullBatch?.let {
                drawBatchWithModel(it, identityModel = true, axis = null, angle = 0f, scale = scale, now = now)
            }
            drawHintArrow()
        }
    }

    private fun drawHintArrow() {
        val move = hintMove ?: return
        if (arrowProg == 0 || viewW <= 1 || viewH <= 1) return
        val ax = move.axis.norm()
        val ref = if (abs(ax.y) < 0.85f) V3.Y else V3.X
        val e1 = (ref - ax * (ref dot ax)).norm()
        val e2 = ax cross e1
        val s = puzzle.renderScale
        // 用高亮层的真实位置做箭头锚点：外层就落在那一行/列上，宽层取所选范围的中点。
        var alongSum = 0f
        var alongCount = 0
        for (p in puzzle.pieces) {
            if (puzzle.matches(p, move)) {
                alongSum += (p.center dot ax) * s
                alongCount++
            }
        }
        val fallbackAlong = when (move.mode) {
            SelectMode.LAYER -> move.value * s
            SelectMode.DOT_ABOVE -> 0.42f * puzzle.halfExtent * s
            SelectMode.DOT_BELOW -> -0.42f * puzzle.halfExtent * s
        }
        val layerCenter = ax * (if (alongCount > 0) alongSum / alongCount else fallbackAlong)
        val p0 = projectPointToNdc(layerCenter)

        val minDim = min(viewW, viewH).toFloat()
        val radiusPx = 0.18f * minDim
        val halfWidth = max(4.5f, minDim * 0.0105f)
        val headHalf = halfWidth * 3.1f
        val headLen = halfWidth * 7.2f
        val outline = max(2.2f, minDim * 0.0028f)

        val camDir = eyeWorld.norm()
        val axisToCamera = abs(ax dot camDir)
        // 转动平面大致正对镜头时画圆弧；从侧面看（轴线在屏幕上）时改成沿真实运动方向的直箭头。
        val straightMode = axisToCamera < 0.55f
        var mode = 0f
        var rotX = 1f
        var rotY = 0f
        var reach: Float
        var start = 0f
        var sweep = 0f
        var h0x = 0f
        var h0y = 0f
        var h1x = 0f
        var h1y = 0f
        var h2x = 0f
        var h2y = 0f
        var straightHalfLen = 0f
        var shaftEndX = 0f

        if (straightMode) {
            // 侧视时，取该层最靠镜头的位置，计算它绕轴转过正角度时的屏幕速度方向。
            var radialRaw = camDir - ax * (camDir dot ax)
            if (radialRaw.length() < 0.001f) radialRaw = e1
            val radial = radialRaw.norm()
            val vel = ax cross radial
            val turnSign = if (move.angleDeg >= 0f) 1f else -1f
            val pNext = projectPointToNdc(layerCenter + vel * (turnSign * 0.8f))
            val dxPx = (pNext.x - p0.x) * viewW * 0.5f
            val dyPx = (pNext.y - p0.y) * viewH * 0.5f
            val screenAngle = if (dxPx * dxPx + dyPx * dyPx < 1f) 0f
            else Math.atan2(dyPx.toDouble(), dxPx.toDouble()).toFloat()
            rotX = cos(screenAngle)
            rotY = sin(screenAngle)
            mode = 1f
            straightHalfLen = radiusPx * 1.18f
            shaftEndX = straightHalfLen - headLen * 0.85f
            h0x = shaftEndX; h0y = headHalf
            h1x = shaftEndX; h1y = -headHalf
            h2x = straightHalfLen; h2y = 0f
            reach = straightHalfLen + outline + 2f
        } else {
            // 平面视角：在垂直于轴的真实转动平面里画圆弧，方向用投影后的转轴朝向判断。
            val p1 = projectPointToNdc(layerCenter + e1 * 0.8f)
            val p2 = projectPointToNdc(layerCenter + e2 * 0.8f)
            val screenCross = (p1.x - p0.x) * (p2.y - p0.y) - (p1.y - p0.y) * (p2.x - p0.x)
            val screenPositive = if (screenCross >= 0f) 1f else -1f
            val physicalSign = if (move.angleDeg >= 0f) 1f else -1f
            val dir = physicalSign * screenPositive
            // 90° 转层画 205° 圆弧，180° 转层画 245° 圆弧，圈得足够长，方向一眼能看清。
            val spanDeg = if (abs(move.angleDeg) >= 135f) 245f else 205f
            sweep = dir * Math.toRadians(spanDeg.toDouble()).toFloat()
            start = -sweep * 0.5f
            val endA = start + sweep
            val cs = cos(endA)
            val sn = sin(endA)
            val endPx = cs * radiusPx
            val endPy = sn * radiusPx
            val tanX = -sn * dir
            val tanY = cs * dir
            h0x = endPx + cs * headHalf
            h0y = endPy + sn * headHalf
            h1x = endPx - cs * headHalf
            h1y = endPy - sn * headHalf
            h2x = endPx + tanX * headLen
            h2y = endPy + tanY * headLen
            reach = sqrt(radiusPx * radiusPx + (headLen + headHalf) * (headLen + headHalf)) + outline + 2f
        }

        val boundPx = reach * (abs(rotX) + abs(rotY))
        val halfNdcX = boundPx * 2f / viewW
        val halfNdcY = boundPx * 2f / viewH
        val cxMax = max(0f, 1f - halfNdcX - 0.015f)
        val cyMax = max(0f, 1f - halfNdcY - 0.015f)
        val cx = p0.x.coerceIn(-cxMax, cxMax)
        val cy = p0.y.coerceIn(-cyMax, cyMax)

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(arrowProg)
        GLES20.glUniform2f(arrowCenterNdc, cx, cy)
        GLES20.glUniform2f(arrowNdcPerPx, 2f / viewW, 2f / viewH)
        GLES20.glUniform2f(arrowRot, rotX, rotY)
        GLES20.glUniform1f(arrowMode, mode)
        GLES20.glUniform1f(arrowHalfPx, reach)
        GLES20.glUniform1f(arrowRadius, radiusPx)
        GLES20.glUniform1f(arrowHalfWidth, halfWidth)
        GLES20.glUniform1f(arrowOutline, outline)
        GLES20.glUniform1f(arrowStart, start)
        GLES20.glUniform1f(arrowSweep, sweep)
        GLES20.glUniform2f(arrowHead0, h0x, h0y)
        GLES20.glUniform2f(arrowHead1, h1x, h1y)
        GLES20.glUniform2f(arrowHead2, h2x, h2y)
        GLES20.glUniform1f(arrowStraightHalfLen, straightHalfLen)
        GLES20.glUniform1f(arrowShaftEndX, shaftEndX)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnableVertexAttribArray(arrowAPos)
        GLES20.glVertexAttribPointer(arrowAPos, 2, GLES20.GL_FLOAT, false, 0, arrowQuad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(arrowAPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(true)
    }

    private fun projectPointToNdc(p: V3): V3 {
        val out = FloatArray(4)
        Matrix.multiplyMV(out, 0, vpM, 0, floatArrayOf(p.x, p.y, p.z, 1f), 0)
        val w = if (abs(out[3]) < 1e-6f) 1e-6f else out[3]
        return V3(out[0] / w, out[1] / w, 0f)
    }

    private fun drawBackground() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(bgProg)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bgVbo[0])
        GLES20.glEnableVertexAttribArray(bgAPos)
        GLES20.glVertexAttribPointer(bgAPos, 2, GLES20.GL_FLOAT, false, 8, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(bgAPos)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private fun drawShadow() {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(shadowProg)
        // shadow 已经处于标准化的世界坐标中
        Matrix.multiplyMM(mvpM, 0, panProjM, 0, viewM, 0)
        // 需要 wait 模型缩放？影子坐标已按 ±1.95 归一化到渲染空间，直接使用 VP。
        GLES20.glUniformMatrix4fv(shadowUvp, 1, false, mvpM, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shadowVbo[0])
        GLES20.glEnableVertexAttribArray(shadowAPos)
        GLES20.glEnableVertexAttribArray(shadowAUv)
        GLES20.glVertexAttribPointer(shadowAPos, 3, GLES20.GL_FLOAT, false, 20, 0)
        GLES20.glVertexAttribPointer(shadowAUv, 2, GLES20.GL_FLOAT, false, 20, 12)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6)
        GLES20.glDisableVertexAttribArray(shadowAPos)
        GLES20.glDisableVertexAttribArray(shadowAUv)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glDepthMask(true)
    }

    private fun drawBatchWithModel(batch: Batch, identityModel: Boolean, axis: V3?, angle: Float, scale: Float, now: Long) {
        if (batch.vertexCount == 0) return
        batch.ensureUploaded()
        Matrix.setIdentityM(rotM, 0)
        if (!identityModel && axis != null) {
            Matrix.rotateM(rotM, 0, angle, axis.x, axis.y, axis.z)
        }
        // model = R * S（均匀缩放，顺序不影响结果）
        Matrix.setIdentityM(modelM, 0)
        Matrix.multiplyMM(modelM, 0, rotM, 0, identityScale(scale), 0)
        Matrix.multiplyMM(tmpM, 0, viewM, 0, modelM, 0)
        // 必须与 click 拾取共用带平移到 panProjM，避免画面与触摸命中区错位。
        Matrix.multiplyMM(mvpM, 0, panProjM, 0, tmpM, 0)
        if (identityModel || axis == null || angle == 0f) {
            System.arraycopy(identity3, 0, normal3, 0, 9)
        } else {
            // 从 rotM 取旋转部分的列主序 3x3
            normal3[0] = rotM[0]; normal3[1] = rotM[1]; normal3[2] = rotM[2]
            normal3[3] = rotM[4]; normal3[4] = rotM[5]; normal3[5] = rotM[6]
            normal3[6] = rotM[8]; normal3[7] = rotM[9]; normal3[8] = rotM[10]
        }
        GLES20.glUseProgram(mainProg)
        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvpM, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, modelM, 0)
        GLES20.glUniformMatrix3fv(uNormalMat, 1, false, normal3, 0)
        GLES20.glUniform3f(uCamPos, eyeWorld.x, eyeWorld.y, eyeWorld.z)
        GLES20.glUniform3f(uLightDir, lightDir.x, lightDir.y, lightDir.z)
        GLES20.glUniform1f(uTime, (now % 1_000_000_000_000L).toFloat() / 1_000_000_000f)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, batch.vboId)
        val stride = 14 * 4
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glEnableVertexAttribArray(aColor)
        GLES20.glEnableVertexAttribArray(aRounded)
        GLES20.glEnableVertexAttribArray(aMat)
        GLES20.glEnableVertexAttribArray(aHi)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 12)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, stride, 24)
        GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, stride, 32)
        GLES20.glVertexAttribPointer(aRounded, 1, GLES20.GL_FLOAT, false, stride, 44)
        GLES20.glVertexAttribPointer(aMat, 1, GLES20.GL_FLOAT, false, stride, 48)
        GLES20.glVertexAttribPointer(aHi, 1, GLES20.GL_FLOAT, false, stride, 52)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, batch.vertexCount)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aUv)
        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glDisableVertexAttribArray(aRounded)
        GLES20.glDisableVertexAttribArray(aMat)
        GLES20.glDisableVertexAttribArray(aHi)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    private val scaleScratch = FloatArray(16)
    private fun identityScale(scale: Float): FloatArray {
        Matrix.setIdentityM(scaleScratch, 0)
        scaleScratch[0] = scale
        scaleScratch[5] = scale
        scaleScratch[10] = scale
        return scaleScratch
    }

    private fun toFloatBuffer(arr: FloatArray): FloatBuffer {
        val buf = ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(arr).position(0)
        return buf
    }

    private fun buildArrowProgram(): Int {
        // 提示箭头在片段着色器里用有向距离场画出来：圆弧/直箭头、圆头尾、箭头和描边都能抗锯齿，边缘干净。
        val vs = """
            attribute vec2 aPos;
            uniform vec2 uCenterNdc;
            uniform float uHalfPx;
            uniform vec2 uNdcPerPx;
            uniform vec2 uRot;
            varying vec2 vP;
            void main() {
                vec2 p = aPos * uHalfPx;
                vP = p;
                vec2 rp = vec2(p.x * uRot.x - p.y * uRot.y, p.x * uRot.y + p.y * uRot.x);
                gl_Position = vec4(uCenterNdc + rp * uNdcPerPx, 0.0, 1.0);
            }
        """.trimIndent()
        val fs = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vP;
            uniform float uMode;
            uniform float uRadius;
            uniform float uHalfWidth;
            uniform float uOutline;
            uniform float uStart;
            uniform float uSweep;
            uniform float uStraightHalfLen;
            uniform float uShaftEndX;
            uniform vec2 uHead0;
            uniform vec2 uHead1;
            uniform vec2 uHead2;
            const float TAU = 6.28318530718;
            float sdSegment(vec2 p, vec2 a, vec2 b) {
                vec2 pa = p - a;
                vec2 ba = b - a;
                float h = clamp(dot(pa, ba) / max(dot(ba, ba), 0.000001), 0.0, 1.0);
                return length(pa - ba * h);
            }
            float sdTriangle(vec2 p, vec2 a, vec2 b, vec2 c) {
                float d = min(min(sdSegment(p, a, b), sdSegment(p, b, c)), sdSegment(p, c, a));
                float c1 = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x);
                float c2 = (c.x - b.x) * (p.y - b.y) - (c.y - b.y) * (p.x - b.x);
                float c3 = (a.x - c.x) * (p.y - c.y) - (a.y - c.y) * (p.x - c.x);
                bool hasNeg = (c1 < 0.0) || (c2 < 0.0) || (c3 < 0.0);
                bool hasPos = (c1 > 0.0) || (c2 > 0.0) || (c3 > 0.0);
                return (hasNeg && hasPos) ? d : -d;
            }
            void main() {
                float dShape;
                float dStroke;
                float t;
                if (uMode > 0.5) {
                    float dShaft = sdSegment(vP, vec2(-uStraightHalfLen, 0.0), vec2(uShaftEndX, 0.0)) - uHalfWidth;
                    float dHeadS = sdTriangle(vP, uHead0, uHead1, uHead2);
                    dShape = min(dShaft, dHeadS);
                    dStroke = dShaft;
                    t = clamp((vP.x + uStraightHalfLen) / max(2.0 * uStraightHalfLen, 1.0), 0.0, 1.0);
                    if (dHeadS < dShaft) t = 1.0;
                } else {
                    float r = length(vP);
                    float ang = r > 0.0001 ? atan(vP.y, vP.x) : 0.0;
                    float sgn = uSweep >= 0.0 ? 1.0 : -1.0;
                    float absSweep = abs(uSweep);
                    float rel = mod((ang - uStart) * sgn + TAU, TAU);
                    float dCurve;
                    if (rel <= absSweep) {
                        dCurve = abs(r - uRadius);
                    } else {
                        float endA = uStart + uSweep;
                        vec2 ps = uRadius * vec2(cos(uStart), sin(uStart));
                        vec2 pe = uRadius * vec2(cos(endA), sin(endA));
                        dCurve = min(length(vP - ps), length(vP - pe));
                    }
                    float dArc = dCurve - uHalfWidth;
                    float dHead = sdTriangle(vP, uHead0, uHead1, uHead2);
                    dShape = min(dArc, dHead);
                    dStroke = dArc;
                    t = clamp(rel / max(absSweep, 0.001), 0.0, 1.0);
                    if (dHead < dArc) t = 1.0;
                }
                float aa = 0.9;
                float outerA = 1.0 - smoothstep(uOutline - aa, uOutline + aa, dShape);
                float fillA = 1.0 - smoothstep(-aa, aa, dShape);
                vec3 tailColor = vec3(1.0, 0.72, 0.10);
                vec3 headColor = vec3(1.0, 0.95, 0.56);
                vec3 outlineColor = vec3(0.035, 0.030, 0.025);
                vec3 fillCol = mix(tailColor, headColor, smoothstep(0.0, 1.0, t));
                float glint = 1.0 - smoothstep(-uHalfWidth, -uHalfWidth * 0.1, dStroke);
                fillCol = mix(fillCol, vec3(1.0, 0.99, 0.86), 0.20 * glint);
                vec3 col = mix(outlineColor, fillCol, fillA);
                gl_FragColor = vec4(col, outerA * 0.97);
            }
        """.trimIndent()
        return linkProgram(vs, fs)
    }

    // ---------------------------------------------------------------- batch building

    private class FloatBuf(cap: Int) {
        var a = FloatArray(cap)
        var size = 0

        fun ensure(extra: Int) {
            if (size + extra > a.size) {
                var n = a.size * 2
                while (n < size + extra) n *= 2
                a = a.copyOf(n)
            }
        }

        fun vertex(
            x: Float, y: Float, z: Float,
            nx: Float, ny: Float, nz: Float,
            u: Float, v: Float,
            r: Float, g: Float, b: Float,
            rounded: Float, mat: Float, hi: Float
        ) {
            ensure(14)
            var i = size
            a[i++] = x; a[i++] = y; a[i++] = z
            a[i++] = nx; a[i++] = ny; a[i++] = nz
            a[i++] = u; a[i++] = v
            a[i++] = r; a[i++] = g; a[i++] = b
            a[i++] = rounded; a[i++] = mat; a[i] = hi
            size += 14
        }

        fun toArray(): FloatArray = a.copyOf(size)
    }

    private class Batch(val data: FloatArray) {
        val vertexCount: Int = data.size / 14
        var vboId = 0
        private var uploaded = false

        fun ensureUploaded() {
            if (uploaded) return
            if (vboId == 0) {
                val ids = IntArray(1)
                GLES20.glGenBuffers(1, ids, 0)
                vboId = ids[0]
            }
            val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buf.put(data).position(0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vboId)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, buf, GLES20.GL_STATIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            uploaded = true
        }

        fun release() {
            if (vboId != 0) {
                GLES20.glDeleteBuffers(1, intArrayOf(vboId), 0)
                vboId = 0
            }
            uploaded = false
        }
    }

    private fun buildBatch(includeStaticBody: Boolean, filter: (Piece3D) -> Boolean): Batch {
        val fb = FloatBuf(8192 * 14)
        if (includeStaticBody) {
            for (bp in puzzle.staticBody) {
                addFlatPoly(fb, bp.verts, bp.normal, bp.color, 0f)
            }
        }
        val hl = highlightIds
        for (p in puzzle.pieces) {
            if (!filter(p)) continue
            for (bp in p.body) {
                addFlatPoly(fb, bp.verts, bp.normal, bp.color, 0f)
            }
            val isHl = if (hl != null && p.id in hl) 1f else 0f
            for (s in p.stickers) {
                // 深色实体块/底壳就在贴纸后面，圆角缝隙自然露出深色塑料，无需额外背板。
                addSticker(fb, s, isHl)
            }
        }
        return Batch(fb.toArray())
    }

    private fun addFlatPoly(fb: FloatBuf, verts: FloatArray, normal: V3, color: Int, hi: Float) {
        val c = colorRgb(color)
        val n = verts.size / 3
        if (n < 3) return
        val nx = normal.x; val ny = normal.y; val nz = normal.z
        val x0 = verts[0]; val y0 = verts[1]; val z0 = verts[2]
        var i = 1
        while (i + 1 < n) {
            val j = i + 1
            fb.vertex(x0, y0, z0, nx, ny, nz, 0f, 0f, c[0], c[1], c[2], 0f, 0f, hi)
            fb.vertex(verts[i * 3], verts[i * 3 + 1], verts[i * 3 + 2], nx, ny, nz, 0f, 0f, c[0], c[1], c[2], 0f, 0f, hi)
            fb.vertex(verts[j * 3], verts[j * 3 + 1], verts[j * 3 + 2], nx, ny, nz, 0f, 0f, c[0], c[1], c[2], 0f, 0f, hi)
            i++
        }
    }

    private fun addSticker(fb: FloatBuf, s: Sticker3D, hi: Float) {
        val c = colorRgb(s.color)
        val n = s.normal
        val vc = s.vertexCount
        val v = s.verts
        if (vc == 4 && s.rounded) {
            val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            val tri = intArrayOf(0, 1, 2, 0, 2, 3)
            for (idx in tri) {
                val k = idx * 3
                fb.vertex(v[k], v[k + 1], v[k + 2], n.x, n.y, n.z, uvs[idx * 2], uvs[idx * 2 + 1], c[0], c[1], c[2], 1f, 1f, hi)
            }
        } else {
            var i = 1
            while (i + 1 < vc) {
                val a = 0; val b = i; val d = i + 1
                fb.vertex(v[a * 3], v[a * 3 + 1], v[a * 3 + 2], n.x, n.y, n.z, 0f, 0f, c[0], c[1], c[2], 0f, 1f, hi)
                fb.vertex(v[b * 3], v[b * 3 + 1], v[b * 3 + 2], n.x, n.y, n.z, 0f, 0f, c[0], c[1], c[2], 0f, 1f, hi)
                fb.vertex(v[d * 3], v[d * 3 + 1], v[d * 3 + 2], n.x, n.y, n.z, 0f, 0f, c[0], c[1], c[2], 0f, 1f, hi)
                i++
            }
        }
    }

    private fun addBacking(fb: FloatBuf, s: Sticker3D) {
        val vc = s.vertexCount
        if (vc < 3) return
        val c = s.centroid()
        val n = s.normal
        val dark = colorRgb(CubeColors.DARK_BACK)
        val ex = FloatArray(vc * 3)
        for (i in 0 until vc) {
            val px = s.verts[i * 3]; val py = s.verts[i * 3 + 1]; val pz = s.verts[i * 3 + 2]
            ex[i * 3] = c.x + (px - c.x) * 1.08f - n.x * 0.006f
            ex[i * 3 + 1] = c.y + (py - c.y) * 1.08f - n.y * 0.006f
            ex[i * 3 + 2] = c.z + (pz - c.z) * 1.08f - n.z * 0.006f
        }
        var i = 1
        while (i + 1 < vc) {
            val a = 0; val b = i; val d = i + 1
            fb.vertex(ex[a * 3], ex[a * 3 + 1], ex[a * 3 + 2], n.x, n.y, n.z, 0f, 0f, dark[0], dark[1], dark[2], 0f, 2f, 0f)
            fb.vertex(ex[b * 3], ex[b * 3 + 1], ex[b * 3 + 2], n.x, n.y, n.z, 0f, 0f, dark[0], dark[1], dark[2], 0f, 2f, 0f)
            fb.vertex(ex[d * 3], ex[d * 3 + 1], ex[d * 3 + 2], n.x, n.y, n.z, 0f, 0f, dark[0], dark[1], dark[2], 0f, 2f, 0f)
            i++
        }
    }

    // ---------------------------------------------------------------- shaders

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        GLES20.glShaderSource(sh, src)
        GLES20.glCompileShader(sh)
        val status = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(sh)
            GLES20.glDeleteShader(sh)
            throw RuntimeException("shader compile failed: $log")
        }
        return sh
    }

    private fun linkProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(p)
            GLES20.glDeleteProgram(p)
            throw RuntimeException("program link failed: $log")
        }
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        return p
    }

    private fun buildMainProgram(): Int {
        val vs = """
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec2 aUv;
            attribute vec3 aColor;
            attribute float aRounded;
            attribute float aMat;
            attribute float aHi;
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat3 uNormalMat;
            varying vec3 vColor;
            varying vec2 vUv;
            varying vec3 vNormal;
            varying vec3 vWorld;
            varying float vRounded;
            varying float vMat;
            varying float vHi;
            void main() {
                gl_Position = uMVP * vec4(aPos, 1.0);
                vWorld = (uModel * vec4(aPos, 1.0)).xyz;
                vNormal = normalize(uNormalMat * aNormal);
                vColor = aColor;
                vUv = aUv;
                vRounded = aRounded;
                vMat = aMat;
                vHi = aHi;
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec3 vColor;
            varying vec2 vUv;
            varying vec3 vNormal;
            varying vec3 vWorld;
            varying float vRounded;
            varying float vMat;
            varying float vHi;
            uniform vec3 uCamPos;
            uniform vec3 uLightDir;
            uniform float uTime;
            void main() {
                vec3 base = vColor;
                if (vRounded > 0.5) {
                    vec2 p = abs(vUv * 2.0 - 1.0);
                    float r = 0.24;
                    vec2 q = p - vec2(1.0 - r);
                    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
                    if (d > 0.0) discard;
                    float edge = smoothstep(0.0, -0.16, d);
                    base *= mix(0.70, 1.0, edge);
                }
                vec3 N = normalize(vNormal);
                vec3 L = normalize(uLightDir);
                vec3 V = normalize(uCamPos - vWorld);
                float diff = max(dot(N, L), 0.0);
                vec3 H = normalize(L + V);
                float spec = pow(max(dot(N, H), 0.0), 54.0);
                float fres = pow(1.0 - max(dot(N, V), 0.0), 3.0);
                // 取消固定方向的假阴影/高光：所有面直接显示材质本色，不再有面永远发黑或永远发亮。
                vec3 col = base;
                if (vMat >= 0.5 && vMat < 1.5 && vHi > 0.5) {
                    float pulse = 0.72 + 0.28 * sin(uTime * 6.0);
                    col = mix(col, vec3(1.0, 0.82, 0.16), 0.44 * pulse);
                    col += vec3(0.65, 0.50, 0.08) * pulse;
                }
                gl_FragColor = vec4(col, 1.0);
            }
        """.trimIndent()
        return linkProgram(vs, fs)
    }

    private fun buildBgProgram(): Int {
        val vs = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec2 vUv;
            void main() {
                vec3 top = vec3(0.060, 0.090, 0.150);
                vec3 bot = vec3(0.016, 0.025, 0.050);
                vec3 col = mix(bot, top, clamp(vUv.y, 0.0, 1.0));
                float glow = smoothstep(0.85, 0.0, length(vUv - vec2(0.5, 0.56)));
                col += vec3(0.075, 0.115, 0.18) * glow * 0.55;
                gl_FragColor = vec4(col, 1.0);
            }
        """.trimIndent()
        return linkProgram(vs, fs)
    }

    private fun buildShadowProgram(): Int {
        val vs = """
            attribute vec3 aPos;
            attribute vec2 aUv;
            uniform mat4 uMVP;
            varying vec2 vUv;
            void main() {
                gl_Position = uMVP * vec4(aPos, 1.0);
                vUv = aUv;
            }
        """.trimIndent()
        val fs = """
            precision mediump float;
            varying vec2 vUv;
            void main() {
                float r = length(vUv * 2.0 - 1.0);
                float a = smoothstep(1.0, 0.12, r);
                gl_FragColor = vec4(0.0, 0.0, 0.0, a * 0.55);
            }
        """.trimIndent()
        return linkProgram(vs, fs)
    }
}