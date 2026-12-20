package com.example.xiangqi.core.engine

/**
 * 统一引擎接口，屏蔽 UCI / WinBoard(XBoard) / GTP / Edax 等协议差异。
 *
 * 约定：
 *  - 全局单进程（由实现内部用 Mutex 串行化 start/quit/restart）。
 *  - 所有耗时 IO 走协程，不阻塞主线程。
 *  - [think] 接收“本棋局面串”（FEN/SFEN/GTP 坐标序列等，由各棋规则层生成），
 *    返回引擎给出的走法串（协议相关，如 UCI "e2e4"、GTP "D16"、XBoard "e2e4"），失败返回 null。
 */
interface GameEngine {
    suspend fun start()
    suspend fun quit()
    suspend fun restart()
    suspend fun think(position: String, level: PlayLevel): String?
    /** 设置线程数（部分引擎需重启生效）。 */
    fun setThreads(n: Int)
    fun isRunning(): Boolean
    fun engineName(): String
    /** 请求中止当前思考（支持 stop 的引擎立即返回；不支持的忽略）。 */
    fun cancelThink() {}

    /** 同步关闭（Activity.onDestroy 等协程作用域已取消的场景）。 */
    fun shutdownSync()
}
