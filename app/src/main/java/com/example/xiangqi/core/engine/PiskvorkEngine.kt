package com.example.xiangqi.core.engine

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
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
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Piskvork 协议引擎（供 Rapfi 等 pbrain 五子棋引擎使用）。
 *
 * 关键：Piskvork 必须先发 `START 15` 初始化，之后才能 `BEGIN`（引擎先手）/
 * `BOARD`（设置局面）/ `TURN x,y`（对手一手，引擎回应）。乱序会返回 UNKNOWN。
 *
 * 与 UCI 一样用 ProcessBuilder 持续会话 + reader 实时逐行读 stdout；
 * 走法行按坐标格式（如 "7,7" 或 "h8"）识别。每行都写 logcat 便于真机校准。
 */
class PiskvorkEngine(
    private val context: Context,
    private val process: EngineProcess,
    private val logTag: String = "PiskvorkEngine"
) : GameEngine {

    private var proc: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val lifecycleLock = Mutex()
    private val thinkLock = Mutex()

    @Volatile private var running = false
    @Volatile private var nameStr = "Rapfi"
    @Volatile private var threadsOverride: Int? = null
    /** Rapfi 规则：0=自由五子棋，1=标准五子棋，2=连珠。 */
    @Volatile private var ruleForThink: Int = 0
    fun setRule(rule: Int) { ruleForThink = rule.coerceIn(0, 2) }

    @Volatile private var okDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var moveDeferred: CompletableDeferred<String>? = null
    private val moveLog = java.util.concurrent.CopyOnWriteArrayList<String>()

    private val moveRegex = Regex("^(\\d{1,2}),\\s*(\\d{1,2})$|^[a-zA-Z]\\d{1,2}$")

    private fun remoteOn(): Boolean = RemoteEngineClient.isEnabled(context)

    override fun isRunning() = running || remoteOn()
    override fun engineName() = nameStr
    override fun setThreads(n: Int) { threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors()) }
    fun currentThreads(): Int = threadsOverride ?: (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)

    override suspend fun start() = lifecycleLock.withLock {
        if (remoteOn()) {
            running = true
            nameStr = "后端 · Rapfi"
            Log.i(logTag, "检测到全局后端地址，跳过本地 Rapfi，改走后端推理")
            return@withLock
        }
        withContext(Dispatchers.IO) {
            if (running) return@withContext
            val p = try {
                process.prepare(context)
                process.startProcess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                running = false
                proc = null
                toEngine = null
                Log.e(logTag, "引擎进程启动失败", e)
                return@withContext
            }
            proc = p
            toEngine = BufferedWriter(OutputStreamWriter(p.outputStream))
            running = true
            readerJob = scope.launch { readLoop(p) }
            // 初始化：START 15，等待 OK
            okDeferred = CompletableDeferred()
            send("START 15")
            val ok = withTimeoutOrNull(10_000) { okDeferred?.await() } != null
            Log.i(logTag, "START 15 完成 ok=$ok")
        }
    }

    private suspend fun readLoop(p: Process) {
        val reader = BufferedReader(InputStreamReader(p.inputStream))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                handleLine(line)
            }
        } catch (_: Exception) {
        } finally {
            if (proc === p) running = false
        }
    }

    private fun handleLine(raw: String) {
        val line = raw.trim()
        if (line.isEmpty()) return
        Log.i(logTag, "engine< $line")
        when {
            line == "OK" -> okDeferred?.complete(Unit)
            line.startsWith("MESSAGE") -> { /* 配置信息，忽略 */ }
            line.startsWith("UNKNOWN") || line.startsWith("ERROR") -> { /* 错误，忽略 */ }
            moveRegex.matches(line) -> {
                moveLog.add(line)
                moveDeferred?.complete(line)
            }
        }
    }

    private fun send(cmd: String) {
        synchronized(writeLock) {
            try { toEngine?.apply { write(cmd); newLine(); flush() } } catch (_: Exception) {}
        }
    }

    /**
     * 让引擎走一手。position 为 BOARD 命令块（当前精确局面 + DONE）。
     * 引擎进程常驻（start 已发 START 15），这里只发 timeout_turn + BOARD...DONE，
     * 引擎 reset_board 重摆并回一手；不重放、不分叉、不重启。
     */
    override suspend fun think(position: String, level: PlayLevel): String? = thinkLock.withLock {
        if (remoteOn()) {
            return@withLock RemoteEngineClient.rapfi(context, position, ruleForThink, level)
        }
        if (!running) return@withLock null
        val deferred = CompletableDeferred<String>()
        moveLog.clear()
        moveDeferred = deferred
        // 每手时间预算（timeout_turn 毫秒）
        val ms = when (level) {
            is PlayLevel.MoveTime -> level.millis
            is PlayLevel.Depth -> 2000L
        }
        send("INFO timeout_turn $ms")
        send("INFO THREAD_NUM ${currentThreads()}")
        // 规则必须在 BOARD 之前发送；规则改变时引擎会自行清空局面与置换表
        send("INFO RULE $ruleForThink")
        for (line in position.split("\n")) {
            if (line.isNotEmpty()) send(line)
        }
        val timeout = ms + 15_000L
        val first = withTimeoutOrNull(timeout) { deferred.await() }
        if (first == null) {
            Log.w(logTag, "think 未返回走法")
            return@withLock null
        }
        return@withLock (moveLog.lastOrNull() ?: first)
    }

    override suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn() && proc == null) {
                running = false
                return@withContext
            }
            if (proc == null && !running) return@withContext
            try { send("ENDGAME"); send("EXIT") } catch (_: Exception) {}
            moveDeferred?.complete("")
            val exited = withTimeoutOrNull(3_000) {
                while (proc?.isAlive == true) delay(50)
                true
            }
            if (exited == null) process.destroyProcess(proc)
            readerJob?.cancel()
            running = false
            proc = null
            toEngine = null
        }
    }

    override suspend fun restart() {
        quit()
        start()
    }

    override fun shutdownSync() {
        if (remoteOn() && proc == null) {
            moveDeferred?.complete("")
            running = false
            return
        }
        try { send("EXIT") } catch (_: Exception) {}
        moveDeferred?.complete("")
        readerJob?.cancel()
        process.destroyProcess(proc)
        running = false
        proc = null
        toEngine = null
    }

    fun destroyScope() {
        scope.cancel()
    }
}
