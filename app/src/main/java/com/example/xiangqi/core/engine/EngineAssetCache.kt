package com.example.xiangqi.core.engine

import android.content.Context
import java.io.File

/**
 * 引擎权重/数据资产的本地缓存管理。
 *
 * 旧逻辑只要 filesDir 下目标文件“存在且非空”就跳过复制，导致覆盖安装 APK 后，
 * 旧版本留下的权重永远不会被新 APK 里的新版权重替换。
 *
 * 这里给每个复制出来的资产附带一个标记文件，记录“APK 最后更新时间 + 资产名”。
 * 同一次安装内直接跳过；一旦覆盖安装新 APK（lastUpdateTime 变化），自动原子重拷。
 */
internal object EngineAssetCache {

    @Suppress("DEPRECATION")
    private fun packageUpdateStamp(context: Context): Long {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * 从 assets 复制资产到目标位置。
     * - 目标已存在且属于当前 APK 版本时直接跳过；
     * - 否则先写临时文件再重命名，避免拷贝中断留下半截权重；
     * - 复制成功后写入版本标记。
     */
    fun copyAssetIfNeeded(context: Context, assetName: String, target: File) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()

        val stampFile = File(target.parentFile, target.name + ".asset-stamp")
        val expectedStamp = "${packageUpdateStamp(context)}:$assetName"
        val cachedStamp = if (stampFile.exists()) {
            runCatching { stampFile.readText() }.getOrNull()
        } else {
            null
        }
        if (target.exists() && target.length() > 0L && cachedStamp == expectedStamp) return

        val tmp = File(target.parentFile, target.name + ".tmp")
        context.assets.open(assetName).use { input ->
            tmp.outputStream().use { out ->
                input.copyTo(out, bufferSize = 128 * 1024)
                out.flush()
            }
        }
        if (!tmp.renameTo(target)) {
            // 个别文件系统不支持覆盖式 rename，退回直接覆盖写
            context.assets.open(assetName).use { input ->
                target.outputStream().use { out ->
                    input.copyTo(out, bufferSize = 128 * 1024)
                    out.flush()
                }
            }
            tmp.delete()
        }
        runCatching { stampFile.writeText(expectedStamp) }
    }
}