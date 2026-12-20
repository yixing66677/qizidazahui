package com.example.xiangqi.games.variant

/**
 * 变种对局中需要由客户端补齐的终局判定。
 *
 * Koedem 的 Fairy-Stockfish 定义原本面向双盘格斗：单盘局面每方只有 1 枚平民王（K/k），
 * 而引擎的灭绝胜利阈值要求对方至少还剩 2 枚平民王（双盘各 1 枚），因此单盘吃掉对方平民王后
 * 引擎不会自动结束对局，仍会返回防守方的其他棋子着法。这里在界面层按单盘规则补齐“吃平民王即胜”。
 */
object VariantTerminalRules {

    /**
     * 引擎不会自动在“王被吃”后立刻结束、或需要客户端在读取 legalMoves 前提前终止的变种。
     * Koedem：单盘只剩 1 枚平民王，灭绝阈值需对方剩 2 枚，引擎会继续给残子着法。
     * Petrified：extinctionPseudoRoyal=true 关闭了灭绝胜利，王被吃后引擎仍会继续给其他棋子着法。
     */
    fun immediateResult(variantId: String, fen: String): String? = when (variantId) {
        "koedem" -> koedemResult(fen)
        "petrified" -> petrifiedResult(fen)
        else -> null
    }

    fun koedemResult(fen: String): String? {
        val board = fen.substringBefore(' ').substringBefore('[')
        val hasWhiteKing = board.contains('K')
        val hasBlackKing = board.contains('k')
        return when {
            !hasBlackKing && hasWhiteKing -> "先手获胜（后手平民王被吃）"
            !hasWhiteKing && hasBlackKing -> "后手获胜（先手平民王被吃）"
            else -> null
        }
    }

    /** 石化象棋：吃掉对方王（或王被石化）后立即终局，不能等引擎的 legalMoves 为空。 */
    fun petrifiedResult(fen: String): String? = petrifiedBoardResult(boardOf(fen))

    private fun petrifiedBoardResult(board: Map<String, Char>): String? {
        val hasWhiteKing = board.containsValue('K')
        val hasBlackKing = board.containsValue('k')
        return when {
            !hasWhiteKing && !hasBlackKing -> "和棋（双方王均已被石化）"
            !hasWhiteKing -> "后手获胜（先手王被吃并石化）"
            !hasBlackKing -> "先手获胜（后手王被吃并石化）"
            else -> null
        }
    }

    /**
     * 引擎 legalMoves 为空时按 FEN 补充胜因说明；只处理能从棋盘/计数明确判断胜负的变种，
     * 无法确定时返回 null，由界面回退到通用终局提示。
     * [inCheck] 用于 armageddon、misere、spartan、coregal：引擎终局探测确认当前走棋方是否正被将军（true=将死，false=困毙，null=未知）。
     * [score] 用于 spartan、coregal：伪王室子（双王/后）被将军时 Checkers 可能为空，需用引擎分值（mate/cp 0）区分将死与困毙。
     */
    fun describeTerminal(variantId: String, fen: String, inCheck: Boolean? = null, score: String? = null): String? {
        val board = boardOf(fen)
        val turn = sideToMove(fen)
        val (whiteCount, blackCount) = pieceCounts(board)
        return when (variantId) {
            "antichess", "giveaway" -> when {
                whiteCount == 0 -> "先手获胜（己方棋子已全部送光）"
                blackCount == 0 -> "后手获胜（己方棋子已全部送光）"
                turn == 'w' -> "先手获胜（轮到走棋但无合法着法）"
                else -> "后手获胜（轮到走棋但无合法着法）"
            }
            "suicide" -> suicideResult(whiteCount, blackCount, turn)
            "threekings" -> threekingsResult(board, turn)
            "codrus" -> codrusResult(board, turn)
            "coregal" -> pseudoRoyalMated(turn, inCheck, score, "先手王/后被将死", "后手王/后被将死")
            "spartan" -> pseudoRoyalMated(turn, inCheck, score, "先手被将死", "后手被将死")
            "threecheck" -> checkCountResult(fen, "累计将军三次", "双方均完成三次将军")
            "fivecheck" -> checkCountResult(fen, "累计将军五次", "双方均完成五次将军")
            "checkshogi" -> checkCountResult(fen, "首次将军成功", "双方均完成首次将军")
            "karouk" -> checkCountResult(fen, "首次将军成功", "双方均完成首次将军")
            "kingofthehill" -> when {
                board.any { (sq, p) -> sq in CENTER_SQUARES && p == 'K' } -> "先手获胜（王进入中心四格）"
                board.any { (sq, p) -> sq in CENTER_SQUARES && p == 'k' } -> "后手获胜（王进入中心四格）"
                else -> null
            }
            "dobutsu" -> dobutsuResult(board, turn)
            "horde" -> if (whiteCount == 0) "后手获胜（白方兵群被吃光）" else null
            "shatranj" -> when {
                whiteCount == 1 && blackCount >= 2 -> "后手获胜（先手只剩单王）"
                blackCount == 1 && whiteCount >= 2 -> "先手获胜（后手只剩单王）"
                else -> null
            }
            "courier" -> when {
                whiteCount == 1 && blackCount >= 2 -> "后手获胜（先手只剩单王）"
                blackCount == 1 && whiteCount >= 2 -> "先手获胜（后手只剩单王）"
                turn == 'w' -> "后手获胜（先手将死或困毙）"
                else -> "先手获胜（后手将死或困毙）"
            }
            "chaturanga", "minixiangqi", "supply" -> if (turn == 'w') {
                "后手获胜（先手将死或困毙）"
            } else {
                "先手获胜（后手将死或困毙）"
            }
            "janggitraditional" -> if (kingsFacing(board)) "和棋（将帅照面 bikjang）" else null
            "clobber", "clobber10" -> if (turn == 'w') "后手获胜（先手无子可吃）" else "先手获胜（后手无子可吃）"
            "isolation", "isolation7x7", "joust" -> if (turn == 'w') "后手获胜（先手无路可走）" else "先手获胜（后手无路可走）"
            "kinglet" -> kingletResult(board, turn)
            "losers" -> losersResult(whiteCount, blackCount, turn)
            "foxhounds", "fox-and-hounds" -> foxhoundsResult(board, turn)
            "micro", "shogi_variant", "judkins" -> if (turn == 'w') "后手获胜（先手将死或无子可动）" else "先手获胜（后手将死或无子可动）"
            "shoshogi" -> if (turn == 'w') "后手获胜（先手王室子被将死或无子可动）" else "先手获胜（后手王室子被将死或无子可动）"
            "misere" -> misereResult(turn, inCheck)
            "breakthrough" -> breakthroughResult(board, turn)
            "jesonmor" -> jesonmorResult(board, turn)
            "ataxx" -> ataxxResult(whiteCount, blackCount)
            "flipello", "flipello10", "flipersi" -> flipResult(whiteCount, blackCount)
            "extinction" -> extinctionResult(board, turn)
            "atomar" -> atomarResult(board)
            "armageddon" -> armageddonResult(turn, inCheck)
            "petrified" -> petrifiedBoardResult(board) ?: petrifiedEnd(turn, score)
            "nocheckatomic" -> nocheckAtomicResult(board, turn)
            "duck" -> duckResult(board, turn)
            "amazons" -> if (turn == 'w') "后手获胜（先手亚马逊无路可走）" else "先手获胜（后手亚马逊无路可走）"
            "snailtrail" -> if (turn == 'w') "后手获胜（先手蜗牛无路可走）" else "先手获胜（后手蜗牛无路可走）"
            else -> null
        }
    }

    /** 石化象棋双方王都在但无合法着法：引擎 mate 分值为将死、cp 0 为困毙和棋。 */
    private fun petrifiedEnd(turn: Char, score: String?): String? = when {
        score?.startsWith("mate") == true ->
            if (turn == 'w') "后手获胜（先手被将死）" else "先手获胜（后手被将死）"
        score != null -> "和棋（困毙）"
        else -> null
    }

    /**
     * 无将军原子象棋：无将军限制、王为平民王；引擎按先检查行棋方对手的灭绝顺序结算，
     * 因此双王同时被炸掉时判行棋方胜（刚走棋方负）。
     */
    private fun nocheckAtomicResult(board: Map<String, Char>, turn: Char): String {
        val hasWhiteKing = board.containsValue('K')
        val hasBlackKing = board.containsValue('k')
        return when {
            hasWhiteKing && !hasBlackKing -> "先手获胜（后手王被消灭）"
            !hasWhiteKing && hasBlackKing -> "后手获胜（先手王被消灭）"
            !hasWhiteKing && !hasBlackKing ->
                if (turn == 'w') "先手获胜（双方王同时被炸掉，轮到走棋方胜）"
                else "后手获胜（双方王同时被炸掉，轮到走棋方胜）"
            else -> "和棋（无合法着法）"
        }
    }

    /** 鸭子棋：无将军限制；先吃掉对方王胜，困毙（无合法着法）时行棋方反而获胜。 */
    private fun duckResult(board: Map<String, Char>, turn: Char): String {
        val hasWhiteKing = board.containsValue('K')
        val hasBlackKing = board.containsValue('k')
        return when {
            hasWhiteKing && !hasBlackKing -> "先手获胜（后手王被吃）"
            !hasWhiteKing && hasBlackKing -> "后手获胜（先手王被吃）"
            !hasWhiteKing && !hasBlackKing ->
                if (turn == 'w') "先手获胜（双方王均被吃，轮到走棋方胜）"
                else "后手获胜（双方王均被吃，轮到走棋方胜）"
            turn == 'w' -> "先手获胜（困毙无子可动者反而获胜）"
            else -> "后手获胜（困毙无子可动者反而获胜）"
        }
    }

    private val CENTER_SQUARES = setOf("d4", "e4", "d5", "e5")
    private val EXTINCTION_TYPES = listOf('K', 'Q', 'R', 'B', 'N', 'P')

    /** 自杀象棋：送光己方棋子胜；困毙按剩余子数（行棋方少子胜、多子负、相同和棋）。 */
    private fun suicideResult(whiteCount: Int, blackCount: Int, turn: Char): String = when {
        whiteCount == 0 && blackCount == 0 -> "和棋（双方棋子均已送光）"
        whiteCount == 0 -> "先手获胜（己方棋子已全部送光）"
        blackCount == 0 -> "后手获胜（己方棋子已全部送光）"
        whiteCount == blackCount -> "和棋（困毙且双方子数相同）"
        (turn == 'w' && whiteCount < blackCount) || (turn == 'b' && blackCount < whiteCount) ->
            if (turn == 'w') "先手获胜（困毙且先手棋子较少）" else "后手获胜（困毙且后手棋子较少）"
        else ->
            if (turn == 'w') "后手获胜（困毙且先手棋子较多）" else "先手获胜（困毙且后手棋子较多）"
    }

    /** 三王象棋：任意一方王数 ≤2 立即触发灭绝（对手先检查）；双方都无不足时无着法为困毙和棋。 */
    private fun threekingsResult(board: Map<String, Char>, turn: Char): String {
        val whiteKings = board.values.count { it == 'K' }
        val blackKings = board.values.count { it == 'k' }
        return when {
            whiteKings <= 2 && blackKings <= 2 ->
                if (turn == 'w') "先手获胜（双方王均剩 2 枚及以下，行棋方对手先触发灭绝）"
                else "后手获胜（双方王均剩 2 枚及以下，行棋方对手先触发灭绝）"
            whiteKings <= 2 -> "后手获胜（先手王剩 2 枚及以下）"
            blackKings <= 2 -> "先手获胜（后手王剩 2 枚及以下）"
            else -> "和棋（困毙）"
        }
    }

    /** 科德鲁斯象棋：失去王的一方反胜；双方仍有王时无合法着法（困毙）则行棋方胜。 */
    private fun codrusResult(board: Map<String, Char>, turn: Char): String {
        val hasWhiteKing = board.containsValue('K')
        val hasBlackKing = board.containsValue('k')
        return when {
            !hasWhiteKing && !hasBlackKing ->
                if (turn == 'w') "后手获胜（双方王均被吃，行棋方对手胜）"
                else "先手获胜（双方王均被吃，行棋方对手胜）"
            !hasWhiteKing -> "先手获胜（先手王被吃反而获胜）"
            !hasBlackKing -> "后手获胜（后手王被吃反而获胜）"
            turn == 'w' -> "先手获胜（轮到走棋但无合法着法）"
            else -> "后手获胜（轮到走棋但无合法着法）"
        }
    }

    /** 斯巴达/共治象棋：伪王室子被将死时 Checkers 可能为空，用引擎 mate 分值与困毙（cp 0）区分。 */
    private fun pseudoRoyalMated(
        turn: Char,
        inCheck: Boolean?,
        score: String?,
        whiteMatedLabel: String,
        blackMatedLabel: String
    ): String? {
        val mated = inCheck == true || score?.startsWith("mate") == true
        return when {
            mated && turn == 'w' -> "后手获胜（$whiteMatedLabel）"
            mated -> "先手获胜（$blackMatedLabel）"
            score != null || inCheck == false -> "和棋（困毙）"
            else -> null
        }
    }

    /** 翻转棋家族（flipello/flipello10/flipersi）：双停着、盘面下满或无子可落时按盘面棋子数判定，多者胜。 */
    private fun flipResult(whiteCount: Int, blackCount: Int): String = when {
        whiteCount > blackCount -> "先手获胜（盘面棋子较多）"
        blackCount > whiteCount -> "后手获胜（盘面棋子较多）"
        else -> "和棋（盘面棋子数相同）"
    }

    /** 狐与猎犬：狐狸到第 8 线白胜；否则轮到的一方无合法着法即负。 */
    private fun foxhoundsResult(board: Map<String, Char>, turn: Char): String {
        val foxOnLastRank = board.any { (sq, p) -> p == 'F' && rankOf(sq) == 8 }
        return when {
            foxOnLastRank -> "先手获胜（狐狸到达底线）"
            turn == 'w' -> "后手获胜（狐狸被猎犬困住）"
            else -> "先手获胜（猎犬无路可走）"
        }
    }

    /** 小王象棋：谁先失去全部兵谁输；双方同时兵尽时按引擎检查顺序判行棋方胜。 */
    private fun kingletResult(board: Map<String, Char>, turn: Char): String? {
        val whitePawns = board.values.count { it == 'P' }
        val blackPawns = board.values.count { it == 'p' }
        return when {
            whitePawns == 0 && blackPawns == 0 ->
                if (turn == 'w') "先手获胜（双方兵尽，行棋方胜）" else "后手获胜（双方兵尽，行棋方胜）"
            whitePawns == 0 -> "后手获胜（先手兵尽）"
            blackPawns == 0 -> "先手获胜（后手兵尽）"
            else -> null
        }
    }

    /**
     * 败者象棋：任意一方棋子总数 ≤1 时该方立即获胜；双方均 ≤1 时引擎先检查行棋方对手，
     * 故判行棋方对手胜；否则无合法着法时行棋方获胜（被将死/困毙均为胜）。
     */
    private fun losersResult(whiteCount: Int, blackCount: Int, turn: Char): String = when {
        whiteCount <= 1 && blackCount <= 1 ->
            if (turn == 'w') "后手获胜（双方均只剩 1 子及以下，行棋方对手胜）"
            else "先手获胜（双方均只剩 1 子及以下，行棋方对手胜）"
        whiteCount <= 1 -> "先手获胜（先手棋子仅剩 1 枚及以下，立即获胜）"
        blackCount <= 1 -> "后手获胜（后手棋子仅剩 1 枚及以下，立即获胜）"
        turn == 'w' -> "先手获胜（先手无合法着法，按败者规则获胜）"
        else -> "后手获胜（后手无合法着法，按败者规则获胜）"
    }

    /** 苦难象棋：被将死方获胜；困毙（无合法着法但未被将军）为和棋。 */
    private fun misereResult(turn: Char, inCheck: Boolean?): String? = when {
        inCheck == true && turn == 'w' -> "先手获胜（被将死方获胜）"
        inCheck == true -> "后手获胜（被将死方获胜）"
        inCheck == false -> "和棋（困毙）"
        else -> null
    }

    /** 三将棋/五将棋/将军将棋共用的剩余将军计数；FEN 第 5 字段为“先手剩余+后手剩余”。 */
    fun checkCountSummary(variantId: String, fen: String): String? {
        if (variantId != "threecheck" && variantId != "fivecheck" &&
            variantId != "checkshogi" && variantId != "karouk") return null
        val (whiteRemaining, blackRemaining) = checkCounts(fen) ?: return null
        return if (variantId == "karouk") "首次将军即胜 先${whiteRemaining}/后${blackRemaining}"
        else "还需将军 先${whiteRemaining}/后${blackRemaining}"
    }

    private fun checkCountResult(fen: String, winLabel: String, bothLabel: String): String? {
        val (whiteRemaining, blackRemaining) = checkCounts(fen) ?: return null
        return when {
            whiteRemaining == 0 && blackRemaining > 0 -> "先手获胜（$winLabel）"
            blackRemaining == 0 && whiteRemaining > 0 -> "后手获胜（$winLabel）"
            whiteRemaining == 0 && blackRemaining == 0 -> "和棋（$bothLabel）"
            else -> null
        }
    }

    private fun checkCounts(fen: String): Pair<Int, Int>? {
        val counts = fen.trim().split(Regex("\\s+")).getOrNull(4)?.takeIf { it.contains('+') } ?: return null
        val parts = counts.split('+', limit = 2)
        if (parts.size != 2) return null
        val whiteRemaining = parts[0].toIntOrNull() ?: return null
        val blackRemaining = parts[1].toIntOrNull() ?: return null
        return whiteRemaining to blackRemaining
    }

    private fun breakthroughResult(board: Map<String, Char>, turn: Char): String {
        if (board.any { (sq, p) -> p == 'P' && rankOf(sq) == 8 }) return "先手获胜（白兵到达底线）"
        if (board.any { (sq, p) -> p == 'p' && rankOf(sq) == 1 }) return "后手获胜（黑兵到达底线）"
        return if (turn == 'w') "后手获胜（先手无子可动）" else "先手获胜（后手无子可动）"
    }

    private fun jesonmorResult(board: Map<String, Char>, turn: Char): String {
        val center = board["e5"]
        if (center == 'N' && turn == 'w') return "先手获胜（占据中心 e5）"
        if (center == 'n' && turn == 'b') return "后手获胜（占据中心 e5）"
        return if (turn == 'w') "后手获胜（先手无子可动）" else "先手获胜（后手无子可动）"
    }

    private fun ataxxResult(whiteCount: Int, blackCount: Int): String = when {
        whiteCount > blackCount -> "先手获胜（占地较多）"
        blackCount > whiteCount -> "后手获胜（占地较多）"
        else -> "和棋（双方占地相同）"
    }

    private fun extinctionResult(board: Map<String, Char>, turn: Char): String? {
        val present = board.values.toSet()
        val whiteExtinct = EXTINCTION_TYPES.any { it !in present }
        val blackExtinct = EXTINCTION_TYPES.any { it.lowercaseChar() !in present }
        return when {
            whiteExtinct && !blackExtinct -> "后手获胜（先手有兵种被吃光）"
            blackExtinct && !whiteExtinct -> "先手获胜（后手有兵种被吃光）"
            whiteExtinct && blackExtinct ->
                if (turn == 'w') "后手获胜（先手有兵种被吃光）" else "先手获胜（后手有兵种被吃光）"
            else -> null
        }
    }

    private fun atomarResult(board: Map<String, Char>): String? {
        val hasWhiteKing = board.containsValue('K')
        val hasBlackKing = board.containsValue('k')
        return when {
            hasWhiteKing && !hasBlackKing -> "先手获胜（后手王被消灭）"
            !hasWhiteKing && hasBlackKing -> "后手获胜（先手王被消灭）"
            else -> null
        }
    }

    /** 末日象棋：将死仍按正常胜负；困毙按和棋计，而黑方“和棋胜”。 */
    private fun armageddonResult(turn: Char, inCheck: Boolean?): String? = when {
        inCheck == true && turn == 'w' -> "后手获胜（将死）"
        inCheck == true -> "先手获胜（将死）"
        inCheck == false -> "后手获胜（困毙按和棋计，黑方和棋胜）"
        turn == 'w' -> "后手获胜（将死或困毙）"
        else -> null
    }

    private fun dobutsuResult(board: Map<String, Char>, turn: Char): String? {
        val whiteLion = board.entries.firstOrNull { it.value == 'L' }?.key
        val blackLion = board.entries.firstOrNull { it.value == 'l' }?.key
        val whiteReached = whiteLion != null && rankOf(whiteLion) == 4
        val blackReached = blackLion != null && rankOf(blackLion) == 1
        return when {
            whiteLion == null && blackLion != null -> "后手获胜（白狮被吃）"
            blackLion == null && whiteLion != null -> "先手获胜（黑狮被吃）"
            whiteLion == null && blackLion == null -> null
            whiteReached && blackReached -> "和棋（双方狮子均到达底线）"
            whiteReached -> "先手获胜（白狮到达底线）"
            blackReached -> "后手获胜（黑狮到达底线）"
            turn == 'w' -> "后手获胜（先手无子可动）"
            else -> "先手获胜（后手无子可动）"
        }
    }

    private fun rankOf(sq: String): Int? = sq.substring(1).toIntOrNull()

    private fun kingsFacing(board: Map<String, Char>): Boolean {
        val whiteKing = board.entries.firstOrNull { it.value == 'K' }?.key ?: return false
        val blackKing = board.entries.firstOrNull { it.value == 'k' }?.key ?: return false
        if (whiteKing.first() != blackKing.first()) return false
        val whiteRank = rankOf(whiteKing) ?: return false
        val blackRank = rankOf(blackKing) ?: return false
        if (whiteRank == blackRank) return false
        val file = whiteKing.first()
        for (rank in (minOf(whiteRank, blackRank) + 1) until maxOf(whiteRank, blackRank)) {
            if (board["$file$rank"] != null) return false
        }
        return true
    }

    private fun sideToMove(fen: String): Char =
        fen.split(Regex("\\s+")).getOrNull(1)?.firstOrNull() ?: 'w'

    private fun pieceCounts(board: Map<String, Char>): Pair<Int, Int> {
        var white = 0
        var black = 0
        for (p in board.values) {
            when {
                p in 'A'..'Z' -> white++
                p in 'a'..'z' -> black++
            }
        }
        return white to black
    }

    /** 解析 FEN 棋盘部分为“方格坐标 → 棋子字符”（忽略 +/~ 前缀后缀与墙格 *）。 */
    private fun boardOf(fen: String): Map<String, Char> {
        val board = fen.substringBefore(' ').substringBefore('[')
        val rows = board.split('/')
        val out = LinkedHashMap<String, Char>()
        for ((r, row) in rows.withIndex()) {
            val rank = rows.size - r
            var file = 0
            var i = 0
            while (i < row.length) {
                val c = row[i]
                when {
                    c.isDigit() -> {
                        var n = 0
                        while (i < row.length && row[i].isDigit()) {
                            n = n * 10 + (row[i] - '0')
                            i++
                        }
                        file += n
                    }
                    c == '+' || c == '~' -> i++
                    c == '*' -> { file++; i++ }
                    else -> {
                        if (file < 26) out["${'a' + file}$rank"] = c
                        file++
                        i++
                    }
                }
            }
        }
        return out
    }
}