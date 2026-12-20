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
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 大陆军棋（二人陆战棋）官方棋盘规则：
 * 5 列 × 12 行 60 点，每方 25 子（军旗/司令/军长各1，师长/旅长/团长/营长/炸弹各2，连长/排长/工兵/地雷各3）。
 * 行营开局空、大本营放军旗，地雷只能后两排、炸弹不能放最前排；走法与碰子全部按官方规则执行。
 * 本作采用明棋对局（双方棋子明置，方便与电脑对弈）。
 */
class JunqiActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, JunqiActivity::class.java)) }

    private val cols = JunqiRules.COLS
    private val rows = JunqiRules.ROWS
    private val names = arrayOf(
        "", "工兵", "排长", "连长", "营长", "团长", "旅长", "师长", "军长", "司令", "炸弹", "地雷", "军旗"
    )
    private var board = IntArray(JunqiRules.N)
    private var turn = 1 // 1 红（人，下），-1 黑（电脑，上）
    private var selected = -1
    private var lastFrom = -1
    private var lastTo = -1
    private var over = false
    private var message = ""
    private var aiGen = 0
    private var hintGen = 0
    private var hintFrom = -1
    private var hintTo = -1
    private var hintMsg: String? = null
    private lateinit var boardView: JunqiView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "junqi"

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
        findViewById<TextView>(R.id.tvTitle).text = "军棋（陆战棋）"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = JunqiView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(boardView)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(resetAfter = true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(resetAfter = false) }
        }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun exportSnapshot(): String = listOf(
        board.joinToString(","), turn.toString(), lastFrom.toString(), lastTo.toString(),
        if (over) "1" else "0", message.replace("|", "｜")
    ).joinToString("|")

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "junqi_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "junqi_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 6)
        if (p.size < 6) return false
        val vals = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (vals.size != JunqiRules.N || vals.any { it !in -12..12 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t != 1 && t != -1) return false
        val lf = p[2].toIntOrNull() ?: return false
        val lt = p[3].toIntOrNull() ?: return false
        if (lf !in -1 until JunqiRules.N || lt !in -1 until JunqiRules.N) return false
        aiGen++
        hintGen++
        board = vals.toIntArray()
        turn = t
        lastFrom = lf; lastTo = lt
        over = p[4] == "1"
        message = p[5]
        selected = -1
        clearHint()
        update()
        if (!over && !cfg.pvp && turn == -1) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "军棋 · 新局设置" else "军棋 · 设置", cfg) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else {
                    if (!cfg.pvp && turn == -1) aiTurn() else update()
                }
            }
        }
    }

    private fun reset() {
        aiGen++
        hintGen++
        undo.clear()
        board = JunqiRules.initialState()
        turn = if (cfg.secondFirst) -1 else 1
        selected = -1; lastFrom = -1; lastTo = -1; over = false; message = ""
        clearHint()
        update()
        if (!cfg.pvp && turn == -1) aiTurn()
    }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintMsg = null
    }

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snapshot = board.copyOf()
        val (depth, time) = OtherPlayPanels.hintBudget(cfg)
        Toast.makeText(this, "正在计算提示…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { JunqiAi.bestMove(snapshot, side, depth, time) }
            if (gen != hintGen || over || turn != side || !board.contentEquals(snapshot)) return@launch
            if (mv == null) {
                Toast.makeText(this@JunqiActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val from = mv.from; val to = mv.to
            val attacker = names[JunqiRules.abs(snapshot[from])]
            val target = if (snapshot[to] == 0) "空位" else names[JunqiRules.abs(snapshot[to])]
            hintFrom = from; hintTo = to
            selected = if (JunqiRules.side(snapshot[from]) == side) from else -1
            hintMsg = "提示（${OtherPlayPanels.rows(cfg)[3].options[cfg.hintLevel]}）：建议把 ${from / cols + 1}行${from % cols + 1}列 的$attacker 走到 ${to / cols + 1}行${to % cols + 1}列（目标：$target；已选中起点，点目标格即可）"
            Toast.makeText(this@JunqiActivity, hintMsg, Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun pieceValue(code: Int): Int = when (JunqiRules.abs(code)) {
        JunqiRules.FLAG -> 100000
        JunqiRules.COMMANDER -> 900; JunqiRules.ARMY -> 700
        JunqiRules.DIVISION -> 450; JunqiRules.BRIGADE -> 300
        JunqiRules.REGIMENT -> 220; JunqiRules.BATTALION -> 160
        JunqiRules.COMPANY -> 110; JunqiRules.PLATOON -> 70
        JunqiRules.ENGINEER -> 80; JunqiRules.BOMB -> 180; JunqiRules.MINE -> 140
        else -> 0
    }

    private fun doMove(m: JunqiRules.Move, moverSide: Int) {
        hintGen++
        clearHint()
        val res = JunqiRules.applyMove(board, m)
        lastFrom = m.from; lastTo = m.to; selected = -1
        val red = moverSide == 1
        if (res.capturedFlag) {
            over = true
            message = when {
                cfg.pvp -> (if (red) "红方" else "黑方") + "扛走对方军旗，获胜！"
                red -> "你扛走对方军旗，赢了！"
                else -> "电脑扛走你的军旗，你输了"
            }
            update(); return
        }
        val next = -moverSide
        if (JunqiRules.legalMoves(board, next).isEmpty()) {
            over = true
            message = when {
                cfg.pvp -> (if (red) "红方" else "黑方") + "获胜！对方无子可动"
                red -> "对方无子可动，你赢了！"
                else -> "你无子可动，输了"
            }
            update(); return
        }
        turn = next
        if (!cfg.pvp && turn == -1) aiTurn() else update()
    }

    private fun aiTurn() {
        if (over || cfg.pvp) return
        aiGen++
        val gen = aiGen
        val snapshot = board.copyOf()
        val (depth, time) = OtherPlayPanels.aiBudget(cfg)
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { JunqiAi.bestMove(snapshot, -1, depth, time) }
            if (gen != aiGen || over || turn != -1) return@launch
            if (mv == null) { over = true; message = "电脑无子可动，你赢了！"; update(); return@launch }
            doMove(mv, -1)
        }
    }

    private fun onTap(i: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        if (selected >= 0) {
            val mv = JunqiRules.legalMoves(board, side).firstOrNull { it.from == selected && it.to == i }
            if (mv != null) {
                undo.record(exportSnapshot())
                doMove(mv, side)
                return
            }
        }
        hintGen++
        clearHint()
        selected = if (JunqiRules.side(board[i]) == side) i else -1
        update()
    }

    private fun onUndo() {
        if (selected >= 0) {
            selected = -1; hintGen++; clearHint()
            Toast.makeText(this, "已取消棋子选择", Toast.LENGTH_SHORT).show()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        if (!over) message = hintMsg ?: when {
            cfg.pvp && turn == -1 -> "黑方回合（上方）· 选棋子再点目标"
            cfg.pvp -> "红方回合（下方）· 选棋子再点目标"
            turn == 1 -> "你的回合（红方）· 选棋子再点目标"
            else -> "电脑思考中…"
        }
        tvStatus.text = message
        boardView.invalidate()
        persist()
    }

    private inner class JunqiView(c: Context) : View(c) {
        private val bg = Paint().apply { color = Color.parseColor("#F1E0BD") }
        private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8D6E63"); style = Paint.Style.STROKE; strokeWidth = 2.5f
        }
        private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#3E2723"); style = Paint.Style.STROKE; strokeWidth = 6f
        }
        private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF8E1") }
        private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5D4037"); style = Paint.Style.STROKE; strokeWidth = 3f
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5D4037"); textAlign = Paint.Align.CENTER
        }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C62828") }
        private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#263238") }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFCA28") }
        private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFE082") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
        private var dx = 0f; private var dy = 0f; private var ox = 0f; private var oy = 0f
        var flipped = false

        private fun px(c: Int) = ox + c * dx
        private fun py(r: Int) = oy + r * dy

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
            val padX = width * 0.12f; val padY = height * 0.05f
            dx = (width - 2 * padX) / (cols - 1); dy = (height - 2 * padY) / (rows - 1)
            ox = padX; oy = padY

            // 公路（细线）：横竖普通相邻 + 行营斜线
            for (r in 0 until rows) for (cc in 0 until cols) {
                val i = JunqiRules.idx(r, cc)
                // 向右
                if (cc + 1 < cols) {
                    val j = JunqiRules.idx(r, cc + 1)
                    if (!JunqiRules.isRailEdge(r, cc, r, cc + 1))
                        canvas.drawLine(px(cc), py(r), px(cc + 1), py(r), roadPaint)
                }
                // 向下
                if (r + 1 < rows) {
                    val nr = r + 1
                    val connected = !(r == 5 && (cc == 1 || cc == 3))
                    if (connected && !JunqiRules.isRailEdge(r, cc, nr, cc))
                        canvas.drawLine(px(cc), py(r), px(cc), py(nr), roadPaint)
                }
                // 行营四个斜角
                if (JunqiRules.isCamp(r, cc)) {
                    for (dr in intArrayOf(-1, 1)) for (dc in intArrayOf(-1, 1)) {
                        val nr = r + dr; val nc = cc + dc
                        if (JunqiRules.inBoard(nr, nc))
                            canvas.drawLine(px(cc), py(r), px(nc), py(nr), roadPaint)
                    }
                }
            }
            // 铁路（粗线）
            for (r in 0 until rows) for (cc in 0 until cols) {
                if (cc + 1 < cols && JunqiRules.isRailEdge(r, cc, r, cc + 1))
                    canvas.drawLine(px(cc), py(r), px(cc + 1), py(r), railPaint)
                if (r + 1 < rows && JunqiRules.isRailEdge(r, cc, r + 1, cc))
                    canvas.drawLine(px(cc), py(r), px(cc), py(r + 1), railPaint)
            }
            // 点位、行营圆圈、大本营方框
            for (r in 0 until rows) for (cc in 0 until cols) {
                val x = px(cc); val y = py(r)
                val i = JunqiRules.idx(r, cc)
                if (JunqiRules.isCamp(i)) {
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.48f, pointPaint)
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.48f, markPaint)
                } else if (JunqiRules.isHQ(i)) {
                    val hw = dx * 0.42f; val hh = dy * 0.38f
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 8f, 8f, pointPaint)
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 8f, 8f, markPaint)
                } else {
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.32f, pointPaint)
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.32f, markPaint)
                }
            }
            // 棋子
            for (i in 0 until JunqiRules.N) {
                val code = board[i]
                if (code == 0) continue
                val r = i / cols; val cc = i % cols
                val x = px(cc); val y = py(r)
                val hw = dx * 0.40f; val hh = dy * 0.36f
                if (i == lastFrom || i == lastTo) {
                    canvas.drawRoundRect(RectF(x - hw * 1.08f, y - hh * 1.12f, x + hw * 1.08f, y + hh * 1.12f), 10f, 10f, lastPaint)
                }
                val fill = if (JunqiRules.side(code) == 1) redPaint else blackPaint
                canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 10f, 10f, fill)
                if (i == selected) canvas.drawRoundRect(RectF(x - hw * 1.12f, y - hh * 1.16f, x + hw * 1.12f, y + hh * 1.16f), 12f, 12f, selPaint)
                if (i == hintFrom || i == hintTo) {
                    canvas.drawRoundRect(RectF(x - hw * 1.18f, y - hh * 1.22f, x + hw * 1.18f, y + hh * 1.22f), 12f, 12f, hintPaint)
                }
                textPaint.textSize = minOf(dx * 0.26f, dy * 0.48f)
                canvas.drawText(names[JunqiRules.abs(code)], x, y + textPaint.textSize * 0.35f, textPaint)
            }
            // 提示空目标时也画出标记
            if (hintTo >= 0 && board[hintTo] == 0) {
                val r = hintTo / cols; val cc = hintTo % cols
                val x = px(cc); val y = py(r)
                val hw = dx * 0.40f; val hh = dy * 0.36f
                canvas.drawRoundRect(RectF(x - hw * 1.18f, y - hh * 1.22f, x + hw * 1.18f, y + hh * 1.22f), 12f, 12f, hintPaint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                var best = -1; var bestD = Float.MAX_VALUE
                for (i in 0 until JunqiRules.N) {
                    val r = i / cols; val cc = i % cols
                    val dxx = tx - px(cc); val dyy = ty - py(r)
                    val d2 = dxx * dxx + dyy * dyy
                    if (d2 < bestD) { bestD = d2; best = i }
                }
                // 只在点击足够靠近某个点位时响应
                if (best >= 0 && bestD < (minOf(dx, dy) * 0.75f) * (minOf(dx, dy) * 0.75f)) onTap(best)
            }
            return true
        }
    }
}