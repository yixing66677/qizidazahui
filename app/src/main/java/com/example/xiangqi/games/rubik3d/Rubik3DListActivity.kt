package com.example.xiangqi.games.rubik3d

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.R

/** 「3D 魔方」列表页：逐行列出 2～32 阶经典 N×N 正方体魔方。 */
class Rubik3DListActivity : AppCompatActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, Rubik3DListActivity::class.java))
        }
    }

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = getDrawable(R.drawable.bg_wood_root)
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        val header = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
            )
        }
        val btnBack = TextView(this).apply {
            text = "‹ 返回"
            textSize = 14f
            setTextColor(Color.parseColor("#FFE8D9B8"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(10), 0)
            setOnClickListener { finish() }
        }
        header.addView(btnBack, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT
        ).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        val tvTitle = TextView(this).apply {
            text = "3D 魔方"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        header.addView(tvTitle, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(header)

        val tvSub = TextView(this).apply {
            text = "实体塑料风格 · 2×2～32×32 经典 N×N 正方体魔方"
            textSize = 12f
            setTextColor(Color.parseColor("#FFE8D9B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }
        root.addView(tvSub)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val entries = RubikCatalog.visibleEntries
        val normalEntries = entries.filter { !it.irregular }
        addSection(
            list,
            "普通魔方（2×2～32×32）",
            "共 ${normalEntries.size} 种 · 经典 N×N 正方体，任意内层可转，阶数越高表面贴纸越密"
        )
        for (e in normalEntries) addRow(list, e)
        val irregularEntries = entries.filter { it.irregular }
        if (RubikCatalog.SHOW_IRREGULAR && irregularEntries.isNotEmpty()) {
            addSection(
                list,
                "异形魔方（${irregularEntries.size} 种）",
                "全部可拖动转动，支持随机打乱、提示与自动还原"
            )
            for (e in irregularEntries) addRow(list, e)
        }

        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val base = dp(14)
            val baseV = dp(8)
            v.setPadding(bars.left + base, bars.top + baseV, bars.right + base, bars.bottom + baseV)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun addSection(list: LinearLayout, title: String, subtitle: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(12), dp(4), dp(4))
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(Color.parseColor("#FFE0B85C"))
            typeface = Typeface.DEFAULT_BOLD
        })
        box.addView(TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(Color.parseColor("#CFC3A8"))
            setPadding(0, dp(2), 0, 0)
        })
        list.addView(box)
    }

    private fun addRow(list: LinearLayout, entry: RubikEntry) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = getDrawable(R.drawable.btn_action)
            setPadding(dp(13), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            text = entry.name
            textSize = 16.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        texts.addView(TextView(this).apply {
            text = entry.desc
            textSize = 11.5f
            setTextColor(Color.parseColor("#FFE8D9B8"))
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 24f
            setTextColor(Color.parseColor("#FFE8D9B8"))
            setPadding(dp(8), 0, dp(2), 0)
        })
        row.setOnClickListener { Cube3DActivity.start(this, entry.key) }
        list.addView(row)
    }
}