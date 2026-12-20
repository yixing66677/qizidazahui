package com.example.xiangqi.games

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.R
import com.example.xiangqi.core.GameCatalog

/**
 * 通用棋种占位页（第 1 轮框架阶段）。
 * 所有尚未接入玩法的棋种（无论有没有 AI 引擎）都先进入这里，
 * 显示棋种名称、对应引擎和后续计划，后续轮次替换为真正的对局界面。
 */
class GamePlaceholderActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_game_placeholder)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.placeholderRoot)) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val base = (16 * resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }

        val info = GameCatalog.find(intent.getStringExtra(EXTRA_GAME_ID))
        if (info == null) {
            finish()
            return
        }

        findViewById<TextView>(R.id.tvPlaceholderTitle).text = info.name
        findViewById<TextView>(R.id.tvPlaceholderEngine).text =
            if (info.hasAi) "AI 引擎：${info.engine}" else "AI 引擎：暂无"

        val status = findViewById<TextView>(R.id.tvPlaceholderStatus)
        val note = findViewById<TextView>(R.id.tvPlaceholderNote)
        if (info.hasAi) {
            status.text = "「${info.name}」入口框架已搭建\n棋盘、规则与 ${info.engine} 引擎将在后续轮次接入"
        } else {
            status.text = "「${info.name}」暂无成熟开源 AI 引擎\n当前仅保留入口，后续再评估是否做纯本地玩法"
        }
        if (info.note.isNotBlank()) {
            note.text = "规则说明：${info.note}"
        }

        findViewById<TextView>(R.id.btnPlaceholderBack).setOnClickListener { finish() }
    }

    companion object {
        private const val EXTRA_GAME_ID = "game_id"

        fun start(context: Context, gameId: String) {
            context.startActivity(
                Intent(context, GamePlaceholderActivity::class.java)
                    .putExtra(EXTRA_GAME_ID, gameId)
            )
        }
    }
}