package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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

/** 播棋 Oware / Awale：12 坑，红方下方（0~5）、蓝方上方（6~11），内置迭代加深 Alpha-Beta 本机 AI。 */
class OwareActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, OwareActivity::class.java))
    }

    private var board = OwareRules.initial()
    private var cap1 = 0
    private var cap2 = 0
    private var turn = 1
    private var over = false
    private var winner = 0
    private var hintPit = -1
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: OwareView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "oware"
    private val firstLabels = listOf("红方（下方）先走", "蓝方（上方）先走")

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
        findViewById<TextView>(R.id.tvTitle).text = "播棋 Oware"
        tvStatus = findViewById(R.id.tvStatus)
        view = OwareView(this).also { it.flipped = cfg.flipped }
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

    private fun exportSnapshot(): String = listOf(
        board.joinToString(","), cap1.toString(), cap2.toString(), turn.toString(),
        (if (over) 1 else 0).toString(), winner.toString()
    ).joinToString("|")

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "oware_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "oware_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 6)
        if (p.size < 6) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != OwareRules.PITS || b.any { it !in 0..48 }) return false
        val c1 = p[1].toIntOrNull() ?: return false
        val c2 = p[2].toIntOrNull() ?: return false
        val t = p[3].toIntOrNull() ?: return false
        if (c1 !in 0..48 || c2 !in 0..48 || t !in 1..2) return false
        if (b.sum() + c1 + c2 != OwareRules.TOTAL_SEEDS) return false
        aiGen++; hintGen++
        board = b.toIntArray(); cap1 = c1; cap2 = c2; turn = t
        over = p[4] == "1"; winner = p[5].toIntOrNull() ?: 0
        hintPit = -1
        val capWin = if (over) 0 else OwareRules.captureWinner(cap1, cap2)
        if (capWin != 0) {
            over = true; winner = capWin
        } else if (!over && OwareRules.legalMoves(board, turn).isEmpty()) {
            over = true
            val sc = OwareRules.totalScore(board, cap1, cap2)
            winner = if (sc[0] > sc[1]) 1 else if (sc[1] > sc[0]) 2 else 0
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
        OtherPlayPanels.show(dialogs, if (resetAfter) "播棋 · 新局设置" else "播棋 · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hintPit = -1
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else update()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        board = OwareRules.initial(); cap1 = 0; cap2 = 0
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; hintPit = -1
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun pitLabel(pit: Int): String =
        if (pit < 6) "下方左起第${pit + 1}个坑" else "上方左起第${12 - pit}个坑"

    private fun applyPit(pit: Int, side: Int): Boolean {
        val res = OwareRules.applyMove(board, pit, side) ?: return false
        board = res.board
        if (side == 1) cap1 += res.gain else cap2 += res.gain
        hintPit = -1
        val next = 3 - side
        val capWin = OwareRules.captureWinner(cap1, cap2)
        if (capWin != 0) {
            over = true
            winner = capWin
        } else if (OwareRules.legalMoves(board, next).isEmpty()) {
            over = true
            val sc = OwareRules.totalScore(board, cap1, cap2)
            winner = if (sc[0] > sc[1]) 1 else if (sc[1] > sc[0]) 2 else 0
        } else turn = next
        return true
    }

    private fun onPitTap(pit: Int) {
        if (over || !isHumanTurn()) return
        if (OwareRules.sideOfPit(pit) != turn) {
            Toast.makeText(this, "现在轮到${if (turn == 1) "红方（下方）" else "蓝方（上方）"}，请点自己的坑", Toast.LENGTH_SHORT).show(); return
        }
        if (board[pit] <= 0) {
            Toast.makeText(this, "这个坑里没有种子，换一个坑", Toast.LENGTH_SHORT).show(); return
        }
        val legal = OwareRules.legalMoves(board, turn)
        if (pit !in legal) {
            Toast.makeText(this, "对方半区已经没种子了，必须选能把种子播到对方半区的坑（已用绿圈提示）", Toast.LENGTH_LONG).show(); return
        }
        val side = turn
        hintGen++
        undo.record(exportSnapshot())
        if (applyPit(pit, side)) {
            update()
            if (!over && !cfg.pvp && turn == 2) aiTurn()
        }
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiBudget(): Long = when (cfg.aiLevel) { 0 -> 220L; 2 -> 950L; else -> 600L }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snap = board.copyOf(); val c1 = cap1; val c2 = cap2
        val level = cfg.aiLevel; val budget = aiBudget()
        update()
        lifecycleScope.launch {
            val pit = withContext(Dispatchers.Default) { OwareAi.bestMove(snap, c1, c2, 2, level, budget) }
            if (gen != aiGen || over || turn != 2 || !board.contentEquals(snap) || cap1 != c1 || cap2 != c2) return@launch
            if (pit < 0) return@launch
            if (applyPit(pit, 2)) update()
        }
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snap = board.copyOf(); val c1 = cap1; val c2 = cap2
        val (_, time) = OtherPlayPanels.hintBudget(cfg)
        lifecycleScope.launch {
            val pit = withContext(Dispatchers.Default) {
                OwareAi.bestMove(snap, c1, c2, side, 1, time.coerceIn(250L, 750L))
            }
            if (gen != hintGen || over || turn != side || !board.contentEquals(snap) || cap1 != c1 || cap2 != c2) return@launch
            if (pit < 0) { Toast.makeText(this@OwareActivity, "没有合法走法", Toast.LENGTH_SHORT).show(); return@launch }
            hintPit = pit
            Toast.makeText(this@OwareActivity, "提示：选${pitLabel(pit)}（橙色圈）", Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun update() {
        val legalHint = if (!over && isHumanTurn() && OwareRules.seedsOf(board, 3 - turn) == 0) OwareRules.legalMoves(board, turn) else emptyList()
        view.setData(board, hintPit, legalHint)
        val sc = OwareRules.totalScore(board, cap1, cap2)
        val scoreText = "红方 ${sc[0]} : ${sc[1]} 蓝方"
        tvStatus.text = when {
            over && winner == 0 -> "对局结束，平局 · $scoreText"
            over && cfg.pvp -> "对局结束，${if (winner == 1) "红方" else "蓝方"}获胜！· $scoreText"
            over -> "对局结束，${if (winner == 1) "你赢了" else "电脑获胜"}！· $scoreText"
            cfg.pvp -> "${if (turn == 1) "红方（下方）" else "蓝方（上方）"}回合 · 点自己的坑播种 · 先吃满 25 粒获胜 · $scoreText"
            turn == 1 -> "你的回合（红方 · 下方）· 点有子的坑播种 · 先吃满 25 粒获胜 · $scoreText"
            else -> "电脑思考中…（蓝方 · 上方）· $scoreText"
        }
        persist()
    }

    private inner class OwareView(c: Context) : View(c) {
        private var b = OwareRules.initial()
        private var hint = -1
        private var feedPits = emptyList<Int>()
        var flipped = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val px = FloatArray(12)
        private val py = FloatArray(12)
        private var pitR = 0f

        fun setData(board: IntArray, hintPit: Int, feed: List<Int>) {
            b = board.copyOf(); hint = hintPit; feedPits = feed; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            canvas.save()
            if (flipped) { canvas.translate(w, h); canvas.rotate(180f) }
            // 木盘
            fill.style = Paint.Style.FILL
            fill.color = Color.parseColor("#4E2F1B")
            canvas.drawRoundRect(RectF(w * 0.03f, h * 0.06f, w * 0.97f, h * 0.94f), h * 0.08f, h * 0.08f, fill)
            fill.color = Color.parseColor("#D2A76A")
            canvas.drawRoundRect(RectF(w * 0.045f, h * 0.09f, w * 0.955f, h * 0.91f), h * 0.06f, h * 0.06f, fill)
            // 中间分隔线
            stroke.color = Color.parseColor("#8D5A2B"); stroke.strokeWidth = h * 0.012f
            canvas.drawLine(w * 0.08f, h * 0.5f, w * 0.92f, h * 0.5f, stroke)
            val sx = w * 0.86f / 6f
            val left = w * 0.07f
            pitR = minOf(sx * 0.40f, h * 0.18f)
            val topY = h * 0.30f; val botY = h * 0.70f
            for (col in 0 until 6) {
                px[col] = left + (col + 0.5f) * sx; py[col] = botY
                px[11 - col] = left + (col + 0.5f) * sx; py[11 - col] = topY
            }
            // 双方标签
            text.textSize = pitR * 0.42f
            fill.color = Color.parseColor("#1565C0")
            canvas.drawText(com.example.xiangqi.i18n.I18n.tr(context, "蓝方（上）"), w * 0.11f, h * 0.135f, text)
            fill.color = Color.parseColor("#C62828")
            canvas.drawText(com.example.xiangqi.i18n.I18n.tr(context, "红方（下）"), w * 0.11f, h * 0.895f, text)
            // 坑与种子
            for (pit in 0 until 12) {
                val x = px[pit]; val y = py[pit]
                fill.style = Paint.Style.FILL
                fill.color = Color.parseColor("#3E2723")
                canvas.drawCircle(x, y, pitR * 1.04f, fill)
                fill.color = if (pit < 6) Color.parseColor("#6D4C41") else Color.parseColor("#5D4037")
                canvas.drawCircle(x, y, pitR * 0.94f, fill)
                fill.color = Color.parseColor("#2E1B10")
                canvas.drawCircle(x, y + pitR * 0.05f, pitR * 0.82f, fill)
                // 播种到对方半区的合法提示
                if (pit in feedPits) {
                    stroke.color = Color.parseColor("#00C853"); stroke.strokeWidth = pitR * 0.12f
                    canvas.drawCircle(x, y, pitR * 1.12f, stroke)
                }
                if (pit == hint) {
                    stroke.color = Color.parseColor("#FF6D00"); stroke.strokeWidth = pitR * 0.15f
                    canvas.drawCircle(x, y, pitR * 1.20f, stroke)
                }
                val n = b[pit]
                drawSeeds(canvas, x, y, n)
                if (n > 0) {
                    // 右下角小数字角标
                    fill.style = Paint.Style.FILL
                    fill.color = Color.parseColor("#CC000000")
                    canvas.drawCircle(x + pitR * 0.72f, y + pitR * 0.66f, pitR * 0.30f, fill)
                    text.textSize = pitR * 0.36f
                    text.color = Color.WHITE
                    canvas.drawText(n.coerceAtMost(99).toString(), x + pitR * 0.72f, y + pitR * 0.79f, text)
                    text.color = Color.BLACK
                }
            }
            canvas.restore()
        }

        private fun drawSeeds(canvas: Canvas, cx: Float, cy: Float, count: Int) {
            if (count <= 0) return
            val seedR = pitR * 0.115f
            fill.style = Paint.Style.FILL
            fill.color = Color.parseColor("#FFE082")
            stroke.color = Color.parseColor("#8D6E63"); stroke.strokeWidth = seedR * 0.35f
            var left = count
            // 中心 1 粒
            if (left > 0) { canvas.drawCircle(cx, cy, seedR, fill); canvas.drawCircle(cx, cy, seedR, stroke); left-- }
            // 内圈 6 粒
            val inner = minOf(left, 6)
            for (i in 0 until inner) {
                val a = -Math.PI / 2 + i * 2.0 * Math.PI / 6
                val x = cx + (pitR * 0.33f) * cos(a).toFloat()
                val y = cy + (pitR * 0.33f) * sin(a).toFloat()
                canvas.drawCircle(x, y, seedR, fill); canvas.drawCircle(x, y, seedR, stroke)
            }
            left -= inner
            // 外圈最多 12 粒
            val outer = minOf(left, 12)
            for (i in 0 until outer) {
                val a = -Math.PI / 2 + (i + 0.5) * 2.0 * Math.PI / outer.coerceAtLeast(1)
                val x = cx + (pitR * 0.62f) * cos(a).toFloat()
                val y = cy + (pitR * 0.62f) * sin(a).toFloat()
                canvas.drawCircle(x, y, seedR, fill); canvas.drawCircle(x, y, seedR, stroke)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN || pitR <= 0f) return true
            var tx = event.x; var ty = event.y
            if (flipped) { tx = width - tx; ty = height - ty }
            var best = -1; var bestD = Float.MAX_VALUE
            for (pit in 0 until 12) {
                val dx = tx - px[pit]; val dy = ty - py[pit]
                val d = dx * dx + dy * dy
                if (d < bestD) { bestD = d; best = pit }
            }
            if (best >= 0 && bestD <= (pitR * 1.35f) * (pitR * 1.35f)) onPitTap(best)
            return true
        }
    }
}