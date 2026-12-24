package com.example.xiangqi.games.popular

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore

/** 贪吃蛇：方向按钮 + 滑动控制，吃食物变长，撞墙或自己结束。 */
class SnakeActivity : AppCompatActivity() {

    private lateinit var view: SnakeView
    private lateinit var tvScore: TextView
    private lateinit var btnPause: TextView
    private lateinit var btnHint: TextView
    private lateinit var hintBubble: PopularUi.TopHintBubble

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        tvScore = PopularUi.label(this, "", 17f, Color.WHITE, true)
        root.addView(tvScore)

        view = SnakeView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(PopularUi.dp(this@SnakeActivity, 4), PopularUi.dp(this@SnakeActivity, 4),
                    PopularUi.dp(this@SnakeActivity, 4), PopularUi.dp(this@SnakeActivity, 4))
            }
            onScoreChanged = { tvScore.text = "得分：${this.score}"; persist() }
        }
        root.addView(view)
        val saved = GameStore.get(this, "snake")
        if (saved == null || !view.loadState(saved)) tvScore.text = "得分：0"

        // 一体式十字方向键：总高 156dp，和原来的方向区一致，不压缩棋盘；
        // 中间以斜线分向，支持按住不松手从一条臂直接滑到另一条臂切换方向。
        val dpadSize = PopularUi.dp(this, 156)
        val dpad = SnakeDpadView(this) { dx, dy -> view.turn(dx, dy) }.apply {
            layoutParams = LinearLayout.LayoutParams(dpadSize, dpadSize).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            }
        }
        root.addView(dpad)

        val row2 = PopularUi.row(this)
        btnHint = PopularUi.button(this, "提示") {}
        PopularUi.bindTapAndLongPress(
            btnHint,
            onClick = {
                val msg = view.toggleHint()
                if (view.isHintActive()) {
                    if (msg != null) hintBubble.show(msg, 3800L)
                } else {
                    if (msg != null) hintBubble.show(msg, 3500L) else hintBubble.hide()
                }
            },
            onLongClick = {
                when {
                    view.gameOver -> hintBubble.show("游戏已结束，点「重开」再来一局", 3500L)
                    view.paused -> hintBubble.show("游戏已暂停，点「继续」后再使用自动操作", 3500L)
                    view.autoPlay -> {
                        view.stopAutoPlay()
                        hintBubble.show("AI 自动操作已关闭", 2800L)
                    }
                    view.startAutoPlay() -> {
                        hintBubble.hide()
                        hintBubble.show("AI 自动操作已开启，再次长按 0.75 秒可关闭", 3200L)
                    }
                    else -> hintBubble.show("当前局面无法开启自动操作", 3200L)
                }
            }
        )
        row2.addView(btnHint)
        btnPause = PopularUi.button(this, "暂停") { view.togglePause(); persist() }
        btnPause.text = if (view.paused) "继续" else "暂停"
        row2.addView(btnPause)
        row2.addView(PopularUi.button(this, "重开") { view.reset(); persist(); hintBubble.hide() })
        root.addView(row2)

        hintBubble = PopularUi.installWithTopHint(this, root)
        view.onAutoChanged = { on ->
            if (::btnHint.isInitialized) {
                btnHint.text = when {
                    on -> "自动中"
                    view.isHintActive() -> "取消提示"
                    else -> "提示"
                }
            }
        }
        view.onHintChanged = { active ->
            if (::btnHint.isInitialized) {
                btnHint.text = when {
                    view.autoPlay -> "自动中"
                    active -> "取消提示"
                    else -> "提示"
                }
            }
            if (!active && ::hintBubble.isInitialized) hintBubble.hide()
        }
        view.onPausedChanged = { paused ->
            if (::btnPause.isInitialized) btnPause.text = if (paused) "继续" else "暂停"
        }
    }

    private fun persist() {
        if (::view.isInitialized) GameStore.put(this, "snake", view.saveState())
    }

    override fun onResume() { super.onResume(); view.resume() }
    override fun onPause() { persist(); super.onPause(); view.pause() }
    override fun onDestroy() {
        if (::hintBubble.isInitialized) hintBubble.release()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_W -> { view.turn(0, -1); true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_S -> { view.turn(0, 1); true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_A -> { view.turn(-1, 0); true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_D -> { view.turn(1, 0); true }
            else -> super.onKeyDown(keyCode, event)
        }
    }
}