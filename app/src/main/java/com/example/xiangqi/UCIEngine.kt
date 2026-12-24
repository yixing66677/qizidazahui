package com.example.xiangqi

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.core.engine.RemoteEngineClient
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * UCI 协议通信类。
 *
 * 通过 stdin/stdout 与皮卡鱼进程收发指令：uci / isready / setoption /
 * position / go / stop / quit。所有 IO 均在协程（Dispatchers.IO）中完成，
 * 绝不阻塞主线程。
 *
 * 引擎进程全局唯一：切换新局时先 [restart]（发送 quit 销毁旧进程再启动新进程），
 * APP 退出时调用 [quit]，防止后台残留进程。
 */
class UCIEngine(private val context: Context) {

    private companion object {
        const val TAG = "PikafishEngine"
    }

    /** x86/x86_64 上改用 Fairy-Stockfish 下中国象棋；ARM64 继续用皮卡鱼。 */
    private val useFairyX86: Boolean = EngineRuntime.isX86()
    private var fairyProcess: EngineProcess? = null

    private var process: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val writeLock = Any()

    /** 序列化引擎生命周期（start/quit/restart），避免并发启动产生多进程。 */
    private val lifecycleLock = Mutex()

    /** 串行化 think，避免并发请求把 bestmove 回调搞混。 */
    private val thinkLock = Mutex()

    /** 用户自定义线程数覆盖（null 表示用默认“全核-1”）。 */
    private var threadsOverride: Int? = null

    @Volatile
    private var running = false

    /** 引擎自报名称（id name）。 */
    @Volatile
    var engineName: String = if (useFairyX86) "Fairy-Stockfish" else "Pikafish"
        private set

    /** 引擎作者信息（id author）。 */
    @Volatile
    var engineAuthor: String = ""
        private set

    // 异步等待点
    @Volatile private var bestmoveDeferred: CompletableDeferred<String>? = null
    @Volatile private var uciokDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var readyokDeferred: CompletableDeferred<Unit>? = null

    /** 引擎进程是否在运行（配置了全局后端地址时视为已就绪）。 */
    fun isRunning(): Boolean = running || RemoteEngineClient.isEnabled(context)

    private fun remoteOn(): Boolean = RemoteEngineClient.isEnabled(context)

    /**
     * 准备文件并启动引擎，完成 UCI 握手（uci→uciok、setoption、isready→readyok）。
     */
    suspend fun startEngine() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn()) {
                running = true
                engineName = "后端 · Pikafish"
                Log.i(TAG, "检测到全局后端地址，跳过本地皮卡鱼，改走后端推理")
                return@withContext
            }
            if (running) return@withContext
            val p = try {
                if (useFairyX86) {
                    val fp = EngineProcess(
                        EngineRuntime.FAIRY_LIB,
                        listOf(EngineRuntime.XIANGQI_NNUE_ASSET),
                        EngineRuntime.XIANGQI_X86_FAIRY_DIR
                    )
                    fp.prepare(context)
                    fairyProcess = fp
                    Log.i(TAG, "准备启动引擎[来源=${fp.binarySource}]: " +
                            "${fp.binaryFile.absolutePath} " +
                            "exists=${fp.binaryFile.exists()} canExec=${fp.binaryFile.canExecute()}")
                    fp.startProcess()
                } else {
                    PikafishHelper.prepareEngineFiles(context)

                    Log.i(TAG, "准备启动引擎[来源=${PikafishHelper.binarySource}]: " +
                            "${PikafishHelper.binaryFile.absolutePath} " +
                            "exists=${PikafishHelper.binaryFile.exists()} canExec=${PikafishHelper.binaryFile.canExecute()}")
                    PikafishHelper.startProcess()
                }
            } catch (e: Exception) {
                // 启动失败（多为 SELinux/权限），保持未运行状态，由上层提示
                fairyProcess = null
                running = false
                Log.e(TAG, "引擎进程启动失败", e)
                return@withContext
            }
            process = p
            toEngine = BufferedWriter(OutputStreamWriter(p.outputStream))
            running = true
            readerJob = scope.launch { readLoop(p) }
            Log.i(TAG, "引擎进程已启动，开始 UCI 握手")

            // 握手
            uciokDeferred = CompletableDeferred()
            sendCommand("uci")
            val uciok = withTimeoutOrNull(15_000) { uciokDeferred?.await() } != null

            // 指定权重与引擎选项
            val threads = currentThreads()
            if (useFairyX86) {
                val fp = fairyProcess
                // 先确定变种，再交给 EvalFile 按文件名前缀选择 xiangqi 专用网络
                sendCommand("setoption name UCI_Variant value xiangqi")
                if (fp != null) {
                    sendCommand("setoption name EvalFile value ${fp.fileInWork(EngineRuntime.XIANGQI_NNUE_ASSET).absolutePath}")
                }
                sendCommand("setoption name Threads value $threads")
                sendCommand("setoption name Hash value 256")
                sendCommand("setoption name MultiPV value $multiPV")
                currentMultiPV = multiPV
                Log.i(TAG, "引擎选项(Fairy x86) Variant=xiangqi Threads=$threads Hash=256MB MultiPV=$multiPV")
            } else {
                // 指定 NNUE 权重文件（与二进制同目录），保证能正确加载评估
                sendCommand("setoption name EvalFile value ${PikafishHelper.nnueFile.absolutePath}")
                // 多线程 + 哈希缓存：提升搜索速度与棋力
                sendCommand("setoption name Threads value $threads")
                sendCommand("setoption name Hash value 512")
                sendCommand("setoption name MultiPV value $multiPV")
                // 皮卡鱼棋规：亚规（世界象棋规则），让引擎自身识别长将/长捉并避免循环违规
                sendCommand("setoption name Repetition Rule value AsianRule")
                sendCommand("setoption name Sixty Move Rule value true")
                currentMultiPV = multiPV
                Log.i(TAG, "引擎选项 Threads=$threads Hash=512MB MultiPV=$multiPV")
            }

            readyokDeferred = CompletableDeferred()
            sendCommand("isready")
            val readyok = withTimeoutOrNull(30_000) { readyokDeferred?.await() } != null
            Log.i(TAG, "握手完成 uciok=$uciok readyok=$readyok name=$engineName")
        }
    }

    /**
     * 引擎搜索线程数：皮卡鱼多线程可显著加速高深度搜索。
     * 取设备可用核心数减 1（给系统与界面留一核，避免卡顿/过热），最多 8。
     */
    private fun defaultThreads(): Int =
        (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)

    /** 设置引擎搜索线程数（需重启引擎后生效）。 */
    fun setThreads(n: Int) {
        threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors())
    }

    /** 当前生效的线程数（用户覆盖优先，否则默认）。 */
    fun currentThreads(): Int = threadsOverride ?: defaultThreads()

    /** 持续读取引擎输出并分发。 */
    private suspend fun readLoop(p: Process) {
        val reader = BufferedReader(InputStreamReader(p.inputStream))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                handleLine(line)
            }
        } catch (_: Exception) {
            // 进程被销毁时读流会抛异常，属正常退出
        } finally {
            if (process === p) {
                running = false
                // 引擎进程意外退出时立刻唤醒等待中的搜索，避免 think 卡到超时
                bestmoveDeferred?.complete("(none)")
            }
        }
    }

    /** 解析引擎输出行。 */
    private fun handleLine(raw: String) {
        val line = raw.trim()
        when {
            line.startsWith("bestmove") -> {
                val mv = line.split(Regex("\\s+")).getOrNull(1) ?: "(none)"
                Log.d(TAG, "收到 bestmove=$mv")
                bestmoveDeferred?.complete(mv)
            }
            line.startsWith("id name") -> engineName = line.removePrefix("id name").trim()
            line.startsWith("id author") -> engineAuthor = line.removePrefix("id author").trim()
            line == "uciok" -> uciokDeferred?.complete(Unit)
            line == "readyok" -> readyokDeferred?.complete(Unit)
            line.startsWith("info") -> collectPv(line)
        }
    }

    /** 从 `info ... multipv N ... pv <uci> ...` 中取出第 N 候选的首着。 */
    private fun collectPv(line: String) {
        val tok = line.split(Regex("\\s+"))
        var multipv = 1
        var pvAt = -1
        var i = 0
        while (i < tok.size) {
            when (tok[i]) {
                "multipv" -> { multipv = tok.getOrNull(i + 1)?.toIntOrNull() ?: multipv; i += 2 }
                "pv" -> { pvAt = i + 1; i = tok.size }
                else -> i++
            }
        }
        val first = tok.getOrNull(pvAt)
        if (first != null && first.length == 4) pvCandidates[multipv] = first
    }

    /** 向引擎写一条指令（线程安全）。 */
    fun sendCommand(cmd: String) {
        synchronized(writeLock) {
            try {
                toEngine?.apply { write(cmd); newLine(); flush() }
            } catch (_: Exception) {
            }
        }
    }

    /** 用户设定的 MultiPV（备选招数量），引擎下次搜索生效。 */
    @Volatile
    var multiPV: Int = 1
        private set

    /** 引擎当前真实生效的 MultiPV，供界面同步显示。 */
    @Volatile
    var currentMultiPV: Int = 1
        private set

    /** 本次搜索从 info 行收集到的各 MultiPV 首着（multipv 序号 → UCI 着法）。 */
    private val pvCandidates = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /** 记录用户设定的 MultiPV（重启引擎后依然生效）。 */
    fun setMultiPVPreference(n: Int) {
        multiPV = n.coerceIn(1, 5)
    }

    /** 设置 MultiPV，实时下发 setoption + isready，无需重启引擎，下一轮搜索即生效。
     *  只改引擎生效值，不动用户设定值（自动临时提升后能正确切回）。 */
    suspend fun setMultiPV(n: Int) = withContext(Dispatchers.IO) {
        val v = n.coerceIn(1, 5)
        if (remoteOn()) { currentMultiPV = v; return@withContext }
        if (!running) { currentMultiPV = v; return@withContext }
        currentMultiPV = v
        val ready = CompletableDeferred<Unit>()
        readyokDeferred = ready
        sendCommand("setoption name MultiPV value $v")
        sendCommand("isready")
        withTimeoutOrNull(10_000) { ready.await() }
    }

    /**
     * 让引擎思考，返回候选着法列表（首个为 bestmove，其后为 MultiPV 备选），失败/超时返回空列表。
     *
     * @param startFen 开局局面 FEN（含让子后的初始排布）。
     * @param moves    自开局起的 UCI 走法序列，交给引擎自行推演，使其掌握完整重复局面历史。
     * @param depth    思考深度（即“电脑水平/提示等级”，不写死）。
     * @param pv       本次搜索的 MultiPV；与引擎当前值不同时先实时下发。
     */
    suspend fun think(startFen: String, moves: List<String>, depth: Int, pv: Int = multiPV): List<String> = thinkLock.withLock {
        if (remoteOn()) {
            return@withLock RemoteEngineClient.pikafish(context, startFen, moves, depth, pv, currentThreads()) ?: emptyList()
        }
        if (!running) return@withLock emptyList()
        if (pv != currentMultiPV) setMultiPV(pv)
        val deferred = CompletableDeferred<String>()
        bestmoveDeferred = deferred
        pvCandidates.clear()

        val pos = StringBuilder("position fen ").append(startFen)
        if (moves.isNotEmpty()) pos.append(" moves ").append(moves.joinToString(" "))
        sendCommand(pos.toString())
        // 电脑水平本质：go depth <depth>
        sendCommand("go depth $depth")

        // 深度越高越耗时，给足超时上限
        val timeout = 5_000L + depth * 8_000L
        var result = withTimeoutOrNull(timeout) { deferred.await() }
        if (result == null) {
            // 超时：请求停止，再等待引擎回吐当前的 bestmove（不抛异常）
            sendCommand("stop")
            result = withTimeoutOrNull(8_000) { deferred.await() }
        }
        // 本次搜索已结束（含失败）：解除等待槽，避免迟到的旧 bestmove 误唤醒下一次搜索
        if (bestmoveDeferred === deferred) bestmoveDeferred = null
        if (result == null) {
            Log.w(TAG, "think 未获得 bestmove: start=$startFen depth=$depth")
            return@withLock emptyList()
        }
        val list = ArrayList<String>(pv + 1)
        list.add(result)
        pvCandidates.toSortedMap().forEach { (_, mv) -> if (mv !in list) list.add(mv) }
        list
    }

    /** 立即停止当前思考（供取消旧局面搜索用）。 */
    fun cancelThink() = stopThinking()

    /** 立即停止当前思考。 */
    fun stopThinking() {
        if (remoteOn()) return
        if (running) sendCommand("stop")
    }

    private fun destroyLocalProcess(proc: Process?) {
        try {
            if (useFairyX86) fairyProcess?.destroyProcess(proc) else PikafishHelper.destroyProcess(proc)
        } catch (_: Exception) {
        }
    }

    /**
     * 优雅退出：发送 quit，等待进程结束，兜底强制销毁。
     * 用于新局重置与 APP 退出，防止后台残留。
     */
    suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn() && process == null) {
                running = false
                return@withContext
            }
            if (process == null && !running) return@withContext
            try {
                sendCommand("quit")
            } catch (_: Exception) {
            }
            bestmoveDeferred?.complete("(none)")
            // 给进程一点时间自行退出
            val exited = withTimeoutOrNull(3_000) {
                while (process?.isAlive == true) delay(50)
                true
            }
            if (exited == null) destroyLocalProcess(process)
            readerJob?.cancel()
            running = false
            process = null
            fairyProcess = null
            toEngine = null
        }
    }

    /** 重启引擎进程（新局切换：先销毁旧进程再启动，保证全局单进程）。 */
    suspend fun restart() {
        quit()
        startEngine()
    }

    /**
     * 同步关闭引擎：发送 quit 指令并强制销毁进程。
     * 用于 Activity.onDestroy（协程作用域已取消，无法再挂起）与“退出程序”，
     * 保证引擎进程一定被销毁、不残留后台。
     */
    fun shutdownSync() {
        if (remoteOn() && process == null) {
            bestmoveDeferred?.complete("(none)")
            running = false
            process = null
            fairyProcess = null
            toEngine = null
            return
        }
        try {
            sendCommand("quit")
        } catch (_: Exception) {
        }
        bestmoveDeferred?.complete("(none)")
        readerJob?.cancel()
        destroyLocalProcess(process)
        running = false
        process = null
        fairyProcess = null
        toEngine = null
    }

    /** 释放协程作用域（Activity 销毁时调用）。 */
    fun destroyScope() {
        scope.cancel()
    }
}
