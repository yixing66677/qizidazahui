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
 * Edax 引擎（黑白棋），使用 `-edax` 原生交互协议。
 *
 * 说明：这个 build 的 `-xboard` 模式异常（会吐将棋式 P@f5），故用 `-edax` 协议。
 * 启动：`edax -edax -n <threads> -q -book-usage off -eval-file <workDir>/eval.dat`，工作目录含 data/eval.dat。
 * 走子：think 的 position 为命令块（`init` + `play <历史手>` + `go`），引擎回 `Edax plays <坐标>`。
 * 每手时间用交互命令 `move-time <秒>` 控制。
 */
class EdaxEngine(
    private val context: Context,
    private val process: EngineProcess,
    private val logTag: String = "EdaxEngine"
) : GameEngine {

    private var proc: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val lifecycleLock = Mutex()
    private val thinkLock = Mutex()

    @Volatile private var running = false
    @Volatile private var nameStr = "Edax"
    @Volatile private var threadsOverride: Int? = null

    @Volatile private var moveDeferred: CompletableDeferred<String>? = null

    private fun remoteOn(): Boolean = RemoteEngineClient.isEnabled(context)

    override fun isRunning() = running || remoteOn()
    override fun engineName() = nameStr
    override fun setThreads(n: Int) { threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors()) }
    fun currentThreads(): Int =
        threadsOverride ?: (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)

    override suspend fun start() = lifecycleLock.withLock {
        if (remoteOn()) {
            running = true
            nameStr = "后端 · Edax"
            Log.i(logTag, "检测到全局后端地址，跳过本地 Edax，改走后端推理")
            return@withLock
        }
        withContext(Dispatchers.IO) {
            if (running) return@withContext
            val p = try {
                process.prepare(context)
                val evalPath = process.fileInWork("eval.dat").absolutePath
                val cmd = listOf(
                    process.binaryFile.absolutePath,
                    "-edax", "-n", currentThreads().toString(), "-q",
                    "-book-usage", "off", "-eval-file", evalPath
                )
                ProcessBuilder(cmd).directory(process.workDir).redirectErrorStream(true).start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                running = false
                proc = null
                toEngine = null
                Log.e(logTag, "Edax 启动失败", e)
                return@withContext
            }
            proc = p
            toEngine = BufferedWriter(OutputStreamWriter(p.outputStream))
            running = true
            readerJob = scope.launch { readLoop(p) }
            Log.i(logTag, "Edax 已启动 threads=${currentThreads()}")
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
        if (line.startsWith("Edax plays")) {
            val mv = line.substringAfter("Edax plays").trim()
            Log.i(logTag, "engine< $line")
            if (mv.isNotEmpty()) moveDeferred?.complete(mv)
        }
        // ">" 提示符、DEBUG、其它忽略
    }

    private fun send(cmd: String) {
        synchronized(writeLock) {
            try { toEngine?.apply { write(cmd); newLine(); flush() } } catch (_: Exception) {}
        }
    }

    override suspend fun think(position: String, level: PlayLevel): String? = thinkLock.withLock {
        if (remoteOn()) {
            return@withLock RemoteEngineClient.edax(context, position, level)
        }
        if (!running) return@withLock null
        val deferred = CompletableDeferred<String>()
        moveDeferred = deferred
        val sec = when (level) {
            is PlayLevel.MoveTime -> (level.millis / 1000L).coerceIn(1, 60).toInt()
            is PlayLevel.Depth -> 2
        }
        send("move-time $sec")
        for (line in position.split("\n")) {
            if (line.isNotEmpty()) send(line)
        }
        val timeout = sec * 1000L + 15_000L
        val result = withTimeoutOrNull(timeout) { deferred.await() }
        if (result == null) Log.w(logTag, "think 未返回走法")
        result
    }

    override suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn() && proc == null) {
                running = false
                return@withContext
            }
            if (proc == null && !running) return@withContext
            try { send("quit") } catch (_: Exception) {}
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
        try { send("quit") } catch (_: Exception) {}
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
