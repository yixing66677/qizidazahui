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
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18n
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 经典中国飞行棋（按用户提供的图3 棋盘重绘）。
 *
 * 四角基地：右上红（玩家）、右下青、左下橙、左上绿各 4 架，按顺时针行动。
 * 规则见 [AeroplaneRules]：掷 6 起飞并可再掷、连续三个 6 本轮移动的飞机回基地；
 * 外圈 52 格（橙绿红青每 4 格循环），己方颜色格跳 4 格，字母虚线捷径飞 12 格后再跳 4 格；
 * 落点撞回对方飞机；必须刚好进中心终点，超出原路弹回；先让 4 架全部到终点者胜。
 */
class LudoActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, LudoActivity::class.java))
    }

    private val playerCount = 4
    private val colorName = arrayOf("红方", "青方", "橙方", "绿方")
    private val colorShort = arrayOf("红", "青", "橙", "绿")
    private val colorPos = arrayOf("右上", "右下", "左下", "左上")
    private val prefs by lazy { getSharedPreferences("aeroplane_prefs", MODE_PRIVATE) }

    /** 玩家自己选择的执子颜色：0 红、1 青、2 橙、3 绿。 */
    private var humanColor = 0
    private fun whoName(p: Int) = if (p == humanColor) "${colorName[p]}（你）" else colorName[p]

    private var planes = Array(playerCount) { IntArray(4) { AeroplaneRules.HANGAR } }
    private var turn = 0 // 起始为玩家所选颜色，之后按红→青→橙→绿顺时针轮转
    private var die = 0
    private var over = false
    private var busy = false
    private var gameGen = 0
    private var message = ""
    private var hintPlane = -1
    private val undo = SnapshotUndo()
    private val sixStreak = IntArray(playerCount)
    private val movedThisTurn = Array(playerCount) { BooleanArray(4) }
    private lateinit var boardView: View
    private lateinit var tvStatus: TextView
    private lateinit var btnRoll: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        val title = findViewById<TextView>(R.id.tvTitle)
        title.text = "飞行棋 · 经典中国四色（点标题看规则）"
        title.setOnClickListener { showRulesDialog() }
        humanColor = prefs.getInt("human_color", 0).coerceIn(0, playerCount - 1)
        tvStatus = findViewById(R.id.tvStatus)
        btnRoll = findViewById(R.id.btnExtra)
        btnRoll.visibility = View.VISIBLE
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            text = "颜色"
            setOnClickListener { showColorDialog() }
        }
        boardView = AeroplaneView(this)
        findViewById<FrameLayout>(R.id.boardHost).addView(boardView)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { reset() }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }
        btnRoll.setOnClickListener { onRollClick() }
        if (!restoreState()) reset()
    }

    private fun exportSnapshot(): String = listOf(
        planes.joinToString(",") { it.joinToString(",") },
        turn.toString(), die.toString(), if (over) "1" else "0",
        sixStreak.joinToString(","),
        movedThisTurn.joinToString("") { row -> row.joinToString("") { if (it) "1" else "0" } },
        message.replace("|", "｜"), hintPlane.toString(), humanColor.toString()
    ).joinToString("|")

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "ludo_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "ludo_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 9)
        if (p.size < 9) return false
        val pl = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (pl.size != 16 || pl.any { it !in AeroplaneRules.HANGAR..AeroplaneRules.GOAL }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 0 until playerCount) return false
        val d = p[2].toIntOrNull() ?: return false
        if (d !in 0..6) return false
        val ss = p[4].split(",").map { it.toIntOrNull() ?: return false }
        if (ss.size != playerCount || ss.any { it !in 0..9 }) return false
        if (p[5].length != 16 || p[5].any { it != '0' && it != '1' }) return false
        val hp = p[7].toIntOrNull() ?: return false
        if (hp !in -1..3) return false
        val hc = p[8].toIntOrNull() ?: return false
        if (hc !in 0 until playerCount) return false
        if (hc != humanColor) return false
        gameGen++
        planes = Array(playerCount) { i -> IntArray(4) { j -> pl[i * 4 + j] } }
        turn = t; die = d; over = p[3] == "1"
        for (i in 0 until playerCount) {
            sixStreak[i] = ss[i]
            for (j in 0 until 4) movedThisTurn[i][j] = p[5][i * 4 + j] == '1'
        }
        message = p[6]
        hintPlane = hp
        busy = false
        update()
        if (!over && turn != humanColor) launchAi(turn)
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showColorDialog() {
        val labels = Array(playerCount) { i -> "${colorName[i]}（${colorPos[i]}）" }
        AlertDialog.Builder(this)
            .setTitle("选择你的颜色（确定后开始新局）")
            .setSingleChoiceItems(labels, humanColor) { dialog, which ->
                dialog.dismiss()
                if (humanColor != which) {
                    humanColor = which
                    prefs.edit().putInt("human_color", which).apply()
                }
                reset()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun reset() {
        gameGen++
        hintPlane = -1
        undo.clear()
        planes = Array(playerCount) { IntArray(4) { AeroplaneRules.HANGAR } }
        turn = humanColor; die = 0; over = false; busy = false
        for (p in 0 until playerCount) {
            sixStreak[p] = 0
            movedThisTurn[p].fill(false)
        }
        message = "点击「掷骰」开始 · 掷出 6 才能起飞 · 你执${colorName[humanColor]}先走"
        update()
    }

    private fun onUndo() {
        if (busy && turn == humanColor) return
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        gameGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun finishedCount(player: Int) = planes[player].count { it == AeroplaneRules.GOAL }

    private fun countsText(): String {
        val sb = StringBuilder()
        // 从玩家自己的颜色开始按顺时针列出，方便对照棋盘。
        for (k in 0 until playerCount) {
            val p = (humanColor + k) % playerCount
            if (k > 0) sb.append(" · ")
            sb.append(colorShort[p]).append(finishedCount(p)).append("/4")
        }
        return sb.toString()
    }

    private fun onHint() {
        if (over) {
            Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show()
            return
        }
        if (turn != humanColor) {
            val msg = "现在是${whoName(turn)}回合，请稍候；四色按红→青→橙→绿顺时针轮流。轮到你（${colorName[humanColor]}）后可再点提示。"
            message = msg
            tvStatus.text = "$msg\n${countsText()}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            return
        }
        // 针对 1~6 每个骰面，直接算出“掷出该点数时该动哪架飞机、会发生什么”，并给出综合首推。
        val lines = ArrayList<String>()
        var primaryPlane = -1
        var primaryScore = Int.MIN_VALUE
        for (d in 1..6) {
            val cands = legalCandidates(humanColor, d)
            if (cands.isEmpty()) {
                lines.add("• 掷 $d：无飞机可动")
                continue
            }
            val best = AeroplaneAi.bestPlane4(planes, humanColor, d)
            val pick = cands.firstOrNull { it.first == best } ?: cands.first()
            val idx = pick.first
            val out = pick.second
            val fromHangar = planes[humanColor][idx] == AeroplaneRules.HANGAR
            val tail = if (out.captured > 0) "，撞回对手 ${out.captured} 架" else ""
            lines.add("• 掷 $d：动飞机${idx + 1} → ${outcomeLabel(out, fromHangar)}$tail")
            var score = out.captured * 400 + out.newPos / 3
            if (out.finished) score += 1400
            if (out.shortcut) score += 90
            if (out.jumped) score += 50
            if (fromHangar) score += 70
            if (d == 6) score += 30
            if (score > primaryScore) { primaryScore = score; primaryPlane = idx }
        }
        hintPlane = primaryPlane
        val msg = buildString {
            if (primaryPlane >= 0) append("提示：综合最推荐【飞机${primaryPlane + 1}】（棋盘上已用金圈标出）。")
            else append("提示：当前没有飞机能起飞或移动，掷出 6 才能出动基地里的飞机。")
            append("\n")
            append(lines.joinToString("\n"))
            append("\n掷骰后若弹出多架选择，直接选与上表结果一致的飞机。")
        }
        message = msg
        tvStatus.text = "$msg\n${countsText()}"
        boardView.invalidate()
        Toast.makeText(this, if (primaryPlane >= 0) "提示：首推飞机${primaryPlane + 1}，棋盘已用金圈标出；每个点数的走法见状态栏" else "提示已显示在状态栏", Toast.LENGTH_LONG).show()
    }

    private fun onRollClick() {
        if (over || busy || turn != humanColor) return
        undo.record(exportSnapshot())
        busy = true
        hintPlane = -1
        val d = Random.nextInt(1, 7)
        die = d
        // 连续三个 6 直接进入罚则；其余情况若有多架飞机可动，让玩家自己选择
        val prospective = if (d == 6) sixStreak[humanColor] + 1 else 0
        if (!(d == 6 && prospective >= 3)) {
            val cands = legalCandidates(humanColor, d)
            if (cands.size > 1) {
                val recommended = AeroplaneAi.bestPlane4(planes, humanColor, d)
                val labels = cands.map { (idx, out) ->
                    (if (idx == recommended) "★推荐 " else "") +
                        "飞机${idx + 1}：${outcomeLabel(out, planes[humanColor][idx] == AeroplaneRules.HANGAR)}" +
                        if (out.captured > 0) "（撞回对手 ${out.captured} 架）" else ""
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("${colorName[humanColor]}掷出 $d，选择要移动的飞机（★为推荐）")
                    .setItems(labels) { _, which -> handleRoll(humanColor, d, cands[which].first) }
                    .setCancelable(false)
                    .show()
                return
            }
        }
        handleRoll(humanColor, d, null)
    }

    private fun outcomeLabel(out: AeroplaneRules.Outcome, fromHangar: Boolean): String = when {
        out.finished -> "到中心终点"
        fromHangar -> "起飞到己方起飞点"
        out.shortcut && out.jumped -> "走加油站虚线飞到对面，再同色跳 4 格"
        out.shortcut -> "走加油站虚线飞到对面"
        out.jumped -> "同色格跳 4 格"
        out.newPos >= AeroplaneRules.RUNWAY_START -> "进终点跑道第 ${out.newPos - AeroplaneRules.RUNWAY_START + 1} 格"
        else -> "到外圈第 ${out.newPos + 1} 格"
    }

    /** 列出当前玩家某点数下所有合法飞机及结果（用于手动选机与自动选机）。 */
    private fun legalCandidates(player: Int, d: Int): List<Pair<Int, AeroplaneRules.Outcome>> {
        val list = ArrayList<Pair<Int, AeroplaneRules.Outcome>>()
        for (i in 0 until 4) {
            val cp = Array(playerCount) { planes[it].copyOf() }
            val out = AeroplaneRules.resolve4(cp, player, i, d) ?: continue
            list.add(i to out)
        }
        return list
    }

    private fun launchAi(player: Int) {
        val gen = gameGen
        lifecycleScope.launch {
            delay(520)
            if (gen != gameGen || over || turn != player) return@launch
            val d = Random.nextInt(1, 7)
            die = d
            handleRoll(player, d)
        }
    }

    private fun handleRoll(player: Int, d: Int, forcedPlane: Int? = null) {
        if (over) return
        hintPlane = -1
        sixStreak[player] = if (d == 6) sixStreak[player] + 1 else 0
        val who = whoName(player)
        val prefix = "${who}掷出 $d"
        // 连续三个 6：本轮前两次 6 移动过的飞机回基地，第三次 6 不再走子，换下一位
        if (d == 6 && sixStreak[player] >= 3) {
            var back = 0
            for (i in 0 until 4) if (movedThisTurn[player][i]) {
                planes[player][i] = AeroplaneRules.HANGAR
                back++
            }
            movedThisTurn[player].fill(false)
            sixStreak[player] = 0
            message = "$prefix：连续三个 6！" + if (back > 0) "本轮移动的 $back 架飞机返回基地，换下一位" else "换下一位"
            update()
            finishTurn()
            return
        }
        val desc = applyBestMove(player, d, forcedPlane)
        message = "$prefix，" + if (desc != null) desc else "无子可动"
        update()
        if (planes[player].all { it == AeroplaneRules.GOAL }) {
            over = true
            busy = false
            message = if (player == humanColor) {
                "${who}率先让 4 架飞机全部到达中心终点，你获胜！"
            } else {
                "${who}率先让 4 架飞机全部到达中心终点，你（${colorName[humanColor]}）输了"
            }
            update()
            return
        }
        if (d == 6) {
            message += " · 掷出 6，再掷一次"
            update()
            if (player == humanColor) {
                busy = false
            } else {
                launchAi(player)
            }
        } else {
            finishTurn()
        }
    }

    private fun finishTurn() {
        val p = turn
        movedThisTurn[p].fill(false)
        sixStreak[p] = 0
        turn = (turn + 1) % playerCount
        if (over) {
            busy = false
            update()
            return
        }
        if (turn == humanColor) {
            busy = false
            message += " · 轮到你（${colorName[humanColor]}），点击「掷骰」"
            update()
        } else {
            update()
            launchAi(turn)
        }
    }

    /** 电脑自动选收益最高的一步；若玩家手动指定 [forcedPlane] 则走指定飞机。 */
    private fun applyBestMove(player: Int, d: Int, forcedPlane: Int? = null): String? {
        val bestIdx: Int
        if (forcedPlane != null) {
            val cp = Array(playerCount) { planes[it].copyOf() }
            AeroplaneRules.resolve4(cp, player, forcedPlane, d) ?: return null
            bestIdx = forcedPlane
        } else {
            bestIdx = AeroplaneAi.bestPlane4(planes, player, d) ?: return null
        }
        val wasHangar = planes[player][bestIdx] == AeroplaneRules.HANGAR
        val out = AeroplaneRules.resolve4(planes, player, bestIdx, d) ?: return null
        movedThisTurn[player][bestIdx] = true
        val parts = ArrayList<String>()
        val planeName = "飞机${bestIdx + 1}"
        when {
            out.finished -> parts.add("$planeName 恰好到达中心终点！")
            wasHangar -> parts.add("$planeName 起飞到己方起飞点")
            out.shortcut && out.jumped -> parts.add("$planeName 走加油站虚线飞到对面，再同色跳 4 格")
            out.shortcut -> parts.add("$planeName 走加油站虚线飞到对面")
            out.jumped -> parts.add("$planeName 同色格跳 4 格")
            out.newPos >= AeroplaneRules.RUNWAY_START -> parts.add("$planeName 进入终点跑道第 ${out.newPos - AeroplaneRules.RUNWAY_START + 1} 格")
            else -> parts.add("$planeName 前进到外圈第 ${out.newPos + 1} 格")
        }
        if (out.captured > 0) parts.add("撞回对手 ${out.captured} 架飞机")
        return parts.joinToString("，")
    }

    private fun showRulesDialog() {
        val text = "• 经典中国飞行棋（图3 棋盘）：右上红、右下青、左下橙、左上绿各 4 架飞机，按红→青→橙→绿顺时针轮流行动。开局前点底部「颜色」可选择自己执哪一色，选后即由你选的颜色先走。\n" +
            "• 掷出 6 才能从基地起飞到己方起飞点（红 N、青 S、橙 D、绿 I），掷出 6 后可再掷一次；连续掷出三个 6，本轮靠前两个 6 移动过的飞机返回基地。\n" +
            "• 外圈 52 个圆点按橙、绿、红、青每 4 格循环；相对己方起飞点，第 1、5、…、49 格为己方颜色格，落在己方颜色格向前跳 4 格（入口 49 不跳）。\n" +
            "• 字母 T / E / J / O 是「加油站」虚线捷径起点：沿虚线飞到对面同色格（相对 29），再因该格同色向前跳 4 格（相对 33）。\n" +
            "• 落点上的对方飞机会被撞回基地（含对方起飞点）；自己的飞机可以叠放；终点跑道与中心终点是安全区。\n" +
            "• 走完外圈 50 格（红 W、青 R、橙 C、绿 H 为入口）后进入己方跑道 6 格，再到中心终点；必须刚好到达，点数超出时原路弹回；先让 4 架飞机全部到达终点者获胜。\n" +
            "• 电脑会自动选择收益最高的飞机；轮到你时点击「掷骰」，多架可走会弹出选择框并标出★推荐。"
        AlertDialog.Builder(this)
            .setTitle("飞行棋规则")
            .setMessage(text)
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun update() {
        val counts = countsText()
        tvStatus.text = if (message.isBlank()) counts else "$message\n$counts"
        btnRoll.text = if (over) "已结束" else if (turn == humanColor) "掷骰" else "等${colorShort[turn]}方"
        boardView.invalidate()
        persist()
    }

    // ================= 棋盘绘制（按图3设计坐标 1024×1013 像素级重绘） =================

    private inner class AeroplaneView(c: Context) : View(c) {
        private val palette = intArrayOf(
            Color.parseColor("#FF8000"), // 0 橙
            Color.parseColor("#99FE00"), // 1 绿
            Color.parseColor("#FE0000"), // 2 红
            Color.parseColor("#99FFFF")  // 3 青
        )
        private val letterColors = intArrayOf(
            Color.parseColor("#E07800"),
            Color.parseColor("#66B800"),
            Color.parseColor("#E00000"),
            Color.parseColor("#4CC8DC")
        )
        private val tokenColors = intArrayOf(
            Color.parseColor("#E60000"),
            Color.parseColor("#12B8E0"),
            Color.parseColor("#FF8000"),
            Color.parseColor("#6EC400")
        )
        private val baseBg = intArrayOf(
            Color.parseColor("#FE0000"), // 红 右上
            Color.parseColor("#99FFFF"), // 青 右下
            Color.parseColor("#FF8000"), // 橙 左下
            Color.parseColor("#99FE00")  // 绿 左上
        )
        private val baseHole = intArrayOf(
            Color.parseColor("#FE87B4"),
            Color.parseColor("#CDFFFE"),
            Color.parseColor("#FFFF00"),
            Color.parseColor("#CCFF01")
        )

        private val blueEdge = Color.parseColor("#6599FE")
        private val creamBg = Color.parseColor("#FFFFCB")
        private val dotCream = Color.parseColor("#FFFFD8")
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val planeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val planeTextStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B0300000")
            textAlign = Paint.Align.CENTER
            style = Paint.Style.STROKE
            typeface = Typeface.DEFAULT_BOLD
        }
        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f
            strokeCap = Paint.Cap.BUTT
        }
        private val path = Path()

        private val baseRects = arrayOf(
            RectF(770f, 37f, 980f, 250f), // 红 右上
            RectF(768f, 750f, 980f, 964f), // 青 右下
            RectF(51f, 751f, 265f, 964f), // 橙 左下
            RectF(51f, 35f, 265f, 245f)   // 绿 左上
        )

        private val hangarSlots = arrayOf(
            arrayOf(826f to 94f, 924f to 94f, 826f to 190f, 924f to 190f),
            arrayOf(821f to 806f, 920f to 806f, 821f to 902f, 920f to 902f),
            arrayOf(112f to 806f, 210f to 806f, 112f to 902f, 210f to 902f),
            arrayOf(112f to 92f, 212f to 92f, 112f to 187f, 212f to 187f)
        )

        /** 外圈 52 个圆点（顺时针，与 [AeroplaneRules.STARTS4] 下标一一对应）。 */
        private val trackX = floatArrayOf(
            124f, 187f, 242f, 299f, 346f, 324f, 324f, 346f, 407f, 462f, 516f, 570f, 624f,
            683f, 708f, 708f, 683f, 724f, 790f, 844f, 906f, 925f, 925f, 923f, 925f, 925f,
            905f, 843f, 789f, 728f, 684f, 707f, 707f, 687f, 623f, 569f, 516f, 462f, 407f,
            345f, 324f, 324f, 345f, 300f, 242f, 187f, 128f, 104f, 104f, 104f, 104f, 104f
        )
        private val trackY = floatArrayOf(
            330f, 307f, 307f, 328f, 288f, 224f, 170f, 110f, 88f, 88f, 88f, 88f, 88f,
            113f, 172f, 226f, 292f, 332f, 310f, 310f, 332f, 391f, 445f, 503f, 554f, 608f,
            671f, 690f, 690f, 669f, 712f, 773f, 827f, 888f, 910f, 910f, 909f, 910f, 910f,
            892f, 827f, 772f, 712f, 672f, 690f, 690f, 670f, 608f, 554f, 497f, 444f, 389f
        )

        /** 外圈带字母的圆点：下标 → 字母。 */
        private val trackLetters = mapOf(
            0 to 'I', 2 to 'K', 4 to 'J', 7 to 'L', 10 to 'W', 13 to 'N', 15 to 'P',
            17 to 'O', 20 to 'Q', 23 to 'R', 26 to 'S', 28 to 'A', 30 to 'T', 33 to 'B',
            36 to 'C', 39 to 'D', 41 to 'F', 43 to 'E', 46 to 'G', 49 to 'H'
        )

        /** 各色终点跑道 6 个圆点（入口→中心）。 */
        private val runwayDots = arrayOf(
            arrayOf(516f to 180f, 516f to 234f, 516f to 288f, 516f to 341f, 516f to 395f, 516f to 449f),
            arrayOf(839f to 503f, 785f to 503f, 732f to 503f, 678f to 503f, 624f to 503f, 570f to 503f),
            arrayOf(516f to 829f, 516f to 775f, 516f to 722f, 516f to 668f, 516f to 614f, 516f to 560f),
            arrayOf(191f to 499f, 245f to 499f, 299f to 499f, 352f to 499f, 406f to 499f, 460f to 499f)
        )

        /** 到达终点的 4 架飞机在中心箭头里的小停机位。 */
        private val goalSlots = arrayOf(
            arrayOf(490f to 438f, 542f to 438f, 503f to 463f, 529f to 463f),
            arrayOf(576f to 454f, 576f to 546f, 552f to 476f, 552f to 524f),
            arrayOf(490f to 562f, 542f to 562f, 503f to 537f, 529f to 537f),
            arrayOf(455f to 454f, 455f to 546f, 479f to 476f, 479f to 524f)
        )

        /** 32 个长方形色块（每色 8 个）。注：图3中 (655,803) 处误印为红色，按经典四色对称还原为橙色。 */
        private val rectBlocks = arrayOf(
            // 绿
            intArrayOf(1, 437, 36, 487, 142), intArrayOf(1, 271, 200, 378, 250),
            intArrayOf(1, 162, 254, 212, 360), intArrayOf(1, 872, 367, 979, 416),
            intArrayOf(1, 873, 583, 979, 633), intArrayOf(1, 163, 637, 213, 744),
            intArrayOf(1, 271, 748, 378, 798), intArrayOf(1, 437, 857, 488, 964),
            // 橙
            intArrayOf(0, 382, 36, 433, 142), intArrayOf(0, 600, 36, 651, 142),
            intArrayOf(0, 51, 529, 158, 579), intArrayOf(0, 873, 529, 979, 580),
            intArrayOf(0, 217, 637, 268, 744), intArrayOf(0, 764, 637, 814, 744),
            intArrayOf(0, 271, 802, 378, 852), intArrayOf(0, 655, 803, 760, 853),
            // 青
            intArrayOf(3, 547, 36, 596, 143), intArrayOf(3, 654, 202, 761, 252),
            intArrayOf(3, 820, 256, 868, 364), intArrayOf(3, 51, 365, 158, 415),
            intArrayOf(3, 51, 583, 158, 633), intArrayOf(3, 819, 637, 868, 745),
            intArrayOf(3, 654, 748, 761, 798), intArrayOf(3, 547, 857, 596, 964),
            // 红
            intArrayOf(2, 271, 145, 378, 196), intArrayOf(2, 655, 147, 760, 197),
            intArrayOf(2, 217, 254, 267, 360), intArrayOf(2, 765, 257, 815, 363),
            intArrayOf(2, 51, 420, 158, 470), intArrayOf(2, 873, 420, 979, 469),
            intArrayOf(2, 383, 857, 432, 964), intArrayOf(2, 600, 857, 650, 963)
        )

        /** 8 个单色三角块：颜色、bbox、缺角（TL/TR/BL/BR）。 */
        private val triangleBlocks = arrayOf(
            arrayOf(2, 56, 637, 158, 739, 0),   // R_G 缺 BL
            arrayOf(2, 873, 638, 975, 738, 3),  // R_S 缺 BR
            arrayOf(0, 55, 258, 158, 360, 0),   // O_I 缺 TL
            arrayOf(0, 873, 261, 975, 363, 1),  // O_Q 缺 TR
            arrayOf(1, 654, 39, 758, 142, 1),   // G_N 缺 TR
            arrayOf(1, 654, 857, 755, 959, 3),  // G_B 缺 BR
            arrayOf(3, 275, 38, 378, 141, 0),   // C_L 缺 TL
            arrayOf(3, 275, 857, 378, 959, 2)   // C_D 缺 BL
        )

        /**
         * 4 个对角双色块（J/O/T/E）：底色、覆盖三角颜色、bbox、覆盖三角缺角。
         * 覆盖颜色缺哪一角，就画另外三个角组成的三角形。
         */
        private val splitBlocks = arrayOf(
            intArrayOf(3, 0, 271, 254, 378, 361, 2), // J：底青，橙三角缺 BL
            intArrayOf(0, 1, 655, 256, 760, 363, 0), // O：底橙，绿三角缺 TL
            intArrayOf(2, 1, 654, 637, 761, 743, 2), // T：底红，绿三角缺 BL
            intArrayOf(2, 3, 272, 637, 378, 744, 3)  // E：底红，青三角缺 BR
        )

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = min(width / 1024f, height / 1013f)
            if (s <= 0f) return
            val dx = (width - 1024f * s) / 2f
            val dy = (height - 1013f * s) / 2f
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(s, s)

            // 外框蓝边 + 奶油底
            fill.color = blueEdge
            canvas.drawRoundRect(RectF(0f, 0f, 1024f, 1013f), 26f, 26f, fill)
            fill.color = creamBg
            canvas.drawRoundRect(RectF(28f, 16f, 996f, 994f), 26f, 26f, fill)

            // 1) 四角基地
            drawBase(canvas, 0)
            drawBase(canvas, 1)
            drawBase(canvas, 2)
            drawBase(canvas, 3)

            // 2) 四色终点跑道 + 中心四向箭头
            drawRunwaysAndCenter(canvas)

            // 3) 长方形色块 / 单色三角块 / 对角双色块
            for (b in rectBlocks) {
                fill.color = palette[b[0]]
                canvas.drawRect(b[1].toFloat(), b[2].toFloat(), b[3].toFloat(), b[4].toFloat(), fill)
            }
            for (t in triangleBlocks) {
                fill.color = palette[t[0]]
                drawTriangle(canvas, t[1], t[2], t[3], t[4], t[5])
            }
            for (sp in splitBlocks) {
                fill.color = palette[sp[0]]
                canvas.drawRect(sp[2].toFloat(), sp[3].toFloat(), sp[4].toFloat(), sp[5].toFloat(), fill)
                fill.color = palette[sp[1]]
                drawTriangle(canvas, sp[2], sp[3], sp[4], sp[5], sp[6])
            }

            // 4) 加油站虚线捷径
            drawShortcuts(canvas)

            // 5) 外圈 52 个圆点 + 20 个字母圆点
            fill.color = dotCream
            for (i in 0 until AeroplaneRules.OUTER) canvas.drawCircle(trackX[i], trackY[i], 19f, fill)
            drawTrackLetters(canvas)

            // 6) 各色终点跑道 6 个圆点
            fill.color = dotCream
            for (p in 0 until playerCount) for ((x, y) in runwayDots[p]) canvas.drawCircle(x, y, 19f, fill)

            // 7) ready 装饰字
            drawReady(canvas)

            // 8) 飞机
            drawAllPlanes(canvas)

            canvas.restore()
        }

        private fun drawBase(canvas: Canvas, p: Int) {
            fill.color = baseBg[p]
            canvas.drawRect(baseRects[p], fill)
            fill.color = baseHole[p]
            for ((x, y) in hangarSlots[p]) canvas.drawCircle(x, y, 38f, fill)
        }

        private fun drawRunwaysAndCenter(canvas: Canvas) {
            // 四条直槽
            fill.color = palette[2]; canvas.drawRect(492f, 34f, 542f, 410f, fill)   // 红顶
            fill.color = palette[3]; canvas.drawRect(596f, 475f, 979f, 525f, fill)  // 青右
            fill.color = palette[0]; canvas.drawRect(490f, 590f, 542f, 964f, fill)  // 橙底
            fill.color = palette[1]; canvas.drawRect(51f, 475f, 435f, 525f, fill)   // 绿左

            // 四个指向中心的箭头三角
            val triangles = arrayOf(
                intArrayOf(2, 434, 410, 598, 410, 516, 500),
                intArrayOf(3, 596, 424, 596, 576, 520, 500),
                intArrayOf(0, 434, 590, 598, 590, 516, 510),
                intArrayOf(1, 435, 424, 435, 576, 512, 500)
            )
            for (t in triangles) {
                fill.color = palette[t[0]]
                path.reset()
                path.moveTo(t[1].toFloat(), t[2].toFloat())
                path.lineTo(t[3].toFloat(), t[4].toFloat())
                path.lineTo(t[5].toFloat(), t[6].toFloat())
                path.close()
                canvas.drawPath(path, fill)
            }
            // 奶油色细缝，复刻四箭头之间的 X 形留白
            stroke.color = creamBg
            stroke.strokeWidth = 4.5f
            canvas.drawLine(434f, 410f, 516f, 500f, stroke)
            canvas.drawLine(598f, 410f, 516f, 500f, stroke)
            canvas.drawLine(596f, 424f, 520f, 500f, stroke)
            canvas.drawLine(596f, 576f, 520f, 500f, stroke)
            canvas.drawLine(434f, 590f, 516f, 510f, stroke)
            canvas.drawLine(598f, 590f, 516f, 510f, stroke)
            canvas.drawLine(435f, 424f, 512f, 500f, stroke)
            canvas.drawLine(435f, 576f, 512f, 500f, stroke)
        }

        /** 缺角编号：0=TL 1=TR 2=BL 3=BR。每个分支都显式 moveTo，避免空 Path 的 lineTo 从 (0,0) 拉出巨大三角。 */
        private fun drawTriangle(canvas: Canvas, x0: Int, y0: Int, x1: Int, y1: Int, missing: Int) {
            path.reset()
            when (missing) {
                0 -> { // 缺左上 → 右上、右下、左下
                    path.moveTo(x1.toFloat(), y0.toFloat())
                    path.lineTo(x1.toFloat(), y1.toFloat())
                    path.lineTo(x0.toFloat(), y1.toFloat())
                }
                1 -> { // 缺右上 → 左上、右下、左下
                    path.moveTo(x0.toFloat(), y0.toFloat())
                    path.lineTo(x1.toFloat(), y1.toFloat())
                    path.lineTo(x0.toFloat(), y1.toFloat())
                }
                2 -> { // 缺左下 → 左上、右上、右下
                    path.moveTo(x0.toFloat(), y0.toFloat())
                    path.lineTo(x1.toFloat(), y0.toFloat())
                    path.lineTo(x1.toFloat(), y1.toFloat())
                }
                else -> { // 缺右下 → 左上、右上、左下
                    path.moveTo(x0.toFloat(), y0.toFloat())
                    path.lineTo(x1.toFloat(), y0.toFloat())
                    path.lineTo(x0.toFloat(), y1.toFloat())
                }
            }
            path.close()
            canvas.drawPath(path, fill)
        }

        private fun drawShortcuts(canvas: Canvas) {
            // 上：J 橙三角 → 右侧橙格，向右
            drawDashedArrow(canvas, 383f, 288f, 486f, 288f, palette[0])
            drawDashedArrow(canvas, 548f, 288f, 650f, 288f, palette[0])
            drawShortcutLabel(canvas, 432f, 273f, 0f, letterColors[0])
            drawShortcutLabel(canvas, 600f, 273f, 0f, letterColors[0])

            // 右：O 绿三角 → 下方绿格，向下
            drawDashedArrow(canvas, 728f, 360f, 728f, 475f, palette[1])
            drawDashedArrow(canvas, 728f, 530f, 728f, 632f, palette[1])
            drawShortcutLabel(canvas, 745f, 418f, 90f, letterColors[1])
            drawShortcutLabel(canvas, 745f, 580f, 90f, letterColors[1])

            // 下：T 红三角 → 左侧红格，向左
            drawDashedArrow(canvas, 650f, 712f, 546f, 712f, palette[2])
            drawDashedArrow(canvas, 488f, 712f, 384f, 712f, palette[2])
            drawShortcutLabel(canvas, 598f, 731f, 180f, letterColors[2])
            drawShortcutLabel(canvas, 436f, 731f, 180f, letterColors[2])

            // 左：E 青三角 → 上方青格，向上
            drawDashedArrow(canvas, 300f, 637f, 300f, 530f, palette[3])
            drawDashedArrow(canvas, 300f, 470f, 300f, 365f, palette[3])
            drawShortcutLabel(canvas, 283f, 584f, -90f, letterColors[3])
            drawShortcutLabel(canvas, 283f, 418f, -90f, letterColors[3])
        }

        private fun drawDashedArrow(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int) {
            val dx = x2 - x1
            val dy = y2 - y1
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            if (len < 1f) return
            val ux = dx / len
            val uy = dy / len
            val lineEndX = x2 - ux * 9f
            val lineEndY = y2 - uy * 9f
            dashPaint.color = color
            dashPaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(11f, 9f), 0f)
            canvas.drawLine(x1, y1, lineEndX, lineEndY, dashPaint)
            dashPaint.pathEffect = null

            val px = -uy
            val py = ux
            fill.color = color
            path.reset()
            path.moveTo(x2, y2)
            path.lineTo(x2 - ux * 11f + px * 5f, y2 - uy * 11f + py * 5f)
            path.lineTo(x2 - ux * 11f - px * 5f, y2 - uy * 11f - py * 5f)
            path.close()
            canvas.drawPath(path, fill)
        }

        private fun drawShortcutLabel(canvas: Canvas, cx: Float, cy: Float, rotation: Float, color: Int) {
            canvas.save()
            canvas.rotate(rotation, cx, cy)
            textPaint.color = color
            textPaint.textSize = 16f
            canvas.drawText(I18n.tr(context, "加油站"), cx, cy, textPaint)
            canvas.restore()
        }

        private fun drawTrackLetters(canvas: Canvas) {
            textPaint.textSize = 27f
            for ((idx, ch) in trackLetters) {
                val colorId = when (idx) {
                    in 0..49 -> {
                        // 字母颜色按所在格/块归属，而不是圆点本身
                        when (idx) {
                            0 -> 0; 2 -> 2; 4 -> 0; 7 -> 3; 10 -> 2; 13 -> 1; 15 -> 3
                            17 -> 1; 20 -> 0; 23 -> 3; 26 -> 2; 28 -> 0; 30 -> 2; 33 -> 1
                            36 -> 0; 39 -> 3; 41 -> 1; 43 -> 3; 46 -> 2; else -> 1
                        }
                    }
                    else -> 1
                }
                textPaint.color = letterColors[colorId]
                canvas.drawText(ch.toString(), trackX[idx], trackY[idx] + 9.5f, textPaint)
            }
        }

        private fun drawReady(canvas: Canvas) {
            textPaint.textSize = 18f
            // 绿上左（倒置）
            canvas.save(); canvas.rotate(180f, 92f, 278f)
            textPaint.color = letterColors[1]; canvas.drawText("ready", 92f, 278f, textPaint); canvas.restore()
            // 红上右（倒置）
            canvas.save(); canvas.rotate(180f, 925f, 288f)
            textPaint.color = letterColors[2]; canvas.drawText("ready", 925f, 288f, textPaint); canvas.restore()
            // 橙下左（正向）
            textPaint.color = letterColors[0]; canvas.drawText("ready", 96f, 722f, textPaint)
            // 青下右（正向）
            textPaint.color = letterColors[3]; canvas.drawText("ready", 916f, 722f, textPaint)
        }

        private fun drawAllPlanes(canvas: Canvas) {
            // 基地里的飞机
            for (p in 0 until playerCount) for (k in 0 until 4) {
                if (planes[p][k] == AeroplaneRules.HANGAR) {
                    val (x, y) = hangarSlots[p][k]
                    drawPlane(canvas, x, y, 25f, p, k + 1)
                }
            }
            // 终点里的飞机
            for (p in 0 until playerCount) for (k in 0 until 4) {
                if (planes[p][k] == AeroplaneRules.GOAL) {
                    val (x, y) = goalSlots[p][k]
                    drawPlane(canvas, x, y, 11f, p, k + 1)
                }
            }
            // 跑道与外圈（统计叠子）
            val byPos = HashMap<Int, MutableList<Pair<Int, Int>>>()
            for (p in 0 until playerCount) for (k in 0 until 4) {
                val pos = planes[p][k]
                if (pos in 0..49) {
                    val abs = AeroplaneRules.absTrackIndex4(p, pos)
                    byPos.getOrPut(abs) { ArrayList() }.add(p to k + 1)
                } else if (pos in AeroplaneRules.RUNWAY_START..AeroplaneRules.RUNWAY_END) {
                    val lane = pos - AeroplaneRules.RUNWAY_START
                    val key = 100 + p * 10 + lane
                    byPos.getOrPut(key) { ArrayList() }.add(p to k + 1)
                }
            }
            for ((key, list) in byPos) {
                val cx: Float
                val cy: Float
                if (key < 100) {
                    cx = trackX[key]; cy = trackY[key]
                } else {
                    val rest = key - 100
                    val p = rest / 10
                    val lane = rest % 10
                    val (x, y) = runwayDots[p][lane]
                    cx = x; cy = y
                }
                val n = list.size
                if (n == 1) {
                    val (p, num) = list[0]
                    drawPlane(canvas, cx, cy, 15f, p, num)
                } else {
                    val rr = if (n <= 2) 9f else 8f
                    val radius = if (n <= 2) 13.5f else 12f
                    for ((i, item) in list.withIndex()) {
                        val ang = (2 * Math.PI * i / n - Math.PI / 2).toFloat()
                        drawPlane(canvas, cx + cos(ang) * rr, cy + sin(ang) * rr, radius, item.first, item.second)
                    }
                }
            }
        }

        private fun drawPlane(canvas: Canvas, cx: Float, cy: Float, r: Float, player: Int, num: Int) {
            if (player == humanColor && hintPlane >= 0 && num - 1 == hintPlane) {
                stroke.color = Color.parseColor("#FFD600")
                stroke.strokeWidth = kotlin.math.max(2.2f, r * 0.24f)
                canvas.drawCircle(cx, cy, r * 1.28f, stroke)
            }
            fill.color = 0x33000000
            canvas.drawCircle(cx + r * 0.08f, cy + r * 0.12f, r * 1.04f, fill)
            fill.color = tokenColors[player]
            canvas.drawCircle(cx, cy, r, fill)
            stroke.color = Color.parseColor("#55301808")
            stroke.strokeWidth = kotlin.math.max(1f, r * 0.12f)
            canvas.drawCircle(cx, cy, r, stroke)
            stroke.color = Color.WHITE
            stroke.strokeWidth = kotlin.math.max(1.2f, r * 0.15f)
            canvas.drawCircle(cx, cy, r * 0.84f, stroke)
            planeText.textSize = r * 1.05f
            planeTextStroke.textSize = r * 1.05f
            planeTextStroke.strokeWidth = kotlin.math.max(1f, r * 0.16f)
            val ty = cy + r * 0.38f
            canvas.drawText(num.toString(), cx, ty, planeTextStroke)
            canvas.drawText(num.toString(), cx, ty, planeText)
        }
    }
}