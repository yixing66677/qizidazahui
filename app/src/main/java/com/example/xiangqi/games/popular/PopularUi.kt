package com.example.xiangqi.games.popular

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.R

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

    fun root(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = ctx.getDrawable(R.drawable.bg_wood_root)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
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