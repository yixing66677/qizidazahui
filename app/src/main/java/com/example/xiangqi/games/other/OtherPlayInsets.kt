package com.example.xiangqi.games.other

import android.content.res.Configuration
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.R

/**
 * 给共用 `activity_other_play` 布局的其余模式统一避让系统栏（状态栏、导航栏/三大金刚键、挖孔）。
 * Android 15+ 强制 edge-to-edge 后，如果不给根布局加 padding，底部按钮会被系统导航栏遮住。
 */
internal fun AppCompatActivity.applyOtherPlayInsets() {
    val root = findViewById<android.view.View>(R.id.otherPlayRoot) ?: return
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val baseDp = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 5 else 10
        val base = (baseDp * resources.displayMetrics.density).toInt()
        v.setPadding(
            bars.left + base,
            bars.top + base,
            bars.right + base,
            bars.bottom + base
        )
        insets
    }
    ViewCompat.requestApplyInsets(root)
}