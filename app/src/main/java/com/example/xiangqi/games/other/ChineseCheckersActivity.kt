package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore

/** 中国跳棋：标准 121 孔六角星棋盘，人执红（上方）对电脑蓝（下方），支持单步与连续跳。 */
class ChineseCheckersActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, ChineseCheckersActivity::class.java)) }

    private var cells = ChineseCheckersRules.initialCells()
    private var turn = 1 // 1 红（人），2 蓝（电脑）
    private var selected = -1
    private var reachable = emptySet<Int>()
    private var over = false
    private var message = ""
    private var hintFrom = -1
    private var hintTo = -1
    private var hintMsg: String? = null
    private lateinit var boardView: CcView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "chinese_checkers"
    private val firstLabels = listOf("红方先走", "蓝方先走")

    private fun isHumanTurn() = cfg.pvp || turn == 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        cfg = OtherPlayPanels.load(this, boardKey)
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<android.widget.FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "中国跳棋"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = CcView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(boardView)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(false) }
        }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun exportSnapshot(): String = listOf(
        cells.joinToString(","), turn.toString(), if (over) "1" else "0",
        message.replace("|", "｜")
    ).joinToString("|")

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "chinese_checkers_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "chinese_checkers_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return false
        val c = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (c.size != ChineseCheckersRules.N || c.any { it !in 0..2 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        cells = c.toIntArray()
        turn = t
        over = p[2] == "1"
        message = p[3]
        selected = -1; reachable = emptySet()
        clearHint()
        update()
        if (!over && !cfg.pvp && turn == 2) aiMove()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "中国跳棋 · 新局设置" else "中国跳棋 · 设置", cfg, firstLabels) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else { if (!cfg.pvp && turn == 2) aiMove() else update() }
            }
        }
    }

    private fun reset() {
        undo.clear()
        cells = ChineseCheckersRules.initialCells()
        turn = if (cfg.secondFirst) 2 else 1
        selected = -1; reachable = emptySet(); over = false; message = ""
        clearHint()
        update()
        if (!cfg.pvp && turn == 2) aiMove()
    }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintMsg = null
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val mv = ChineseCheckersAi.bestMove(cells, side, cfg.hintLevel)
        if (mv == null) {
            Toast.makeText(this, "当前没有合法走法", Toast.LENGTH_SHORT).show()
            return
        }
        hintFrom = mv.from; hintTo = mv.to
        selected = mv.from
        reachable = reachableFrom(mv.from)
        hintMsg = "提示：建议把 ${mv.from + 1} 号孔的棋子走到 ${mv.to + 1} 号孔（已选中起点，点目标孔即可）"
        Toast.makeText(this, hintMsg, Toast.LENGTH_SHORT).show()
        update()
    }

    private fun neighbors(i: Int): List<Int> = ChineseCheckersRules.neighbors(i)

    /** 从某格出发所有单步/连跳可到达的空格。 */
    private fun reachableFrom(start: Int): Set<Int> = ChineseCheckersRules.reachableFrom(cells, start)

    private fun inGoal(i: Int, p: Int) = ChineseCheckersRules.inGoal(i, p)

    private fun doMove(from: Int, to: Int) {
        val mover = turn
        cells[to] = cells[from]; cells[from] = 0
        selected = -1; reachable = emptySet()
        clearHint()
        if ((0 until ChineseCheckersRules.N).all { i -> cells[i] != mover || inGoal(i, mover) }) {
            over = true
            message = when {
                cfg.pvp -> (if (mover == 1) "红方" else "蓝方") + "率先全部进营，获胜！"
                mover == 1 -> "你率先全部进营，赢了！"
                else -> "电脑率先全部进营，你输了"
            }
            update(); return
        }
        turn = 3 - turn
        if (!cfg.pvp && turn == 2) aiMove() else update()
    }

    private fun aiMove() {
        if (over || cfg.pvp) return
        val mv = ChineseCheckersAi.bestMove(cells, 2, cfg.aiLevel)
        if (mv == null) { over = true; message = "电脑无路可走，你赢了！"; update(); return }
        doMove(mv.from, mv.to)
    }

    private fun onTap(i: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        if (selected >= 0 && reachable.contains(i)) {
            undo.record(exportSnapshot())
            doMove(selected, i)
            return
        }
        clearHint()
        if (cells[i] == side) {
            selected = i; reachable = reachableFrom(i)
        } else { selected = -1; reachable = emptySet() }
        update()
    }

    private fun onUndo() {
        if (selected >= 0) {
            selected = -1; reachable = emptySet(); clearHint()
            Toast.makeText(this, "已取消棋子选择", Toast.LENGTH_SHORT).show()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        if (!over) message = hintMsg ?: when {
            cfg.pvp -> if (turn == 1) "红方回合 · 选棋子再点目标孔" else "蓝方回合 · 选棋子再点目标孔"
            turn == 1 -> "你的回合（红方）· 选棋子再点目标孔"
            else -> "电脑思考中…"
        }
        tvStatus.text = "${message}　红 ${cells.count { it == 1 }}/10  蓝 ${cells.count { it == 2 }}/10"
        boardView.invalidate()
        persist()
    }

    private inner class CcView(c: Context) : View(c) {
        private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D7B27A") }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C62828") }
        private val bluePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1565C0") }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFD54F") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8034A853") }
        private val hintEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9800"); style = Paint.Style.STROKE; strokeWidth = 4f
        }
        private var ox = 0f; private var oy = 0f; private var uw = 0f; private var vh = 0f
        var flipped = false

        private fun px(i: Int) = ox + ChineseCheckersRules.CX[i] * uw / 2f
        private fun py(i: Int) = oy + ChineseCheckersRules.CR[i] * vh

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = Color.parseColor("#E7C586") })
            // 13 孔行 cx 为 -12..12（px 跨度为 12*uw），按可用宽高尽量放大棋盘。
            val uwByWidth = width * 0.92f / 12f
            val uwByHeight = height * 0.92f / (16f * 0.8660254f)
            uw = minOf(uwByWidth, uwByHeight)
            vh = uw * 0.8660254f
            ox = width / 2f
            oy = (height - 16 * vh) / 2f
            for (i in 0 until ChineseCheckersRules.N) {
                val r = uw * 0.34f
                canvas.drawCircle(px(i), py(i), r, holePaint)
                when (cells[i]) {
                    1 -> canvas.drawCircle(px(i), py(i), r * 0.85f, redPaint)
                    2 -> canvas.drawCircle(px(i), py(i), r * 0.85f, bluePaint)
                }
                if (i == selected) canvas.drawCircle(px(i), py(i), r * 1.05f, selPaint)
                if (reachable.contains(i)) canvas.drawCircle(px(i), py(i), r * 0.5f, hintPaint)
            }
            if (hintFrom >= 0 && hintTo >= 0) {
                val r = uw * 0.42f
                canvas.drawLine(px(hintFrom), py(hintFrom), px(hintTo), py(hintTo), hintEdgePaint)
                canvas.drawCircle(px(hintFrom), py(hintFrom), r, hintEdgePaint)
                canvas.drawCircle(px(hintTo), py(hintTo), r, hintEdgePaint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                var best = -1; var bd = Float.MAX_VALUE
                for (i in 0 until ChineseCheckersRules.N) {
                    val d = (tx - px(i)) * (tx - px(i)) + (ty - py(i)) * (ty - py(i))
                    if (d < bd) { bd = d; best = i }
                }
                if (best >= 0 && bd <= (uw * 0.6f) * (uw * 0.6f)) onTap(best)
            }
            return true
        }
    }
}