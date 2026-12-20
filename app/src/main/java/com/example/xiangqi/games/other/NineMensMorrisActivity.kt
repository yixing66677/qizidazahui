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
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.net.URLEncoder

/** 九子棋（Nine Men's Morris）：人执黑先手，电脑白，含摆子/走子/成三吃子/三子飞行。 */
class NineMensMorrisActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, NineMensMorrisActivity::class.java)) }

    private val px = intArrayOf(0,3,6,1,3,5,2,3,4,0,1,2,4,5,6,2,3,4,1,3,5,0,3,6)
    private val py = intArrayOf(0,0,0,1,1,1,2,2,2,3,3,3,3,3,3,4,4,4,5,5,5,6,6,6)

    private var board = IntArray(24)
    private var hand = intArrayOf(9, 9)
    private var turn = 1
    private var pendingRemove = false
    private var selected = -1
    private var over = false
    private var message = ""
    private val posCount = HashMap<String, Int>()
    private var quietPlies = 0
    private var aiGen = 0
    private var pendingAiRemove = -1
    private var hintGen = 0
    private var hintFrom = -1
    private var hintTo = -1
    private var hintRemove = -1
    private var hintMsg: String? = null
    private lateinit var boardView: MorrisView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "nine_mens"
    private val firstLabels = listOf("黑方先走", "白方先走")

    private fun sideName(s: Int) = if (s == 1) "黑方" else "白方"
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
        findViewById<TextView>(R.id.tvTitle).text = "九子棋"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = MorrisView(this).also { it.flipped = cfg.flipped }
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

    private fun exportSnapshot(): String {
        val pos = posCount.entries.joinToString(";") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + it.value
        }
        return listOf(
            board.joinToString(","), "${hand[0]},${hand[1]}", turn.toString(),
            if (pendingRemove) "1" else "0", selected.toString(),
            if (over) "1" else "0", message.replace("|", "｜"), quietPlies.toString(),
            pendingAiRemove.toString(), pos
        ).joinToString("|")
    }

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "nine_mens_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "nine_mens_state")): Boolean {
        try {
            if (raw == null) return false
            val p = raw.split("|", limit = 10)
            if (p.size < 10) return false
            val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
            if (b.size != 24 || b.any { it !in 0..2 }) return false
            val h = p[1].split(",").map { it.toIntOrNull() ?: return false }
            if (h.size != 2 || h.any { it !in 0..9 }) return false
            val t = p[2].toIntOrNull() ?: return false
            if (t !in 1..2) return false
            val sel = p[4].toIntOrNull() ?: return false
            if (sel !in -1..23) return false
            val qp = p[7].toIntOrNull() ?: return false
            if (qp < 0) return false
            val par = p[8].toIntOrNull() ?: return false
            if (par !in -1..23) return false
            val decoded = HashMap<String, Int>()
            if (p[9].isNotBlank()) {
                for (part in p[9].split(";")) {
                    val kv = part.split("=", limit = 2)
                    if (kv.size != 2) return false
                    val k = URLDecoder.decode(kv[0], "UTF-8")
                    val v = kv[1].toIntOrNull() ?: return false
                    decoded[k] = v
                }
            }
            aiGen++
            hintGen++
            board = b.toIntArray()
            hand = intArrayOf(h[0], h[1])
            turn = t
            pendingRemove = p[3] == "1"
            selected = sel
            over = p[5] == "1"
            message = p[6]
            quietPlies = qp
            pendingAiRemove = par
            posCount.clear(); posCount.putAll(decoded)
            clearHint()
            update()
            if (!over && !cfg.pvp && turn == 2) aiTurn()
            return true
        } catch (_: Exception) {
            return false
        }
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "九子棋 · 新局设置" else "九子棋 · 设置", cfg, firstLabels) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else { if (!cfg.pvp && turn == 2) aiTurn() else update() }
            }
        }
    }

    private fun reset() {
        aiGen++
        hintGen++
        undo.clear()
        pendingAiRemove = -1
        board = IntArray(24); hand = intArrayOf(9, 9)
        turn = if (cfg.secondFirst) 2 else 1
        pendingRemove = false; selected = -1; over = false; message = ""
        clearHint()
        posCount.clear(); quietPlies = 0
        recordPosition()
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintRemove = -1; hintMsg = null
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val hs = turn
        val opp = 3 - hs
        if (pendingRemove) {
            val cands = removable(opp)
            if (cands.isEmpty()) { Toast.makeText(this, "没有可吃的对方棋子", Toast.LENGTH_SHORT).show(); return }
            hintGen++
            val chosen = NineMensMorrisAi.bestRemove(board.copyOf(), hand.copyOf(), hs, cands)
            hintFrom = -1; hintTo = -1; hintRemove = chosen
            hintMsg = "提示：成三后建议吃掉 ${chosen + 1} 号位的${sideName(opp)}子"
            Toast.makeText(this, hintMsg, Toast.LENGTH_LONG).show()
            update()
            return
        }
        val gen = ++hintGen
        val snapBoard = board.copyOf()
        val snapHand = hand.copyOf()
        val (depth, time) = OtherPlayPanels.hintBudget(cfg)
        Toast.makeText(this, "正在计算提示…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) {
                NineMensMorrisAi.bestMove(snapBoard, snapHand, hs, depth, time)
            }
            if (gen != hintGen || over || turn != hs || pendingRemove ||
                !board.contentEquals(snapBoard) || !hand.contentEquals(snapHand)) return@launch
            if (mv == null) {
                Toast.makeText(this@NineMensMorrisActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show()
                return@launch
            }
            hintFrom = mv.from; hintTo = mv.to; hintRemove = mv.remove
            selected = if (mv.from >= 0) mv.from else -1
            val base = if (mv.from >= 0) {
                "提示：建议把 ${mv.from + 1} 号位的${sideName(hs)}子走到 ${mv.to + 1} 号位（已选中起点，点目标位即可）"
            } else {
                "提示：建议把${sideName(hs)}子摆在 ${mv.to + 1} 号位（点该空位即可）"
            }
            hintMsg = if (mv.remove >= 0) "$base，成三后吃掉 ${mv.remove + 1} 号位" else base
            Toast.makeText(this@NineMensMorrisActivity, hintMsg, Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun positionKey(): String =
        board.joinToString(",") + "|" + hand[0] + "," + hand[1] + "|" + turn

    private fun recordPosition() {
        if (over) return
        val key = positionKey()
        val c = (posCount[key] ?: 0) + 1
        posCount[key] = c
        if (c >= 3) { over = true; message = "同一局面出现三次，和棋" }
    }

    private fun finishTurn(captured: Boolean, placed: Boolean = false) {
        // 50 回合自然限着只在走子阶段计数；摆子阶段不计，避免整局提前和棋
        quietPlies = NineMensMorrisRules.advanceQuietPlies(quietPlies, captured, placed, hand)
        switchTurn()
        if (!over && quietPlies >= 100) { over = true; message = "双方各走 50 步无吃子，和棋"; return }
        if (!over) recordPosition()
    }

    private fun count(p: Int) = NineMensMorrisRules.total(board, hand, p)
    private fun removable(p: Int): List<Int> = NineMensMorrisRules.removable(board, p)
    private fun movingPhase() = NineMensMorrisRules.movingPhase(hand)
    private fun canMoveFrom(i: Int): List<Int> = NineMensMorrisRules.canMoveFrom(board, hand, i)
    private fun hasAnyMove(p: Int): Boolean = NineMensMorrisRules.hasAnyMove(board, hand, p)

    private fun place(piece: Int, i: Int) {
        hintGen++
        clearHint()
        board[i] = piece; hand[piece - 1]--
        if (formsMill(i, piece) && removable(3 - piece).isNotEmpty()) {
            pendingRemove = true; selected = i
            if (!cfg.pvp && piece == 2) aiRemove() else { update(); return }
        } else finishTurn(false, placed = true)
        if (!over) { update(); if (!cfg.pvp && turn == 2 && !pendingRemove) aiTurn() }
    }

    private fun move(piece: Int, from: Int, to: Int) {
        hintGen++
        clearHint()
        board[from] = 0; board[to] = piece; selected = -1
        if (formsMill(to, piece) && removable(3 - piece).isNotEmpty()) {
            pendingRemove = true
            if (!cfg.pvp && piece == 2) aiRemove() else { update(); return }
        } else finishTurn(false)
        if (!over) { update(); if (!cfg.pvp && turn == 2 && !pendingRemove) aiTurn() }
    }

    private fun formsMill(i: Int, p: Int) = NineMensMorrisRules.inMill(board, i, p)

    private fun switchTurn() {
        turn = 3 - turn
        if (count(1) < 3 || count(2) < 3) {
            over = true
            message = when {
                cfg.pvp -> (if (count(2) < 3) "黑方" else "白方") + "获胜（对方少于 3 子）"
                count(2) < 3 -> "你赢了！"
                else -> "电脑获胜"
            }
            return
        }
        if (!hasAnyMove(turn)) {
            over = true
            message = when {
                cfg.pvp -> (if (turn == 1) "白方" else "黑方") + "获胜（对方无子可走）"
                turn == 1 -> "无子可走，电脑获胜"
                else -> "电脑无子可走，你赢了！"
            }
            return
        }
    }

    private fun aiRemove() {
        val cands = removable(1)
        val chosen = if (pendingAiRemove in cands) pendingAiRemove
        else NineMensMorrisAi.bestRemove(board, hand, 2, cands)
        pendingAiRemove = -1
        if (chosen >= 0) board[chosen] = 0
        pendingRemove = false; selected = -1
        finishTurn(true)
    }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        if (pendingRemove) {
            aiRemove()
            if (over || turn != 2) { update(); return }
        }
        aiGen++
        val gen = aiGen
        val snapBoard = board.copyOf()
        val snapHand = hand.copyOf()
        val (depth, time) = OtherPlayPanels.aiBudget(cfg)
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) {
                NineMensMorrisAi.bestMove(snapBoard, snapHand, 2, depth, time)
            }
            if (gen != aiGen || over || turn != 2 || pendingRemove) return@launch
            if (mv == null) { over = true; message = "电脑无子可走，你赢了！"; update(); return@launch }
            pendingAiRemove = mv.remove
            if (mv.from >= 0) move(2, mv.from, mv.to) else place(2, mv.to)
            update()
        }
    }

    private fun onTap(i: Int) {
        if (over || !isHumanTurn()) return
        val hs = turn
        val opp = 3 - hs
        if (pendingRemove) {
            if (board[i] == opp && removable(opp).contains(i)) {
                hintGen++
                clearHint()
                board[i] = 0; pendingRemove = false; selected = -1
                finishTurn(true)
                update()
                if (!over && !cfg.pvp && turn == 2) { aiTurn(); update() }
            }
            return
        }
        if (hand[hs - 1] > 0) {
            if (board[i] == 0) {
                undo.record(exportSnapshot())
                place(hs, i)
            }
            return
        }
        if (selected >= 0 && board[selected] == hs && canMoveFrom(selected).contains(i)) {
            undo.record(exportSnapshot())
            move(hs, selected, i)
            return
        }
        hintGen++
        clearHint()
        selected = if (board[i] == hs) i else -1
        update()
    }

    private fun onUndo() {
        if (selected >= 0 && !pendingRemove) {
            selected = -1; clearHint()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        if (!over) {
            message = when {
                pendingRemove -> "形成三连！点击对方一颗棋子吃掉"
                hand[0] > 0 || hand[1] > 0 && turn == 2 && !cfg.pvp -> hintMsg ?: turnLabel("摆子阶段")
                else -> hintMsg ?: turnLabel("走子阶段")
            }
        }
        tvStatus.text = message
        boardView.invalidate()
        persist()
    }

    private fun turnLabel(phase: String): String = when {
        cfg.pvp -> "$phase · ${sideName(turn)}回合"
        turn == 1 -> "$phase · 你的回合（黑）"
        else -> "电脑思考中…"
    }

    private inner class MorrisView(c: Context) : View(c) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4A2E12"); strokeWidth = 6f }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3E2723") }
        private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212121") }
        private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAFAFA") }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#757575"); style = Paint.Style.STROKE; strokeWidth = 3f }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFD54F") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private var cx0 = 0f; private var cy0 = 0f; private var step = 0f
        var flipped = false
        private fun x(i: Int) = cx0 + (px[i] - 3) * step
        private fun y(i: Int) = cy0 + (py[i] - 3) * step

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            val size = minOf(width, height).toFloat()
            step = size / 7.4f; cx0 = width / 2f; cy0 = height / 2f
            canvas.drawRect(cx0 - step * 3.7f, cy0 - step * 3.7f, cx0 + step * 3.7f, cy0 + step * 3.7f, Paint().apply { color = Color.parseColor("#E7C586") })
            for (i in 0..23) for (j in NineMensMorrisRules.ADJ[i]) if (j > i) canvas.drawLine(x(i), y(i), x(j), y(j), linePaint)
            for (i in 0..23) canvas.drawCircle(x(i), y(i), step * 0.12f, dotPaint)
            for (i in 0..23) {
                val p = board[i]
                if (p == 0) continue
                val r = step * 0.32f
                if (p == 1) canvas.drawCircle(x(i), y(i), r, blackPaint) else {
                    canvas.drawCircle(x(i), y(i), r, whitePaint); canvas.drawCircle(x(i), y(i), r, ringPaint)
                }
            }
            if (selected >= 0) canvas.drawCircle(x(selected), y(selected), step * 0.45f, selPaint)
            if (hintFrom >= 0) canvas.drawCircle(x(hintFrom), y(hintFrom), step * 0.48f, hintPaint)
            if (hintTo >= 0) canvas.drawCircle(x(hintTo), y(hintTo), step * 0.48f, hintPaint)
            if (hintFrom >= 0 && hintTo >= 0) {
                canvas.drawLine(x(hintFrom), y(hintFrom), x(hintTo), y(hintTo), hintPaint)
            }
            if (hintRemove >= 0) canvas.drawCircle(x(hintRemove), y(hintRemove), step * 0.50f, hintPaint)
            if (pendingRemove && turn == 1) for (i in removable(2)) canvas.drawCircle(x(i), y(i), step * 0.45f, selPaint)
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                var best = -1; var bestD = Float.MAX_VALUE
                for (i in 0..23) {
                    val d = (tx - x(i)) * (tx - x(i)) + (ty - y(i)) * (ty - y(i))
                    if (d < bestD) { bestD = d; best = i }
                }
                if (best >= 0 && bestD <= (step * 0.55f) * (step * 0.55f)) { onTap(best); update() }
            }
            return true
        }
    }
}