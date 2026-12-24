package com.example.xiangqi.games.popular

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.R
import com.example.xiangqi.i18n.I18n

/** 热门游戏公共 UI 小工具与目录。 */
object PopularUi {

    data class Item(val id: String, val name: String, val desc: String)

    val games = listOf(
        Item("doudizhu", "斗地主", "经典三人 / 二人单挑 / 四人两副牌 · 点击选择玩法"),
        Item("mahjong", "麻将", "中国麻将 / 世界麻将 MCR / 日本立直麻将 · 点击选择玩法"),
        Item("blackjack", "21点（Blackjack）", "扑克 21 点 · 要牌/停牌，对比庄家 AI"),
        Item("spider", "蜘蛛纸牌", "104 张双副牌 · 单色/双色/四色三种难度，支持撤销"),
        Item("klondike", "纸牌接龙", "经典克朗代克接龙 · 翻牌、红黑交替叠牌、四色归位"),
        Item("freecell", "空当接龙", "8 列桌面 + 4 个空当 · 逻辑解谜，支持整叠搬运与撤销"),
        Item("2048", "2048", "合并数字方块冲击 2048 · 支持滑动与方向按钮"),
        Item("snake", "贪吃蛇", "经典贪吃蛇 · 吃食物变长，撞墙或自己结束"),
        Item("minesweeper", "扫雷（可自定义棋盘）", "竖屏 · 可自定义宽高（4~60）· 双指缩放/拖动 · 首点安全，长按插旗"),
        Item("tetris", "俄罗斯方块", "经典落块消行 · 方向键移动、旋转、加速")
    )

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /** 当前是否处于横屏：横屏高度寸土寸金，公共控件统一采用更紧凑的尺寸。 */
    fun isLandscape(ctx: Context): Boolean =
        ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    fun applyInsets(activity: AppCompatActivity, root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val base = dp(activity, if (isLandscape(activity)) 5 else 10)
            // 横屏时导航栏/挖孔可能在左右两侧，四边都要避开系统栏，否则内容会被导航栏遮住
            v.setPadding(
                bars.left + base,
                bars.top + base,
                bars.right + base,
                bars.bottom + base
            )
            insets
        }
    }

    fun label(ctx: Context, text: String, sizeSp: Float = 15f, color: Int = Color.WHITE,
              bold: Boolean = false): TextView = TextView(ctx).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (isLandscape(ctx)) setPadding(dp(ctx, 2), dp(ctx, 1), dp(ctx, 2), dp(ctx, 1))
        else setPadding(dp(ctx, 4), dp(ctx, 3), dp(ctx, 4), dp(ctx, 3))
    }

    fun button(ctx: Context, text: String, sizeSp: Float = 17f, onClick: () -> Unit): TextView = TextView(ctx).apply {
        val land = isLandscape(ctx)
        this.text = text
        // 横屏按钮整体缩一号：字号约 88%，上下 padding 收紧，并保底 36dp 高度方便触控
        textSize = if (land) (sizeSp * 0.88f).coerceAtLeast(12.5f) else sizeSp
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        background = ctx.getDrawable(R.drawable.btn_action)
        if (land) {
            setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6))
            minHeight = dp(ctx, 36)
        } else {
            setPadding(dp(ctx, 6), dp(ctx, 10), dp(ctx, 6), dp(ctx, 10))
        }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            val m = if (land) 3 else 4
            setMargins(dp(ctx, m), dp(ctx, m), dp(ctx, m), dp(ctx, m))
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    const val LONG_PRESS_MS = 750L

    /** 点击触发 [onClick]，按住满 [longPressMs] 毫秒触发 [onLongClick]；长按触发后松手不再触发点击。 */
    fun bindTapAndLongPress(
        view: View,
        longPressMs: Long = LONG_PRESS_MS,
        onClick: () -> Unit,
        onLongClick: () -> Unit
    ) {
        view.setOnClickListener { onClick() }
        var longFired = false
        var cancelled = false
        lateinit var longTask: Runnable
        longTask = Runnable {
            if (!view.isPressed) return@Runnable
            longFired = true
            view.isPressed = false
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongClick()
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(longTask)
            }
        })
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longFired = false
                    cancelled = false
                    v.isPressed = true
                    v.removeCallbacks(longTask)
                    v.postDelayed(longTask, longPressMs)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!longFired && v.isPressed &&
                        (e.x < 0f || e.y < 0f || e.x > v.width || e.y > v.height)) {
                        cancelled = true
                        v.isPressed = false
                        v.removeCallbacks(longTask)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(longTask)
                    v.isPressed = false
                    if (!longFired && !cancelled) {
                        v.playSoundEffect(SoundEffectConstants.CLICK)
                        v.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longTask)
                    v.isPressed = false
                    true
                }
                else -> true
            }
        }
    }

    fun root(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = ctx.getDrawable(R.drawable.bg_wood_root)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    /** 顶部提示气泡：悬浮在界面上方，避免底部 Toast 遮挡操作按钮。 */
    class TopHintBubble internal constructor(
        private val context: Context,
        private val bubble: View,
        private val message: TextView
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val hideTask = Runnable { hide() }

        fun show(text: CharSequence, durationMs: Long = 4000L) {
            message.text = I18n.tr(context, text) ?: text
            handler.removeCallbacks(hideTask)
            bubble.animate().cancel()
            bubble.alpha = 1f
            bubble.visibility = View.VISIBLE
            handler.postDelayed(hideTask, durationMs)
        }

        /** 一直显示，直到调用 [hide] 或再次 show/hide（用于长驻提示模式）。 */
        fun showSticky(text: CharSequence) {
            message.text = I18n.tr(context, text) ?: text
            handler.removeCallbacks(hideTask)
            bubble.animate().cancel()
            bubble.alpha = 1f
            bubble.visibility = View.VISIBLE
        }

        fun hide() {
            handler.removeCallbacks(hideTask)
            bubble.animate().cancel()
            bubble.visibility = View.GONE
            bubble.alpha = 1f
        }

        fun release() {
            handler.removeCallbacksAndMessages(null)
            bubble.animate().cancel()
        }
    }

    /**
     * 将页面内容包进带安全区适配的 FrameLayout，并在安全区顶部悬浮提示气泡。
     * 气泡不改变棋盘/按钮布局尺寸，也不会压住底部操作按钮。
     */
    fun installWithTopHint(activity: AppCompatActivity, content: LinearLayout): TopHintBubble {
        val hostBg = content.background?.constantState?.newDrawable()
        val host = FrameLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            background = hostBg ?: content.background
        }
        applyInsets(activity, host)
        if (hostBg != null) content.background = null
        host.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        val bubbleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 14), dp(activity, 10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F7FFFFFF"))
                cornerRadius = dp(activity, 22).toFloat()
                setStroke(dp(activity, 1), Color.parseColor("#24000000"))
            }
            elevation = dp(activity, 8).toFloat()
            isClickable = true
        }
        val icon = ImageView(activity).apply {
            setImageDrawable(activity.applicationInfo.loadIcon(activity.packageManager))
            layoutParams = LinearLayout.LayoutParams(dp(activity, 22), dp(activity, 22)).apply {
                marginEnd = dp(activity, 8)
            }
        }
        val message = TextView(activity).apply {
            textSize = 14.5f
            setTextColor(Color.parseColor("#172033"))
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setLineSpacing(0f, 1.18f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        bubbleRow.addView(icon)
        bubbleRow.addView(message)
        bubbleRow.visibility = View.GONE
        host.addView(bubbleRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            setMargins(0, dp(activity, 2), 0, 0)
        })

        val hint = TopHintBubble(activity, bubbleRow, message)
        bubbleRow.setOnClickListener { hint.hide() }
        activity.setContentView(host)
        return hint
    }

    fun row(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
}