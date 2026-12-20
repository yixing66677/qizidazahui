package com.example.xiangqi.games.connect6

import android.content.Context
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** 六子棋引擎：每手启动一次 Cloudict 进程，输入全部棋子后取 move XXXX（1~2 子）。 */
class Connect6Engine(private val context: Context) {

    private val process = EngineProcess("libcloudict.so", listOf("patterns.in"), "connect6")
    private var prepared = false

    suspend fun bestMoves(
        aiIsBlack: Boolean,
        blackStones: List<Pair<Int, Int>>,
        whiteStones: List<Pair<Int, Int>>
    ): List<Pair<Int, Int>>? = withContext(Dispatchers.IO) {
        if (RemoteEngineClient.isEnabled(context)) {
            return@withContext RemoteEngineClient.connect6(context, aiIsBlack, blackStones, whiteStones)
        }
        var proc: Process? = null
        try {
            if (!prepared) { process.prepare(context); prepared = true }
            proc = process.startProcess()
            val sb = StringBuilder()
            sb.append(if (aiIsBlack) "new black\n" else "new white\n")
            sb.append("depth 3\n")
            blackStones.forEach { (r, c) -> sb.append("black ").append(coord(r, c)).append('\n') }
            whiteStones.forEach { (r, c) -> sb.append("white ").append(coord(r, c)).append('\n') }
            sb.append("next\nquit\n")
            proc.outputStream.use { it.write(sb.toString().toByteArray()) }
            if (!proc.waitFor(12, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@withContext null
            }
            val text = proc.inputStream.bufferedReader().readText()
            // Cloudict 不同版本可能输出 "move ABCD"、"move AB CD"、"move AB,CD" 等格式，统一提取成字母再两两解析
            val m = Regex("(?m)^move\\s+(.+?)\\s*$").find(text) ?: return@withContext null
            val s = m.groupValues[1].filter { it in 'A'..'S' || it in 'a'..'s' }.uppercase()
            val out = ArrayList<Pair<Int, Int>>()
            var i = 0
            while (i + 1 < s.length && out.size < 2) {
                val col = s[i] - 'A'
                val row = s[i + 1] - 'A'
                if (row in 0 until 19 && col in 0 until 19 && out.none { it == (row to col) }) out.add(row to col)
                i += 2
            }
            out.ifEmpty { null }
        } catch (_: Exception) {
            null
        } finally {
            try { proc?.destroy() } catch (_: Exception) {}
        }
    }

    private fun coord(r: Int, c: Int): String = "${'A' + c}${'A' + r}"
}