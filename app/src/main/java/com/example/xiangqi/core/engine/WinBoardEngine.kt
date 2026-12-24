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
 * WinBoard/XBoard 协议引擎（供 Figrid 等 pbrain 系列引擎使用）。
 *
 * 交互流程（App 作为前端）：
 *  - 启动进程后发送 `new` 进入新局。
 *  - [think] 的 position 为“多行命令文本”（由棋种规则层生成，如 force/board 盘面/走子方），
 *    逐行发送后追加 `sd <depth>` 与 `go`，等待引擎输出 `move <坐标>`。
 *
 * 注意：不同 pbrain 引擎的 board/坐标格式略有差异，需真机验证微调。
 */
class WinBoardEngine(
    private val context: Context,
    private val process: EngineProcess,
    private val logTag: String = "WinBoardEngine"
) : GameEngine {

    private var proc: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val lifecycleLock = Mutex()

    @Volatile private var running = false
    @Volatile private var nameStr = "WinBoard"
    @Volatile private var threadsOverride: Int? = null

    @Volatile private var moveDeferred: CompletableDeferred<String>? = null

    override fun isRunning() = running
    override fun engineName() = nameStr
    override fun setThreads(n: Int) { threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors()) }
    private fun currentThreads(): Int =
        threadsOverride ?: (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)

    override suspend fun start() = lifecycleLock.withLock {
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
            send("xboard")
            send("new")
            send("force")
            Log.i(logTag, "WinBoard 引擎已启动")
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
            running = false
        }
    }

    private fun handleLine(raw: String) {
        val line = raw.trim()
        when {
            line.startsWith("move") ->
                moveDeferred?.complete(line.removePrefix("move").trim())
            line.startsWith("#") || line.startsWith("tellall") || line.startsWith("tellopponent") -> { /* 注释/消息，忽略 */ }
        }
    }

    private fun send(cmd: String) {
        synchronized(writeLock) {
            try { toEngine?.apply { write(cmd); newLine(); flush() } } catch (_: Exception) {}
        }
    }

    override suspend fun think(position: String, level: PlayLevel): String? {
        if (!running) return null
        val deferred = CompletableDeferred<String>()
        moveDeferred = deferred
        // 逐行发送局面命令（含空行以结束 board）
        for (line in position.split("\n")) send(line)
        when (level) {
            is PlayLevel.Depth -> send("sd ${level.depth}")
            is PlayLevel.MoveTime -> send("st ${level.millis / 1000}")
        }
        send("go")
        val timeout = when (level) {
            is PlayLevel.Depth -> 5_000L + level.depth * 8_000L
            is PlayLevel.MoveTime -> level.millis + 15_000L
        }
        var result = withTimeoutOrNull(timeout) { deferred.await() }
        if (result == null) {
            send("force")
            result = withTimeoutOrNull(5_000) { deferred.await() }
        }
        if (result == null) Log.w(logTag, "think 未返回 move")
        return result
    }

    override suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (proc == null && !running) return@withContext
            try { send("quit") } catch (_: Exception) {}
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
        try { send("quit") } catch (_: Exception) {}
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
