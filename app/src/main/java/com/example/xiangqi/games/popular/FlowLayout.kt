package com.example.xiangqi.games.popular

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup

/**
 * 自动换行布局：手牌按可用宽度从左到右排列，放不下自动折到下一行，行内居中。
 * 配合外层 ScrollView 使用，窄屏或 4 人斗地主 25 张牌时可上下滚动，不再挤成一条横向长龙。
 */
class FlowLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    var verticalSpacing: Int = 0
    var centerRows: Boolean = true

    private data class Row(val start: Int, val end: Int, val width: Int, val height: Int)

    private val rows = ArrayList<Row>()
    private var verticalOffset = 0

    init {
        clipChildren = false
        clipToPadding = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val available = if (widthMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
        else (widthSize - paddingLeft - paddingRight).coerceAtLeast(0)
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        rows.clear()
        var rowStart = 0
        var rowWidth = 0
        var rowHeight = 0
        val childCount = childCount
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, 0)
            val lp = child.layoutParams as MarginLayoutParams
            val cw = child.measuredWidth + lp.leftMargin + lp.rightMargin
            val ch = child.measuredHeight + lp.topMargin + lp.bottomMargin
            if (rowWidth > 0 && rowWidth + cw > available) {
                rows.add(Row(rowStart, i, rowWidth, rowHeight))
                rowStart = i
                rowWidth = 0
                rowHeight = 0
            }
            rowWidth += cw
            if (ch > rowHeight) rowHeight = ch
        }
        if (rowWidth > 0) rows.add(Row(rowStart, childCount, rowWidth, rowHeight))

        var totalHeight = paddingTop + paddingBottom
        for (i in rows.indices) {
            totalHeight += rows[i].height
            if (i < rows.size - 1) totalHeight += verticalSpacing
        }
        val measuredWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
            paddingLeft + paddingRight + (rows.maxOfOrNull { it.width } ?: 0)
        } else widthSize
        val measuredHeight = resolveSize(totalHeight, heightMeasureSpec)
        // ScrollView 开启 fillViewport 时，内容比视口矮会把剩余高度居中分配，避免牌堆全挤在上方
        verticalOffset = if (heightMode == MeasureSpec.EXACTLY && measuredHeight > totalHeight) {
            (measuredHeight - totalHeight) / 2
        } else 0
        setMeasuredDimension(resolveSize(measuredWidth, widthMeasureSpec), measuredHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val available = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
        var y = paddingTop + verticalOffset
        for (row in rows) {
            val startX = if (centerRows && row.width < available) {
                paddingLeft + (available - row.width) / 2
            } else {
                paddingLeft
            }
            var x = startX
            for (i in row.start until row.end) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                val lp = child.layoutParams as MarginLayoutParams
                val left = x + lp.leftMargin
                val top = y + lp.topMargin
                child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
                x += lp.leftMargin + child.measuredWidth + lp.rightMargin
            }
            y += row.height + verticalSpacing
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams =
        MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = MarginLayoutParams(p)

    override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams
}