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

/** 德州扑克（单挑本地 AI）：你与电脑各 1000 筹码、盲注 10/20，固定加注 40，支持全下。 */
class TexasHoldemActivity : AppCompatActivity() {
    companion object {
        fun start(c: android.content.Context) = c.startActivity(android.content.Intent(c, TexasHoldemActivity::class.java))

        private const val SMALL_BLIND = 10
        private const val BIG_BLIND = 20
        private const val RAISE_INC = 40
    }

    private var stacks = intArrayOf(1000, 1000)
    private val hole = arrayOf(mutableListOf<PokerCard>(), mutableListOf<PokerCard>())
    private val community = ArrayList<PokerCard>()
    private val deck = mutableListOf<PokerCard>()
    private var pot = 0
    private var hBet = 0
    private var aBet = 0
    private var currentBet = 0
    private var street = 0
    private var toAct = 0
    private var humanActed = false
    private var aiActed = false
    private var raiseCount = 0
    private var handOver = false
    private var matchOver = false
    private var revealAi = false
    private var resultText = ""
    private var actionLog = ""
    private var cfg = CardConfig()
    private val boardKey = "texas_holdem"
    private var aiGen = 0
    private var hintGen = 0
    private val undo = SnapshotUndo()
    private val rng = Random(System.nanoTime())
    private lateinit var dialogs: DialogManager
    private lateinit var tvOpp: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvPot: TextView
    private lateinit var handRow: LinearLayout
    private lateinit var actionBar: LinearLayout
    private lateinit var aiRow: LinearLayout
    private lateinit var communityRow: LinearLayout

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
        findViewById<TextView>(R.id.tvTitle).text = "德州扑克（单挑 · 本地 AI）"
        tvOpp = findViewById(R.id.tvOpp)
        tvStatus = findViewById(R.id.tvStatus)
        handRow = findViewById(R.id.handRow)
        actionBar = findViewById(R.id.actionBar)
        findViewById<TextView>(R.id.tvTableInfo).visibility = View.GONE
        val host = findViewById<FrameLayout>(R.id.centralHost)
        val land = PopularUi.isLandscape(this)
        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        val aiLabel = TextView(this).apply {
            text = "电脑手牌"; textSize = if (land) 11f else 12f; setTextColor(Color.parseColor("#FFFFE082"))
            gravity = Gravity.CENTER
        }
        aiRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        }
        tvPot = TextView(this).apply {
            textSize = if (land) 13f else 15f; setTextColor(Color.parseColor("#FFFFF3E0")); gravity = Gravity.CENTER
            setPadding(0, CardTableUi.dp(this@TexasHoldemActivity, if (land) 1 else 4), 0,
                CardTableUi.dp(this@TexasHoldemActivity, if (land) 1 else 4))
        }
        val commLabel = TextView(this).apply {
            text = "公共牌"; textSize = if (land) 11f else 12f; setTextColor(Color.parseColor("#FFFFE082"))
            gravity = Gravity.CENTER
        }
        communityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        }
        center.addView(aiLabel); center.addView(aiRow); center.addView(tvPot)
        center.addView(commLabel); center.addView(communityRow)
        host.addView(center)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { resetMatch() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showSettings() }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) resetMatch()
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showSettings() {
        if (dialogs.isOpen) return
        CardTablePanels.show(dialogs, "德州扑克 · 设置", cfg) {
            CardTablePanels.save(this, boardKey, cfg)
            Toast.makeText(this, "设置已保存", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resetMatch() {
        aiGen++; hintGen++
        stacks = intArrayOf(1000, 1000)
        matchOver = false
        startNewHand()
    }

    private fun drawCard(): PokerCard = deck.removeAt(0)

    private fun startNewHand() {
        aiGen++; hintGen++
        undo.clear()
        if (stacks[0] <= 0 || stacks[1] <= 0) stacks = intArrayOf(1000, 1000)
        matchOver = false
        hole[0].clear(); hole[1].clear(); community.clear()
        deck.clear(); deck.addAll(PokerCard.fullDeck().shuffled(rng))
        repeat(2) { hole[0].add(drawCard()); hole[1].add(drawCard()) }
        pot = 0; hBet = 0; aBet = 0; currentBet = 0; street = 0; raiseCount = 0
        humanActed = false; aiActed = false; handOver = false; revealAi = false; resultText = ""
        actionLog = ""
        val hb = minOf(SMALL_BLIND, stacks[0]); stacks[0] -= hb; pot += hb; hBet = hb
        val ab = minOf(BIG_BLIND, stacks[1]); stacks[1] -= ab; pot += ab; aBet = ab
        currentBet = maxOf(hBet, aBet)
        toAct = 0
        if (stacks[0] == 0 || stacks[1] == 0) {
            dealBoardToFive(); finishShowdown()
        }
        updateAll()
        if (!handOver && toAct == 1) scheduleAi()
    }

    private fun dealBoardToFive() {
        while (community.size < 5 && deck.isNotEmpty()) community.add(drawCard())
    }

    private fun maxTarget(): Int = minOf(hBet + stacks[0], aBet + stacks[1])

    private fun canRaiseFor(player: Int): Boolean {
        if (raiseCount >= 6) return false
        val myBet = if (player == 0) hBet else aBet
        val myStack = stacks[player]
        return maxTarget() > currentBet && myStack > (currentBet - myBet).coerceAtLeast(0)
    }

    private fun pay(player: Int, want: Int): Int {
        val actual = minOf(want, stacks[player]).coerceAtLeast(0)
        stacks[player] -= actual; pot += actual
        if (player == 0) hBet += actual else aBet += actual
        return actual
    }

    private fun closeStreet() {
        if (stacks[0] == 0 || stacks[1] == 0) { dealBoardToFive(); finishShowdown(); return }
        if (street >= 3) { finishShowdown(); return }
        street++
        hBet = 0; aBet = 0; currentBet = 0; humanActed = false; aiActed = false; raiseCount = 0
        when (street) {
            1 -> repeat(3) { if (deck.isNotEmpty()) community.add(drawCard()) }
            2, 3 -> if (deck.isNotEmpty()) community.add(drawCard())
        }
        toAct = 1 // 翻牌后由大盲（电脑）先行动
    }

    private fun refundUncalledExcess() {
        val fix = TexasRules.refundUncalled(pot, hBet, aBet, currentBet, stacks[0], stacks[1])
        pot = fix.pot; hBet = fix.hBet; aBet = fix.aBet; currentBet = fix.currentBet
        stacks[0] = fix.hStack; stacks[1] = fix.aStack
    }

    private fun afterAction(actor: Int) {
        refundUncalledExcess()
        if (hBet == aBet && humanActed && aiActed) {
            closeStreet()
        } else {
            toAct = 1 - actor
        }
    }

    private fun finishShowdown() {
        refundUncalledExcess()
        val my7 = hole[0] + community
        val ai7 = hole[1] + community
        val a = TexasHoldemEval.evaluate7(my7); val b = TexasHoldemEval.evaluate7(ai7)
        val myCat = TexasHoldemEval.categoryName(a); val aiCat = TexasHoldemEval.categoryName(b)
        val won = pot
        when {
            a > b -> { stacks[0] += won; resultText = "摊牌：你（$myCat）胜过 电脑（$aiCat），赢得底池 $won" }
            b > a -> { stacks[1] += won; resultText = "摊牌：电脑（$aiCat）胜过 你（$myCat），赢得底池 $won" }
            else -> { val half = won / 2; stacks[0] += half; stacks[1] += won - half; resultText = "摊牌：双方都是 $myCat，平分底池 $won" }
        }
        pot = 0; handOver = true; revealAi = true
        checkMatchOver()
    }

    private fun checkMatchOver() {
        if (stacks[0] <= 0 || stacks[1] <= 0) {
            matchOver = true
            resultText += when {
                stacks[0] > stacks[1] -> " · 电脑输光了筹码，你赢下比赛！"
                stacks[1] > stacks[0] -> " · 你输光了筹码，电脑赢下比赛"
                else -> " · 双方筹码相同，平局"
            }
        }
    }

    private fun humanFold() {
        if (handOver || toAct != 0) return
        undo.record(exportSnapshot())
        aiGen++
        handOver = true; revealAi = false
        actionLog = "你选择弃牌"
        val won = pot; pot = 0; stacks[1] += won
        resultText = "你选择弃牌，电脑收下底池 $won"
        checkMatchOver()
        updateAll()
    }

    private fun humanCall() {
        if (handOver || toAct != 0) return
        undo.record(exportSnapshot())
        aiGen++
        val toCall = (currentBet - hBet).coerceAtLeast(0)
        val paid = pay(0, toCall)
        actionLog = if (paid <= 0) "你过牌" else "你跟注 $paid"
        humanActed = true
        afterAction(0)
        updateAll()
        if (!handOver && toAct == 1) scheduleAi()
    }

    private fun humanRaise() {
        if (handOver || toAct != 0) return
        if (!canRaiseFor(0)) { Toast.makeText(this, "当前不能加注（筹码不足或已达加注上限）", Toast.LENGTH_SHORT).show(); return }
        val target = minOf(currentBet + RAISE_INC, maxTarget())
        if (target <= currentBet) { humanCall(); return }
        undo.record(exportSnapshot())
        aiGen++
        val oldBet = hBet
        pay(0, target - hBet)
        if (hBet > currentBet) currentBet = hBet
        actionLog = "你加注到 $hBet（投入 ${hBet - oldBet}）"
        humanActed = true; aiActed = false
        raiseCount++
        afterAction(0)
        updateAll()
        if (!handOver && toAct == 1) scheduleAi()
    }

    private fun humanAllIn() {
        if (handOver || toAct != 0) return
        if (stacks[0] <= 0) { Toast.makeText(this, "你已没有筹码", Toast.LENGTH_SHORT).show(); return }
        if (raiseCount >= 6 && maxTarget() <= currentBet) { humanCall(); return }
        undo.record(exportSnapshot())
        aiGen++
        val target = maxTarget()
        val oldBet = hBet
        if (target > hBet) {
            pay(0, target - hBet)
            if (hBet > currentBet) currentBet = hBet
            actionLog = "你全下（本次投入 ${hBet - oldBet}，本街下注 $hBet）"
            humanActed = true; aiActed = false
            raiseCount++
        } else {
            val paid = pay(0, (currentBet - hBet).coerceAtLeast(0))
            actionLog = "你跟注 $paid（全下）"
            humanActed = true
        }
        afterAction(0)
        updateAll()
        if (!handOver && toAct == 1) scheduleAi()
    }

    private fun applyAiAction(action: TexasHoldemAi.Action) {
        val toCall = (currentBet - aBet).coerceAtLeast(0)
        when (action) {
            TexasHoldemAi.Action.FOLD -> {
                handOver = true; revealAi = false
                actionLog = "电脑选择弃牌"
                val won = pot; pot = 0; stacks[0] += won
                resultText = "电脑弃牌，你收下底池 $won"
                checkMatchOver()
            }
            TexasHoldemAi.Action.CALL -> {
                val paid = pay(1, toCall)
                actionLog = if (paid <= 0) "电脑过牌" else "电脑跟注 $paid"
                aiActed = true
                afterAction(1)
            }
            TexasHoldemAi.Action.RAISE -> {
                val target = minOf(currentBet + RAISE_INC, maxTarget())
                if (target <= currentBet) {
                    val paid = pay(1, toCall)
                    actionLog = if (paid <= 0) "电脑过牌" else "电脑跟注 $paid"
                    aiActed = true; afterAction(1)
                } else {
                    val paid = pay(1, target - aBet)
                    if (aBet > currentBet) currentBet = aBet
                    actionLog = if (stacks[1] == 0) "电脑全下到 $aBet（投入 $paid）" else "电脑加注到 $aBet（投入 $paid）"
                    aiActed = true; humanActed = false
                    raiseCount++
                    afterAction(1)
                }
            }
        }
    }

    private fun scheduleAi() {
        if (handOver || toAct != 1) return
        val g = ++aiGen
        updateUiOnly()
        lifecycleScope.launch {
            val holeSnap = hole[1].toList()
            val commSnap = community.toList()
            val toCall = (currentBet - aBet).coerceAtLeast(0)
            val potSnap = pot
            val canR = canRaiseFor(1)
            val stackSnap = stacks[1]
            val rc = raiseCount
            val lvl = cfg.aiLevel
            val action = withContext(Dispatchers.Default) {
                TexasHoldemAi.decide(holeSnap, commSnap, toCall, potSnap, canR, stackSnap, rc, lvl, Random(g.toLong() * 7919L))
            }
            delay(420L)
            if (g != aiGen || handOver || toAct != 1) return@launch
            applyAiAction(action)
            updateAll()
            if (!handOver && toAct == 1) scheduleAi()
        }
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun onHint() {
        if (handOver) { Toast.makeText(this, "本手已结束，点下方按钮继续", Toast.LENGTH_SHORT).show(); return }
        if (toAct != 0) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val g = ++hintGen
        val holeSnap = hole[0].toList(); val commSnap = community.toList()
        val toCall = (currentBet - hBet).coerceAtLeast(0)
        val potSnap = pot; val canR = canRaiseFor(0); val lvl = cfg.hintLevel
        lifecycleScope.launch {
            val iters = when (lvl) { 0 -> 100; 2 -> 500; else -> 240 }
            val eq = withContext(Dispatchers.Default) { TexasHoldemAi.winRate(holeSnap, commSnap, iters, Random(g.toLong() * 3571L)) }
            if (g != hintGen || handOver || toAct != 0) return@launch
            val pct = (eq * 100).toInt()
            val advice = if (toCall <= 0) {
                if (eq > 0.62 && canR) "建议加注" else "建议过牌"
            } else {
                val potOdds = toCall.toDouble() / (potSnap + toCall).coerceAtLeast(1)
                if (eq + 0.02 < potOdds) "建议弃牌"
                else if (eq > 0.68 && canR) "建议加注"
                else "建议跟注"
            }
            Toast.makeText(this@TexasHoldemActivity, "提示：估算胜率约 $pct%，$advice", Toast.LENGTH_LONG).show()
        }
    }

    private fun streetName(): String = when (street) {
        0 -> "翻牌前"; 1 -> "翻牌圈"; 2 -> "转牌圈"; else -> "河牌圈"
    }

    private fun bindCardView(v: CardArtView, c: PokerCard, faceDown: Boolean, wDp: Int, hDp: Int) {
        val displayRank = if (c.rank == 14) 1 else c.rank
        CardTableUi.bindPokerCard(v, displayRank, c.suit, false)
        if (faceDown) v.setFaceDown(true)
        v.layoutParams = LinearLayout.LayoutParams(CardTableUi.dp(this, wDp), CardTableUi.dp(this, hDp)).apply {
            val m = CardTableUi.dp(this@TexasHoldemActivity, 2)
            setMargins(m, 0, m, 0)
        }
    }

    private fun renderCards() {
        handRow.removeAllViews()
        val land = PopularUi.isLandscape(this)
        val myW = if (land) 42 else 50; val myH = if (land) 58 else 70
        val smallW = if (land) 36 else 46; val smallH = if (land) 50 else 64
        val label = TextView(this).apply {
            text = "你的手牌  "; textSize = if (land) 12f else 13f; setTextColor(Color.parseColor("#FFFFE082")); gravity = Gravity.CENTER_VERTICAL
        }
        handRow.addView(label)
        for (c in hole[0]) {
            val v = CardArtView(this)
            bindCardView(v, c, false, myW, myH)
            handRow.addView(v)
        }
        aiRow.removeAllViews()
        for (c in hole[1]) {
            val v = CardArtView(this)
            bindCardView(v, c, !revealAi, smallW, smallH)
            aiRow.addView(v)
        }
        communityRow.removeAllViews()
        for (i in 0 until 5) {
            if (i < community.size) {
                val v = CardArtView(this)
                bindCardView(v, community[i], false, smallW, smallH)
                communityRow.addView(v)
            } else {
                val slot = View(this)
                slot.layoutParams = LinearLayout.LayoutParams(CardTableUi.dp(this, smallW), CardTableUi.dp(this, smallH)).apply {
                    val m = CardTableUi.dp(this@TexasHoldemActivity, 2)
                    setMargins(m, 0, m, 0)
                }
                communityRow.addView(slot)
            }
        }
    }

    private fun updateUiOnly() {
        tvOpp.text = "你：筹码 ${stacks[0]} ｜ 电脑：筹码 ${stacks[1]} ｜ 盲注 $SMALL_BLIND/$BIG_BLIND"
        tvPot.text = "底池 $pot · ${streetName()} · 本街下注 你 $hBet / 电脑 $aBet"
        val toCall = (currentBet - hBet).coerceAtLeast(0)
        val last = if (actionLog.isNotEmpty()) "上次：$actionLog\n" else ""
        tvStatus.text = when {
            handOver -> resultText
            toAct == 1 -> "${last}电脑思考中… · 底池 $pot"
            toCall <= 0 -> "${last}轮到你：可过牌或加注（加注 +$RAISE_INC）· 底池 $pot"
            else -> "${last}轮到你：需跟注 $toCall 筹码，可加注或全下 · 底池 $pot"
        }
    }

    private fun renderActions() {
        actionBar.removeAllViews()
        if (handOver) {
            val text = if (matchOver) "重新开始比赛" else "下一手（保留筹码）"
            actionBar.addView(CardTableUi.actionButton(this, text) {
                if (matchOver) resetMatch() else startNewHand()
            })
            return
        }
        if (toAct != 0) {
            val waiting = TextView(this).apply {
                this.text = "电脑行动中…"
                textSize = 14f; setTextColor(Color.parseColor("#FFEFE3C2")); gravity = Gravity.CENTER
                setPadding(0, CardTableUi.dp(this@TexasHoldemActivity, 8), 0, CardTableUi.dp(this@TexasHoldemActivity, 8))
            }
            actionBar.addView(waiting)
            return
        }
        val toCall = (currentBet - hBet).coerceAtLeast(0)
        actionBar.addView(CardTableUi.actionButton(this, "弃牌") { humanFold() })
        actionBar.addView(CardTableUi.actionButton(this, if (toCall <= 0) "过牌" else "跟注 $toCall") { humanCall() })
        val raise = CardTableUi.actionButton(this, "加注 +$RAISE_INC") { humanRaise() }
        if (!canRaiseFor(0)) { raise.alpha = 0.45f }
        actionBar.addView(raise)
        val allIn = CardTableUi.actionButton(this, "全下 ${stacks[0]}") { humanAllIn() }
        if (stacks[0] <= 0) allIn.alpha = 0.45f
        actionBar.addView(allIn)
    }

    private fun updateAll() {
        renderCards(); updateUiOnly(); renderActions(); persist()
    }

    private fun exportSnapshot(): String {
        fun cardsStr(list: List<PokerCard>) = list.joinToString(",") { it.id.toString() }
        val msg = resultText.replace("|", " ").replace("\n", " ")
        val log = actionLog.replace("|", " ").replace("\n", " ")
        return listOf(
            "${stacks[0]},${stacks[1]}", cardsStr(hole[0]), cardsStr(hole[1]), cardsStr(community),
            cardsStr(deck), pot.toString(), hBet.toString(), aBet.toString(), currentBet.toString(),
            street.toString(), toAct.toString(), if (humanActed) "1" else "0", if (aiActed) "1" else "0",
            raiseCount.toString(), if (handOver) "1" else "0", if (matchOver) "1" else "0",
            if (revealAi) "1" else "0", msg, log
        ).joinToString("|")
    }

    private fun persist() {
        if (!::tvStatus.isInitialized) return
        GameStore.put(this, "texas_holdem_state", exportSnapshot())
    }

    private fun parseCards(s: String): List<PokerCard>? {
        if (s.isEmpty()) return emptyList()
        val ids = s.split(",").map { it.toIntOrNull() ?: return null }
        if (ids.any { it !in 0 until 52 }) return null
        return ids.map { PokerCard.fromId(it) }
    }

    private fun restoreState(raw: String? = GameStore.get(this, "texas_holdem_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 19)
        if (p.size < 18) return false
        val st = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (st.size != 2 || st.any { it < 0 }) return false
        val h0 = parseCards(p[1]) ?: return false
        val h1 = parseCards(p[2]) ?: return false
        val comm = parseCards(p[3]) ?: return false
        val dk = parseCards(p[4]) ?: return false
        if (h0.size != 2 || h1.size != 2 || comm.size > 5) return false
        val all = h0 + h1 + comm + dk
        if (all.map { it.id }.toSet().size != all.size || all.size > 52) return false
        val nums = p.subList(5, 17).map { it.toIntOrNull() ?: return false }
        if (nums[0] < 0 || nums[1] < 0 || nums[2] < 0 || nums[3] < 0 || nums[4] !in 0..3 || nums[5] !in 0..1) return false
        if (nums[6] !in 0..1 || nums[7] !in 0..1 || nums[8] !in 0..6 || nums[9] !in 0..1 || nums[10] !in 0..1 || nums[11] !in 0..1) return false
        aiGen++; hintGen++
        stacks = intArrayOf(st[0], st[1])
        hole[0].clear(); hole[0].addAll(h0)
        hole[1].clear(); hole[1].addAll(h1)
        community.clear(); community.addAll(comm)
        deck.clear(); deck.addAll(dk)
        pot = nums[0]; hBet = nums[1]; aBet = nums[2]; currentBet = nums[3]; street = nums[4]; toAct = nums[5]
        humanActed = nums[6] != 0; aiActed = nums[7] != 0; raiseCount = nums[8]
        handOver = nums[9] != 0; matchOver = nums[10] != 0; revealAi = nums[11] != 0
        resultText = p[17]
        actionLog = if (p.size >= 19) p[18] else ""
        updateAll()
        if (!handOver && toAct == 1) scheduleAi()
        return true
    }
}