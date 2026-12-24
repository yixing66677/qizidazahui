package com.example.xiangqi.games.rubik3d

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.max

/** 3D 魔方画布：原始触摸事件统一排队到 GL 线程，由 Cube3DRenderer 处理拾取、转层、旋转视角与缩放。 */
class Cube3DView(context: Context, puzzle: Puzzle3D) : GLSurfaceView(context) {

    val renderer: Cube3DRenderer = Cube3DRenderer(puzzle)

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true
        renderer.attachView(this)
        renderer.touchSlopPx = max(12f, ViewConfiguration.get(context).scaledTouchSlop.toFloat() * 1.4f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pc = event.pointerCount
        val x0 = if (pc > 0) event.getX(0) else 0f
        val y0 = if (pc > 0) event.getY(0) else 0f
        val x1 = if (pc > 1) event.getX(1) else x0
        val y1 = if (pc > 1) event.getY(1) else y0
        val action = event.actionMasked
        val passedCount = pc
        queueEvent { renderer.onTouchQueued(action, x0, y0, x1, y1, passedCount) }
        return true
    }
}