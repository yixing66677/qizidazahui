package com.example.xiangqi.games.other

import com.example.xiangqi.i18n.I18n
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.MenuAction
import com.example.xiangqi.R
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Random
import kotlin.math.max
import kotlin.math.min

/**
 * 翻棋（暗棋）与翻棋上帝版。
 * 支持人机对战 / 同机双人；普通版随机扣放暗子，上帝版点击暗子后从气泡里自选棋子。
 */
class BanqiActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_GOD = "banqi_god"
        private const val MODE_HVAI = 0
        private const val MODE_PVP = 1

        fun start(context: Context, godMode: Boolean) {
            val intent = Intent(context, BanqiActivity::class.java)
            intent.putExtra(EXTRA_GOD, godMode)
            context.startActivity(intent)
        }
    }

    private var godMode = false
    private var mode = MODE_HVAI
    private var level = 1
    private var showHints = true
    private var showCaptured = true
    /** 人机对战时玩家执色：1 红，2 黑。 */
    private var humanSide = 1
    /** 先手执色：0 翻子定色（标准），1 红先，2 黑先。 */
    private var firstColor = 0
    /** 是否翻转棋盘视角。 */
    private var flipped = false

    private lateinit var boardView: BanqiBoardView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager

    private var state: BanqiState? = null
    private var selected = -1
    private var legalTargets: Set<Int> = emptySet()
    private var hintCells: Set<Int> = emptySet()
    private val history = ArrayDeque<BanqiState>()
    private val historyLogSizes = ArrayDeque<Int>()
    private val moveLog = ArrayList<String>()

    private var busy = false
    private var generation = 0
    private var hintSeq = 0
    private var pickerPopup: PopupWindow? = null

    private class OptRow(
        val label: String,
        var options: MutableList<String>,
        var selected: Int,
        val visibleWhen: ((List<OptRow>) -> Boolean)? = null
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        godMode = intent.getBooleanExtra(EXTRA_GOD, false)
        flipped = getSharedPreferences("banqi_prefs", MODE_PRIVATE).getBoolean("flipped", false)
        setContentView(R.layout.activity_banqi)
        applyInsets()

        findViewById<TextView>(R.id.tvBanqiTitle).text = if (godMode) "翻棋 · 上帝版" else "翻棋"
        tvStatus = findViewById(R.id.tvBanqiStatus)
        boardView = BanqiBoardView(this)
        findViewById<FrameLayout>(R.id.banqiBoardHost).addView(
            boardView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        boardView.onCellTap = { cell -> onCellTap(cell) }
        boardView.flipped = flipped

        val overlay = findViewById<FrameLayout>(R.id.overlayContainer)
        dialogs = DialogManager(this, overlay)
        overlay.isClickable = true
        overlay.setOnClickListener { dialogs.back() }

        findViewById<TextView>(R.id.btnBanqiNew).setOnClickListener { showNewGameDialog() }
        findViewById<TextView>(R.id.btnBanqiSettings).setOnClickListener { showSettingsDialog() }
        findViewById<TextView>(R.id.btnBanqiUndo).setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnBanqiMenu).setOnClickListener {
            dismissPicker()
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel(
                hidden = setOf(MenuAction.SETUP)
            ) { handleMenuAction(it) }
        }
        findViewById<TextView>(R.id.btnBanqiHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBanqiBack).setOnClickListener {
            if (!dialogs.back()) finish()
        }

        val savedAuto = GameStore.get(this, autoKey())
        if (savedAuto == null || !applyLoadedState(savedAuto)) {
            startNewGame(MODE_HVAI, 0, 1)
        }
    }

    private fun autoKey(): String = if (godMode) "banqi_auto_god" else "banqi_auto_normal"

    private fun persistAuto() {
        if (!::boardView.isInitialized) return
        state?.let { GameStore.put(this, autoKey(), stateToJson(it)) }
    }

    override fun onPause() {
        super.onPause()
        persistAuto()
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.banqiRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val base = dp(2)
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    // ================= 对局流程 =================

    private fun toggleFlip() {
        flipped = !flipped
        getSharedPreferences("banqi_prefs", MODE_PRIVATE).edit().putBoolean("flipped", flipped).apply()
        boardView.flipped = flipped
        boardView.invalidate()
        toast(if (flipped) "棋盘已翻转（180°）" else "棋盘已恢复正向")
    }

    private fun startNewGame(
        newMode: Int,
        newFirstColor: Int = firstColor,
        newLevel: Int = level,
        newHumanSide: Int = humanSide
    ) {
        generation++
        hintSeq++
        dismissPicker()
        busy = false
        selected = -1
        legalTargets = emptySet()
        hintCells = emptySet()
        history.clear()
        historyLogSizes.clear()
        moveLog.clear()
        mode = newMode
        level = newLevel.coerceIn(0, 2)
        humanSide = if (newHumanSide == 2) 2 else 1
        firstColor = newFirstColor.coerceIn(0, 2)

        val firstSeat: Int
        val presetFirstSide: Int // 传给规则：0 翻子定色，1 红先，2 黑先
        if (mode == MODE_HVAI) {
            // 座位 0 = 玩家，座位 1 = 电脑
            firstSeat = if (firstColor == 0) 0 else if (humanSide == firstColor) 0 else 1
            presetFirstSide = firstColor
        } else {
            // 双人：玩家一执红、玩家二执黑；翻子定色时玩家一先翻
            firstSeat = when (firstColor) {
                1 -> 0
                2 -> 1
                else -> 0
            }
            presetFirstSide = firstColor
        }
        state = if (godMode) BanqiRules.newGod(firstSeat, presetFirstSide)
        else BanqiRules.newNormal(firstSeat, Random(), presetFirstSide)
        refresh()
        val s = state
        if (mode == MODE_HVAI && s != null && s.turn == 1 && s.winner == -1) {
            scheduleAiTurn()
        }
    }

    private fun pushSnapshot(before: BanqiState, logSizeBefore: Int) {
        history.addLast(before)
        historyLogSizes.addLast(logSizeBefore)
        if (history.size > 180) {
            history.removeFirst()
            historyLogSizes.removeFirst()
        }
    }

    private fun afterMove() {
        val s = state
        refresh()
        if (s == null) return
        if (s.winner != -1) {
            val msg = when {
                s.winner == 2 -> "和棋：连续 120 步无翻子/吃子"
                mode == MODE_HVAI -> if (s.winner == 0) "你赢了！" else "电脑获胜"
                else -> "玩家${if (s.winner == 0) "一" else "二"}获胜！"
            }
            toast(msg)
            return
        }
        if (mode == MODE_HVAI && s.turn == 1) {
            scheduleAiTurn()
        }
    }

    private fun applyHumanMove(move: BanqiMove) {
        val s = state ?: return
        if (s.winner != -1) return
        val before = s.copy()
        val logBefore = moveLog.size
        val desc = BanqiRules.describeMove(s, move)
        hintSeq++
        if (!BanqiRules.applyMove(s, move, validate = true)) {
            toast(if (move.isFlip && s.isGod) "这枚棋子已经用掉了，请重新选择" else "无效操作")
            refresh()
            return
        }
        pushSnapshot(before, logBefore)
        moveLog.add("${actorName(before.turn)}：$desc")
        selected = -1
        legalTargets = emptySet()
        hintCells = emptySet()
        afterMove()
    }

    private fun scheduleAiTurn() {
        val s = state ?: return
        if (mode != MODE_HVAI || s.turn != 1 || s.winner != -1) return
        busy = true
        refresh()
        val gen = generation
        val snapshot = s.copy()
        val lv = level
        lifecycleScope.launch {
            delay(260)
            val mv = withContext(Dispatchers.Default) {
                BanqiAi.chooseMove(snapshot, 1, lv)
            }
            if (gen != generation) return@launch
            busy = false
            val cur = state ?: return@launch
            if (cur.winner != -1 || cur.turn != 1) {
                refresh()
                return@launch
            }
            if (mv == null) {
                refresh()
                return@launch
            }
            val before = cur.copy()
            val logBefore = moveLog.size
            val desc = BanqiRules.describeMove(cur, mv)
            val ok = BanqiRules.applyMove(cur, mv, validate = true)
            if (ok) {
                pushSnapshot(before, logBefore)
                moveLog.add("${actorName(before.turn)}：$desc")
            }
            selected = -1
            legalTargets = emptySet()
            hintCells = emptySet()
            afterMove()
        }
    }

    private fun onCellTap(cell: Int) {
        val s = state ?: return
        if (s.winner != -1) {
            toast("本局已结束，点「新局」再来一盘")
            return
        }
        if (busy || (mode == MODE_HVAI && s.turn != 0)) {
            toast("电脑正在思考，请稍候")
            return
        }
        dismissPicker()
        hintSeq++
        val mySide = s.sideOf[s.turn]

        if (s.hidden[cell]) {
            selected = -1
            legalTargets = emptySet()
            hintCells = emptySet()
            if (s.isGod) {
                selected = -1
                refresh()
                showGodPicker(cell)
            } else {
                applyHumanMove(BanqiMove(from = cell, isFlip = true))
            }
            return
        }

        val code = s.piece[cell]
        if (code > 0 && mySide != 0 && BanqiRules.side(code) == mySide) {
            if (selected == cell) {
                selected = -1
                legalTargets = emptySet()
                hintCells = emptySet()
            } else {
                selected = cell
                hintCells = emptySet()
                legalTargets = BanqiRules.legalMoves(s, s.turn)
                    .filter { !it.isFlip && it.from == cell }
                    .map { it.to }
                    .toSet()
            }
            refresh()
            return
        }

        if (selected != -1) {
            if (cell in legalTargets) {
                val from = selected
                selected = -1
                legalTargets = emptySet()
                hintCells = emptySet()
                applyHumanMove(BanqiMove(from = from, to = cell))
            } else {
                selected = -1
                legalTargets = emptySet()
                hintCells = emptySet()
                refresh()
            }
        }
    }

    private fun onUndo() {
        generation++
        hintSeq++
        dismissPicker()
        busy = false
        if (history.isEmpty()) {
            toast("没有可悔的棋了")
            refresh()
            return
        }
        var restored = history.removeLast()
        var logSize = if (historyLogSizes.isNotEmpty()) historyLogSizes.removeLast() else moveLog.size
        if (mode == MODE_HVAI && restored.winner == -1 && restored.turn == 1 && history.isNotEmpty()) {
            restored = history.removeLast()
            logSize = if (historyLogSizes.isNotEmpty()) historyLogSizes.removeLast() else logSize
        }
        while (moveLog.size > logSize) moveLog.removeAt(moveLog.size - 1)
        state = restored
        selected = -1
        legalTargets = emptySet()
        hintCells = emptySet()
        refresh()
        val s = state
        if (mode == MODE_HVAI && s != null && s.turn == 1 && s.winner == -1) {
            scheduleAiTurn()
        }
    }

    // ================= 上帝版气泡 =================

    private fun showGodPicker(cell: Int) {
        val s = state ?: return
        if (s.winner != -1 || !s.hidden[cell] || s.pool.isEmpty()) return
        dismissPicker()

        val picker = BanqiPiecePickerView(this)
        picker.setItems(s.pool.toList())

        val dm = resources.displayMetrics
        val popupW = min((dm.widthPixels * 0.94f).toInt(), dp(370)).coerceAtLeast(dp(220))
        picker.measure(
            View.MeasureSpec.makeMeasureSpec(popupW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val popupH = picker.measuredHeight

        val cellRect = boardView.cellRectOnScreen(cell)
        val cellCenterX = cellRect.centerX()
        val gap = dp(5)
        val visible = Rect()
        window.decorView.getWindowVisibleDisplayFrame(visible)
        val visLeft = if (visible.left > 0) visible.left else 0
        val visTop = if (visible.top > 0) visible.top else 0
        val visRight = if (visible.right > 0) visible.right else dm.widthPixels
        val visBottom = if (visible.bottom > 0) visible.bottom else dm.heightPixels

        var arrowOnTop = false
        var y: Int
        if (cellRect.top - gap - popupH >= visTop) {
            y = (cellRect.top - gap - popupH).toInt()
            arrowOnTop = false
        } else {
            y = (cellRect.bottom + gap).toInt()
            arrowOnTop = true
            if (y + popupH > visBottom) {
                y = max(visTop + dp(4), visBottom - popupH - dp(4))
            }
        }
        val minX = visLeft + dp(6)
        val maxX = max(minX, visRight - popupW - dp(6))
        val x = (cellCenterX - popupW / 2f).toInt().coerceIn(minX, maxX)
        picker.arrowOnTop = arrowOnTop
        picker.arrowX = (cellCenterX - x).coerceIn(dp(22).toFloat(), (popupW - dp(22)).toFloat())

        picker.onPick = { code ->
            dismissPicker()
            applyHumanMove(BanqiMove(from = cell, isFlip = true, revealCode = code))
        }

        val popup = PopupWindow(picker, popupW, popupH, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = dp(8).toFloat()
        popup.setOnDismissListener {
            if (pickerPopup === popup) pickerPopup = null
        }
        pickerPopup = popup
        popup.showAtLocation(boardView, Gravity.NO_GRAVITY, x, y)
    }

    private fun dismissPicker() {
        val p = pickerPopup
        pickerPopup = null
        if (p != null) {
            try {
                p.dismiss()
            } catch (_: Exception) {
            }
        }
    }

    // ================= 提示 =================

    private fun onHint() {
        val s = state ?: return
        if (s.winner != -1) {
            toast("本局已结束，点「新局」再来一盘")
            return
        }
        if (busy || (mode == MODE_HVAI && s.turn != 0)) {
            toast("电脑正在思考，请稍候")
            return
        }
        dismissPicker()
        val token = ++hintSeq
        val gen = generation
        val seat = s.turn
        val snapshot = s.copy()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) {
                BanqiAi.chooseMove(snapshot, seat, 1)
            }
            if (token != hintSeq || gen != generation) return@launch
            val cur = state ?: return@launch
            if (cur.winner != -1) return@launch
            if (mv == null) {
                toast("当前没有合法着法")
                return@launch
            }
            if (mv.isFlip) {
                selected = -1
                legalTargets = emptySet()
                hintCells = setOf(mv.from)
                val extra = if (cur.isGod && mv.revealCode != 0) "「${BanqiRules.pieceName(mv.revealCode)}」" else ""
                toast("提示：翻开${BanqiRules.cellName(mv.from)}$extra")
            } else {
                selected = mv.from
                legalTargets = BanqiRules.legalMoves(cur, seat)
                    .filter { !it.isFlip && it.from == mv.from }
                    .map { it.to }
                    .toSet()
                hintCells = setOf(mv.from, mv.to)
                toast("提示：${BanqiRules.describeMove(cur, mv)}")
            }
            refresh()
        }
    }

    // ================= 显示刷新 =================

    private fun actorName(seat: Int): String {
        return if (mode == MODE_HVAI) {
            if (seat == 0) "你" else "电脑"
        } else {
            if (seat == 0) "玩家一" else "玩家二"
        }
    }

    private fun buildStatus(s: BanqiState?): String {
        if (s == null) return ""
        if (s.winner == 2) return "和棋：连续 120 步无翻子/吃子"
        if (s.winner >= 0) {
            return when {
                mode == MODE_HVAI && s.winner == 0 -> "你赢了！点「新局」再来一盘"
                mode == MODE_HVAI -> "电脑获胜，点「新局」再来一盘"
                else -> "玩家${if (s.winner == 0) "一" else "二"}获胜！点「新局」再来一盘"
            }
        }
        val godTag = if (godMode) " · 上帝版" else ""
        val actor = actorName(s.turn)
        if (s.sideOf[s.turn] == 0) {
            return if (mode == MODE_HVAI && s.turn == 1) {
                "电脑先手：正在翻开第一枚暗棋…$godTag"
            } else {
                "${actor}先手：翻一枚暗棋定颜色$godTag"
            }
        }
        val sideName = BanqiRules.sideName(s.sideOf[s.turn])
        val thinking = if (mode == MODE_HVAI && s.turn == 1) " · 思考中…" else ""
        return "${actor}（${sideName}）行动$thinking$godTag"
    }

    private fun refresh() {
        val s = state
        boardView.state = s
        boardView.selectedCell = selected
        boardView.legalTargets = legalTargets
        boardView.hintCells = hintCells
        boardView.showHints = showHints
        boardView.showCaptured = showCaptured
        boardView.flipped = flipped
        boardView.invalidate()
        tvStatus.text = buildStatus(s)
        persistAuto()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ================= 弹窗 =================

    private fun showNewGameDialog() {
        dismissPicker()
        val modeRow = OptRow("模式", mutableListOf("人机对战", "双人对战"), mode)
        val sideRow = OptRow(
            "我方执子",
            mutableListOf("我执红", "我执黑"),
            if (humanSide == 2) 1 else 0,
            visibleWhen = { rows -> rows[0].selected == 0 }
        )
        val firstRow = OptRow(
            "先手",
            mutableListOf("红先", "黑先", "翻子定色"),
            when (firstColor) {
                1 -> 0
                2 -> 1
                else -> 2
            }
        )
        val levelRow = OptRow(
            "电脑水平",
            mutableListOf("初级", "中级", "高级"),
            level,
            visibleWhen = { rows -> rows[0].selected == 0 }
        )
        showOptionsDialog(
            title = if (godMode) "新局 · 上帝版" else "新局",
            rows = listOf(modeRow, sideRow, firstRow, levelRow),
            onConfirm = { rows ->
                val newMode = if (rows[0].selected == 0) MODE_HVAI else MODE_PVP
                val newHumanSide = if (rows[1].selected == 0) 1 else 2
                val newFirstColor = when (rows[2].selected) {
                    0 -> 1
                    1 -> 2
                    else -> 0
                }
                val lv = rows[3].selected.coerceIn(0, 2)
                startNewGame(newMode, newFirstColor, lv, newHumanSide)
                val modeText = if (newMode == MODE_HVAI) "人机对战" else "双人对战"
                val colorText = when (newFirstColor) {
                    1 -> "红先"
                    2 -> "黑先"
                    else -> "翻子定色"
                }
                val sideText = if (newMode == MODE_HVAI) " · ${if (newHumanSide == 1) "你执红" else "你执黑"}" else ""
                toast("已开始$modeText · $colorText$sideText")
            }
        )
    }

    private fun showSettingsDialog() {
        dismissPicker()
        val hintRow = OptRow("走法提示", mutableListOf("显示", "隐藏"), if (showHints) 0 else 1)
        val capRow = OptRow("吃子记录", mutableListOf("显示", "隐藏"), if (showCaptured) 0 else 1)
        showOptionsDialog(
            title = "功能设置",
            rows = listOf(hintRow, capRow),
            onConfirm = { rows ->
                showHints = rows[0].selected == 0
                showCaptured = rows[1].selected == 0
                refresh()
                toast("设置已保存")
            }
        )
    }

    private fun showOptionsDialog(
        title: String,
        rows: List<OptRow>,
        onCycle: ((Int, List<OptRow>) -> Unit)? = null,
        onConfirm: (List<OptRow>) -> Unit
    ) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            background = getDrawable(R.drawable.bg_panel)
        }
        wrap.addView(panelTitle(title))
        wrap.addView(panelDivider())

        val rowViews = ArrayList<LinearLayout>()
        val valueButtons = ArrayList<TextView>()

        fun refreshValueTexts() {
            for (i in rows.indices) {
                val visible = rows[i].visibleWhen?.invoke(rows) ?: true
                rowViews[i].visibility = if (visible) View.VISIBLE else View.GONE
                val idx = rows[i].selected.coerceIn(0, rows[i].options.size - 1)
                valueButtons[i].text = rows[i].options[idx]
            }
        }

        for (i in rows.indices) {
            val row = rows[i]
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(7)
                    bottomMargin = dp(7)
                }
            }
            val labelView = TextView(this).apply {
                text = "${row.label}："
                textSize = 18f
                setTextColor(Color.parseColor("#FFF3E0"))
                typeface = Typeface.create("serif", Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val valueBtn = TextView(this).apply {
                textSize = 18f
                setTextColor(Color.WHITE)
                typeface = Typeface.create("serif", Typeface.NORMAL)
                gravity = Gravity.CENTER
                background = getDrawable(R.drawable.btn_action)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                isClickable = true
                isFocusable = true
                minWidth = dp(116)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    row.selected = (row.selected + 1) % row.options.size
                    onCycle?.invoke(i, rows)
                    refreshValueTexts()
                }
            }
            rowView.addView(labelView)
            rowView.addView(valueBtn)
            wrap.addView(rowView)
            rowViews.add(rowView)
            valueButtons.add(valueBtn)
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        var dialogRef: Dialog? = null
        fun dialogButton(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
            this.text = text
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = getDrawable(R.drawable.btn_action)
            setPadding(dp(8), dp(11), dp(8), dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(6), 0, dp(6), 0)
            }
        }
        val confirmBtn = dialogButton("确定") {
            onConfirm(rows)
            dialogRef?.dismiss()
        }
        val cancelBtn = dialogButton("取消") { dialogRef?.dismiss() }
        btnRow.addView(confirmBtn)
        btnRow.addView(cancelBtn)
        wrap.addView(btnRow)

        refreshValueTexts()

        val dialog = Dialog(this)
        dialog.setContentView(
            wrap,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        dialogRef = dialog
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        I18n.attachDialog(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            val screenW = resources.displayMetrics.widthPixels
            setLayout(min(dp(390), (screenW * 0.92f).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun panelTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 20f
        setTextColor(Color.parseColor("#FFF3DC"))
        typeface = Typeface.create("serif", Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), 0, 0, dp(8))
    }

    private fun panelDivider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#55FFFFFF"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun panelButton(text: String, textSize: Float = 18f, onClick: () -> Unit = {}): TextView = TextView(this).apply {
        this.text = text
        this.textSize = textSize
        setTextColor(Color.WHITE)
        typeface = Typeface.create("serif", Typeface.NORMAL)
        gravity = Gravity.CENTER
        background = getDrawable(R.drawable.btn_action)
        setPadding(dp(8), dp(11), dp(8), dp(11))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> toggleFlip()
            MenuAction.SAVE -> saveGame()
            MenuAction.LOAD -> showLoadPanel()
            MenuAction.SETUP -> Unit
            MenuAction.RECORD -> showRecordPanel()
            MenuAction.SYSTEM -> showSettingsDialog()
            MenuAction.ABOUT -> dialogs.showTextPanel(
                "软件信息",
                "棋子大杂烩 · ${if (godMode) "翻棋上帝版" else "翻棋"}\n" +
                    "玩法：4×8 棋盘 32 枚暗棋，支持人机对战 / 同机双人，红先 / 黑先 / 翻子定色。\n" +
                    "翻转棋盘：点底部「菜单」→「翻转棋盘」可切换 180° 视角，被吃棋子左右列同步交换。"
            )
            MenuAction.EXIT -> finishAffinity()
        }
    }

    private fun saveKey(): String = if (godMode) "banqi_god" else "banqi_normal"

    private fun saveGame() {
        val s = state ?: return
        val name = GameSaves.save(this, saveKey(), stateToJson(s))
        toast("已保存对局：$name")
    }

    private fun showLoadPanel() {
        val items = GameSaves.list(this, saveKey())
        dialogs.showListPanel("载入对局", items) { id ->
            val data = GameSaves.load(this, saveKey(), id)
            if (data != null && applyLoadedState(data)) toast("已载入对局")
            else toast("存档读取失败")
        }
    }

    private fun showRecordPanel() {
        val text = if (moveLog.isEmpty()) "本局暂无走棋记录"
        else moveLog.mapIndexed { i, m -> "${i + 1}. $m" }.joinToString("\n")
        dialogs.showTextPanel("查看棋谱", text)
    }

    private fun stateToJson(s: BanqiState): String {
        val o = JSONObject()
        o.put("isGod", s.isGod)
        o.put("firstSeat", s.firstSeat)
        o.put("turn", s.turn)
        o.put("quiet", s.quietPlies)
        o.put("winner", s.winner)
        o.put("mode", mode)
        o.put("level", level)
        o.put("humanSide", humanSide)
        o.put("firstColor", firstColor)
        o.put("piece", JSONArray().apply { s.piece.forEach { put(it) } })
        o.put("hidden", JSONArray().apply { s.hidden.forEach { put(if (it) 1 else 0) } })
        o.put("sideOf", JSONArray().apply { s.sideOf.forEach { put(it) } })
        o.put("capRed", JSONArray().apply { s.capturedRed.forEach { put(it) } })
        o.put("capBlack", JSONArray().apply { s.capturedBlack.forEach { put(it) } })
        o.put("pool", JSONArray().apply { s.pool.forEach { put(it) } })
        o.put("log", JSONArray().apply { moveLog.forEach { put(it) } })
        return o.toString()
    }

    private fun applyLoadedState(json: String): Boolean {
        return try {
            val o = JSONObject(json)
            val s = BanqiState(o.getBoolean("isGod"), o.getInt("firstSeat"))
            val pieces = o.getJSONArray("piece")
            val hidden = o.getJSONArray("hidden")
            for (i in 0 until BanqiRules.CELLS) {
                s.piece[i] = pieces.optInt(i, 0)
                s.hidden[i] = hidden.optInt(i, 0) == 1
            }
            s.turn = o.optInt("turn", 0)
            s.quietPlies = o.optInt("quiet", 0)
            s.winner = o.optInt("winner", -1)
            val sides = o.optJSONArray("sideOf")
            if (sides != null) for (i in 0..1) s.sideOf[i] = sides.optInt(i, 0)
            s.capturedRed.clear()
            o.optJSONArray("capRed")?.let { arr -> for (i in 0 until arr.length()) s.capturedRed.add(arr.getInt(i)) }
            s.capturedBlack.clear()
            o.optJSONArray("capBlack")?.let { arr -> for (i in 0 until arr.length()) s.capturedBlack.add(arr.getInt(i)) }
            s.pool.clear()
            o.optJSONArray("pool")?.let { arr -> for (i in 0 until arr.length()) s.pool.add(arr.getInt(i)) }

            generation++
            hintSeq++
            dismissPicker()
            busy = false
            selected = -1
            legalTargets = emptySet()
            hintCells = emptySet()
            history.clear()
            historyLogSizes.clear()
            moveLog.clear()
            o.optJSONArray("log")?.let { arr -> for (i in 0 until arr.length()) moveLog.add(arr.getString(i)) }
            mode = o.optInt("mode", mode)
            level = o.optInt("level", level).coerceIn(0, 2)
            humanSide = if (o.optInt("humanSide", humanSide) == 2) 2 else 1
            firstColor = o.optInt("firstColor", firstColor).coerceIn(0, 2)
            state = s
            refresh()
            if (mode == MODE_HVAI && s.turn == 1 && s.winner == -1) scheduleAiTurn()
            true
        } catch (_: Exception) {
            false
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::dialogs.isInitialized && dialogs.back()) return
        super.onBackPressed()
    }

    private fun showRulesDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            background = getDrawable(R.drawable.bg_panel)
        }
        wrap.addView(panelTitle(if (godMode) "翻棋上帝版 · 规则" else "翻棋 · 规则"))
        wrap.addView(panelDivider())
        val rules = TextView(this).apply {
            text = "• 4×8 棋盘共 32 枚棋子，开局全部扣放。\n" +
                "• 每回合翻一枚暗子，或走/吃一枚己方明子。默认「翻子定色」：第一枚翻出的颜色决定双方执色；新局也可选「红先 / 黑先」固定执色，人机模式还能选我执红或我执黑。\n" +
                "• 棋盘可随时点底部「菜单」→「翻转棋盘」切换 180° 视角，被吃棋子左右列也会跟着交换。\n" +
                "• 暗子阻挡路线且不可被吃。\n" +
                "• 炮不吃子时只走相邻一格；吃子必须隔恰好一枚炮架（炮架可为暗子或任意明子）跳吃其后第一枚已翻开的敌方明子，无视等级，不能吃暗子。\n" +
                "• 大小：帥/將 > 仕/士 > 相/象 > 車 > 馬 > 炮/砲 > 兵/卒；同级可互吃；兵/卒可吃帥/將，帥/將不能吃兵/卒。\n" +
                "• 吃光对方全部棋子，或轮到对方无合法着法即获胜；连续 120 个半回合无翻子/吃子判和。\n" +
                "• 被吃掉的棋子会竖排显示在棋盘左右两侧。\n" +
                "• 上帝版：点击暗子时，棋盘上方弹出气泡，可从剩余棋子里自选翻开的棋子；每用掉一枚就从池中移除，双方共用同一个剩余池。"
            textSize = 14f
            setTextColor(Color.parseColor("#FFF0D8"))
            typeface = Typeface.create("serif", Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(), 1.12f)
            setPadding(dp(2), dp(10), dp(2), dp(6))
        }
        val scroll = ScrollView(this).apply {
            addView(rules)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        wrap.addView(scroll)
        val close = panelButton("知道了", 19f) {}
        close.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
        wrap.addView(close)

        val dialog = Dialog(this)
        dialog.setContentView(
            wrap,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        close.setOnClickListener { dialog.dismiss() }
        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
        I18n.attachDialog(dialog)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.55f)
            val screenW = resources.displayMetrics.widthPixels
            val w = min(dp(400), (screenW * 0.93f).toInt())
            setLayout(w, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    override fun onDestroy() {
        generation++
        hintSeq++
        dismissPicker()
        super.onDestroy()
    }
}