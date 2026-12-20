package com.example.xiangqi

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 棋谱读写工具类。
 *
 * 采用纯文本格式保存到 filesDir/records 目录，内容包含：
 *  - 起始局面 FEN；
 *  - 走子序列（UCI move 串，空格分隔）。
 *
 * 载入时以起始 FEN 重建棋盘，再按 UCI 序列回放，得到完整局面与历史。
 * 所有文件 IO 在 Dispatchers.IO 协程中执行。
 */
object ChessRecordIO {

    private const val DIR_NAME = "records"
    private const val HEADER = "#XiangqiRecord v1"

    /** 棋谱文件信息（用于“载入对局”列表）。 */
    data class RecordInfo(val fileName: String, val label: String)

    /** 载入结果：起始 FEN + UCI 走法序列。 */
    data class Loaded(val startFen: String, val moves: List<String>)

    private fun recordDir(context: Context): File {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * 保存当前对局。返回保存的文件名。
     * @param startFen 起始局面 FEN。
     * @param uciMoves 本局 UCI 走法序列。
     */
    suspend fun save(context: Context, startFen: String, uciMoves: List<String>): String =
        withContext(Dispatchers.IO) {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "record_$ts.txt"
            val file = File(recordDir(context), fileName)
            file.writeText(buildString {
                appendLine(HEADER)
                appendLine("[FEN] $startFen")
                appendLine("[Moves] ${uciMoves.joinToString(" ")}")
            })
            fileName
        }

    /** 列出全部已保存棋谱（按时间倒序）。 */
    suspend fun listRecords(context: Context): List<RecordInfo> = withContext(Dispatchers.IO) {
        recordDir(context)
            .listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                val ply = f.readLines().firstOrNull { it.startsWith("[Moves]") }
                    ?.substringAfter("[Moves]")?.trim()?.split(Regex("\\s+"))?.count { it.isNotEmpty() }
                    ?: 0
                RecordInfo(f.name, "${f.name}（$ply 步）")
            }
            ?: emptyList()
    }

    /** 载入指定棋谱。文件不存在或格式错误返回 null。 */
    suspend fun load(context: Context, fileName: String): Loaded? = withContext(Dispatchers.IO) {
        val file = File(recordDir(context), fileName)
        if (!file.exists()) return@withContext null
        var fen: String? = null
        var moves: List<String> = emptyList()
        for (line in file.readLines()) {
            when {
                line.startsWith("[FEN]") -> fen = line.substringAfter("[FEN]").trim()
                line.startsWith("[Moves]") ->
                    moves = line.substringAfter("[Moves]").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            }
        }
        if (fen == null) return@withContext null
        Loaded(fen, moves)
    }

    /** 删除指定棋谱。 */
    suspend fun delete(context: Context, fileName: String): Boolean = withContext(Dispatchers.IO) {
        File(recordDir(context), fileName).delete()
    }
}
