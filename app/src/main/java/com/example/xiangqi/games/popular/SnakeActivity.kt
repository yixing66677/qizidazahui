package com.example.xiangqi.games.popular

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore

/** 贪吃蛇：方向按钮 + 滑动控制，吃食物变长，撞墙或自己结束。 */
class SnakeActivity : AppCompatActivity() {

    private lateinit var view: SnakeView
    private lateinit var tvScore: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)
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

        // 标准十字方向键：上在上方、左右在中间、下在下方，符合手机玩家肌肉记忆
        fun spacer(): View = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                setMargins(PopularUi.dp(this@SnakeActivity, 4), PopularUi.dp(this@SnakeActivity, 3),
                    PopularUi.dp(this@SnakeActivity, 4), PopularUi.dp(this@SnakeActivity, 3))
            }
        }
        fun padRow(vararg cells: View?) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(PopularUi.dp(this@SnakeActivity, 40), 0, PopularUi.dp(this@SnakeActivity, 40), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            for (c in cells) addView(c ?: spacer())
        }
        val btnUp = PopularUi.button(this, "▲", 20f) { view.turn(0, -1) }
        val btnLeft = PopularUi.button(this, "◀", 20f) { view.turn(-1, 0) }
        val btnRight = PopularUi.button(this, "▶", 20f) { view.turn(1, 0) }
        val btnDown = PopularUi.button(this, "▼", 20f) { view.turn(0, 1) }
        root.addView(padRow(null, btnUp, null))
        root.addView(padRow(btnLeft, null, btnRight))
        root.addView(padRow(null, btnDown, null))

        val row2 = PopularUi.row(this)
        row2.addView(PopularUi.button(this, "提示") {
            Toast.makeText(this, view.hint(), Toast.LENGTH_SHORT).show()
        })
        row2.addView(PopularUi.button(this, "重开") { view.reset(); persist() })
        root.addView(row2)

        setContentView(root)
    }

    private fun persist() {
        if (::view.isInitialized) GameStore.put(this, "snake", view.saveState())
    }

    override fun onResume() { super.onResume(); view.resume() }
    override fun onPause() { persist(); super.onPause(); view.pause() }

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