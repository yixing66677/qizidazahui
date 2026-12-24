package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.util.Log
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 斗地主：玩家（底部）对战两个本地 AI，含叫地主、完整牌型判断、出牌/不出/提示/重开。 */
class DouDiZhuActivity : AppCompatActivity() {

    private val game = DouDiZhuGame()
    private var mode: DDZMode = DDZMode.CLASSIC
    private lateinit var tvTitle: TextView
    private lateinit var tvAI1: TextView
    private lateinit var tvAI2: TextView
    private lateinit var tvAI3: TextView
    private lateinit var tvRole: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLast: TextView
    private lateinit var cardsRow: FlowLayout
    private lateinit var bottomLabel: TextView
    private lateinit var bottomRow: LinearLayout
    private lateinit var lastStrip: LinearLayout
    private lateinit var lastLabel: TextView
    private lateinit var lastRow: LinearLayout
    private lateinit var btnMain: TextView
    private lateinit var btnPass: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnRestart: TextView
    private val selected = HashSet<Int>()
    private var lastDesc = ""
    private var generation = 0
    private var aiRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = when (intent.getStringExtra("mode")) {
            "two" -> DDZMode.TWO_PLAYER
            "four" -> DDZMode.FOUR_PLAYER
            else -> DDZMode.CLASSIC
        }
        game.mode = mode
        val root = PopularUi.root(this)
        root.background = getDrawable(R.drawable.bg_table_felt)
        PopularUi.applyInsets(this, root)

        // 横屏牌桌：左侧对家与牌局信息，右侧手牌区与操作区
        val table = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(PopularUi.dp(this@DouDiZhuActivity, 6), PopularUi.dp(this@DouDiZhuActivity, 3), PopularUi.dp(this@DouDiZhuActivity, 6), PopularUi.dp(this@DouDiZhuActivity, 3))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.36f)
            background = getDrawable(R.drawable.bg_wood_root)
        }
        tvTitle = PopularUi.label(this, mode.label, 14f, Color.parseColor("#FFE082"), true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvAI1 = PopularUi.label(this, "", 13f, Color.parseColor("#FFF3E0"), true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvAI2 = PopularUi.label(this, "", 13f, Color.parseColor("#FFF3E0"), true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvAI3 = PopularUi.label(this, "", 13f, Color.parseColor("#FFF3E0"), true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvRole = PopularUi.label(this, "", 15f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvStatus = PopularUi.label(this, "", 15f, Color.WHITE, true).apply {
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvLast = PopularUi.label(this, "", 12f, Color.parseColor("#FFE8D9B8")).apply {
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        bottomLabel = PopularUi.label(this, "底牌", 11f, Color.parseColor("#FFE082"), true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        left.addView(tvTitle); left.addView(tvAI1); left.addView(tvAI2); left.addView(tvAI3); left.addView(tvRole); left.addView(tvStatus)
        left.addView(bottomLabel); left.addView(bottomRow); left.addView(tvLast)

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.64f)
        }
        // 上一手牌：真实牌面小卡横排，空间不够可横向滑动
        lastStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(PopularUi.dp(this@DouDiZhuActivity, 6), PopularUi.dp(this@DouDiZhuActivity, 2), PopularUi.dp(this@DouDiZhuActivity, 4), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        lastLabel = PopularUi.label(this, "", 11f, Color.parseColor("#FFE082"), true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        val lastScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        lastRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lastScroll.addView(lastRow)
        lastStrip.addView(lastLabel)
        lastStrip.addView(lastScroll)
        right.addView(lastStrip)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            setPadding(PopularUi.dp(this@DouDiZhuActivity, 6), 0, PopularUi.dp(this@DouDiZhuActivity, 6), 0)
        }
        cardsRow = FlowLayout(this).apply {
            verticalSpacing = PopularUi.dp(this@DouDiZhuActivity, 8)
            centerRows = true
            setPadding(PopularUi.dp(this@DouDiZhuActivity, 2), PopularUi.dp(this@DouDiZhuActivity, 9),
                PopularUi.dp(this@DouDiZhuActivity, 2), PopularUi.dp(this@DouDiZhuActivity, 2))
        }
        scroll.addView(cardsRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        right.addView(scroll)

        val btnRow = PopularUi.row(this)
        btnMain = PopularUi.button(this, "叫地主") { onMainClick() }
        btnPass = PopularUi.button(this, "不叫") { onPassClick() }
        btnHint = PopularUi.button(this, "提示") { onHintClick() }
        btnRestart = PopularUi.button(this, "重开") { newDeal() }
        btnRow.addView(btnMain); btnRow.addView(btnPass); btnRow.addView(btnHint); btnRow.addView(btnRestart)
        right.addView(btnRow)
        table.addView(left); table.addView(right)
        root.addView(table)

        setContentView(root)
        val saved = GameStore.get(this, storageKey())
        if (saved != null && restoreState(saved)) {
            refreshAll()
            runAiIfNeeded()
        } else {
            newDeal()
        }
    }

    private fun storageKey(): String = "doudizhu_${mode.name}"

    private fun persist() {
        if (!::tvStatus.isInitialized) return
        GameStore.put(this, storageKey(), lastDesc.replace("|", "/") + "|" + game.saveState())
    }

    private fun restoreState(raw: String): Boolean {
        val parts = raw.split("|", limit = 2)
        if (parts.size < 2) return false
        if (!game.loadState(parts[1])) return false
        if (game.mode != mode) return false
        lastDesc = parts[0]
        selected.clear()
        generation++
        aiRunning = false
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun newDeal() {
        generation++
        aiRunning = false
        selected.clear()
        lastDesc = ""
        game.deal()
        refreshAll()
        toast("已发牌：请叫地主或不叫")
    }

    private fun seatName(seat: Int): String = when (seat) {
        0 -> "你"; 1 -> "电脑A"; 2 -> "电脑B"; else -> "电脑C"
    }

    /** 给没有实例花色的点数序列补上可见花色：同点数按出现顺序轮转 ♣♦♥♠。 */
    private fun cardNames(cards: List<Int>): String {
        val seen = IntArray(18)
        return cards.sorted().joinToString(" ") { c ->
            if (c >= 16) DDZRules.rankName(c)
            else DDZRules.rankName(c) + GameArt.suitSymbol(seen[c]++ % 4)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun onMainClick() {
        if (game.phase == 0) {
            game.assignLandlord(0)
            selected.clear()
            lastDesc = "你是地主，底牌：${cardNames(game.bottom)}"
            refreshAll()
            runAiIfNeeded()
            return
        }
        if (game.phase != 1) return
        if (game.current != 0) { toast("还没轮到你出牌"); return }
        if (selected.isEmpty()) { toast("请先点选要出的牌"); return }
        val hand = game.hands[0]
        val cards = selected.filter { it in hand.indices }.map { hand[it] }.sorted()
        if (cards.isEmpty()) { toast("请先选牌"); return }
        if (game.play(0, cards)) {
            selected.clear()
            lastDesc = "你 出：${cardNames(cards)}"
            refreshAll()
            if (game.phase == 2) handleOver() else runAiIfNeeded()
        } else {
            toast("牌型不合法，或管不上上一手牌")
        }
    }

    private fun onPassClick() {
        if (game.phase == 0) {
            // 玩家不叫，依次询问其余电脑座位
            var caller = -1
            for (seat in 1 until game.playerCount) {
                if (game.aiCalls(seat)) { caller = seat; break }
            }
            if (caller >= 0) {
                game.assignLandlord(caller)
                lastDesc = "${seatName(caller)} 叫地主，底牌：${cardNames(game.bottom)}"
            } else {
                toast("各家都不叫，重新发牌")
                newDeal()
                return
            }
            selected.clear()
            refreshAll()
            runAiIfNeeded()
            return
        }
        if (game.phase != 1) return
        if (game.current != 0) { toast("还没轮到你操作"); return }
        if (game.lastCards == null) { toast("你是本轮先手，必须出牌"); return }
        if (game.pass(0)) {
            selected.clear()
            lastDesc = "你 不出"
            refreshAll()
            runAiIfNeeded()
        }
    }

    private fun aiContext(seat: Int): DDZContext {
        val played = IntArray(18)
        for (round in game.history) for (c in round) if (c in played.indices) played[c]++
        return DDZContext(seat, game.landlord, game.lastPlayer, IntArray(game.playerCount) { game.hands[it].size }, played)
    }

    private fun onHintClick() {
        if (game.phase != 1 || game.current != 0) return
        val mv = DDZBot.chooseMove(game.hands[0], game.lastCombo, mode, aiContext(0))
        if (mv == null) { toast("没有能管上的牌，可以选择不出"); return }
        selected.clear()
        val used = BooleanArray(game.hands[0].size)
        for (c in mv) {
            for (i in game.hands[0].indices) {
                if (!used[i] && game.hands[0][i] == c) { used[i] = true; selected.add(i); break }
            }
        }
        refreshHand()
        toast("已选中：${cardNames(mv)}")
    }

    /** 向后端 DouZero 请求候选动作（按价值从高到低）。未接后端或重放失败时返回 null。 */
    private suspend fun askBackendCandidates(seat: Int): List<List<Int>>? {
        // 后端 DouZero 模型只支持标准三人斗地主（54 张 / 3 人）；二人与四人局走本地 AI
        if (mode != DDZMode.CLASSIC) return null
        if (!RemoteEngineClient.isEnabled(this)) return null
        val initial = JSONArray()
        for (i in 0..2) initial.put(JSONArray(game.initialHands[i]))
        val hist = JSONArray()
        for (h in game.history) hist.put(JSONArray(h))
        val body = JSONObject()
            .put("seat", seat)
            .put("landlord_seat", game.landlord)
            .put("initial_hands", initial)
            .put("bottom", JSONArray(game.bottom))
            .put("history", hist)
        val resp = RemoteEngineClient.douDizhuAction(this, body) ?: return null
        if (!resp.optBoolean("ok", false)) {
            Log.w("DouDiZhu", "DouZero backend: " + resp.optString("error"))
            return null
        }
        val arr = resp.optJSONArray("actions")
            ?: resp.optJSONArray("action")?.let { JSONArray().put(it) }
            ?: return null
        val out = ArrayList<List<Int>>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONArray(i) ?: continue
            val cards = ArrayList<Int>()
            var ok = true
            for (j in 0 until a.length()) {
                val v = a.optInt(j, -1)
                if (v !in 3..17) { ok = false; break }
                cards.add(v)
            }
            if (ok) out.add(cards)
        }
        return out.ifEmpty { null }
    }

    /** 从后端候选里挑第一个符合本地手牌与牌型规则的动作。返回 null 表示都不合法；空列表表示不出。 */
    private fun pickValidCandidate(candidates: List<List<Int>>, hand: List<Int>, last: DDZCombo?): List<Int>? {
        for (raw in candidates) {
            if (raw.isEmpty()) {
                if (last != null) return emptyList()
                continue
            }
            val cards = raw.sorted()
            val tmp = ArrayList(hand)
            var owned = true
            for (c in cards) if (!tmp.remove(c)) { owned = false; break }
            if (!owned) continue
            val combo = DDZRules.analyze(cards, mode) ?: continue
            if (!DDZRules.beats(combo, last, mode)) continue
            return cards
        }
        return null
    }

    private fun runAiIfNeeded() {
        if (aiRunning || game.phase != 1 || game.current == 0) return
        aiRunning = true
        val gen = generation
        lifecycleScope.launch {
            while (gen == generation && game.phase == 1 && game.current != 0) {
                delay(650)
                if (gen != generation || game.phase != 1 || game.current == 0) break
                val seat = game.current
                val hand = game.hands[seat]
                val backendCands = askBackendCandidates(seat)
                // 等后端期间可能已经重开/结束，防止把旧动作作用到新牌局
                if (gen != generation || game.phase != 1 || game.current != seat) break
                val pickedRaw = if (backendCands != null) pickValidCandidate(backendCands, hand, game.lastCombo) else null
                val lastIsTeammate = game.lastCombo != null && seat != game.landlord &&
                    game.lastPlayer != game.landlord && game.lastPlayer >= 0 && game.lastPlayer != seat
                // 后端模型不懂农民配合：队友出牌时除了一手走完，不使用后端候选
                val picked = if (lastIsTeammate && pickedRaw != null && pickedRaw.size != hand.size) null else pickedRaw
                val chosen: List<Int>
                if (picked != null) {
                    chosen = picked
                } else {
                    // 未接后端、后端重放失败（例如本地特殊牌型）或候选都不合法时，走增强本地 AI
                    val mv = DDZBot.chooseMove(hand, game.lastCombo, mode, aiContext(seat))
                    chosen = if (game.lastCombo == null && mv == null) listOf(hand.min()) else (mv ?: emptyList())
                }
                if (chosen.isEmpty()) {
                    if (game.pass(seat)) lastDesc = "${seatName(seat)} 不出"
                    else if (game.lastCombo == null) {
                        val one = listOf(hand.min())
                        if (game.play(seat, one)) lastDesc = "${seatName(seat)} 出：${cardNames(one)}"
                    }
                } else if (game.play(seat, chosen)) {
                    lastDesc = "${seatName(seat)} 出：${cardNames(chosen)}"
                } else {
                    if (game.pass(seat)) lastDesc = "${seatName(seat)} 不出"
                    else if (game.lastCombo == null) {
                        val one = listOf(hand.min())
                        game.play(seat, one)
                        lastDesc = "${seatName(seat)} 出：${cardNames(one)}"
                    }
                }
                refreshAll()
                if (game.phase == 2) break
            }
            if (gen != generation) return@launch
            aiRunning = false
            refreshAll()
            if (game.phase == 2) handleOver() else runAiIfNeeded()
        }
    }

    private fun handleOver() {
        val humanWon = if (game.landlord == 0) game.winnerTeam == 1 else game.winnerTeam == 2
        val text = if (game.winnerTeam == 1) "地主获胜！" else "农民获胜！"
        refreshAll()
        toast("${text}${if (humanWon) "你赢了！" else "你输了。"}")
    }

    private fun refreshAll() {
        tvAI1.text = "电脑A${if (game.landlord == 1) "（地主）" else ""}\n剩 ${game.hands[1].size} 张"
        tvAI2.visibility = if (game.playerCount >= 3) View.VISIBLE else View.GONE
        tvAI3.visibility = if (game.playerCount >= 4) View.VISIBLE else View.GONE
        if (game.playerCount >= 3) tvAI2.text = "电脑B${if (game.landlord == 2) "（地主）" else ""}\n剩 ${game.hands[2].size} 张"
        if (game.playerCount >= 4) tvAI3.text = "电脑C${if (game.landlord == 3) "（地主）" else ""}\n剩 ${game.hands[3].size} 张"
        tvRole.text = when {
            game.phase == 0 -> "叫地主阶段"
            game.landlord == 0 -> "你是地主（先出牌）"
            else -> "${seatName(game.landlord)} 是地主 · 你是农民"
        }
        tvStatus.text = when {
            game.phase == 2 -> {
                val humanWon = if (game.landlord == 0) game.winnerTeam == 1 else game.winnerTeam == 2
                if (game.winnerTeam == 1) (if (humanWon) "地主获胜 · 你赢了！" else "地主获胜 · 你输了")
                else (if (humanWon) "农民获胜 · 你赢了！" else "农民获胜 · 你输了")
            }
            game.phase == 0 -> "你要叫地主吗？"
            game.current == 0 -> "轮到你出牌"
            else -> "${seatName(game.current)} 思考中…"
        }
        val base = if (lastDesc.isNotEmpty()) lastDesc else if (game.phase >= 1) "底牌：${cardNames(game.bottom)}" else ""
        tvLast.text = base
        refreshBottomAndLast()

        when {
            game.phase == 0 -> {
                btnMain.text = "叫地主"; btnPass.text = "不叫"
                btnHint.visibility = View.GONE
                btnMain.isEnabled = true; btnPass.isEnabled = true
            }
            game.phase == 1 -> {
                btnMain.text = "出牌"; btnPass.text = "不出"
                btnHint.visibility = View.VISIBLE
                val myTurn = game.current == 0
                btnMain.isEnabled = myTurn; btnPass.isEnabled = myTurn
                btnHint.isEnabled = myTurn
            }
            else -> {
                btnMain.text = "出牌"; btnPass.text = "不出"
                btnHint.visibility = View.GONE
                btnMain.isEnabled = false; btnPass.isEnabled = false
            }
        }
        btnMain.alpha = if (btnMain.isEnabled) 1f else 0.45f
        btnPass.alpha = if (btnPass.isEnabled) 1f else 0.45f
        btnHint.alpha = if (btnHint.isEnabled) 1f else 0.45f
        refreshHand()
        persist()
    }

    private fun refreshBottomAndLast() {
        // 底牌：叫地主阶段扣着牌背，确定地主后翻开真实牌面
        bottomRow.removeAllViews()
        val reveal = game.phase >= 1
        val four = game.playerCount >= 4
        val bw = if (four) 25 else 32
        val bh = if (four) 36 else 46
        bottomLabel.text = if (reveal) "底牌" else "底牌（叫地主后翻开）"
        val seenBottom = IntArray(18)
        for (card in game.bottom) {
            val occ = seenBottom[card]++
            val suit = occ % 4
            val v = CardArtView(this).apply {
                setCard(card, suit, false)
                if (!reveal) setFaceDown(true)
                layoutParams = LinearLayout.LayoutParams(PopularUi.dp(this@DouDiZhuActivity, bw), PopularUi.dp(this@DouDiZhuActivity, bh)).apply {
                    setMargins(PopularUi.dp(this@DouDiZhuActivity, 1), 0, PopularUi.dp(this@DouDiZhuActivity, 1), 0)
                }
            }
            bottomRow.addView(v)
        }

        // 上一手：展示出牌的真实牌面（含花色）
        lastRow.removeAllViews()
        val last = game.lastCards
        if (game.phase >= 1 && last != null && last.isNotEmpty()) {
            lastStrip.visibility = View.VISIBLE
            lastLabel.text = "上一手 · ${seatName(game.lastPlayer)}："
            val seenLast = IntArray(18)
            for (card in last.sorted()) {
                val occ = seenLast[card]++
                val suit = occ % 4
                val v = CardArtView(this).apply {
                    setCard(card, suit, false)
                    layoutParams = LinearLayout.LayoutParams(
                        PopularUi.dp(this@DouDiZhuActivity, 24), PopularUi.dp(this@DouDiZhuActivity, 35)
                    ).apply { setMargins(PopularUi.dp(this@DouDiZhuActivity, 1), 0, PopularUi.dp(this@DouDiZhuActivity, 1), 0) }
                }
                lastRow.addView(v)
            }
        } else {
            lastStrip.visibility = View.GONE
        }
    }

    private fun refreshHand() {
        cardsRow.removeAllViews()
        val hand = game.hands[0]
        val validSelected = selected.filter { it in hand.indices }.toSet()
        selected.clear(); selected.addAll(validSelected)
        val canSelect = game.phase == 1 && game.current == 0
        val land = PopularUi.isLandscape(this)
        val cw = if (land) 42 else 48
        val ch = if (land) 62 else 71
        val lift = PopularUi.dp(this@DouDiZhuActivity, if (land) 7 else 8).toFloat()
        val seen = IntArray(18)
        for (i in hand.indices) {
            val card = hand[i]
            val occ = seen[card]++
            val suit = occ % 4
            val isSel = selected.contains(i)
            val view = CardArtView(this).apply {
                setCard(card, suit, isSel)
                layoutParams = LinearLayout.LayoutParams(
                    PopularUi.dp(this@DouDiZhuActivity, cw), PopularUi.dp(this@DouDiZhuActivity, ch)
                ).apply {
                    setMargins(PopularUi.dp(this@DouDiZhuActivity, 2), 0, PopularUi.dp(this@DouDiZhuActivity, 2), 0)
                }
                translationY = if (isSel) -lift else 0f
                alpha = if (canSelect) 1f else 0.88f
                isClickable = canSelect
                setOnClickListener {
                    if (game.phase == 1 && game.current == 0) {
                        if (this@DouDiZhuActivity.selected.contains(i)) this@DouDiZhuActivity.selected.remove(i) else this@DouDiZhuActivity.selected.add(i)
                        refreshHand()
                    }
                }
            }
            cardsRow.addView(view)
        }
    }
}