package com.example.xiangqi.games.other

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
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
import com.example.xiangqi.games.popular.PopularUi
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** UNO（本地 AI）：你 vs 电脑A/B/C，四色标准 108 张牌；同色/同数字/同功能或万能可出。 */
class UnoActivity : AppCompatActivity() {
    companion object {
        fun start(c: android.content.Context) = c.startActivity(android.content.Intent(c, UnoActivity::class.java))
    }

    private var hands: Array<MutableList<UnoCard>> = Array(4) { mutableListOf() }
    private val deck = mutableListOf<UnoCard>()
    private val discard = mutableListOf<UnoCard>()
    private var currentColor = 0
    private var direction = 1
    private var turn = 0
    private var over = false
    private var winnerSeat = -1
    private var selectedId = -1
    /** 抽牌后可立即出时，记录刚抽到的那张牌；-1 表示没有待决定的抽牌。 */
    private var pendingDrawId = -1
    private var lastAction = ""
    private var cfg = CardConfig()
    private val boardKey = "uno"
    private var aiGen = 0
    private var aiRunning = false
    private val undo = SnapshotUndo()
    private val rng = Random(System.nanoTime())
    private lateinit var dialogs: DialogManager
    private lateinit var tvOpp: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvColorInfo: TextView
    private lateinit var tvDrawLabel: TextView
    private lateinit var handRow: LinearLayout
    private lateinit var drawView: UnoCardView
    private lateinit var discardView: UnoCardView
    private lateinit var btnPlay: TextView
    private lateinit var btnDraw: TextView

    private fun seatName(seat: Int): String = when (seat) { 0 -> "你"; 1 -> "电脑A"; 2 -> "电脑B"; else -> "电脑C" }
    private fun topCard(): UnoCard = discard.last()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_card_table)
        applyCardTableInsets()
        cfg = CardTablePanels.load(this, boardKey)
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "UNO（本地 AI）"
        tvOpp = findViewById(R.id.tvOpp)
        tvStatus = findViewById(R.id.tvStatus)
        handRow = findViewById(R.id.handRow)
        val actionBar = findViewById<LinearLayout>(R.id.actionBar)
        btnPlay = CardTableUi.actionButton(this, "出牌") { humanPlay() }
        btnDraw = CardTableUi.actionButton(this, "抽牌") { humanDraw() }
        actionBar.addView(btnPlay); actionBar.addView(btnDraw)
        findViewById<TextView>(R.id.tvTableInfo).visibility = View.GONE
        val host = findViewById<FrameLayout>(R.id.centralHost)
        val land = PopularUi.isLandscape(this)
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        val cardW = CardTableUi.dp(this, if (land) 40 else 50)
        val cardH = CardTableUi.dp(this, if (land) 58 else 74)
        val sidePad = CardTableUi.dp(this, if (land) 4 else 8)
        val labelSize = if (land) 11f else 12f
        val labelTop = CardTableUi.dp(this, if (land) 1 else 3)
        // 抽牌堆
        val colDraw = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(sidePad, 0, sidePad, 0)
        }
        drawView = UnoCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(cardW, cardH)
            setCard(null)
            setOnClickListener { humanDraw() }
        }
        tvDrawLabel = TextView(this).apply {
            text = "牌堆"; textSize = labelSize; setTextColor(Color.parseColor("#FFFFE082")); gravity = Gravity.CENTER
            setPadding(0, labelTop, 0, 0)
        }
        colDraw.addView(drawView); colDraw.addView(tvDrawLabel)
        // 弃牌堆
        val colDiscard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(sidePad, 0, sidePad, 0)
        }
        discardView = UnoCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(cardW, cardH)
        }
        val tvDiscardLabel = TextView(this).apply {
            text = "弃牌堆"; textSize = labelSize; setTextColor(Color.parseColor("#FFFFE082")); gravity = Gravity.CENTER
            setPadding(0, labelTop, 0, 0)
        }
        colDiscard.addView(discardView); colDiscard.addView(tvDiscardLabel)
        // 当前颜色与方向
        tvColorInfo = TextView(this).apply {
            textSize = if (land) 12f else 14f; gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(0f, 1.05f)
            setPadding(CardTableUi.dp(this@UnoActivity, if (land) 6 else 10), 0,
                CardTableUi.dp(this@UnoActivity, if (land) 4 else 6), 0)
        }
        center.addView(colDraw); center.addView(colDiscard); center.addView(tvColorInfo)
        host.addView(center)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { reset() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showSettings() {
        if (dialogs.isOpen) return
        CardTablePanels.show(dialogs, "UNO · 设置", cfg, showDrawPlay = true) {
            CardTablePanels.save(this, boardKey, cfg)
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }
    }

    private fun reset() {
        aiGen++
        aiRunning = false
        undo.clear()
        hands = Array(4) { mutableListOf() }
        deck.clear(); discard.clear()
        deck.addAll(UnoRules.fullDeck().shuffled(rng))
        repeat(UnoRules.HAND_START) {
            for (seat in 0 until 4) hands[seat].add(deck.removeAt(deck.size - 1))
        }
        val idx = deck.indexOfFirst { !it.isWild }
        val top = if (idx >= 0) deck.removeAt(idx) else deck.removeAt(0)
        discard.add(top)
        currentColor = if (top.color in 0..3) top.color else 0
        direction = 1; turn = 0; over = false; winnerSeat = -1; selectedId = -1; pendingDrawId = -1
        lastAction = "开局：弃牌堆顶 ${UnoRules.cardLabel(top)}（首张功能牌不生效）"
        updateAll()
    }

    private fun exportSnapshot(): String {
        fun str(list: List<UnoCard>) = list.joinToString(",") { it.id.toString() }
        val msg = lastAction.replace("|", " ").replace("\n", " ")
        return listOf(
            hands.joinToString(";") { str(it) }, str(deck), str(discard),
            currentColor.toString(), direction.toString(), turn.toString(),
            (if (over) 1 else 0).toString(), winnerSeat.toString(), msg, pendingDrawId.toString()
        ).joinToString("|")
    }

    private fun persist() {
        if (!::tvStatus.isInitialized) return
        GameStore.put(this, "uno_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "uno_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 10)
        if (p.size < 9) return false
        fun parse(s: String): List<UnoCard>? {
            if (s.isEmpty()) return emptyList()
            val ids = s.split(",").map { it.toIntOrNull() ?: return null }
            val out = ArrayList<UnoCard>(ids.size)
            for (id in ids) out.add(UnoRules.cardById(id) ?: return null)
            return out
        }
        val hp = p[0].split(";")
        if (hp.size != 4) return false
        val newHands = Array(4) { mutableListOf<UnoCard>() }
        val seen = HashSet<Int>()
        for (s in 0 until 4) {
            val list = parse(hp[s]) ?: return false
            for (c in list) { if (!seen.add(c.id)) return false; newHands[s].add(c) }
        }
        val dk = parse(p[1]) ?: return false
        val dc = parse(p[2]) ?: return false
        for (c in dk) if (!seen.add(c.id)) return false
        for (c in dc) if (!seen.add(c.id)) return false
        if (dc.isEmpty() || seen.size != 108) return false
        val col = p[3].toIntOrNull() ?: return false
        val dir = p[4].toIntOrNull() ?: return false
        val t = p[5].toIntOrNull() ?: return false
        val ws = p[7].toIntOrNull() ?: return false
        if (col !in 0..3 || (dir != 1 && dir != -1) || t !in 0..3 || ws !in -1..3) return false
        val newOver = p[6] == "1"
        if (newOver) {
            if (ws !in 0..3 || newHands[ws].isNotEmpty()) return false
            for (s in 0 until 4) if (s != ws && newHands[s].isEmpty()) return false
        } else if (ws != -1 || newHands.any { it.isEmpty() }) return false
        // 第 10 段为“抽牌后可立即出”的待决定牌（兼容旧 9 段存档）
        val pend = if (p.size >= 10 && p[9].isNotEmpty()) (p[9].toIntOrNull() ?: return false) else -1
        if (pend !in -1 until UnoRules.DECK_SIZE) return false
        if (pend >= 0) {
            if (newOver || t != 0) return false
            val pc = UnoRules.cardById(pend) ?: return false
            if (newHands[0].none { it.id == pend }) return false
            if (!UnoRules.canPlay(pc, dc.last(), col)) return false
        }
        aiGen++
        aiRunning = false
        hands = newHands
        deck.clear(); deck.addAll(dk)
        discard.clear(); discard.addAll(dc)
        currentColor = col; direction = dir; turn = t; over = newOver; winnerSeat = ws
        pendingDrawId = pend
        lastAction = p[8]; selectedId = if (pend >= 0) pend else -1
        updateAll()
        if (!over && turn != 0) startAiIfNeeded()
        return true
    }

    private fun reshuffleIfNeeded() {
        if (deck.isNotEmpty() || discard.size <= 1) return
        val top = discard.removeAt(discard.size - 1)
        val rest = discard.toMutableList()
        discard.clear(); discard.add(top)
        deck.addAll(rest.shuffled(rng))
    }

    private fun drawTo(seat: Int, count: Int) {
        repeat(count) {
            reshuffleIfNeeded()
            if (deck.isEmpty()) return
            hands[seat].add(deck.removeAt(deck.size - 1))
        }
    }

    private fun renderHand() {
        handRow.removeAllViews()
        val sorted = hands[0].sortedWith(compareBy<UnoCard> { if (it.color < 0) 4 else it.color }.thenBy { it.kind.ordinal }.thenBy { it.num }.thenBy { it.id })
        for (c in sorted) {
            val land = PopularUi.isLandscape(this)
            val v = UnoCardView(this)
            val w = CardTableUi.dp(this, if (land) 38 else 44)
            val h = CardTableUi.dp(this, if (land) 52 else 64)
            v.layoutParams = LinearLayout.LayoutParams(w, h).apply {
                val m = CardTableUi.dp(this@UnoActivity, if (land) 1 else 2)
                setMargins(m, 0, m, 0)
            }
            v.setCard(c, c.id == selectedId)
            v.setOnClickListener { onCardTap(c) }
            handRow.addView(v)
        }
    }

    private fun onCardTap(card: UnoCard) {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你，请等电脑出牌", Toast.LENGTH_SHORT).show(); return }
        if (pendingDrawId >= 0 && card.id != pendingDrawId) {
            Toast.makeText(this, "只能出刚抽到的这张牌，或点「不出」结束回合", Toast.LENGTH_SHORT).show(); return
        }
        selectedId = if (selectedId == card.id) -1 else card.id
        renderHand(); updateStatusOnly()
    }

    private fun updateStatusOnly() {
        val can = !over && turn == 0
        val pending = pendingDrawId >= 0
        val hasPlayable = hands[0].any { UnoRules.canPlay(it, topCard(), currentColor) }
        btnPlay.alpha = if (can) 1f else 0.45f
        btnDraw.text = if (pending) "不出" else "抽牌"
        btnDraw.alpha = if (can && (pending || !hasPlayable)) 1f else 0.45f
        val sel = hands[0].firstOrNull { it.id == selectedId }
        tvStatus.text = when {
            over && winnerSeat == 0 -> "你赢了！先出完所有手牌"
            over -> "${seatName(winnerSeat)} 先出完手牌，获胜"
            turn == 0 -> "上次：$lastAction\n轮到你（当前颜色：${UnoRules.colorName(currentColor)}）" + (sel?.let { " · 已选 ${UnoRules.cardLabel(it)}" } ?: "")
            else -> "上次：$lastAction\n${seatName(turn)} 思考中…"
        }
        persist()
    }

    private fun updateAll() {
        renderHand()
        drawView.setCard(null)
        tvDrawLabel.text = "牌堆 ${deck.size}"
        discardView.setCard(topCard())
        val tint = when (currentColor) {
            0 -> Color.parseColor("#FFCDD2"); 1 -> Color.parseColor("#FFF59D")
            2 -> Color.parseColor("#C8E6C9"); else -> Color.parseColor("#BBDEFB")
        }
        tvColorInfo.setTextColor(tint)
        tvColorInfo.text = if (PopularUi.isLandscape(this)) {
            "颜色：${UnoRules.COLOR_NAMES[currentColor]}\n" +
                (if (direction == 1) "方向：顺时针 ↻" else "方向：逆时针 ↺")
        } else {
            "当前颜色\n${UnoRules.COLOR_NAMES[currentColor]}\n方向：${if (direction == 1) "顺时针" else "逆时针"}"
        }
        tvOpp.text = "电脑A ${hands[1].size}张 · 电脑B ${hands[2].size}张 · 电脑C ${hands[3].size}张"
        updateStatusOnly()
    }

    private fun playCard(seat: Int, card: UnoCard, chosenColor: Int) {
        hands[seat].removeAll { it.id == card.id }
        if (seat == 0) pendingDrawId = -1
        discard.add(card)
        val col = chosenColor.coerceIn(0, 3)
        val victim = UnoRules.nextSeat(seat, direction, 1)
        var msg = "${seatName(seat)} 出了 ${UnoRules.cardLabel(card)}"
        if (card.isWild) msg += " → 指定${UnoRules.colorName(col)}"
        lastAction = msg
        if (hands[seat].isEmpty()) {
            over = true; winnerSeat = seat
            return
        }
        when (card.kind) {
            UnoKind.NUM -> { currentColor = card.color; turn = UnoRules.nextSeat(seat, direction, 1) }
            UnoKind.SKIP -> { lastAction = "$msg，${seatName(victim)}被跳过"; turn = UnoRules.nextSeat(seat, direction, 2) }
            UnoKind.REVERSE -> { direction = -direction; turn = UnoRules.nextSeat(seat, direction, 1); lastAction = "$msg，方向反转" }
            UnoKind.DRAW2 -> {
                drawTo(victim, 2); currentColor = card.color
                lastAction = "$msg，${seatName(victim)}抽2张并跳过"
                turn = UnoRules.nextSeat(seat, direction, 2)
            }
            UnoKind.WILD -> { currentColor = col; turn = UnoRules.nextSeat(seat, direction, 1) }
            UnoKind.WILD4 -> {
                drawTo(victim, 4); currentColor = col
                lastAction = "$msg，${seatName(victim)}抽4张并跳过"
                turn = UnoRules.nextSeat(seat, direction, 2)
            }
        }
    }

    private fun humanPlay() {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你", Toast.LENGTH_SHORT).show(); return }
        val card = hands[0].firstOrNull { it.id == selectedId }
        if (card == null) { Toast.makeText(this, "先点一张要出的手牌", Toast.LENGTH_SHORT).show(); return }
        if (pendingDrawId >= 0 && card.id != pendingDrawId) {
            Toast.makeText(this, "只能出刚抽到的这张牌，或点「不出」结束回合", Toast.LENGTH_SHORT).show(); return
        }
        if (!UnoRules.canPlay(card, topCard(), currentColor)) {
            Toast.makeText(this, "这张牌接不上：要同色、同数字、同功能，或万能牌（当前颜色 ${UnoRules.colorName(currentColor)}）", Toast.LENGTH_LONG).show(); return
        }
        if (card.isWild) {
            if (dialogs.isOpen) return
            dialogs.showOptionPanel("选择万能牌颜色", listOf(OptionRow("指定颜色", UnoRules.COLOR_NAMES.toList(), 0))) { rows ->
                val color = rows[0].index.coerceIn(0, 3)
                if (over || turn != 0 || hands[0].none { it.id == card.id }) return@showOptionPanel
                undo.record(exportSnapshot())
                aiGen++
                selectedId = -1
                playCard(0, card, color)
                updateAll()
                startAiIfNeeded()
            }
            return
        }
        undo.record(exportSnapshot())
        aiGen++
        selectedId = -1
        playCard(0, card, card.color)
        updateAll()
        startAiIfNeeded()
    }

    private fun humanDraw() {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你", Toast.LENGTH_SHORT).show(); return }
        if (pendingDrawId >= 0) {
            // 已抽到一张能出的牌，玩家选择不出，结束回合
            undo.record(exportSnapshot())
            aiGen++
            pendingDrawId = -1; selectedId = -1
            lastAction = "你选择不出"
            turn = UnoRules.nextSeat(0, direction, 1)
            updateAll()
            startAiIfNeeded()
            return
        }
        if (hands[0].any { UnoRules.canPlay(it, topCard(), currentColor) }) {
            Toast.makeText(this, "手里有能接上的牌，必须先出牌（可点「提示」）", Toast.LENGTH_LONG).show(); return
        }
        undo.record(exportSnapshot())
        aiGen++
        selectedId = -1
        val before = hands[0].size
        drawTo(0, 1)
        val drawn = if (hands[0].size > before) hands[0].last() else null
        if (cfg.drawPlayAfterDraw && drawn != null && UnoRules.canPlay(drawn, topCard(), currentColor)) {
            pendingDrawId = drawn.id
            selectedId = drawn.id
            lastAction = "你没有能接上的牌，抽了1张，可以立即出这张牌或点「不出」"
            updateAll()
            return
        }
        lastAction = "你没有能接上的牌，抽了1张"
        turn = UnoRules.nextSeat(0, direction, 1)
        updateAll()
        startAiIfNeeded()
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++
        aiRunning = false
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (turn != 0) { Toast.makeText(this, "电脑正在出牌，请稍候", Toast.LENGTH_SHORT).show(); return }
        val pending = pendingDrawId >= 0
        val playable = if (pending) {
            hands[0].filter { it.id == pendingDrawId && UnoRules.canPlay(it, topCard(), currentColor) }
        } else {
            hands[0].filter { UnoRules.canPlay(it, topCard(), currentColor) }
        }
        if (playable.isEmpty()) {
            selectedId = if (pending) pendingDrawId else -1; renderHand(); updateStatusOnly()
            Toast.makeText(
                this,
                if (pending) "提示：这张牌接不上，点「不出」结束回合" else "提示：没有能接上的牌，点「抽牌」",
                Toast.LENGTH_LONG
            ).show(); return
        }
        val d = UnoAi.decide(
            hands[0], topCard(), currentColor, 1, rng,
            hands[UnoRules.nextSeat(0, direction, 1)].size,
            IntArray(4) { hands[it].size }, direction, 0
        )
        val card = d.card?.takeIf { c -> playable.any { it.id == c.id } } ?: playable[0]
        selectedId = card.id
        renderHand(); updateStatusOnly()
        val extra = if (card.isWild) "，变色建议选「${UnoRules.colorName(d.color)}」" else ""
        Toast.makeText(this, "提示：出 ${UnoRules.cardLabel(card)}（已选中，点「出牌」）$extra", Toast.LENGTH_LONG).show()
    }

    private fun startAiIfNeeded() {
        if (over || turn == 0 || aiRunning) return
        aiRunning = true
        val g = aiGen
        lifecycleScope.launch {
            try {
                while (g == aiGen && !over && turn != 0) {
                    val seat = turn
                    updateStatusOnly()
                    val snapHand = hands[seat].toList()
                    val snapTop = topCard()
                    val snapColor = currentColor
                    val lvl = cfg.aiLevel
                    val victimCards = hands[UnoRules.nextSeat(seat, direction, 1)].size
                    val sizesSnap = IntArray(4) { hands[it].size }
                    val dirSnap = direction
                    val dec = withContext(Dispatchers.Default) {
                        UnoAi.decide(snapHand, snapTop, snapColor, lvl, Random(g.toLong() * 131L + seat), victimCards, sizesSnap, dirSnap, seat)
                    }
                    delay(400L)
                    if (g != aiGen || over || turn != seat) break
                    if (dec.card == null) {
                        val before = hands[seat].size
                        drawTo(seat, 1)
                        val drawn = if (hands[seat].size > before) hands[seat].last() else null
                        var playedDrawn = false
                        if (cfg.drawPlayAfterDraw && drawn != null && UnoRules.canPlay(drawn, topCard(), currentColor)) {
                            val d2 = UnoAi.decide(
                                hands[seat].toList(), topCard(), currentColor, lvl,
                                Random(g.toLong() * 173L + seat), victimCards,
                                IntArray(4) { hands[it].size }, direction, seat
                            )
                            if (d2.card != null) {
                                playCard(seat, d2.card, d2.color)
                                playedDrawn = true
                            }
                        }
                        if (!playedDrawn) {
                            lastAction = "${seatName(seat)} 没有能接上的牌，抽了1张"
                            turn = UnoRules.nextSeat(seat, direction, 1)
                        }
                    } else {
                        playCard(seat, dec.card, dec.color)
                    }
                    updateAll()
                }
            } finally {
                if (g == aiGen) {
                    aiRunning = false
                    updateStatusOnly()
                }
            }
        }
    }
}