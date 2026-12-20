package com.example.xiangqi.games.variant

/**
 * 各 Fairy-Stockfish 变种的棋子显示与落子规则辅助。
 * 同一个字母在不同变种中可能代表完全不同的棋子（例如 E 在塞拉万棋里是战象，
 * 在沙科象棋里是“象+跳象”复合子），因此所有中文名都必须按变种区分。
 */
object VariantPieceStyles {

    /** 使用汉字棋子圆牌的变种（东亚、东南亚、波斯/蒙古等传统棋子）。 */
    val kanjiVariants: Set<String> = setOf(
        "janggi", "janggimodern", "janggitraditional", "janggicasual",
        "minishogi", "dobutsu", "kyoto", "gorogoro", "tori",
        "shogi_variant", "shoshogi", "checkshogi", "okisakishogi", "yarishogi",
        "euroshogi", "mini", "micro", "judkins",
        "makruk", "makpong", "sittuyin", "cambodian", "karouk", "asean",
        "shatranj", "chaturanga", "shatar", "minixiangqi", "manchu", "ai-wok", "supply",
        "amazons"
    )

    /** 棋子只有“黑白圆片”含义、不应画成国际象棋兵形的变种。 */
    val plainDiscVariants: Set<String> = setOf(
        "flipello", "flipello10", "flipersi", "ataxx", "clobber", "clobber10",
        "breakthrough", "isolation", "isolation7x7", "snailtrail", "joust"
    )

    val shogiLikeVariants: Set<String> = setOf(
        "minishogi", "dobutsu", "kyoto", "gorogoro", "tori", "shogi_variant",
        "shoshogi", "checkshogi", "okisakishogi", "yarishogi", "euroshogi",
        "mini", "micro", "judkins"
    )

    private val rankNames = listOf("", "二", "三", "四", "五", "六", "七", "八", "九", "十")

    fun useKanji(variantId: String): Boolean = variantId in kanjiVariants
    fun isPlainDisc(variantId: String): Boolean = variantId in plainDiscVariants
    fun isShogiLike(variantId: String): Boolean = variantId in shogiLikeVariants

    /**
     * 返回某个棋子/口袋标记的中文短名。
     * token 可以是 "P"、"+P"、"q"、"E" 等；升变标记 + 会被保留。
     */
    fun pieceLabel(variantId: String, token: String): String {
        val raw = token.trim().trimEnd('~')
        if (raw.isEmpty()) return ""
        val promoted = raw.startsWith("+")
        val ch = raw.trimStart('+').firstOrNull()?.uppercaseChar() ?: return ""

        // 第一层：变种专属映射
        variantSpecific(variantId, ch, promoted)?.let { return it }

        // 第二层：升变棋子的显示
        if (promoted) {
            when (ch) {
                'P' -> return if (variantId == "dobutsu") "鸡" else "と"
                'L' -> return "杏"
                'N' -> return "圭"
                'S' -> return "全"
                'B' -> return "馬"
                'R' -> return "龍"
                'G' -> return "金"
                'C' -> return if (variantId == "dobutsu") "鸡" else "成炮"
                'F' -> return "成" + pieceLabel(variantId, "F")
                'E' -> return "成" + pieceLabel(variantId, "E")
                'K' -> return "王"
                'Q' -> return "后"
                'A' -> return "成" + pieceLabel(variantId, "A")
                else -> return "成" + pieceLabel(variantId, ch.toString())
            }
        }

        // 第三层：各家族通用映射
        return when (variantId) {
            "shogi_variant", "minishogi", "mini", "micro", "checkshogi", "okisakishogi",
            "kyoto", "gorogoro", "judkins", "shoshogi" -> when (ch) {
                'K' -> "王"; 'R' -> "飛"; 'B' -> "角"; 'S' -> "銀"; 'G' -> "金"
                'N' -> if (variantId == "okisakishogi") "骑" else "桂"
                'L' -> if (variantId == "okisakishogi") "纵" else "香"
                'P' -> "歩"; 'Q' -> "后"
                'E' -> if (variantId == "shoshogi") "醉" else "象"
                else -> commonFallback(ch)
            }
            "yarishogi" -> when (ch) {
                'K' -> "王"; 'P' -> "兵"; 'N' -> "枪桂"; 'B' -> "枪角"
                'R' -> "枪车"; 'G' -> "枪金"; 'S' -> "枪银"
                else -> commonFallback(ch)
            }
            "euroshogi" -> when (ch) {
                'K' -> "王"; 'R' -> "飛"; 'B' -> "角"; 'S' -> "銀"; 'G' -> "金"
                'N' -> "桂"; 'P' -> "歩"
                else -> commonFallback(ch)
            }
            "janggi", "janggimodern", "janggitraditional", "janggicasual" -> when (ch) {
                'K' -> "將"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'A' -> "士"
                'C' -> "炮"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "minixiangqi" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'C' -> "炮"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "supply" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'A' -> "士"
                'C' -> "炮"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "foxhounds", "fox-and-hounds" -> when (ch) {
                'F' -> "狐"; 'H' -> "犬"
                else -> commonFallback(ch)
            }
            "fairy" -> when (ch) {
                'S' -> "银"; 'F' -> "仕"; 'A' -> "主"; 'C' -> "宰"; 'M' -> "平民"
                else -> commonFallback(ch)
            }
            "manchu" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'A' -> "士"
                'C' -> "炮"; 'P' -> "兵"; 'M' -> "旗"
                else -> commonFallback(ch)
            }
            "makruk", "makpong", "cambodian", "karouk" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'S' -> "相"; 'M' -> "后"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "sittuyin" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'S' -> "相"; 'F' -> "后"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "asean" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "相"; 'Q' -> "后"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "ai-wok" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'S' -> "相"; 'A' -> "神"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "shatranj", "chaturanga" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'Q' -> "仕"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "courier" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'E' -> "跳象"
                'F' -> "士"; 'M' -> "人"; 'W' -> "卫"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "shatar" -> when (ch) {
                'K' -> "王"; 'R' -> "車"; 'N' -> "馬"; 'B' -> "象"; 'J' -> "后"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "capablanca", "grand", "embassy", "gothic", "capahouse", "caparandom" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'A' -> "主"; 'C' -> "宰"
                else -> commonFallback(ch)
            }
            "centaur" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'C' -> "半"
                else -> commonFallback(ch)
            }
            "janus" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'J' -> "主"
                else -> commonFallback(ch)
            }
            "chancellor", "almost", "chigorin", "sortofalmost" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'C' -> "宰"
                else -> commonFallback(ch)
            }
            "modern" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'M' -> "主"
                else -> commonFallback(ch)
            }
            "perfect" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'C' -> "宰"; 'M' -> "主"; 'G' -> "亚"
                else -> commonFallback(ch)
            }
            "amazons" -> when (ch) {
                'K' -> "王"; 'Q' -> "亚"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "tencubed" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'A' -> "主"; 'M' -> "宰"; 'C' -> "冠"; 'W' -> "巫"
                else -> commonFallback(ch)
            }
            "opulent" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'P' -> "兵"
                'A' -> "主"; 'C' -> "宰"; 'W' -> "巫"; 'L' -> "狮"; 'N' -> "马卫"
                else -> commonFallback(ch)
            }
            "omicron" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'C' -> "冠"; 'W' -> "巫"
                else -> commonFallback(ch)
            }
            "seirawan", "shouse" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'H' -> "鹰"; 'E' -> "战象"
                else -> commonFallback(ch)
            }
            "shako" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'C' -> "炮"; 'E' -> "跳象"
                else -> commonFallback(ch)
            }
            "wolf" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'P' -> "兵"
                'W' -> "狼"; 'F' -> "狐"; 'S' -> "军"; 'N' -> "夜骑"; 'E' -> "夜后"
                else -> commonFallback(ch)
            }
            "spartan" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'G' -> "龙"; 'W' -> "主"; 'H' -> "兵"; 'L' -> "尉"; 'C' -> "队"
                else -> commonFallback(ch)
            }
            "dragon" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'D' -> "龙"
                else -> commonFallback(ch)
            }
            "nightrider" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'P' -> "兵"; 'N' -> "夜"
                else -> commonFallback(ch)
            }
            "paradigm" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'N' -> "馬"; 'P' -> "兵"; 'B' -> "马象"
                else -> commonFallback(ch)
            }
            "grasshopper" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"; 'G' -> "蚱"
                else -> commonFallback(ch)
            }
            "knightmate" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'P' -> "兵"; 'M' -> "平民"
                else -> commonFallback(ch)
            }
            "duck" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                'D' -> "鸭"
                else -> commonFallback(ch)
            }
            "newzealand" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"
                else -> commonFallback(ch)
            }
            "tori" -> when (ch) {
                'K' -> "王"; 'S' -> "燕"; 'P' -> "雉"; 'C' -> "鹤"; 'F' -> "隼"
                'L' -> "左鹑"; 'R' -> "右鹑"; 'E' -> "鹫"; 'G' -> "雁"
                else -> commonFallback(ch)
            }
            "dobutsu" -> when (ch) {
                'L' -> "狮"; 'E' -> "象"; 'G' -> "鹿"; 'C' -> "雏"; 'H' -> "鸡"
                else -> commonFallback(ch)
            }
            "georgian", "amazon", "gustav3" -> when (ch) {
                'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"; 'P' -> "兵"; 'A' -> "亚"
                else -> commonFallback(ch)
            }
            else -> commonFallback(ch)
        }
    }

    private fun variantSpecific(variantId: String, ch: Char, promoted: Boolean): String? {
        if (!promoted) return null
        // 会 flipped/升变的棋子：不同将棋变种的升变结果不同，不能套用标准将棋记号
        return when (variantId) {
            "dobutsu" -> if (ch == 'C') "鸡" else null
            "tori" -> when (ch) { 'S' -> "雁"; 'F' -> "鹫"; else -> null }
            "wolf" -> if (ch == 'P') "夜后" else null
            "shoshogi" -> if (ch == 'E') "太子" else null
            "okisakishogi" -> if (ch == 'L' || ch == 'N') "金" else null
            "euroshogi" -> if (ch == 'N') "金" else null
            "kyoto" -> when (ch) { 'P' -> "飛"; 'S' -> "角"; 'N', 'L' -> "金"; else -> null }
            "micro" -> when (ch) { 'P' -> "桂"; 'L' -> "银"; 'B', 'R' -> "金"; else -> null }
            "yarishogi" -> when (ch) {
                'P' -> "枪银"; 'N', 'B' -> "枪金"; 'R' -> "飛"; else -> null
            }
            else -> null
        }
    }

    private fun commonFallback(ch: Char): String = when (ch) {
        'K' -> "王"; 'Q' -> "后"; 'R' -> "車"; 'B' -> "象"; 'N' -> "馬"
        'P' -> "兵"; 'A' -> "主"; 'C' -> "宰"; 'D' -> "龙"; 'E' -> "象"
        'F' -> "妃"; 'G' -> "金"; 'H' -> "鹰"; 'J' -> "主"; 'L' -> "香"
        'M' -> "后"; 'S' -> "銀"; 'W' -> "巫"
        else -> ch.toString()
    }

    /** 口袋/放置按钮的棋子名；例如 "+P" → "と"。 */
    fun dropLabel(variantId: String, dropToken: String): String {
        if (variantId == "ataxx") return "复制"
        if (variantId == "flipello" || variantId == "flipello10" || variantId == "flipersi") return "落子"
        return pieceLabel(variantId, dropToken).ifEmpty { dropToken }
    }

    /** 升变/选择着法按钮上显示的说明。promotion=true 时塞拉万类的 h/e 表示升变而非门控。 */
    fun suffixLabel(variantId: String, suffix: String?, promotion: Boolean = false): String {
        val s = suffix ?: ""
        if (s.isEmpty()) {
            return when {
                // 大象棋/华丽象棋兵进入升变区时引擎会给出“暂不升变继续当兵”的选项（如 a7a8）
                variantId == "grand" || variantId == "opulent" -> "暂不升变（继续当兵）"
                isShogiLike(variantId) -> "不升变"
                else -> "普通走法"
            }
        }
        if (s == "+") {
            return when (variantId) {
                "kyoto", "micro" -> "翻转"
                "wolf" -> "升变为夜后"
                else -> "升变"
            }
        }
        if (s == "-") {
            return when (variantId) {
                "kyoto", "micro" -> "翻转"
                else -> "降变"
            }
        }
        // 塞拉万/舍斯：h=鹰（大主教），e=战象（首相）；升变时同样会用到这两个字母
        if (variantId in setOf("seirawan", "shouse") && !promotion) {
            return when (s.lowercase()) {
                "h" -> "带鹰门控"
                "e" -> "带战象门控"
                else -> "门控(${pieceLabel(variantId, s)})"
            }
        }
        val label = pieceLabel(variantId, s)
        return "升变为$label"
    }

    /**
     * 根据完整着法判断后缀含义：
     * 塞拉万/舍斯的兵从第 7 线走到第 8 线（或黑兵第 2 线到底线）时 h/e 是升变为鹰/战象，
     * 其余 h/e 才是门控，避免把升变按钮误标成“门控”。
     */
    fun suffixLabelForMove(variantId: String, move: String): String {
        val first = move.substringBefore(',')
        val m = Regex("^([a-z]\\d{1,2})([a-z]\\d{1,2})(.*)$").matchEntire(first)
        val suffix = m?.groupValues?.get(3) ?: ""
        val promo = m != null && variantId in setOf("seirawan", "shouse") &&
                isPawnPromotionStep(m.groupValues[1], m.groupValues[2])
        return suffixLabel(variantId, suffix, promo)
    }

    private fun isPawnPromotionStep(from: String, to: String): Boolean {
        val fr = from.substring(1).toIntOrNull() ?: return false
        val tr = to.substring(1).toIntOrNull() ?: return false
        return (fr == 7 && tr == 8) || (fr == 2 && tr == 1)
    }

    /** 多义着法按钮文案；复合着法同时标出后缀含义与第二落点，避免不同后缀按钮同名。 */
    fun choiceLabelForMove(variantId: String, move: String): String {
        val base = suffixLabelForMove(variantId, move)
        val second = compoundSecondTarget(move)
        return if (second == null) base else "$base，第二落点 $second"
    }

    private fun compoundSecondTarget(move: String): String? {
        val comma = move.indexOf(',')
        if (comma < 0) return null
        val seg = move.substring(comma + 1).trim()
        Regex("^[a-z]\\d{1,2}([a-z]\\d{1,2})").find(seg)?.let { return it.groupValues[1] }
        return Regex("@([a-z]\\d{1,2})$").find(seg)?.groupValues?.get(1)
    }

    /** 门控后缀（非普通升变字母），用于判断步法是否带门控。 */
    fun isGatingSuffix(variantId: String, suffix: String?): Boolean {
        if (variantId !in setOf("seirawan", "shouse")) return false
        return suffix?.lowercase() in setOf("h", "e")
    }

    /** 引擎停一手：起点=终点且不带任何升变/降变/门控后缀；缅甸象棋原地升变如 d5d5f 不算停着。 */
    fun isPassMove(move: String): Boolean {
        if (move.contains(',') || move.contains('@')) return false
        val m = Regex("^([a-z]\\d{1,2})([a-z]\\d{1,2})(.*)$").matchEntire(move) ?: return false
        return m.groupValues[1] == m.groupValues[2] && m.groupValues[3].isEmpty()
    }

    /**
     * 王车易位后的王翼/后翼目标列（0-based）。
     * 返回 (后翼列, 王翼列)。普通国际象棋为 c/g 列。
     */
    fun castlingFiles(variantId: String): Pair<Int, Int> = when (variantId) {
        "capablanca", "capahouse", "caparandom", "gothic", "centaur" -> 2 to 8   // C / I
        "embassy" -> 1 to 7                                                      // B / H
        "janus" -> 1 to 8                                                        // B / I
        "shako", "gustav3" -> 3 to 7                                             // D / H
        "chancellor", "modern" -> 2 to 6                                         // C / G
        "omicron" -> 4 to 8                                                      // E / I
        else -> 2 to 6                                                           // c / g
    }

    fun formatMoveForToast(variantId: String, mv: String): String {
        val comma = mv.indexOf(',')
        if (comma >= 0) {
            val first = mv.substring(0, comma)
            val second = mv.substring(comma + 1)
            val firstText = formatSingleMove(variantId, first)
            val secondTarget = compoundSecondTarget(mv)
            if (secondTarget != null) {
                return when (variantId) {
                    "duck" -> "$firstText，鸭子放到 $secondTarget"
                    "amazons" -> "$firstText，向 $secondTarget 放箭"
                    "isolation", "isolation7x7" -> "$firstText，在 $secondTarget 封墙"
                    "joust" -> "$firstText，在 $secondTarget 留下障碍"
                    "snailtrail" -> "$firstText，在 $secondTarget 留下痕迹"
                    else -> "$firstText，第二落点 $secondTarget"
                }
            }
            return "$firstText + ${formatSingleMove(variantId, second)}"
        }
        return formatSingleMove(variantId, mv)
    }

    private fun formatSingleMove(variantId: String, mv: String): String {
        val at = mv.indexOf('@')
        if (at > 0) {
            return "${dropLabel(variantId, mv.substring(0, at))}→${mv.substring(at + 1)}"
        }
        val m = Regex("^([a-z]\\d{1,2})([a-z]\\d{1,2})(.*)$").matchEntire(mv) ?: return mv
        val from = m.groupValues[1]
        val to = m.groupValues[2]
        val suffix = m.groupValues[3]
        if (from == to) {
            return if (suffix.isEmpty()) "停一手（过）" else "原地${suffixLabelForMove(variantId, mv)}"
        }
        val base = "$from→$to"
        if (suffix.isEmpty()) return base
        return "$base（${suffixLabelForMove(variantId, mv)}）"
    }

    /**
     * FEN 口袋 [...] 里的棋子数量（传入不含方括号的内容）。
     * 京都将棋等“空降时可翻转”的变种在口袋里只存基础子（如 [PP]），
     * 引擎却会同时给出 +P@ 与 P@；升变/翻转标记没有独立计数时回退到基础子数量。
     */
    fun pocketCount(pocket: String, token: String, whiteTurn: Boolean): Int {
        val promoted = token.startsWith("+")
        val ch = token.trimStart('+').firstOrNull() ?: return 0
        val target = if (whiteTurn) ch.uppercaseChar() else ch.lowercaseChar()
        var promotedCount = 0
        var plainCount = 0
        for (i in pocket.indices) {
            if (pocket[i] != target) continue
            val isPromoted = i > 0 && pocket[i - 1] == '+'
            if (isPromoted) promotedCount++ else plainCount++
        }
        if (promoted) return if (promotedCount > 0) promotedCount else plainCount
        return if (plainCount > 0 || promotedCount == 0) plainCount else promotedCount
    }

    /** 当前走棋方在口袋/门控区里还剩余的塞拉万门控棋子（只统计己方那一侧）。 */
    fun gatingReserveLabels(pocket: String, whiteTurn: Boolean): List<String> = buildList {
        if (pocketCount(pocket, "H", whiteTurn) > 0) add("鹰(H)")
        if (pocketCount(pocket, "E", whiteTurn) > 0) add("战象(E)")
    }
}