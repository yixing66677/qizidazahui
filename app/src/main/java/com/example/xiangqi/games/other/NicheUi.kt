package com.example.xiangqi.games.other

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.R

/** 本批本地小游戏共用的小控件工具，保持和「其他棋种」一致的木纹 + 蓝按钮风格。 */
internal fun Context.nicheDp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

internal fun nicheText(
    ctx: Context,
    text: String,
    sizeSp: Float = 15f,
    color: Int = Color.WHITE,
    bold: Boolean = false
): TextView = TextView(ctx).apply {
    this.text = text
    textSize = sizeSp
    setTextColor(color)
    gravity = Gravity.CENTER
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

/** 放在棋盘内部的小按钮（设置/提交/数字键等）。 */
internal fun nicheSmallButton(
    ctx: Context,
    text: String,
    sizeSp: Float = 15f,
    onClick: () -> Unit
): TextView = TextView(ctx).apply {
    this.text = text
    textSize = sizeSp
    gravity = Gravity.CENTER
    setTextColor(Color.WHITE)
    typeface = Typeface.DEFAULT_BOLD
    background = ctx.getDrawable(R.drawable.btn_action)
    setPadding(ctx.nicheDp(4), ctx.nicheDp(7), ctx.nicheDp(4), ctx.nicheDp(7))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

internal fun nicheButtonParams(weight: Float = 1f, marginDp: Int = 3): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
        setMargins(marginDp, marginDp, marginDp, marginDp)
    }