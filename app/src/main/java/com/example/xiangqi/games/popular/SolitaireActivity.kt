package com.example.xiangqi.games.popular

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore

/** 纸牌游戏通用页：蜘蛛纸牌 / 纸牌接龙 / 空当接龙。 */
class SolitaireActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_MODE = "solitaire_mode"
        fun start(context: Context, mode: SolitaireMode) {
            context.startActivity(
                Intent(context, SolitaireActivity::class.java).putExtra(EXTRA_MODE, mode.name)
            )
        }
    }

    private lateinit var view: SolitaireView
    private lateinit var tvStatus: TextView
    private var mode = SolitaireMode.SPIDER
    private var spiderSuits = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = runCatching {
            SolitaireMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: SolitaireMode.SPIDER.name)
        }.getOrDefault(SolitaireMode.SPIDER)

        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)
        tvStatus = PopularUi.label(this, "", 14f, Color.WHITE, true)
        root.addView(tvStatus)

        view = SolitaireView(this, mode).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            onStatus = { s -> tvStatus.text = s; persist() }
        }
        root.addView(view)
        val saved = GameStore.get(this, storageKey())
        if (saved == null || !view.loadState(saved)) {
            tvStatus.text = view.statusText
        }
        if (mode == SolitaireMode.SPIDER) spiderSuits = view.currentSpiderSuits

        val row = PopularUi.row(this)
        row.addView(PopularUi.button(this, "重开", 15f) { restartGame() })
        if (mode == SolitaireMode.SPIDER) {
            row.addView(PopularUi.button(this, "换难度", 15f) { chooseSpiderSuits() })
        }
        row.addView(PopularUi.button(this, "提示", 15f) { view.hint() })
        row.addView(PopularUi.button(this, "撤销", 15f) { view.undo() })
        row.addView(PopularUi.button(this, "返回", 15f) { finish() })
        root.addView(row)

        setContentView(root)
        persist()
    }

    private fun storageKey(): String = "solitaire_${mode.name}"

    private fun persist() {
        if (::view.isInitialized) GameStore.put(this, storageKey(), view.saveState())
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun restartGame() {
        when (mode) {
            SolitaireMode.SPIDER -> view.newSpider(spiderSuits)
            SolitaireMode.KLONDIKE -> view.newKlondike()
            SolitaireMode.FREECELL -> view.newFreeCell()
        }
        tvStatus.text = view.statusText
    }

    private fun chooseSpiderSuits() {
        val names = arrayOf("单色（1 种花色，简单）", "双色（2 种花色，中等）", "四色（4 种花色，困难）")
        val values = intArrayOf(1, 2, 4)
        AlertDialog.Builder(this)
            .setTitle("蜘蛛纸牌难度")
            .setItems(names) { _, which ->
                spiderSuits = values[which]
                view.newSpider(spiderSuits)
                tvStatus.text = view.statusText
                Toast.makeText(this, "已开始：${names[which]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}