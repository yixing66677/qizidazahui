package com.example.xiangqi.games.connect4

import android.content.Context
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 四子棋引擎封装：调用 Pascal Pons connect4 完美解算器（每手以独立进程 -w -a 模式运行）。
 * 输入为列号序列（1~7 的字符串），输出 7 列评分；选合法列中评分最高的一列。
 */
class Connect4Engine(private val context: Context) {

    suspend fun bestColumn(history: List<Int>): Int? = withContext(Dispatchers.IO) {
        if (RemoteEngineClient.isEnabled(context)) {
            return@withContext RemoteEngineClient.connect4(context, history)
        }
        val bin = File(context.applicationInfo.nativeLibraryDir, "libconnect4.so")
        if (!bin.exists()) return@withContext null
        var proc: Process? = null
        try {
            proc = ProcessBuilder(bin.absolutePath, "-w", "-a")
                .redirectErrorStream(false)
                .start()
            val seq = history.joinToString("") { (it + 1).toString() }
            proc.outputStream.use { it.write((seq + "\n").toByteArray()) }
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@withContext null
            }
            val text = proc.inputStream.bufferedReader().readText().trim()
            if (text.isEmpty()) return@withContext null
            // 去掉行首回显的着法序列，取最后 7 个评分
            val tokens = text.split(Regex("\\s+"))
            val scoreTokens = tokens.takeLast(7)
            if (scoreTokens.size < 7) return@withContext null
            val scores = IntArray(7) { scoreTokens[it].toIntOrNull() ?: Int.MIN_VALUE }
            val legal = legalColumns(history)
            var best = -1
            var bestScore = Int.MIN_VALUE
            for (c in legal) {
                if (scores[c] > bestScore) {
                    bestScore = scores[c]
                    best = c
                }
            }
            if (best < 0) null else best
        } catch (_: Exception) {
            null
        } finally {
            try { proc?.destroy() } catch (_: Exception) {}
        }
    }

    private fun legalColumns(history: List<Int>): List<Int> {
        val heights = IntArray(7)
        for (c in history) if (c in 0..6) heights[c]++
        return (0..6).filter { heights[it] < 6 }
    }
}