package com.example.xiangqi.online

import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow
import com.example.xiangqi.OnlineMenuAction
import com.example.xiangqi.R
import com.example.xiangqi.i18n.I18nAlertDialog
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.labelForDepth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Random

/**
 * 联机对局通用控制器：
 *  - 快照棋种（中国象棋/国际象棋/将棋/五子棋）：每次有效走子保存并广播整局快照，悔棋回滚快照栈；
 *  - 围棋：按动作同步（落子/停一手/标记死子/确认死子/恢复/悔棋步数）；
 *  - 统一处理提示申请、悔棋申请、新局申请、聊天、投降、退出与断线。
 */
class OnlineGameController(
    private val activity: AppCompatActivity,
    private val dialogs: DialogManager,
    private val kind: OnlineGame,
    initialFirst: Boolean,
    private val getHintDepth: () -> Int,
    private val setHintDepth: (Int) -> Unit,
    private val getState: () -> String,
    private val applySnapshot: (String) -> Unit,
    private val afterSnapshotApplied: () -> Unit,
    private val isMyTurn: () -> Boolean,
    private val canUndo: () -> Boolean,
    private val performHint: () -> Unit,
    /** ARM 端替 x86 对手计算提示：只计算并返回着法串，不落子；失败返回 null。 */
    private val computeSharedHint: (suspend (Int) -> String?)? = null,
    private val performUndoSteps: (Int) -> Unit,
    private val resumeDeadPhase: () -> Unit,
    private val isDeadPhase: () -> Boolean,
    private val resetGame: (hintDepth: Int, myFirst: Boolean) -> Unit,
    private val flipBoard: () -> Unit,
    private val showRecord: () -> Unit,
    private val showAbout: () -> Unit,
    private val exitApp: () -> Unit,
    private val onLeaveMatch: () -> Unit = { activity.finish() },
    private val applyGoPlay: (Int, Int) -> Unit = { _, _ -> },
    private val applyGoPass: () -> Unit = {},
    private val applyGoToggleDead: (Int, Int) -> Unit = { _, _ -> },
    private val applyGoConfirmDead: (Boolean) -> Unit = {}
) : OnlineListener {

    var meFirst: Boolean = initialFirst
        private set

    private var ended = false
    private var disposed = false
    private var awaitingUndoId: Int? = null
    private var awaitingHintId: Int? = null
    private var awaitingNewGameId: Int? = null
    private var awaitingRemoteAiHintId: Int? = null
    private var remoteAiHintDeferred: CompletableDeferred<String?>? = null
    private var peerAiHintBusy = false
    private var peerAiHintJob: Job? = null
    private var pendingNewDepth = 0
    private val snapshotHistory = ArrayList<String>()
    private val requestDialogs = ArrayList<AlertDialog>()

    private var chatDialog: AlertDialog? = null
    private var chatTextView: TextView? = null
    private var chatScroll: ScrollView? = null
    private var chatInput: EditText? = null

    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    fun start() {
        if (kind != OnlineGame.GO) resetStateHistory()
        OnlineSession.attachListener(this)
        activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (disposed) return
                if (dialogs.back()) return
                confirmLeave()
            }
        })
    }

    fun dispose() {
        disposed = true
        cancelRemoteAiHint()
        OnlineSession.clearListener(this)
        for (d in requestDialogs.toList()) {
            try { d.dismiss() } catch (_: Exception) {}
        }
        requestDialogs.clear()
        try { chatDialog?.dismiss() } catch (_: Exception) {}
        chatDialog = null
        chatTextView = null
        chatScroll = null
        chatInput = null
    }

    fun isEnded(): Boolean = ended
    fun markEnded() { ended = true }
    fun isBusyWaiting(): Boolean =
        awaitingUndoId != null || awaitingHintId != null || awaitingNewGameId != null ||
            awaitingRemoteAiHintId != null

    private fun toast(msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    // ---------------- 状态同步（快照棋种） ----------------

    fun resetStateHistory() {
        if (kind == OnlineGame.GO) return
        snapshotHistory.clear()
        snapshotHistory.add(getState())
    }

    /** 本地有效走子后调用：追加快照并广播。 */
    fun onLocalStateChanged() {
        if (kind == OnlineGame.GO) return
        val s = getState()
        snapshotHistory.add(s)
        OnlineSession.sendState(snapshotHistory.size - 1, s)
    }

    /** 围棋本地动作发送（落子/停一手/标记死子等）。 */
    fun sendGoAction(action: String, r: Int = 0, c: Int = 0, steps: Int = 0) {
        OnlineSession.sendGoAction(action, r, c, meFirst, steps)
    }

    override fun onState(idx: Int, state: String) {
        if (disposed || kind == OnlineGame.GO || state.isEmpty()) return
        while (snapshotHistory.size > idx) snapshotHistory.removeAt(snapshotHistory.size - 1)
        if (snapshotHistory.size == idx) snapshotHistory.add(state)
        else if (idx < snapshotHistory.size) snapshotHistory[idx] = state
        ended = false
        applySnapshot(state)
        afterSnapshotApplied()
    }

    override fun onGoAction(action: String, r: Int, c: Int, senderFirst: Boolean, steps: Int) {
        if (disposed || kind != OnlineGame.GO) return
        when (action) {
            "play" -> applyGoPlay(r, c)
            "pass" -> applyGoPass()
            "toggle_dead" -> applyGoToggleDead(r, c)
            "confirm_dead" -> applyGoConfirmDead(senderFirst)
            "resume_dead" -> resumeDeadPhase()
            "undo" -> performUndoSteps(steps.coerceAtLeast(1))
        }
    }

    // ---------------- 提示 / 悔棋 / 新局申请 ----------------

    fun requestHint() {
        if (disposed) return
        if (ended) { toast("本局已结束，可点击新局再来一盘"); return }
        if (isBusyWaiting()) { toast("正在等待对手回应…"); return }
        if (!isMyTurn()) { toast("还没轮到你走棋"); return }
        val label = labelForDepth(activity, getHintDepth())
        awaitingHintId = OnlineSession.requestHint(label)
        toast("已向对手请求提示（$label），等待允许…")
    }

    fun requestUndo() {
        if (disposed) return
        if (ended) { toast("本局已结束，可点击新局再来一盘"); return }
        if (isBusyWaiting()) { toast("正在等待对手回应…"); return }
        if (!(kind == OnlineGame.GO && isDeadPhase()) && !canUndo()) { toast("没有可悔的棋"); return }
        awaitingUndoId = OnlineSession.requestUndo()
        toast("已向对手请求悔棋，等待允许…")
    }

    fun requestNewGame(depth: Int, label: String) {
        if (disposed) return
        if (isBusyWaiting()) { toast("正在等待对手回应…"); return }
        pendingNewDepth = depth
        awaitingNewGameId = OnlineSession.requestNewGame(depth, label)
        toast("已向对手发送新局请求（提示等级：$label），等待允许…")
    }

    override fun onUndoRequest(id: Int) {
        if (disposed) { OnlineSession.answerUndo(id, false); return }
        if (ended || isBusyWaiting()) {
            OnlineSession.answerUndo(id, false)
            return
        }
        showRequestDialog("悔棋请求", "对手想悔棋，是否允许？") { allow ->
            OnlineSession.answerUndo(id, allow)
            toast(if (allow) "已同意对手悔棋" else "已拒绝对手的悔棋请求")
        }
    }

    override fun onHintRequest(id: Int, levelLabel: String) {
        if (disposed) { OnlineSession.answerHint(id, false); return }
        if (ended || isBusyWaiting()) {
            OnlineSession.answerHint(id, false)
            return
        }
        val label = levelLabel.ifBlank { "未知等级" }
        showRequestDialog("提示请求", "对手想使用提示（${label}），是否允许？") { allow ->
            OnlineSession.answerHint(id, allow)
            toast(if (allow) "已同意对手使用提示" else "已拒绝对手的提示请求")
        }
    }

    override fun onNewGameRequest(id: Int, depth: Int, label: String) {
        if (disposed) { OnlineSession.answerNewGame(id, false); return }
        if (isBusyWaiting()) {
            OnlineSession.answerNewGame(id, false)
            return
        }
        val text = "对手想开始新局（提示等级：${label.ifBlank { labelForDepth(activity, depth) }}），是否允许？"
        showRequestDialog("新局请求", text) { allow ->
            OnlineSession.answerNewGame(id, allow)
            if (!allow) toast("已拒绝对手的新局请求")
        }
    }

    override fun onUndoAnswer(id: Int, allow: Boolean) {
        if (disposed || awaitingUndoId != id) return
        awaitingUndoId = null
        if (!allow) { toast("对手拒绝了悔棋请求"); return }
        toast("对手同意了悔棋")
        executeLocalUndo()
    }

    override fun onHintAnswer(id: Int, allow: Boolean) {
        if (disposed || awaitingHintId != id) return
        awaitingHintId = null
        if (!allow) { toast("对手拒绝了提示请求"); return }
        toast("对手同意使用提示")
        performHint()
    }

    // ---------------- ARM / x86 联机 AI 共享 ----------------

    /**
     * x86 端调用：满足“本机 x86 开关开启 + 对端 ARM 开关允许”时请求对端代算提示。
     * 未满足条件、对端拒绝/失败/超时/断线都返回 null，由调用方安全回退本地或内置 AI。
     */
    suspend fun requestRemoteAiHint(): String? {
        if (disposed || ended) return null
        if (!OnlineSession.connected || !OnlineSession.canUsePeerAi()) return null
        if (awaitingRemoteAiHintId != null) return null
        val id = OnlineSession.requestAiHint(kind.id, getHintDepth())
        val deferred = CompletableDeferred<String?>()
        awaitingRemoteAiHintId = id
        remoteAiHintDeferred = deferred
        return try {
            withTimeoutOrNull(REMOTE_AI_HINT_TIMEOUT_MS) { deferred.await() }
        } finally {
            if (awaitingRemoteAiHintId == id) {
                awaitingRemoteAiHintId = null
                remoteAiHintDeferred = null
            }
        }
    }

    /** 取消未返回的远端提示请求，并中止正在替对端计算的任务。 */
    fun cancelRemoteAiHint() {
        val id = awaitingRemoteAiHintId
        awaitingRemoteAiHintId = null
        val deferred = remoteAiHintDeferred
        remoteAiHintDeferred = null
        if (id != null) deferred?.complete(null)
        peerAiHintJob?.cancel()
        peerAiHintJob = null
        peerAiHintBusy = false
    }

    override fun onPeerAiHintAnswer(id: Int, ok: Boolean, move: String) {
        if (disposed || id != awaitingRemoteAiHintId) return
        val deferred = remoteAiHintDeferred
        awaitingRemoteAiHintId = null
        remoteAiHintDeferred = null
        val result = if (ok) move.trim().ifEmpty { null } else null
        deferred?.complete(result)
    }

    override fun onPeerAiHintRequest(id: Int, gameId: String, depth: Int) {
        if (disposed || ended || kind.id != gameId || !OnlineSession.canShareAiWithPeer()) {
            OnlineSession.answerAiHint(id, false, null)
            return
        }
        val calc = computeSharedHint
        if (calc == null || peerAiHintBusy) {
            OnlineSession.answerAiHint(id, false, null)
            return
        }
        peerAiHintBusy = true
        toast("对方 x86 玩家请求使用本机 AI 计算提示…")
        peerAiHintJob = activity.lifecycleScope.launch {
            var move: String? = null
            try {
                move = calc(depth.coerceIn(1, 32))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                move = null
            } finally {
                peerAiHintBusy = false
                peerAiHintJob = null
                if (!disposed && OnlineSession.connected) {
                    OnlineSession.answerAiHint(id, move != null, move)
                }
            }
            if (!disposed) toast(if (move != null) "已向对方返回本机 AI 提示" else "本机 AI 未能给出提示")
        }
    }

    override fun onNewGameAnswer(id: Int, allow: Boolean) {
        if (disposed || awaitingNewGameId != id) return
        awaitingNewGameId = null
        if (!allow) { toast("对手拒绝了新局请求"); return }
        startNewGameAsRequester(pendingNewDepth)
    }

    override fun onNewGameStart(depth: Int, requesterFirst: Boolean) {
        if (disposed) return
        cancelRemoteAiHint()
        awaitingUndoId = null
        awaitingHintId = null
        awaitingNewGameId = null
        val myFirst = !requesterFirst
        meFirst = myFirst
        ended = false
        setHintDepth(depth)
        resetGame(depth, myFirst)
        if (kind != OnlineGame.GO) resetStateHistory()
        toast("新局开始，你执${if (myFirst) "先手" else "后手"}")
    }

    private fun startNewGameAsRequester(depth: Int) {
        cancelRemoteAiHint()
        val requesterFirst = Random().nextBoolean()
        awaitingUndoId = null
        awaitingHintId = null
        meFirst = requesterFirst
        ended = false
        setHintDepth(depth)
        resetGame(depth, requesterFirst)
        if (kind != OnlineGame.GO) resetStateHistory()
        OnlineSession.sendNewGameStart(depth, requesterFirst)
        toast("新局开始，你执${if (requesterFirst) "先手" else "后手"}")
    }

    private fun executeLocalUndo() {
        if (kind == OnlineGame.GO) {
            if (isDeadPhase()) {
                sendGoAction("resume_dead")
                resumeDeadPhase()
                return
            }
            val steps = if (isMyTurn()) 2 else 1
            performUndoSteps(steps)
            sendGoAction("undo", steps = steps)
            return
        }
        if (snapshotHistory.size <= 1) { toast("没有可悔的棋"); return }
        val cur = snapshotHistory.size - 1
        val steps = if (isMyTurn()) 2 else 1
        val target = (cur - steps).coerceAtLeast(0)
        val state = snapshotHistory[target]
        while (snapshotHistory.size > target + 1) snapshotHistory.removeAt(snapshotHistory.size - 1)
        ended = false
        applySnapshot(state)
        afterSnapshotApplied()
        OnlineSession.sendState(target, state)
    }

    // ---------------- 聊天 / 投降 / 断线 ----------------

    override fun onChat(text: String) {
        if (disposed) return
        if (chatDialog?.isShowing == true) refreshChatView() else toast("对手：$text")
    }

    override fun onResign(fromMe: Boolean) {
        if (disposed) return
        ended = true
        cancelPendingRequests()
        val msg = if (fromMe) "你已认输，对手获胜" else "对手认输，你获胜"
        showInfoDialog("对局结束", msg)
    }

    override fun onPeerLeft() {
        if (disposed) return
        ended = true
        cancelPendingRequests()
        val d = I18nAlertDialog.Builder(activity)
            .setTitle("对手已断开连接")
            .setMessage("当前联机对局已结束。")
            .setCancelable(false)
            .setPositiveButton("返回主菜单") { _, _ ->
                OnlineSession.close()
                activity.finish()
            }
            .show()
        requestDialogs.add(d)
        d.setOnDismissListener { requestDialogs.remove(d) }
    }

    override fun onNetError(message: String) {
        if (!disposed) toast(message)
    }

    // ---------------- 菜单 / 新局 / 设置 ----------------

    fun showMenu() {
        dialogs.showOnlineMenuPanel { action ->
            when (action) {
                OnlineMenuAction.FLIP -> flipBoard()
                OnlineMenuAction.RECORD -> showRecord()
                OnlineMenuAction.SYSTEM -> showSettingsPanel()
                OnlineMenuAction.ABOUT -> showAbout()
                OnlineMenuAction.SURRENDER -> confirmSurrender()
                OnlineMenuAction.CHAT -> showChatDialog()
                OnlineMenuAction.EXIT -> confirmExit()
            }
        }
    }

    private fun hintRow(depth: Int) = OptionRow(
        label = "提示等级",
        isLevel = true,
        levelDepth = depth,
        levelLabel = labelForDepth(activity, depth)
    )

    fun showSettingsPanel() {
        val row = hintRow(getHintDepth())
        dialogs.showOptionPanel("系统设置", listOf(row)) { rows ->
            val depth = rows[0].levelDepth
            setHintDepth(depth)
            toast("提示等级已设为 ${labelForDepth(activity, depth)}")
        }
    }

    fun showNewGamePanel() {
        if (isBusyWaiting()) { toast("正在等待对手回应…"); return }
        val row = hintRow(getHintDepth())
        dialogs.showOptionPanel("新局（联机）", listOf(row)) { rows ->
            val depth = rows[0].levelDepth
            requestNewGame(depth, labelForDepth(activity, depth))
        }
    }

    fun confirmLeave() {
        if (ended) {
            OnlineSession.close()
            onLeaveMatch()
            return
        }
        I18nAlertDialog.Builder(activity)
            .setTitle("离开对局")
            .setMessage("离开将断开当前联机对局，确定返回主菜单吗？")
            .setPositiveButton("离开") { _, _ ->
                OnlineSession.close()
                onLeaveMatch()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmSurrender() {
        if (ended) { toast("本局已结束"); return }
        I18nAlertDialog.Builder(activity)
            .setTitle("投降")
            .setMessage("确定认输吗？")
            .setPositiveButton("认输") { _, _ -> OnlineSession.sendResign() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmExit() {
        I18nAlertDialog.Builder(activity)
            .setTitle("退出程序")
            .setMessage("退出将断开当前联机对局，确定退出程序吗？")
            .setPositiveButton("退出") { _, _ ->
                OnlineSession.close()
                exitApp()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun cancelPendingRequests() {
        cancelRemoteAiHint()
        awaitingUndoId = null
        awaitingHintId = null
        awaitingNewGameId = null
        for (d in requestDialogs.toList()) {
            try { d.dismiss() } catch (_: Exception) {}
        }
        requestDialogs.clear()
    }

    private fun showRequestDialog(title: String, message: String, onAnswer: (Boolean) -> Unit) {
        if (disposed || activity.isFinishing) {
            onAnswer(false)
            return
        }
        val dialog = I18nAlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("允许") { d, _ ->
                d.dismiss()
                onAnswer(true)
            }
            .setNegativeButton("拒绝") { d, _ ->
                d.dismiss()
                onAnswer(false)
            }
            .show()
        requestDialogs.add(dialog)
        dialog.setOnDismissListener { requestDialogs.remove(dialog) }
    }

    private fun showInfoDialog(title: String, message: String) {
        val dialog = I18nAlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setCancelable(true)
            .setPositiveButton("确定", null)
            .show()
        requestDialogs.add(dialog)
        dialog.setOnDismissListener { requestDialogs.remove(dialog) }
    }

    // ---------------- 聊天界面 ----------------

    private fun showChatDialog() {
        val ctx = activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        }
        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260f))
        }
        val tv = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
        }
        scroll.addView(tv)

        val input = EditText(ctx).apply {
            hint = "输入消息…"
            setHintTextColor(0xFFAAAAAA.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 3
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }
        val sendBtn = actionButton("发送") {
            val text = input.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                OnlineSession.sendChat(text)
                input.setText("")
                refreshChatView()
            }
        }
        val closeBtn = actionButton("关闭") { }
        (closeBtn.layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8f)
        btnRow.addView(sendBtn)
        btnRow.addView(closeBtn)

        root.addView(scroll)
        root.addView(input)
        root.addView(btnRow)

        val dialog = I18nAlertDialog.Builder(ctx)
            .setTitle("聊天")
            .setView(root)
            .setCancelable(true)
            .create()
        closeBtn.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            chatDialog = null
            chatTextView = null
            chatScroll = null
            chatInput = null
        }
        chatDialog = dialog
        chatTextView = tv
        chatScroll = scroll
        chatInput = input
        refreshChatView()
        dialog.show()
    }

    private fun actionButton(label: String, onClick: () -> Unit): TextView = TextView(activity).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setBackgroundResource(R.drawable.btn_action)
        setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun refreshChatView() {
        val tv = chatTextView ?: return
        val scroll = chatScroll ?: return
        val text = if (OnlineSession.chatLog.isEmpty()) "还没有聊天消息" else
            OnlineSession.chatLog.joinToString("\n") {
                "${if (it.fromMe) "我" else "对手"}（${it.time}）：${it.text}"
            }
        tv.text = text
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    companion object {
        private const val REMOTE_AI_HINT_TIMEOUT_MS = 300_000L
    }
}