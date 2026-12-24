package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 推箱子：500 个内置关卡（前 100 关保留，101～500 关由离线逆推生成并用 A* 筛选，4 箱→5 箱→6 箱逐步变难），A* 负责提示和帮走，支持撤销、选关、进度记录与自动存档。 */
class SokobanActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, SokobanActivity::class.java))
    }

    private var levelIdx = 0
    private lateinit var level: SokobanLevel
    private var boxes = IntArray(0)
    private var player = 0
    private var steps = 0
    private var over = false
    private var hintDir = -1
    private var busy = false
    private var gen = 0
    private lateinit var view: SokobanView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private val undoStack = ArrayList<Triple<Int, IntArray, Int>>()
    private var cleared = BooleanArray(SokobanLevels.all.size)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "推箱子 Sokoban"
        tvStatus = findViewById(R.id.tvStatus)
        val host = findViewById<FrameLayout>(R.id.boardHost)
        loadProgress()
        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        view = SokobanView(this)
        view.onSwipe = { dir -> move(dir) }
        holder.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(nicheSmallButton(this, "↑", 20f) { move(0) }, nicheButtonParams(1f, 2))
        row1.addView(nicheSmallButton(this, "撤销", 16f) { undo() }, nicheButtonParams(1f, 2))
        pad.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(nicheSmallButton(this, "←", 20f) { move(3) }, nicheButtonParams(1f, 2))
        row2.addView(nicheSmallButton(this, "↓", 20f) { move(2) }, nicheButtonParams(1f, 2))
        row2.addView(nicheSmallButton(this, "→", 20f) { move(1) }, nicheButtonParams(1f, 2))
        row2.addView(nicheSmallButton(this, "重来", 16f) { loadLevel(levelIdx) }, nicheButtonParams(1f, 2))
        pad.addView(row2)
        holder.addView(pad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        host.addView(holder)

        findViewById<TextView>(R.id.btnNewGame).apply {
            text = "下一关"
            setOnClickListener { loadLevel((levelIdx + 1) % SokobanLevels.all.size) }
        }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            text = "选关"
            setOnClickListener { chooseLevel() }
        }
        findViewById<TextView>(R.id.btnExtra).apply {
            visibility = View.VISIBLE
            text = "帮走"
            setOnClickListener { computerStep() }
        }
        bindUndoButton { undo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) loadLevel(0)
    }

    private fun loadProgress() {
        val raw = getSharedPreferences("sokoban_progress", MODE_PRIVATE).getString("cleared", "") ?: ""
        cleared = BooleanArray(SokobanLevels.all.size)
        if (raw.isNotBlank()) for (p in raw.split(",")) {
            val i = p.toIntOrNull() ?: continue
            if (i in cleared.indices) cleared[i] = true
        }
    }

    private fun markCleared(idx: Int) {
        if (idx !in cleared.indices || cleared[idx]) return
        cleared[idx] = true
        getSharedPreferences("sokoban_progress", MODE_PRIVATE).edit()
            .putString("cleared", cleared.indices.filter { cleared[it] }.joinToString(",")).apply()
    }

    private fun clearedCount(): Int = cleared.count { it }

    private fun chooseLevel() {
        if (busy || dialogs.isOpen) return
        val total = SokobanLevels.all.size
        val perChapter = 50
        val title = "推箱子 · 选关（已通关 ${clearedCount()}/$total）"
        val chapters = (0 until total step perChapter).map { start ->
            val end = minOf(start + perChapter, total)
            val got = (start until end).count { cleared.getOrElse(it) { false } }
            val current = if (levelIdx in start until end) "▶ " else ""
            start.toString() to "${current}第 ${start + 1}～$end 关 · 已通关 $got/${end - start}"
        }
        dialogs.showListPanel(title, chapters) { value ->
            val start = value.toIntOrNull() ?: return@showListPanel
            val end = minOf(start + perChapter, total)
            val items = (start until end).map { idx ->
                val lv = SokobanLevels.all[idx]
                idx.toString() to ((if (idx == levelIdx) "▶ " else "") + lv.name + (if (cleared.getOrElse(idx) { false }) " ✓" else ""))
            }
            dialogs.showListPanel(title, items) { picked ->
                picked.toIntOrNull()?.let { loadLevel(it) }
            }
        }
    }

    private fun loadLevel(idx: Int) {
        gen++
        busy = false
        levelIdx = idx.coerceIn(0, SokobanLevels.all.size - 1)
        level = SokobanLevels.all[levelIdx]
        boxes = level.boxes.copyOf()
        player = level.player
        steps = 0
        over = false
        hintDir = -1
        undoStack.clear()
        update()
    }

    private fun persist() {
        if (!::level.isInitialized) return
        val base = listOf(levelIdx, player, steps, if (over) 1 else 0, boxes.joinToString(","))
        val hist = if (undoStack.isEmpty()) "-" else undoStack.joinToString(";") { (p, b, s) -> "$p:$s:${b.joinToString(",")}" }
        GameStore.put(this, "sokoban_state", (base + hist).joinToString("|"))
    }

    private fun restoreState(): Boolean {
        val p = GameStore.get(this, "sokoban_state")?.split("|", limit = 6) ?: return false
        if (p.size < 5) return false
        val idx = p[0].toIntOrNull() ?: return false
        if (idx !in SokobanLevels.all.indices) return false
        val pl = p[1].toIntOrNull() ?: return false
        val st = p[2].toIntOrNull() ?: return false
        val bx = p[4].split(",").map { it.toIntOrNull() ?: return false }.sorted()
        val lv = SokobanLevels.all[idx]
        val n = lv.w * lv.h
        if (pl !in 0 until n || lv.walls[pl] || bx.isEmpty() || bx.any { it !in 0 until n || lv.walls[it] } ||
            bx.distinct().size != bx.size || bx.size != lv.goals.count { it } || bx.contains(pl)) return false
        levelIdx = idx; level = lv; player = pl; boxes = bx.toIntArray(); steps = st.coerceAtLeast(0)
        over = p[3] == "1" && level.isGoal(boxes)
        if (!level.isGoal(boxes)) over = false
        if (over) markCleared(idx)
        hintDir = -1; busy = false; undoStack.clear()
        if (p.size >= 6 && p[5] != "-" && p[5].isNotEmpty()) {
            for (part in p[5].split(";")) {
                val kv = part.split(":", limit = 3)
                if (kv.size != 3) { undoStack.clear(); break }
                val up = kv[0].toIntOrNull() ?: run { undoStack.clear(); break }
                val us = kv[1].toIntOrNull() ?: run { undoStack.clear(); break }
                val ub = kv[2].split(",").map { it.toIntOrNull() ?: -1 }
                if (up !in 0 until n || lv.walls[up] || us < 0 || ub.size != bx.size ||
                    ub.any { it !in 0 until n || lv.walls[it] } || ub.distinct().size != ub.size) { undoStack.clear(); break }
                if (undoStack.size >= 200) undoStack.removeAt(0)
                undoStack.add(Triple(up, ub.sorted().toIntArray(), us))
            }
        }
        update()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun applyDir(dir: Int, record: Boolean): Boolean {
        val dr = SokobanSolver.DR[dir]; val dc = SokobanSolver.DC[dir]
        val pr = player / level.w; val pc = player % level.w
        val nr = pr + dr; val nc = pc + dc
        if (nr !in 0 until level.h || nc !in 0 until level.w) return false
        val np = nr * level.w + nc
        if (level.walls[np]) return false
        val boxIdx = boxes.indexOf(np)
        if (boxIdx >= 0) {
            val br = nr + dr; val bc = nc + dc
            if (br !in 0 until level.h || bc !in 0 until level.w) return false
            val beyond = br * level.w + bc
            if (level.walls[beyond] || boxes.contains(beyond)) return false
            if (record) { undoStack.add(Triple(player, boxes.copyOf(), steps)); if (undoStack.size > 200) undoStack.removeAt(0) }
            boxes[boxIdx] = beyond; boxes.sort()
        } else if (record) { undoStack.add(Triple(player, boxes.copyOf(), steps)); if (undoStack.size > 200) undoStack.removeAt(0) }
        player = np
        if (record) steps++
        return true
    }

    private fun move(dir: Int) {
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        if (over) { Toast.makeText(this, "已过关，点「选关」或「重来」", Toast.LENGTH_SHORT).show(); return }
        hintDir = -1
        if (!applyDir(dir, true)) { update(); return }
        if (level.isGoal(boxes)) { over = true; markCleared(levelIdx) }
        update()
    }

    private fun undo() {
        if (busy) return
        if (undoStack.isEmpty()) { Toast.makeText(this, "没有可撤销的步数", Toast.LENGTH_SHORT).show(); return }
        val (p, b, s) = undoStack.removeAt(undoStack.size - 1)
        player = p; boxes = b.copyOf(); steps = s; over = false; hintDir = -1
        update()
    }

    private fun solverPath(): List<Int>? = SokobanSolver.solve(level, boxes.copyOf(), player, 160_000, 1100L)

    private fun onHint() {
        if (over) { Toast.makeText(this, "已过关，点「选关」选下一关", Toast.LENGTH_SHORT).show(); return }
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val myGen = ++gen
        val snapBoxes = boxes.copyOf(); val snapPlayer = player; val lv = level
        val snapSteps = steps
        update()
        lifecycleScope.launch {
            val path = withContext(Dispatchers.Default) { SokobanSolver.solve(lv, snapBoxes, snapPlayer, 160_000, 1100L) }
            if (myGen != gen) return@launch
            busy = false
            if (player != snapPlayer || steps != snapSteps || !boxes.contentEquals(snapBoxes)) { update(); return@launch }
            if (path == null) {
                Toast.makeText(this@SokobanActivity, "这个局面暂时没算出来，可以先撤销几步再试", Toast.LENGTH_LONG).show()
            } else if (path.isEmpty()) {
                Toast.makeText(this@SokobanActivity, "已经过关啦", Toast.LENGTH_SHORT).show()
            } else {
                hintDir = path[0]
                val text = "提示：下一步向「${SokobanSolver.DIR_NAMES[hintDir]}」走（共需 ${path.size} 步）"
                Toast.makeText(this@SokobanActivity, text, Toast.LENGTH_LONG).show()
            }
            update()
        }
    }

    private fun computerStep() {
        if (over) { Toast.makeText(this, "已过关，点「选关」选下一关", Toast.LENGTH_SHORT).show(); return }
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val myGen = ++gen
        val snapBoxes = boxes.copyOf(); val snapPlayer = player; val lv = level
        val snapSteps = steps
        update()
        lifecycleScope.launch {
            val path = withContext(Dispatchers.Default) { SokobanSolver.solve(lv, snapBoxes, snapPlayer, 160_000, 1100L) }
            if (myGen != gen) return@launch
            busy = false
            if (player != snapPlayer || steps != snapSteps || !boxes.contentEquals(snapBoxes)) { update(); return@launch }
            if (path == null || path.isEmpty()) {
                Toast.makeText(this@SokobanActivity, if (path == null) "这个局面暂时算不出来" else "已经过关啦", Toast.LENGTH_SHORT).show()
                update(); return@launch
            }
            hintDir = -1
            applyDir(path[0], true)
            if (level.isGoal(boxes)) { over = true; markCleared(levelIdx) }
            update()
        }
    }

    private fun update() {
        view.setData(level, boxes, player, hintDir)
        val remain = boxes.count { !level.goals[it] }
        tvStatus.text = when {
            busy -> "电脑正在寻路…"
            over -> "过关！共 $steps 步 · 已通关 ${clearedCount()}/${SokobanLevels.all.size} · 点「下一关」或「选关」继续"
            hintDir >= 0 -> "提示：向「${SokobanSolver.DIR_NAMES[hintDir]}」走（橙色箭头）"
            else -> "${level.name} · 步数 $steps · 还有 $remain 个箱子没归位 · 已通关 ${clearedCount()}/${SokobanLevels.all.size}"
        }
        persist()
    }

    private inner class SokobanView(c: Context) : View(c) {
        private var lv: SokobanLevel? = null
        private var bx = IntArray(0)
        private var pl = 0
        private var hint = -1
        private var ox = 0f; private var oy = 0f; private var cell = 0f
        private var downX = 0f; private var downY = 0f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        var onSwipe: ((Int) -> Unit)? = null

        fun setData(lv: SokobanLevel, boxes: IntArray, player: Int, hintDir: Int) {
            this.lv = lv; bx = boxes.copyOf(); pl = player; hint = hintDir; invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; return true }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX; val dy = event.y - downY
                    val th = 24f * resources.displayMetrics.density
                    if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) >= th) {
                        val dir = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                            if (dx > 0) 1 else 3
                        } else {
                            if (dy > 0) 2 else 0
                        }
                        performClick()
                        onSwipe?.invoke(dir)
                        return true
                    }
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            val l = lv ?: return
            val availW = width.toFloat(); val availH = height.toFloat()
            cell = minOf(availW / l.w, availH / l.h) * 0.98f
            ox = (availW - cell * l.w) / 2f; oy = (availH - cell * l.h) / 2f
            for (i in 0 until l.w * l.h) {
                val r = i / l.w; val c = i % l.w
                val left = ox + c * cell; val top = oy + r * cell
                if (l.walls[i]) {
                    p.style = Paint.Style.FILL; p.color = Color.parseColor("#37474F")
                    canvas.drawRect(left, top, left + cell, top + cell, p)
                    p.color = Color.parseColor("#546E7A"); p.style = Paint.Style.STROKE; p.strokeWidth = cell * 0.04f
                    canvas.drawRect(left + cell * 0.08f, top + cell * 0.08f, left + cell * 0.92f, top + cell * 0.92f, p)
                } else {
                    p.style = Paint.Style.FILL
                    p.color = if ((r + c) % 2 == 0) Color.parseColor("#E8D5A8") else Color.parseColor("#DEC894")
                    canvas.drawRect(left, top, left + cell, top + cell, p)
                    if (l.goals[i]) {
                        p.style = Paint.Style.STROKE; p.strokeWidth = cell * 0.06f; p.color = Color.parseColor("#E65100")
                        canvas.drawCircle(left + cell / 2f, top + cell / 2f, cell * 0.20f, p)
                        p.style = Paint.Style.FILL; p.color = Color.parseColor("#FFB74D")
                        canvas.drawCircle(left + cell / 2f, top + cell / 2f, cell * 0.11f, p)
                    }
                }
            }
            for (b in bx) {
                val r = b / l.w; val c = b % l.w
                val left = ox + c * cell; val top = oy + r * cell
                val rect = RectF(left + cell * 0.12f, top + cell * 0.12f, left + cell * 0.88f, top + cell * 0.88f)
                p.style = Paint.Style.FILL
                p.color = if (l.goals[b]) Color.parseColor("#2E7D32") else Color.parseColor("#A1662F")
                canvas.drawRoundRect(rect, cell * 0.10f, cell * 0.10f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = cell * 0.05f; p.color = Color.parseColor("#4E2F12")
                canvas.drawRoundRect(rect, cell * 0.10f, cell * 0.10f, p)
                canvas.drawLine(rect.left + cell * 0.14f, rect.top + cell * 0.14f, rect.right - cell * 0.14f, rect.bottom - cell * 0.14f, p)
                canvas.drawLine(rect.right - cell * 0.14f, rect.top + cell * 0.14f, rect.left + cell * 0.14f, rect.bottom - cell * 0.14f, p)
                if (l.goals[b]) {
                    p.style = Paint.Style.FILL; p.color = Color.parseColor("#C8E6C9")
                    canvas.drawCircle(rect.centerX(), rect.centerY(), cell * 0.12f, p)
                }
            }
            val pr = pl / l.w; val pc = pl % l.w
            val cx = ox + (pc + 0.5f) * cell; val cy = oy + (pr + 0.5f) * cell
            p.style = Paint.Style.FILL; p.color = Color.parseColor("#1565C0")
            canvas.drawCircle(cx, cy, cell * 0.32f, p)
            p.color = Color.WHITE
            canvas.drawCircle(cx - cell * 0.11f, cy - cell * 0.08f, cell * 0.055f, p)
            canvas.drawCircle(cx + cell * 0.11f, cy - cell * 0.08f, cell * 0.055f, p)
            if (hint in 0..3) {
                val ex = cx + SokobanSolver.DC[hint] * cell * 0.62f
                val ey = cy + SokobanSolver.DR[hint] * cell * 0.62f
                val path = Path()
                val ang = Math.atan2((ey - cy).toDouble(), (ex - cx).toDouble())
                val len = cell * 0.22f
                path.moveTo(ex + Math.cos(ang).toFloat() * len, ey + Math.sin(ang).toFloat() * len)
                path.lineTo(ex + Math.cos(ang + 2.5).toFloat() * len, ey + Math.sin(ang + 2.5).toFloat() * len)
                path.moveTo(ex + Math.cos(ang).toFloat() * len, ey + Math.sin(ang).toFloat() * len)
                path.lineTo(ex + Math.cos(ang - 2.5).toFloat() * len, ey + Math.sin(ang - 2.5).toFloat() * len)
                p.style = Paint.Style.STROKE; p.strokeWidth = cell * 0.10f; p.strokeCap = Paint.Cap.ROUND
                p.color = Color.parseColor("#E65100")
                canvas.drawPath(path, p)
            }
        }
    }
}