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
import com.example.xiangqi.i18n.I18n
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.R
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
    private lateinit var btnHint: TextView
    private lateinit var btnHold: TextView
    private var holdHighlighted = false
    private lateinit var hintBubble: PopularUi.TopHintBubble

    private fun dp(v: Int): Int = PopularUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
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
        btnHold = PopularUi.button(this, "暂存", 16f) { view.hold() }
        row2.addView(btnHold)
        root.addView(row2)

        // 第 3 行：提示（点击提示，长按 0.75 秒切换 AI 自动操作） / 暂停继续 / 重开
        val row3 = PopularUi.row(this)
        btnHint = PopularUi.button(this, "提示", 16f) {}
        PopularUi.bindTapAndLongPress(
            btnHint,
            onClick = {
                if (view.autoPlay) view.stopAutoPlay()
                val msg = view.toggleHint()
                if (view.isHintActive()) {
                    if (msg != null) hintBubble.showSticky(msg)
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
        row3.addView(btnHint)
        btnPause = PopularUi.button(this, "暂停", 16f) { view.togglePause() }
        row3.addView(btnPause)
        row3.addView(PopularUi.button(this, "重开", 16f) {
            view.reset()
            persist()
            Toast.makeText(this, "已重新开始", Toast.LENGTH_SHORT).show()
        })
        root.addView(row3)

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
        view.onHintChanged = { text ->
            if (::btnHint.isInitialized) {
                btnHint.text = when {
                    view.autoPlay -> "自动中"
                    text != null -> "取消提示"
                    else -> "提示"
                }
            }
            updateHoldHighlight()
            if (::hintBubble.isInitialized) {
                if (text != null) hintBubble.showSticky(text)
                else if (!view.autoPlay) hintBubble.hide()
            }
        }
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
        updateHoldHighlight()
    }

    /** AI 提示建议先暂存时，把「暂存」按钮变黄，避免玩家只盯着棋盘忽略顶部文字。 */
    private fun updateHoldHighlight() {
        if (!::btnHold.isInitialized || !::view.isInitialized) return
        val suggest = view.isHintRecommendingHold()
        if (suggest == holdHighlighted) return
        holdHighlighted = suggest
        if (suggest) {
            btnHold.setBackgroundResource(R.drawable.btn_action_yellow)
            btnHold.setTextColor(Color.parseColor("#3B2A00"))
            btnHold.contentDescription = I18n.tr(this, "暂存，AI 建议先暂存")
        } else {
            btnHold.setBackgroundResource(R.drawable.btn_action)
            btnHold.setTextColor(Color.WHITE)
            btnHold.contentDescription = I18n.tr(this, "暂存")
        }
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
    override fun onDestroy() {
        if (::hintBubble.isInitialized) hintBubble.release()
        super.onDestroy()
    }
}