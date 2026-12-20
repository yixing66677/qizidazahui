package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore

/**
 * 俄罗斯方块：现代/官方 Guideline 风格界面与人性化操作。
 * 支持 7-bag、下一个预览、暂存、幽灵落点、锁定延迟、暂停、等级/连击/最高分；
 * 按钮支持长按连发，棋盘支持左右滑动、下滑软降、单击旋转。
 */
class TetrisActivity : AppCompatActivity() {

    private lateinit var view: TetrisView
    private lateinit var tvStats: TextView
    private lateinit var btnPause: TextView

    private fun dp(v: Int): Int = PopularUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)
        root.setBackgroundColor(Color.parseColor("#0E1524"))

        tvStats = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#E8F1FF"))
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#182338"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#2E4161"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), dp(6), dp(8), dp(2)) }
        }
        root.addView(tvStats)

        view = TetrisView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
        }
        root.addView(view)

        // 第 1 行：左移 / 旋转 / 右移（左移右移支持长按连发）
        val row1 = PopularUi.row(this)
        row1.addView(repeatButton("← 左移") { view.moveLeft() })
        row1.addView(PopularUi.button(this, "↻ 旋转", 16f) { view.rotate() })
        row1.addView(repeatButton("右移 →") { view.moveRight() })
        root.addView(row1)

        // 第 2 行：软降（长按连发） / 直落 / 暂存
        val row2 = PopularUi.row(this)
        row2.addView(repeatButton("↓ 软降") { view.softDrop() })
        row2.addView(PopularUi.button(this, "⤓ 直落", 16f) { view.hardDrop() })
        row2.addView(PopularUi.button(this, "暂存", 16f) { view.hold() })
        root.addView(row2)

        // 第 3 行：提示 / 暂停继续 / 重开
        val row3 = PopularUi.row(this)
        row3.addView(PopularUi.button(this, "提示", 16f) {
            Toast.makeText(this, view.hint(), Toast.LENGTH_LONG).show()
        })
        btnPause = PopularUi.button(this, "暂停", 16f) { view.togglePause() }
        row3.addView(btnPause)
        row3.addView(PopularUi.button(this, "重开", 16f) {
            view.reset()
            persist()
            Toast.makeText(this, "已重新开始", Toast.LENGTH_SHORT).show()
        })
        root.addView(row3)

        setContentView(root)
        view.onStatsChanged = {
            updateStats()
            persist()
        }
        val saved = GameStore.get(this, "tetris")
        if (saved == null || !view.loadState(saved)) view.reset()
        updateStats()
    }

    private fun persist() {
        if (::view.isInitialized) GameStore.put(this, "tetris", view.saveState())
    }

    private fun updateStats() {
        tvStats.text = "得分 ${view.score}   最高 ${view.bestScore}\n" +
            "等级 ${view.level}   消行 ${view.lines}   连击 ${view.combo}"
        if (::btnPause.isInitialized) btnPause.text = if (view.paused) "继续" else "暂停"
    }

    /** 长按连发按钮：按下立即执行一次，250ms 后每 70ms 重复。 */
    private fun repeatButton(text: String, action: () -> Unit): TextView {
        val tv = PopularUi.button(this, text, 16f) {}
        val handler = Handler(Looper.getMainLooper())
        val repeat = object : Runnable {
            override fun run() {
                action()
                handler.postDelayed(this, 70L)
            }
        }
        tv.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    action()
                    handler.removeCallbacks(repeat)
                    handler.postDelayed(repeat, 260L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(repeat)
                    if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    true
                }
                else -> false
            }
        }
        return tv
    }

    override fun onResume() { super.onResume(); view.resume() }
    override fun onPause() { persist(); super.onPause(); view.pause() }
}