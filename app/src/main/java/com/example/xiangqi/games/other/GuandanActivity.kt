package com.example.xiangqi.games.other

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.games.popular.CardArtView
import com.example.xiangqi.games.popular.PopularUi
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** 掼蛋（简化本地 AI 版）：你 + 队友（座位 2）对阵 电脑A（1）+ 电脑B（3）。 */
class GuandanActivity : AppCompatActivity() {
    companion object {
        fun start(c: android.content.Context) = c.startActivity(android.content.Intent(c, GuandanActivity::class.java))
    }

    private var hands: Array<MutableList<GdCard>> = Array(4) { mutableListOf() }
    private var turn = 0
    private var currentPlay: GdPattern? = null
    private var currentSeat = -1
    private var passCount = 0
    private var winnerTeam = 0
    private var over = false
    private var finished = BooleanArray(4)
    private val finishOrder = ArrayList<Int>()
    private val selectedIds = LinkedHashSet<Int>()
    private var cfg = CardConfig()
    private val boardKey = "guandan"
    private var aiGen = 0
    private var aiRunning = false
    private val undo = SnapshotUndo()
    private lateinit var dialogs: DialogManager
    private lateinit var tvOpp: TextView
    private lateinit var tvTableInfo: TextView
    private lateinit var tvStatus: TextView
    private lateinit var handRow: LinearLayout
    private lateinit var btnPlay: TextView
    private lateinit var btnPass: TextView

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
        findViewById<TextView>(R.id.tvTitle).text = "掼蛋（两副牌 · 本地 AI）"
        tvOpp = findViewById(R.id.tvOpp)
        tvTableInfo = findViewById(R.id.tvTableInfo)
        tvStatus = findViewById(R.id.tvStatus)
        handRow = findViewById(R.id.handRow)
        val actionBar = findViewById<LinearLayout>(R.id.actionBar)
        btnPlay = CardTableUi.actionButton(this, "出牌") { onPlay() }
        btnPass = CardTableUi.actionButton(this, "不要") { onPass() }
        actionBar.addView(btnPlay); actionBar.addView(btnPass)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { reset() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showSettings() }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showSettings() {
        if (dialogs.isOpen) return
        CardTablePanels.show(dialogs, "掼蛋 · 设置", cfg) {
            CardTablePanels.save(this, boardKey, cfg)
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }
    }

    private fun reset() {
        aiGen++
        aiRunning = false
        undo.clear()
        hands = GdRules.deal(Random(System.nanoTime()))
        turn = 0; currentPlay = null; currentSeat = -1; passCount = 0; winnerTeam = 0; over = false
        finished = BooleanArray(4)
        finishOrder.clear()
        selectedIds.clear()
        updateUi()
    }

    private fun encPattern(p: GdPattern): String =
        p.type.name + ":" + p.mainValue + ":" + p.bombPower + ":" + p.cards.joinToString(",") { it.id.toString() }

    private fun decPattern(s: String): GdPattern? {
        val parts = s.split(":", limit = 4)
        if (parts.size != 4) return null
        val ids = parts[3].split(",").map { it.toIntOrNull() ?: return null }
        if (ids.any { it !in 0 until 108 }) return null
        val cards = ids.map { GdCard(it) }
        return GdRules.evaluate(cards)
    }

    private fun exportSnapshot(): String {
        var mask = 0
        for (s in 0..3) if (finished[s]) mask = mask or (1 shl s)
        return listOf(
            hands.joinToString(";") { h -> h.joinToString(",") { it.id.toString() } },
            turn.toString(), currentSeat.toString(), passCount.toString(), winnerTeam.toString(),
            (if (over) 1 else 0).toString(),
            currentPlay?.let { encPattern(it) } ?: "-",
            mask.toString(),
            if (finishOrder.isEmpty()) "-" else finishOrder.joinToString(",")
        ).joinToString("|")
    }

    private fun persist() {
        if (!::tvStatus.isInitialized) return
        GameStore.put(this, "guandan_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "guandan_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 9)
        if (p.size < 7) return false
        val handParts = p[0].split(";")
        if (handParts.size != 4) return false
        val newHands = Array(4) { mutableListOf<GdCard>() }
        val seen = HashSet<Int>()
        for (s in 0 until 4) {
            val list = if (handParts[s].isEmpty()) emptyList() else handParts[s].split(",").map { it.toIntOrNull() ?: return false }
            for (id in list) {
                if (id !in 0 until 108 || !seen.add(id)) return false
                newHands[s].add(GdCard(id))
            }
        }
        val t = p[1].toIntOrNull() ?: return false
        val cs = p[2].toIntOrNull() ?: return false
        val pc = p[3].toIntOrNull() ?: return false
        val wt = p[4].toIntOrNull() ?: return false
        if (t !in 0..3 || cs !in -1..3 || pc !in 0..2 || wt !in 0..2) return false
        var cur: GdPattern? = null
        if (p[6] != "-") {
            cur = decPattern(p[6]) ?: return false
            for (c in cur.cards) {
                if (!seen.add(c.id)) return false
            }
            if (cur.cards.size != decPattern(p[6])!!.cards.size) return false
        }
        // 新格式（9 段）额外保存已出完座位和出完顺序；旧存档按无人出完兼容读取
        val newFinished = BooleanArray(4)
        val newOrder = ArrayList<Int>()
        if (p.size >= 9) {
            val mask = p[7].toIntOrNull() ?: return false
            if (mask !in 0..15) return false
            for (s in 0..3) if ((mask and (1 shl s)) != 0) newFinished[s] = true
            if (p[8] != "-" && p[8].isNotEmpty()) {
                for (x in p[8].split(",")) {
                    val s = x.toIntOrNull() ?: return false
                    if (s !in 0..3 || s in newOrder) return false
                    newOrder.add(s)
                }
            }
            // 已出完的人手牌必须为空、没出完的人手牌必须非空，且出完顺序与标记一致
            val seenFinished = HashSet<Int>()
            for (s in newOrder) { if (!newFinished[s] || !seenFinished.add(s)) return false }
            for (s in 0..3) {
                if (newFinished[s] != (s in seenFinished)) return false
                if (newFinished[s] != newHands[s].isEmpty()) return false
            }
        }
        aiGen++
        aiRunning = false
        hands = newHands
        turn = t; currentSeat = cs; passCount = pc; winnerTeam = wt; over = p[5] == "1"; currentPlay = cur
        finished = newFinished
        finishOrder.clear(); finishOrder.addAll(newOrder)
        if (over && wt == 0) return false
        selectedIds.clear()
        updateUi()
        if (!over && turn != 0) startAiIfNeeded()
        return true
    }

    private fun nextActive(seat: Int): Int {
        var s = (seat + 1) % 4
        var guard = 0
        while (finished[s] && guard < 4) { s = (s + 1) % 4; guard++ }
        return s
    }

    private fun activeCount(): Int = finished.count { !it }

    /** 本局升级结果：队友第二=双上(升3级)，队友第三=单上(升2级)，队友垫底=升1级。 */
    private fun resultLabel(): String {
        if (finishOrder.isEmpty()) return ""
        val first = finishOrder[0]
        val pos = finishOrder.indexOf(GdRules.partnerOf(first))
        return when (pos) {
            1 -> "双上 · 升3级"
            2 -> "单上 · 升2级"
            else -> "头游 + 末游 · 升1级"
        }
    }

    private fun seatLeftText(seat: Int, label: String): String =
        if (finished[seat]) "$label 已出完" else "$label ${hands[seat].size}张"

    private fun canAct(): Boolean = !over && turn == 0

    private fun renderHand() {
        handRow.removeAllViews()
        val sorted = hands[0].sortedWith(compareBy<GdCard> { it.value }.thenBy { it.suit }.thenBy { it.id })
        for (c in sorted) {
            val land = PopularUi.isLandscape(this)
            val v = CardArtView(this)
            val w = CardTableUi.dp(this, if (land) 36 else 44)
            val h = CardTableUi.dp(this, if (land) 50 else 62)
            v.layoutParams = LinearLayout.LayoutParams(w, h).apply {
                val m = CardTableUi.dp(this@GuandanActivity, 1)
                setMargins(m, 0, m, 0)
            }
            CardTableUi.bindGdCard(v, c, selectedIds.contains(c.id))
            v.setOnClickListener { toggleCard(c.id) }
            handRow.addView(v)
        }
    }

    private fun toggleCard(id: Int) {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你，请等电脑出牌", Toast.LENGTH_SHORT).show(); return }
        if (!selectedIds.remove(id)) selectedIds.add(id)
        renderHand(); updateStatusOnly()
    }

    private fun updateStatusOnly() {
        btnPlay.alpha = if (canAct()) 1f else 0.45f
        btnPass.alpha = if (canAct() && currentPlay != null) 1f else 0.45f
        val cur = currentPlay
        tvStatus.text = when {
            over && winnerTeam == 1 -> "红队获胜！${resultLabel()} · 你和队友配合先出完"
            over -> "蓝队获胜！${resultLabel()} · 电脑A 和电脑B 获胜"
            finished[0] -> "你已出完（第 ${finishOrder.indexOf(0) + 1} 名）· 等待队友和对手分出胜负…"
            turn == 0 && cur == null -> "轮到你领牌（先出牌）· 已选 ${selectedIds.size} 张"
            turn == 0 -> "轮到你跟牌：需压过「${GdRules.patternLabel(cur!!)}」或出炸弹 · 已选 ${selectedIds.size} 张"
            else -> "${GdRules.seatName(turn)} 思考中…" + (cur?.let { "（当前「${GdRules.patternLabel(it)}」）" } ?: "（领牌）")
        }
        persist()
    }

    private fun updateUi() {
        renderHand()
        tvOpp.text = seatLeftText(1, "电脑A") + " · " + seatLeftText(2, "队友") + " · " + seatLeftText(3, "电脑B")
        val cur = currentPlay
        tvTableInfo.text = when {
            over && winnerTeam == 1 -> "红队获胜！${resultLabel()}\n你 + 队友先出完"
            over -> "蓝队获胜！${resultLabel()}\n电脑A + 电脑B 先出完"
            finished[0] -> "你已出完\n等待队友/对手结果"
            cur != null -> "${GdRules.seatName(currentSeat)}\n出了：${GdRules.patternLabel(cur)}"
            else -> "等待 ${GdRules.seatName(turn)}\n领牌"
        }
        updateStatusOnly()
    }

    private fun removeCards(seat: Int, ids: Set<Int>) {
        hands[seat].removeAll { it.id in ids }
    }

    private fun doPlay(seat: Int, p: GdPattern) {
        removeCards(seat, p.cards.map { it.id }.toSet())
        currentPlay = p; currentSeat = seat; passCount = 0
        if (hands[seat].isEmpty() && !finished[seat]) {
            finished[seat] = true
            finishOrder.add(seat)
            val firstTeam = GdRules.teamOf(finishOrder[0])
            val partnerDone = finished[GdRules.partnerOf(finishOrder[0])]
            // 双上（同队两人先出完）或已有 3 人出完 -> 全队名次确定，本局结束
            if (partnerDone || finishOrder.size >= 3) {
                over = true
                winnerTeam = firstTeam
                return
            }
        }
        turn = nextActive(seat)
    }

    /** 当前这轮牌还需要几个“不要”才算无人再压；出完牌的人最后一把若没人压，由队友接风领牌。 */
    private fun passesNeeded(): Int {
        val active = activeCount()
        val curActive = currentSeat in 0..3 && !finished[currentSeat]
        return (if (curActive) active - 1 else active).coerceAtLeast(1)
    }

    private fun doPass(seat: Int) {
        passCount++
        if (passCount >= passesNeeded()) {
            val leader = when {
                currentSeat in 0..3 && !finished[currentSeat] -> currentSeat
                else -> {
                    val partner = GdRules.partnerOf(currentSeat)
                    if (partner in 0..3 && !finished[partner]) partner else nextActive(currentSeat)
                }
            }
            currentPlay = null; currentSeat = -1; passCount = 0
            turn = leader
        } else {
            turn = nextActive(seat)
        }
    }

    private fun onPlay() {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你", Toast.LENGTH_SHORT).show(); return }
        if (selectedIds.isEmpty()) { Toast.makeText(this, "先点手牌选择要出的牌", Toast.LENGTH_SHORT).show(); return }
        val chosen = hands[0].filter { it.id in selectedIds }
        val p = GdRules.evaluate(chosen)
        if (p == null) {
            Toast.makeText(this, "牌型不对：支持单张、对子、三张、三带二、5张顺子、三连对（连对）、钢板（两连三张）、4张+炸弹、同花顺、四王炸", Toast.LENGTH_LONG).show(); return
        }
        if (!GdRules.canBeat(p, currentPlay)) {
            Toast.makeText(this, "压不过当前牌（${GdRules.patternLabel(currentPlay!!)}），换更大的同型牌或炸弹", Toast.LENGTH_LONG).show(); return
        }
        undo.record(exportSnapshot())
        aiGen++
        selectedIds.clear()
        doPlay(0, p)
        updateUi()
        startAiIfNeeded()
    }

    private fun onPass() {
        if (over) return
        if (turn != 0) { Toast.makeText(this, "还没轮到你", Toast.LENGTH_SHORT).show(); return }
        if (currentPlay == null) { Toast.makeText(this, "你是领牌方，必须出牌", Toast.LENGTH_SHORT).show(); return }
        undo.record(exportSnapshot())
        selectedIds.clear()
        doPass(0)
        updateUi()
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
        if (currentPlay != null && currentSeat == GdRules.partnerOf(0)) {
            val clickCur = currentPlay!!
            val finishOnPartner = GuandanAi.candidates(hands[0])
                .filter { GdRules.canBeat(it, clickCur) && it.size == hands[0].size }
                .minByOrNull { it.bombPower * 1000 + it.mainValue }
            selectedIds.clear()
            if (finishOnPartner != null) {
                selectedIds.addAll(finishOnPartner.cards.map { it.id })
                renderHand(); updateStatusOnly()
                Toast.makeText(this, "提示：可一手走完「${GdRules.patternLabel(finishOnPartner)}」（已选中，点「出牌」）", Toast.LENGTH_LONG).show()
            } else {
                renderHand(); updateStatusOnly()
                Toast.makeText(this, "提示：当前是队友的牌，建议不要压队友（点「不要」）", Toast.LENGTH_LONG).show()
            }
            return
        }
        val sizes = IntArray(4) { hands[it].size }
        val p = GuandanAi.decide(hands[0], currentPlay, currentSeat, 0, sizes)
        selectedIds.clear()
        if (p == null) {
            renderHand(); updateStatusOnly()
            Toast.makeText(this, "提示：没有能压过的牌，建议点「不要」", Toast.LENGTH_LONG).show()
        } else {
            selectedIds.addAll(p.cards.map { it.id })
            renderHand(); updateStatusOnly()
            Toast.makeText(this, "提示：出「${GdRules.patternLabel(p)}」（已帮你在手牌中选中，点「出牌」）", Toast.LENGTH_LONG).show()
        }
    }

    private fun startAiIfNeeded() {
        if (over || turn == 0 || aiRunning) return
        aiRunning = true
        val g = aiGen
        lifecycleScope.launch {
            try {
                while (g == aiGen && !over && turn != 0) {
                    val seat = turn
                    updateUi()
                    val snapHand = hands[seat].toList()
                    val snapCurrent = currentPlay
                    val snapSeat = currentSeat
                    val sizes = IntArray(4) { hands[it].size }
                    val p = withContext(Dispatchers.Default) {
                        GuandanAi.decide(snapHand, snapCurrent, snapSeat, seat, sizes)
                    }
                    delay(420L)
                    if (g != aiGen || over || turn != seat) break
                    if (p == null) doPass(seat) else doPlay(seat, p)
                    updateUi()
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