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
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 点格棋 Dots and Boxes：5×5 个点、4×4 个盒；连完一格得 1 分并继续走，内置连吃链 AI。 */
class DotsAndBoxesActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, DotsAndBoxesActivity::class.java))
    }

    private var edges = BooleanArray(DotsBoxesRules.EDGES)
    private var owners = IntArray(DotsBoxesRules.BOXES)
    private var turn = 1
    private var over = false
    private var winner = 0
    private var hintEdge = -1
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: DotsBoxesView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "dots_boxes"
    private val firstLabels = listOf("红方（你）先走", "蓝方（电脑）先走")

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
        findViewById<TextView>(R.id.tvTitle).text = "点格棋 Dots & Boxes"
        tvStatus = findViewById(R.id.tvStatus)
        view = DotsBoxesView(this).also { it.flipped = cfg.flipped }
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
        edges.joinToString("") { if (it) "1" else "0" } + "|" + owners.joinToString(",") + "|" +
            turn + "|" + (if (over) 1 else 0) + "|" + winner

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "dots_boxes_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "dots_boxes_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 5)
        if (p.size < 5) return false
        val es = p[0]; val os = p[1].split(",").map { it.toIntOrNull() ?: return false }
        if (es.length != DotsBoxesRules.EDGES || os.size != DotsBoxesRules.BOXES || os.any { it !in 0..2 }) return false
        val t = p[2].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        aiGen++; hintGen++
        edges = BooleanArray(DotsBoxesRules.EDGES) { es[it] == '1' }
        owners = os.toIntArray(); turn = t; over = p[3] == "1"; winner = p[4].toIntOrNull() ?: 0
        hintEdge = -1
        if (!over && edges.none { !it }) { over = true; winner = DotsBoxesRules.winner(owners) }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "点格棋 · 新局设置" else "点格棋 · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hintEdge = -1
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else update()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        edges = BooleanArray(DotsBoxesRules.EDGES)
        owners = IntArray(DotsBoxesRules.BOXES)
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; hintEdge = -1
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun edgeText(edge: Int): String = if (edge < DotsBoxesRules.H_COUNT) {
        val r = edge / 4; val c = edge % 4
        "第${r + 1}行第${c + 1}列圆点 向右连到 第${c + 2}列"
    } else {
        val x = edge - DotsBoxesRules.H_COUNT; val r = x / 5; val c = x % 5
        "第${r + 1}行第${c + 1}列圆点 向下连到 第${r + 2}行"
    }

    private fun commitEdge(edge: Int, side: Int) {
        val gained = DotsBoxesRules.applyEdge(edges, owners, edge, side)
        hintEdge = -1
        if (edges.none { !it }) {
            over = true
            winner = DotsBoxesRules.winner(owners)
        } else if (gained == 0) {
            turn = 3 - side
        }
        // gained > 0 且未结束：同一方继续走，turn 不变
    }

    private fun onEdgeTap(edge: Int) {
        if (over || !isHumanTurn()) return
        if (edges[edge]) {
            Toast.makeText(this, "这条边已经连过了，请点灰色虚线", Toast.LENGTH_SHORT).show(); return
        }
        val side = turn
        hintGen++
        undo.record(exportSnapshot())
        commitEdge(edge, side)
        val gained = owners.count { it == side } // 仅用于状态；具体得分在 update 里显示
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiBudget(): Long = when (cfg.aiLevel) { 0 -> 120L; 2 -> 850L; else -> 400L }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snapE = edges.copyOf(); val snapO = owners.copyOf()
        val level = cfg.aiLevel
        val budget = aiBudget()
        update()
        lifecycleScope.launch {
            val edge = withContext(Dispatchers.Default) { DotsBoxesAi.bestEdge(snapE, snapO, 2, level, budget) }
            if (gen != aiGen || over || turn != 2 || !edges.contentEquals(snapE) || !owners.contentEquals(snapO)) return@launch
            if (edge < 0) return@launch
            commitEdge(edge, 2)
            update()
            if (!over && turn == 2) aiTurn()
        }
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snapE = edges.copyOf(); val snapO = owners.copyOf()
        val (_, time) = OtherPlayPanels.hintBudget(cfg)
        lifecycleScope.launch {
            val edge = withContext(Dispatchers.Default) {
                DotsBoxesAi.bestEdge(snapE, snapO, side, 1, time.coerceIn(250L, 800L))
            }
            if (gen != hintGen || over || turn != side || !edges.contentEquals(snapE) || !owners.contentEquals(snapO)) return@launch
            if (edge < 0) { Toast.makeText(this@DotsAndBoxesActivity, "没有可连的边了", Toast.LENGTH_SHORT).show(); return@launch }
            hintEdge = edge
            Toast.makeText(this@DotsAndBoxesActivity, "提示：${edgeText(edge)}（橙色边）", Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun update() {
        view.setData(edges, owners, hintEdge)
        val s1 = DotsBoxesRules.countBoxes(owners, 1)
        val s2 = DotsBoxesRules.countBoxes(owners, 2)
        val score = "红方 $s1 : $s2 蓝方"
        tvStatus.text = when {
            over && winner == 0 -> "16 格全部连完，平局 · $score"
            over && cfg.pvp -> "16 格全部连完，${if (winner == 1) "红方" else "蓝方"}获胜！· $score"
            over -> if (winner == 1) "你赢了！· $score" else "电脑获胜 · $score"
            cfg.pvp -> "${if (turn == 1) "红方" else "蓝方"}回合 · 连完一格可继续走 · $score"
            turn == 1 -> "你的回合（红方）· 点灰色虚线连边，连完一格得 1 分并继续走 · $score"
            else -> "电脑思考中…（蓝方）· $score"
        }
        persist()
    }

    private inner class DotsBoxesView(c: Context) : View(c) {
        private var es = BooleanArray(DotsBoxesRules.EDGES)
        private var os = IntArray(DotsBoxesRules.BOXES)
        private var hint = -1
        var flipped = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private var ox = 0f; private var oy = 0f; private var gap = 0f

        fun setData(edges: BooleanArray, owners: IntArray, hintEdge: Int) {
            es = edges.copyOf(); os = owners.copyOf(); hint = hintEdge; invalidate()
        }

        private fun dotX(c: Int) = ox + c * gap
        private fun dotY(r: Int) = oy + r * gap
        private fun edgePoints(edge: Int): FloatArray {
            val d = DotsBoxesRules.edgeDots(edge)
            return floatArrayOf(dotX(d[1]), dotY(d[0]), dotX(d[3]), dotY(d[2]))
        }

        private fun segDist2(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x2 - x1; val dy = y2 - y1
            val len2 = dx * dx + dy * dy
            val t = if (len2 <= 1e-6f) 0f else (((px - x1) * dx + (py - y1) * dy) / len2).coerceIn(0f, 1f)
            val qx = x1 + t * dx; val qy = y1 + t * dy
            return (px - qx) * (px - qx) + (py - qy) * (py - qy)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            gap = minOf(w, h) * 0.82f / 4f
            ox = (w - gap * 4f) / 2f; oy = (h - gap * 4f) / 2f
            canvas.save()
            if (flipped) { canvas.translate(w, h); canvas.rotate(180f) }
            // 已占格底色
            fill.style = Paint.Style.FILL
            for (b in 0 until DotsBoxesRules.BOXES) {
                val r = b / 4; val c = b % 4
                if (os[b] == 1) fill.color = Color.parseColor("#66E57373")
                else if (os[b] == 2) fill.color = Color.parseColor("#6664B5F6")
                else continue
                canvas.drawRect(dotX(c) + gap * 0.05f, dotY(r) + gap * 0.05f, dotX(c + 1) - gap * 0.05f, dotY(r + 1) - gap * 0.05f, fill)
                fill.color = if (os[b] == 1) Color.parseColor("#B71C1C") else Color.parseColor("#0D47A1")
                text.textSize = gap * 0.30f
                text.isFakeBoldText = true
                canvas.drawText(com.example.xiangqi.i18n.I18n.tr(context, if (os[b] == 1) "红" else "蓝"), dotX(c) + gap * 0.5f, dotY(r) + gap * 0.5f + text.textSize * 0.36f, text)
            }
            text.isFakeBoldText = false
            // 未连的边：浅色细虚线
            line.strokeWidth = gap * 0.035f
            line.color = Color.parseColor("#90A1887F")
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (es[e]) continue
                val p = edgePoints(e)
                val steps = 8
                for (i in 0 until steps step 2) {
                    val t1 = i / steps.toFloat(); val t2 = (i + 1) / steps.toFloat()
                    canvas.drawLine(p[0] + (p[2] - p[0]) * t1, p[1] + (p[3] - p[1]) * t1,
                        p[0] + (p[2] - p[0]) * t2, p[1] + (p[3] - p[1]) * t2, line)
                }
            }
            // 已连的边
            line.strokeWidth = gap * 0.085f
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (!es[e]) continue
                line.color = Color.parseColor("#3E2723")
                val p = edgePoints(e)
                canvas.drawLine(p[0], p[1], p[2], p[3], line)
            }
            // 提示边
            if (hint in 0 until DotsBoxesRules.EDGES && !es[hint]) {
                val p = edgePoints(hint)
                line.color = Color.parseColor("#FF6D00"); line.strokeWidth = gap * 0.14f
                canvas.drawLine(p[0], p[1], p[2], p[3], line)
            }
            // 圆点
            fill.color = Color.parseColor("#2E1B10")
            for (r in 0..4) for (c in 0..4) canvas.drawCircle(dotX(c), dotY(r), gap * 0.085f, fill)
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN || gap <= 0f) return true
            var tx = event.x; var ty = event.y
            if (flipped) { tx = width - tx; ty = height - ty }
            var best = -1; var bestD = Float.MAX_VALUE
            for (e in 0 until DotsBoxesRules.EDGES) {
                if (es[e]) continue
                val p = edgePoints(e)
                val d = segDist2(tx, ty, p[0], p[1], p[2], p[3])
                if (d < bestD) { bestD = d; best = e }
            }
            val threshold = gap * 0.42f
            if (best >= 0 && bestD <= threshold * threshold) onEdgeTap(best)
            return true
        }
    }
}