package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Havannah（六边形连线棋）：边长 5，连两角、三条边或成环获胜，内置 MCTS 本机 AI。 */
class HavannahActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, HavannahActivity::class.java))
    }

    private var board = IntArray(HavannahRules.CELL_COUNT)
    private var turn = 1
    private var over = false
    private var winner = 0
    private var hint = -1
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: HavannahView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "havannah"
    private val firstLabels = listOf("红方先走", "蓝方先走")

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        cfg = OtherPlayPanels.load(this, boardKey)
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "Havannah 六角连线"
        tvStatus = findViewById(R.id.tvStatus)
        view = HavannahView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(view)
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

    private fun exportSnapshot(): String =
        board.joinToString(",") + "|" + turn + "|" + (if (over) 1 else 0) + "|" + winner

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "havannah_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "havannah_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != HavannahRules.CELL_COUNT || b.any { it !in 0..2 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        aiGen++; hintGen++
        board = b.toIntArray(); turn = t; over = p[2] == "1"; winner = p[3].toIntOrNull() ?: 0
        hint = -1
        if (!over) {
            val w1 = HavannahRules.hasWon(board, 1); val w2 = HavannahRules.hasWon(board, 2)
            if (w1 || w2) { over = true; winner = if (w1) 1 else 2 }
        }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "Havannah · 新局设置" else "Havannah · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hint = -1
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else update()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        board = IntArray(HavannahRules.CELL_COUNT)
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; hint = -1
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun place(idx: Int, side: Int) {
        board[idx] = side
        hint = -1
        if (HavannahRules.hasWon(board, side)) {
            over = true; winner = side
        } else if (board.none { it == 0 }) {
            over = true; winner = 0
        } else {
            turn = 3 - side
        }
    }

    private fun onTap(idx: Int) {
        if (over || !isHumanTurn() || board[idx] != 0) return
        hintGen++
        undo.record(exportSnapshot())
        place(idx, turn)
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiBudget(): Long = when (cfg.aiLevel) { 0 -> 160L; 2 -> 1100L; else -> 520L }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snap = board.copyOf()
        val level = cfg.aiLevel
        val budget = aiBudget()
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { HavannahAi.bestMove(snap, 2, level, budget) }
            if (gen != aiGen || over || turn != 2 || !board.contentEquals(snap)) return@launch
            if (mv >= 0) place(mv, 2)
            update()
        }
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snap = board.copyOf()
        val (_, time) = OtherPlayPanels.hintBudget(cfg)
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { HavannahAi.bestMove(snap, side, 1, time.coerceIn(250L, 700L)) }
            if (gen != hintGen || over || turn != side || !board.contentEquals(snap)) return@launch
            if (mv < 0) { Toast.makeText(this@HavannahActivity, "没有可下的位置", Toast.LENGTH_SHORT).show(); return@launch }
            hint = mv
            Toast.makeText(this@HavannahActivity, "提示：橙框位置是推荐落点", Toast.LENGTH_SHORT).show()
            update()
        }
    }

    private fun update() {
        view.setBoard(board, hint)
        tvStatus.text = when {
            over && winner == 0 -> "棋盘已满，平局"
            over && cfg.pvp -> "${if (winner == 1) "红方" else "蓝方"}连两角、三条边或成环，获胜！"
            over -> if (winner == 1) "你连两角、三条边或成环，赢了！" else "电脑连线/成环成功，电脑获胜"
            cfg.pvp -> "${if (turn == 1) "红方" else "蓝方"}回合 · 连两角、三条边或成环获胜"
            turn == 1 -> "你的回合（红方）· 连两角、三条边或成环获胜"
            else -> "电脑思考中…（蓝方）"
        }
        persist()
    }

    private inner class HavannahView(c: Context) : View(c) {
        private var b = IntArray(HavannahRules.CELL_COUNT)
        private var hintCell = -1
        var flipped = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()
        private var scale = 0f; private var cxBase = 0f; private var cyBase = 0f; private var rad = 0f

        fun setBoard(board: IntArray, hint: Int) { b = board.copyOf(); hintCell = hint; invalidate() }

        private fun px(idx: Int) = cxBase + (HavannahRules.CELLS[idx].q + HavannahRules.CELLS[idx].r * 0.5f) * scale
        private fun py(idx: Int) = cyBase + HavannahRules.CELLS[idx].r * 0.8660254f * scale

        private fun hexPath(x: Float, y: Float, radius: Float) {
            path.reset()
            for (k in 0 until 6) {
                val ang = Math.toRadians(-90.0 + 60.0 * k)
                val xx = x + radius * cos(ang).toFloat()
                val yy = y + radius * sin(ang).toFloat()
                if (k == 0) path.moveTo(xx, yy) else path.lineTo(xx, yy)
            }
            path.close()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            scale = minOf(w * 0.92f / 9f, h * 0.92f / 8.0829f)
            cxBase = w / 2f; cyBase = h / 2f
            rad = scale / sqrt(3f)
            canvas.save()
            if (flipped) { canvas.translate(w, h); canvas.rotate(180f) }
            for (idx in 0 until HavannahRules.CELL_COUNT) {
                val x = px(idx); val y = py(idx)
                hexPath(x, y, rad * 0.98f)
                fill.style = Paint.Style.FILL
                val c = HavannahRules.CELLS[idx]
                fill.color = if (((c.q - c.r) and 1) == 0) Color.parseColor("#EAD8AE") else Color.parseColor("#DFC68F")
                canvas.drawPath(path, fill)
                stroke.color = Color.parseColor("#6D4C41"); stroke.strokeWidth = rad * 0.07f
                canvas.drawPath(path, stroke)
                if (HavannahRules.CORNER_MASK[idx] != 0 && HavannahRules.EDGE_MASK[idx] != 0 && Integer.bitCount(HavannahRules.CORNER_MASK[idx]) == 1) {
                    fill.color = Color.parseColor("#B8860B")
                    canvas.drawCircle(x, y, rad * 0.12f, fill)
                }
                val p = b[idx]
                if (p != 0) {
                    fill.color = Color.parseColor("#55000000")
                    canvas.drawCircle(x + rad * 0.06f, y + rad * 0.08f, rad * 0.60f, fill)
                    fill.color = if (p == 1) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
                    canvas.drawCircle(x, y, rad * 0.60f, fill)
                    stroke.color = Color.parseColor("#FFF8E1"); stroke.strokeWidth = rad * 0.09f
                    canvas.drawCircle(x, y, rad * 0.54f, stroke)
                    fill.color = Color.parseColor("#55FFFFFF")
                    canvas.drawCircle(x - rad * 0.17f, y - rad * 0.19f, rad * 0.15f, fill)
                }
                if (idx == hintCell) {
                    hexPath(x, y, rad * 0.86f)
                    stroke.color = Color.parseColor("#FF6D00"); stroke.strokeWidth = rad * 0.16f
                    canvas.drawPath(path, stroke)
                }
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN || scale <= 0f) return true
            var tx = event.x; var ty = event.y
            if (flipped) { tx = width - tx; ty = height - ty }
            var best = -1; var bestD = Float.MAX_VALUE
            for (idx in 0 until HavannahRules.CELL_COUNT) {
                val dx = tx - px(idx); val dy = ty - py(idx)
                val d = dx * dx + dy * dy
                if (d < bestD) { bestD = d; best = idx }
            }
            if (best >= 0 && bestD <= (rad * 1.02f) * (rad * 1.02f)) onTap(best)
            return true
        }
    }
}