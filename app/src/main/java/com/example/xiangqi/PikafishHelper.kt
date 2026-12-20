package com.example.xiangqi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 皮卡鱼（Pikafish）引擎文件管理与进程启动。
 *
 * 关于“可执行位置”的重要说明：
 *  - 从 Android 10（API 29）起，SELinux 禁止 untrusted_app 域执行位于自身数据目录
 *    （app_data_file，如 filesDir）中的原生二进制，即使已 chmod 加 x 位也会报
 *    error=13 Permission denied。
 *  - 因此引擎二进制以“原生库 libpikafish.so”的形式打包在 jniLibs/arm64-v8a 下，
 *    安装时系统会解压到 nativeLibraryDir（该目录允许执行），这也是 DroidFish 等引擎 App 的标准做法。
 *  - 为兼容 Android 8~9（API 26~28，仍允许执行 filesDir），保留“assets 复制 + chmod”作为回退。
 *
 * 职责：
 *  1. 将 NNUE 权重从 assets 复制到 filesDir/engine（nnue 无需执行权限）；
 *  2. 优先使用 nativeLibraryDir/libpikafish.so 作为可执行体；不存在时回退到 assets 复制+chmod；
 *  3. 以引擎目录为工作目录启动进程（保证能读到同目录的 pikafish.nnue）；
 *  4. 关闭进程、释放资源。
 *
 * 开源许可说明：
 *  Pikafish 是基于 Stockfish 的中国象棋引擎，遵循 GNU GPLv3 开源协议。
 *  本项目仅调用其标准 UCI 接口，用于个人学习与自用，不用于商业用途。
 *  请遵守 GPLv3 的相关条款。
 */
object PikafishHelper {

    /** assets 中的引擎可执行文件名（仅用于旧系统回退）。 */
    const val ASSET_BINARY = "Pikafish-Android-arm64-universal"

    /** assets 中的 NNUE 权重文件名。 */
    const val ASSET_NNUE = "pikafish.nnue"

    /** 打包为原生库的引擎文件名（必须 lib 开头、.so 结尾）。 */
    const val NATIVE_LIB_NAME = "libpikafish.so"

    /** 引擎私有目录名（存放 nnue）。 */
    private const val ENGINE_DIR_NAME = "engine"

    /** 引擎工作目录（与 nnue 同目录）。 */
    lateinit var engineDir: File
        private set

    /** 引擎可执行文件（prepare 时解析：优先 nativeLibraryDir，回退 filesDir）。 */
    lateinit var binaryFile: File
        private set

    /** 可执行体来源描述（用于日志与诊断）。 */
    var binarySource: String = ""
        private set

    /** NNUE 权重文件。 */
    val nnueFile: File get() = File(engineDir, ASSET_NNUE)

    /**
     * 准备引擎运行环境：复制 NNUE、解析可执行体。
     * 所有 IO 在 Dispatchers.IO 协程中执行，不阻塞主线程。
     */
    suspend fun prepareEngineFiles(context: android.content.Context): File =
        withContext(Dispatchers.IO) {
            engineDir = File(context.filesDir, ENGINE_DIR_NAME)
            if (!engineDir.exists()) engineDir.mkdirs()

            // NNUE 权重：复制到与引擎同目录（大文件，仅缺失时复制）
            copyAssetIfNeeded(context, ASSET_NNUE, nnueFile)

            // 可执行体：优先使用系统解压到 nativeLibraryDir 的 libpikafish.so
            val native = File(context.applicationInfo.nativeLibraryDir, NATIVE_LIB_NAME)
            if (native.exists()) {
                binaryFile = native
                binarySource = "nativeLibraryDir"
            } else {
                // 回退（旧系统）：从 assets 复制二进制到 filesDir 并 chmod 加执行位
                val fallback = File(engineDir, ASSET_BINARY)
                copyAssetIfNeeded(context, ASSET_BINARY, fallback)
                chmodExecute(fallback)
                binaryFile = fallback
                binarySource = "filesDir(chmod)"
            }

            engineDir
        }

    /** 从 assets 复制单个文件到目标（已存在且非空则跳过，避免每次启动重复拷贝大文件）。 */
    private fun copyAssetIfNeeded(
        context: android.content.Context,
        assetName: String,
        target: File
    ) {
        // 已存在且大小正常则跳过
        if (target.exists() && target.length() > 0L) return

        // 先写入临时文件，成功后原子重命名，避免拷贝中断产生半截文件
        val tmp = File(target.parentFile, target.name + ".tmp")
        context.assets.open(assetName).use { input ->
            tmp.outputStream().use { output ->
                input.copyTo(output, bufferSize = 128 * 1024)
                output.flush()
            }
        }
        if (tmp.renameTo(target)) {
            target.setLastModified(System.currentTimeMillis())
        } else {
            // 重命名失败：直接覆盖式复制
            context.assets.open(assetName).use { input ->
                target.outputStream().use { output -> input.copyTo(output, bufferSize = 128 * 1024) }
            }
            tmp.delete()
        }
    }

    /** 通过 /system/bin/chmod 赋予可执行权限。 */
    private fun chmodExecute(file: File) {
        try {
            val proc = ProcessBuilder("chmod", "755", file.absolutePath)
                .redirectErrorStream(true)
                .start()
            proc.waitFor()
        } catch (e: Exception) {
            // 部分设备可能限制 chmod，交由运行时启动失败时再处理
        }
    }

    /**
     * 启动引擎进程。工作目录设为引擎目录，保证 pikafish.nnue 可被自动/相对路径读取。
     * 合并 stderr 到 stdout，便于统一读取。
     */
    fun startProcess(): Process {
        val pb = ProcessBuilder(binaryFile.absolutePath)
        pb.directory(engineDir)
        pb.redirectErrorStream(true)
        return pb.start()
    }

    /** 强制销毁进程（异常兜底，正常应通过 quit 指令优雅退出）。 */
    fun destroyProcess(process: Process?) {
        try {
            process?.destroy()
        } catch (_: Exception) {
        }
    }
}
