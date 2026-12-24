package com.example.xiangqi.core.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 通用引擎进程与文件管理（各棋种共用）。
 *
 * 可执行体解析策略（沿用中国象棋已验证方案）：
 *  - 优先使用系统随 APK 解压到 nativeLibraryDir 的 `lib<name>.so`（Android 10+ 唯一允许 exec 的位置）；
 *  - 不存在时回退：从 assets 复制二进制到 filesDir 并 chmod（兼容 Android 8~9）。
 * 权重/数据文件从 assets 复制到工作目录 filesDir/<subDir>，进程工作目录设为该目录。
 *
 * @param nativeLibName  jniLibs 中的可执行体文件名，如 "libstockfish.so"
 * @param assetFiles     需要从 assets 复制到工作目录的权重/数据文件名（NNUE/eval.dat/权重gz 等）
 * @param subDirName     filesDir 下的子目录名（按棋种隔离）
 */
class EngineProcess(
    private val nativeLibName: String,
    private val assetFiles: List<String> = emptyList(),
    private val subDirName: String
) {

    lateinit var workDir: File
        private set
    lateinit var binaryFile: File
        private set
    var binarySource: String = ""
        private set

    /** 工作目录下的某文件（如权重）。 */
    fun fileInWork(name: String): File = File(workDir, name)

    suspend fun prepare(context: Context) = withContext(Dispatchers.IO) {
        workDir = File(context.filesDir, subDirName)
        if (!workDir.exists()) workDir.mkdirs()

        // 先解析可执行体，再复制权重/数据文件。
        // x86_64 等缺少本地引擎的架构会先在这里失败，避免白白复制几百 MB 权重后才抛异常。
        val native = File(context.applicationInfo.nativeLibraryDir, nativeLibName)
        if (native.exists()) {
            binaryFile = native
            binarySource = "nativeLibraryDir"
        } else {
            val fallback = File(workDir, nativeLibName)
            EngineAssetCache.copyAssetIfNeeded(context, nativeLibName, fallback)
            chmod(fallback)
            binaryFile = fallback
            binarySource = "filesDir(chmod)"
        }

        // 复制权重/数据文件（覆盖安装 APK 后会自动刷新为新版资产）
        for (asset in assetFiles) {
            EngineAssetCache.copyAssetIfNeeded(context, asset, File(workDir, asset))
        }
    }

    fun startProcess(): Process {
        val pb = ProcessBuilder(binaryFile.absolutePath)
        pb.directory(workDir)
        pb.redirectErrorStream(true)
        return pb.start()
    }

    fun destroyProcess(p: Process?) {
        try { p?.destroy() } catch (_: Exception) {}
    }

    
    private fun chmod(file: File) {
        try {
            ProcessBuilder("chmod", "755", file.absolutePath).redirectErrorStream(true).start().waitFor()
        } catch (_: Exception) {}
    }
}
