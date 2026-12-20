package com.example.xiangqi.games.variant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VariantPieceStylesTest {

    @Test fun variantsHaveStableUniqueMetadata() {
        val specs = FairyVariants.specs
        assertEquals(116, specs.size)
        assertEquals(specs.size, specs.map { it.id }.distinct().size)
        assertEquals(specs.size, specs.map { it.uciVariant }.distinct().size)
        assertTrue(specs.all { it.name.isNotBlank() && it.note.isNotBlank() })
        assertEquals("3check", specs.first { it.id == "threecheck" }.uciVariant)
        assertEquals("5check", specs.first { it.id == "fivecheck" }.uciVariant)
        assertEquals("fischerandom", specs.first { it.id == "chess960" }.uciVariant)
        assertEquals("loop", specs.first { it.id == "loopchess" }.uciVariant)
    }

    @Test fun customPiecesHaveChineseNames() {
        assertEquals("士", VariantPieceStyles.pieceLabel("supply", "A"))
        assertEquals("炮", VariantPieceStyles.pieceLabel("supply", "C"))
        assertEquals("犬", VariantPieceStyles.pieceLabel("foxhounds", "H"))
        assertEquals("狐", VariantPieceStyles.pieceLabel("foxhounds", "f"))
        assertEquals("犬", VariantPieceStyles.pieceLabel("fox-and-hounds", "h"))
        assertEquals("银", VariantPieceStyles.pieceLabel("fairy", "S"))
        assertEquals("仕", VariantPieceStyles.pieceLabel("fairy", "F"))
        assertEquals("主", VariantPieceStyles.pieceLabel("fairy", "A"))
        assertEquals("宰", VariantPieceStyles.pieceLabel("fairy", "C"))
        assertEquals("平民", VariantPieceStyles.pieceLabel("fairy", "M"))
        assertEquals("平民", VariantPieceStyles.pieceLabel("fairy", "m"))
        assertEquals("银", VariantPieceStyles.pieceLabel("fairy", "s"))
        assertEquals("旗", VariantPieceStyles.pieceLabel("manchu", "M"))
        assertEquals("跳象", VariantPieceStyles.pieceLabel("courier", "E"))
        assertEquals("马卫", VariantPieceStyles.pieceLabel("opulent", "N"))
        assertEquals("夜后", VariantPieceStyles.pieceLabel("wolf", "E"))
        assertEquals("夜后", VariantPieceStyles.pieceLabel("wolf", "+P"))
        assertEquals("平民", VariantPieceStyles.pieceLabel("knightmate", "M"))
        assertEquals("炮", VariantPieceStyles.pieceLabel("shako", "C"))
        assertEquals("跳象", VariantPieceStyles.pieceLabel("shako", "E"))
        assertEquals("战象", VariantPieceStyles.pieceLabel("shouse", "e"))
        assertEquals("鹰", VariantPieceStyles.pieceLabel("shouse", "h"))
        assertEquals("龙", VariantPieceStyles.pieceLabel("dragon", "D"))
        assertEquals("纵", VariantPieceStyles.pieceLabel("okisakishogi", "L"))
        assertEquals("骑", VariantPieceStyles.pieceLabel("okisakishogi", "N"))
        assertEquals("桂", VariantPieceStyles.pieceLabel("euroshogi", "N"))
        assertEquals("鸭", VariantPieceStyles.pieceLabel("duck", "D"))
        assertEquals("落子", VariantPieceStyles.dropLabel("flipello", "P"))
        assertEquals("亚", VariantPieceStyles.pieceLabel("amazons", "Q"))
        assertEquals("亚", VariantPieceStyles.pieceLabel("amazons", "q"))
        assertEquals("亚", VariantPieceStyles.pieceLabel("perfect", "G"))
        assertEquals("马象", VariantPieceStyles.pieceLabel("paradigm", "B"))
    }

    @Test fun correctedVariantNotesAreLocked() {
        val notes = FairyVariants.specs.associate { it.id to it.note }
        assertTrue(notes.getValue("wolf").contains("8×10"))
        assertFalse(notes.getValue("wolf").contains("10×10"))
        assertTrue(notes.getValue("dragon").contains("升变为后/车/象/马/龙"))
        assertTrue(notes.getValue("koedem").contains("吃掉对方平民王"))
        assertTrue(notes.getValue("tencubed").contains("无王车易位"))
        assertTrue(notes.getValue("fairy").contains("平民（m）"))
        assertTrue(notes.getValue("amazons").contains("Q：走王后步"))
        assertTrue(notes.getValue("shako").contains("车落 e/g 列"))
        assertFalse(notes.getValue("shako").contains("车落 b/i 列"))
        assertTrue(notes.getValue("petrified").contains("王不能吃子"))
        assertTrue(notes.getValue("perfect").contains("各一枚"))
        assertTrue(notes.getValue("omicron").contains("王车易位"))
        assertTrue(notes.getValue("ataxx").contains("复制"))
        assertTrue(notes.getValue("shatar").contains("Niol"))
        assertTrue(notes.getValue("shatar").contains("Robado"))
        assertTrue(notes.getValue("isolation").contains("任意空格封一块墙"))
        assertFalse(notes.getValue("isolation").contains("刚离开的格子封死"))
        assertTrue(notes.getValue("isolation7x7").contains("任意空格封一块墙"))
        assertTrue(notes.getValue("micro").contains("只有吃子后才强制翻面"))
        assertTrue(notes.getValue("sittuyin").contains("第 3～4 线"))
        assertTrue(notes.getValue("sittuyin").contains("车只能放己方底线"))
        assertTrue(notes.getValue("sittuyin").contains("原地升变"))
        assertTrue(notes.getValue("atomic").contains("除兵以外"))
        assertTrue(notes.getValue("atomar").contains("王不能吃王"))
        assertTrue(notes.getValue("nocheckatomic").contains("邻近的兵不会被炸"))
        assertTrue(notes.getValue("foxhounds").contains("只能斜前走一格"))
        assertTrue(notes.getValue("kyoto").contains("王不翻面"))
        assertTrue(notes.getValue("pawnback").contains("不能退入己方底线"))
        assertTrue(notes.getValue("shoshogi").contains("太子"))
        assertTrue(notes.getValue("paradigm").contains("蹩马腿"))
        assertFalse(notes.getValue("paradigm").contains("夜骑"))
        assertTrue(notes.getValue("tori").contains("必须升变"))
        assertTrue(notes.getValue("tori").contains("最多 2 枚"))
        assertTrue(notes.getValue("antichess").contains("无合法着法"))
        assertTrue(notes.getValue("grand").contains("暂不升变"))
        assertTrue(notes.getValue("seirawan").contains("刚腾出的初始格"))
        assertTrue(notes.getValue("janggi").contains("未实现长捉"))
        assertFalse(notes.getValue("janggi").contains("长将长捉"))
        assertTrue(notes.getValue("makruk").contains("界面不显示计数"))
        assertTrue(notes.getValue("cambodian").contains("界面不显示计数"))
        assertTrue(notes.getValue("asean").contains("界面不显示计数"))
        assertTrue(notes.getValue("makpong").contains("双将"))
        assertTrue(notes.getValue("euroshogi").contains("无银将"))
        assertTrue(notes.getValue("okisakishogi").contains("骑士"))
        assertTrue(notes.getValue("courier").contains("只剩单王"))
        assertTrue(notes.getValue("newzealand").contains("受阻挡"))
        assertTrue(notes.getValue("janggitraditional").contains("长将"))
        assertTrue(notes.getValue("janggimodern").contains("重复走子非法"))
        assertTrue(notes.getValue("chigorin").contains("白兵升变为首相/车/马"))
        assertTrue(notes.getValue("janus").contains("王落 b/i 列"))
        assertTrue(notes.getValue("chancellor").contains("升变为首相/后/车/象/马"))
        assertTrue(notes.getValue("ataxx").contains("马步形"))
        assertTrue(notes.getValue("breakthrough").contains("斜前一格走/吃"))
        assertTrue(notes.getValue("extinction").contains("兵可升变为王"))
        assertTrue(notes.getValue("ai-wok").contains("必须升变"))
        assertTrue(notes.getValue("armageddon").contains("不自动宣告"))
        assertTrue(notes.getValue("berolina").contains("途中格须为空"))
        assertTrue(notes.getValue("capahouse").contains("还原为兵"))
        // 第 5 轮（81–100）核对后锁定的说明要点
        assertTrue(notes.getValue("chessgi").contains("保留升变后的种类"))
        assertTrue(notes.getValue("chessgi").contains("己方第一线"))
        assertTrue(notes.getValue("giveaway").contains("无合法着法"))
        assertTrue(notes.getValue("giveaway").contains("平民王"))
        assertTrue(notes.getValue("grasshopper").contains("第一枚棋子"))
        assertTrue(notes.getValue("grasshopper").contains("无兵起手双步"))
        assertTrue(notes.getValue("hoppelpoppel").contains("升变为后/车/象/马"))
        assertTrue(notes.getValue("isolation").contains("初始起点"))
        assertTrue(notes.getValue("joust").contains("永久"))
        assertTrue(notes.getValue("kinglet").contains("平民王"))
        assertTrue(notes.getValue("kinglet").contains("王车易位"))
        assertTrue(notes.getValue("kinglet").contains("兵尽判负"))
        assertTrue(notes.getValue("losers").contains("棋子总数"))
        assertTrue(notes.getValue("losers").contains("困毙"))
        assertTrue(notes.getValue("micro").contains("还原为原形"))
        assertTrue(notes.getValue("micro").contains("将死或无子可动"))
        assertTrue(notes.getValue("misere").contains("困毙为和棋"))
        assertTrue(notes.getValue("modern").contains("王落 c/g 列"))
        assertTrue(notes.getValue("nightrider").contains("不能越过"))
        assertFalse(notes.getValue("nightrider").contains("途中可越子"))
        assertTrue(notes.getValue("omicron").contains("冠军（C："))
        assertTrue(notes.getValue("omicron").contains("巫师（W："))
        assertTrue(notes.getValue("omicron").contains("黑方第 9 线对称"))
        assertTrue(notes.getValue("opulent").contains("暂不升变"))
        assertTrue(notes.getValue("opulent").contains("无王车易位"))
        assertTrue(notes.getValue("opulent").contains("马卫（N：马步或直走一格）"))
        assertTrue(notes.getValue("opulent").contains("狮子（L："))
        assertTrue(notes.getValue("opulent").contains("己方数量上限"))
        assertTrue(notes.getValue("pawnback").contains("不能退入己方底线"))
        assertTrue(notes.getValue("pawnsideways").contains("初始线横移后仍可直进两格"))
        assertTrue(notes.getValue("shogi_variant").contains("可选升变"))
        assertTrue(notes.getValue("shogi_variant").contains("二步与打步诘禁手"))
        assertTrue(notes.getValue("shoshogi").contains("醉象"))
        assertTrue(notes.getValue("shoshogi").contains("多于 1 枚时不受将军限制"))
        assertTrue(notes.getValue("shoshogi").contains("最后 1 枚"))
        // 第 6 轮（101–120）核对后锁定的说明要点
        assertTrue(notes.getValue("suicide").contains("先吃光己方棋子者胜"))
        assertTrue(notes.getValue("suicide").contains("困毙"))
        assertTrue(notes.getValue("threekings").contains("平民王"))
        assertTrue(notes.getValue("threekings").contains("无王室保护"))
        assertTrue(notes.getValue("torpedo").contains("任意位置"))
        assertTrue(notes.getValue("torpedo").contains("吃过路兵"))
        assertTrue(notes.getValue("troitzky").contains("68 个有效格"))
        assertTrue(notes.getValue("troitzky").contains("b8/c9/d9"))
        assertTrue(notes.getValue("wolf").contains("军士 S"))
        assertTrue(notes.getValue("wolf").contains("双步区"))
        assertTrue(notes.getValue("spartan").contains("直跳两格"))
        assertTrue(notes.getValue("spartan").contains("斜跳两格"))
        assertTrue(notes.getValue("spartan").contains("无吃过路兵"))
        assertTrue(notes.getValue("losalamos").contains("无象"))
        assertTrue(notes.getValue("losalamos").contains("只能升变为后/车/马"))
        assertTrue(notes.getValue("almost").contains("首相 C"))
        assertTrue(notes.getValue("almost").contains("只能选首相 C/车/象/马"))
        assertTrue(notes.getValue("codrus").contains("反而立即获胜"))
        assertTrue(notes.getValue("codrus").contains("困毙"))
        assertTrue(notes.getValue("coregal").contains("受保护的王室子"))
        assertTrue(notes.getValue("coregal").contains("困毙和棋"))
        assertTrue(notes.getValue("fairy").contains("S 银将"))
        assertTrue(notes.getValue("fairy").contains("F 仕"))
        assertTrue(notes.getValue("flipello").contains("停一手"))
        assertTrue(notes.getValue("flipello").contains("不数口袋"))
        assertTrue(notes.getValue("flipello10").contains("10×10"))
        assertTrue(notes.getValue("flipersi").contains("前四手"))
        assertTrue(notes.getValue("flipersi").contains("不设停着"))
        assertTrue(notes.getValue("foxhounds").contains("第 8 线"))
        assertTrue(notes.getValue("foxhounds").contains("无合法着法"))
        assertTrue(notes.getValue("gardner").contains("无王车易位"))
        assertTrue(notes.getValue("gardner").contains("无兵起手双步"))
        assertTrue(notes.getValue("gustav3").contains("亚马逊"))
        assertTrue(notes.getValue("gustav3").contains("王车易位"))
        assertTrue(notes.getValue("isolation7x7").contains("永远不能封墙"))
        assertTrue(notes.getValue("judkins").contains("打步诘"))
        assertTrue(notes.getValue("judkins").contains("重复 4 次和棋"))
        assertTrue(notes.getValue("karouk").contains("首次将军"))
        assertTrue(notes.getValue("karouk").contains("特权"))
        assertTrue(notes.getValue("karouk").contains("e3"))
        // 第 7 轮（121–140）核对后锁定的说明要点
        assertTrue(notes.getValue("legan").contains("左前方"))
        assertTrue(notes.getValue("legan").contains("无王车易位"))
        assertTrue(notes.getValue("legan").contains("a5/a6/a7/a8/b8/c8/d8"))
        assertTrue(notes.getValue("loopchess").contains("不还原成兵"))
        assertTrue(notes.getValue("paradigm").contains("复合子"))
        assertTrue(notes.getValue("petrified").contains("石化"))
        assertTrue(notes.getValue("petrified").contains("保留起手双步"))
        assertTrue(notes.getValue("pocketknight").contains("额外拥有一枚"))
        assertTrue(notes.getValue("shouse").contains("门控"))
        assertTrue(notes.getValue("shouse").contains("兵升变可选鹰/战象"))
        assertTrue(notes.getValue("snailtrail").contains("不能吃子"))
        assertTrue(notes.getValue("snailtrail").contains("无路可走者负"))
        assertTrue(notes.getValue("amazons").contains("不限格数"))
        assertTrue(notes.getValue("duck").contains("困毙"))
        assertTrue(notes.getValue("nocheckatomic").contains("刚走棋方负"))
        assertTrue(notes.getValue("sortofalmost").contains("随阵营不同"))
        assertTrue(notes.getValue("perfect").contains("首相 C 可代车"))
        assertTrue(notes.getValue("placement").contains("王/车摆回原位"))
    }

    @Test fun shogiVariantsUseTheirOwnPromotedNames() {
        assertEquals("金", VariantPieceStyles.pieceLabel("kyoto", "+L"))
        assertEquals("金", VariantPieceStyles.pieceLabel("kyoto", "+N"))
        assertEquals("角", VariantPieceStyles.pieceLabel("kyoto", "+S"))
        assertEquals("飛", VariantPieceStyles.pieceLabel("kyoto", "+P"))
        assertEquals("银", VariantPieceStyles.pieceLabel("micro", "+L"))
        assertEquals("金", VariantPieceStyles.pieceLabel("micro", "+R"))
        assertEquals("金", VariantPieceStyles.pieceLabel("micro", "+B"))
        assertEquals("桂", VariantPieceStyles.pieceLabel("micro", "+P"))
        assertEquals("金", VariantPieceStyles.pieceLabel("okisakishogi", "+L"))
        assertEquals("金", VariantPieceStyles.pieceLabel("okisakishogi", "+N"))
        assertEquals("金", VariantPieceStyles.pieceLabel("euroshogi", "+N"))
        assertEquals("太子", VariantPieceStyles.pieceLabel("shoshogi", "+E"))
        assertEquals("鸡", VariantPieceStyles.pieceLabel("dobutsu", "+C"))
        assertEquals("雁", VariantPieceStyles.pieceLabel("tori", "+S"))
        assertEquals("鹫", VariantPieceStyles.pieceLabel("tori", "+F"))
        assertEquals("枪银", VariantPieceStyles.pieceLabel("yarishogi", "+P"))
        assertEquals("枪金", VariantPieceStyles.pieceLabel("yarishogi", "+N"))
        assertEquals("枪金", VariantPieceStyles.pieceLabel("yarishogi", "+B"))
        assertEquals("飛", VariantPieceStyles.pieceLabel("yarishogi", "+R"))
        assertEquals("枪桂", VariantPieceStyles.pieceLabel("yarishogi", "n"))
        assertEquals("と", VariantPieceStyles.pieceLabel("shogi_variant", "+P"))
        assertEquals("龍", VariantPieceStyles.pieceLabel("shogi_variant", "+r"))
    }

    @Test fun promotionSuffixLabels() {
        assertEquals("翻转", VariantPieceStyles.suffixLabel("kyoto", "+"))
        assertEquals("翻转", VariantPieceStyles.suffixLabel("kyoto", "-"))
        assertEquals("翻转", VariantPieceStyles.suffixLabel("micro", "-"))
        assertEquals("升变", VariantPieceStyles.suffixLabel("gorogoro", "+"))
        assertEquals("升变为夜后", VariantPieceStyles.suffixLabel("wolf", "+"))
        assertEquals("升变为狼", VariantPieceStyles.suffixLabel("wolf", "w"))
        assertEquals("升变为狐", VariantPieceStyles.suffixLabel("wolf", "f"))
        assertEquals("带鹰门控", VariantPieceStyles.suffixLabel("seirawan", "h"))
        assertEquals("带战象门控", VariantPieceStyles.suffixLabel("shouse", "e"))
        assertEquals("升变为后", VariantPieceStyles.suffixLabel("chess960", "q"))
        assertEquals("升变为士", VariantPieceStyles.suffixLabelForMove("courier", "a7a8f"))
        assertEquals("升变为仕", VariantPieceStyles.suffixLabelForMove("chaturanga", "a7a8q"))
        assertEquals("升变为相", VariantPieceStyles.suffixLabelForMove("asean", "a7a8b"))
        assertEquals("升变为亚", VariantPieceStyles.suffixLabelForMove("georgian", "a7a8a"))
        assertEquals("升变为宰", VariantPieceStyles.suffixLabelForMove("chigorin", "a7a8c"))
        // 第 5 轮新增/核对升变与翻转标签
        assertEquals("升变为主", VariantPieceStyles.choiceLabelForMove("modern", "a8a9m"))
        assertEquals("升变为夜", VariantPieceStyles.choiceLabelForMove("nightrider", "a7a8n"))
        assertEquals("升变为冠", VariantPieceStyles.choiceLabelForMove("omicron", "b8b9c"))
        assertEquals("升变为巫", VariantPieceStyles.choiceLabelForMove("omicron", "b8b9w"))
        assertEquals("暂不升变（继续当兵）", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8"))
        assertEquals("升变为狮", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8l"))
        assertEquals("升变为巫", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8w"))
        assertEquals("升变为马卫", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8n"))
        assertEquals("升变为宰", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8c"))
        assertEquals("升变为主", VariantPieceStyles.choiceLabelForMove("opulent", "a7a8a"))
        assertEquals("桂", VariantPieceStyles.dropLabel("micro", "+P"))
        assertEquals("歩", VariantPieceStyles.dropLabel("micro", "P"))
        assertEquals("金", VariantPieceStyles.pieceLabel("micro", "+b"))
        assertEquals("金", VariantPieceStyles.dropLabel("micro", "+R"))
        // 沙科象棋 10×10 棋盘：第 10 线的两位数字坐标不能破坏升变后缀解析
        assertEquals("升变为跳象", VariantPieceStyles.suffixLabelForMove("shako", "a9a10e"))
        assertEquals("升变为炮", VariantPieceStyles.suffixLabelForMove("shako", "a9a10c"))
        assertEquals("升变", VariantPieceStyles.suffixLabel("shogi_variant", "+"))
        assertEquals("不升变", VariantPieceStyles.suffixLabel("shogi_variant", ""))
        assertEquals("普通走法", VariantPieceStyles.suffixLabel("chess960", ""))
        // 大象棋兵进入 8～10 线时引擎会给出 a7a8 这种“暂不升变继续当兵”选项，不能标成普通走法
        assertEquals("暂不升变（继续当兵）", VariantPieceStyles.suffixLabel("grand", ""))
        assertEquals("暂不升变（继续当兵）", VariantPieceStyles.choiceLabelForMove("grand", "a7a8"))
        assertEquals("升变为宰", VariantPieceStyles.choiceLabelForMove("grand", "a7a8c"))
        assertEquals("停一手（过）", VariantPieceStyles.formatMoveForToast("ataxx", "a1a1"))
        assertEquals("原地升变为后", VariantPieceStyles.formatMoveForToast("sittuyin", "d5d5f"))
        assertEquals("a2→a3，鸭子放到 a2", VariantPieceStyles.formatMoveForToast("duck", "a2a3,a3a2"))
        // 塞拉万/舍斯：h/e 在升变路线上应显示为升变为鹰/战象，在普通走子/易位上才是门控
        assertEquals("升变为鹰", VariantPieceStyles.suffixLabelForMove("seirawan", "e7e8h"))
        assertEquals("升变为战象", VariantPieceStyles.suffixLabelForMove("shouse", "a2a1e"))
        assertEquals("带鹰门控", VariantPieceStyles.suffixLabelForMove("seirawan", "e1g1h"))
        assertEquals("带鹰门控", VariantPieceStyles.suffixLabelForMove("shouse", "a1a8h"))
        assertEquals("e7→e8（升变为后）", VariantPieceStyles.formatMoveForToast("seirawan", "e7e8q"))
        assertEquals("a7→a8（升变为后），鸭子放到 b8", VariantPieceStyles.formatMoveForToast("duck", "a7a8q,a8b8"))
        assertEquals("升变为后，第二落点 b8", VariantPieceStyles.choiceLabelForMove("duck", "a7a8q,a8b8"))
        // 封箭/封墙/留下障碍的第二段是“落点+目标”，不能误显示成棋子返回
        assertEquals("d1→a1，向 b1 放箭", VariantPieceStyles.formatMoveForToast("amazons", "d1a1,a1b1"))
        assertEquals("c1→b1，在 a1 封墙", VariantPieceStyles.formatMoveForToast("isolation", "c1b1,b1a1"))
        assertEquals("d4→c2，在 d4 留下障碍", VariantPieceStyles.formatMoveForToast("joust", "d4c2,c2d4"))
        assertEquals("a1→b1，在 a1 留下痕迹", VariantPieceStyles.formatMoveForToast("snailtrail", "a1b1,b1a1"))
        assertTrue(VariantPieceStyles.isPassMove("a1a1"))
        assertFalse(VariantPieceStyles.isPassMove("d5d5f"))
        assertFalse(VariantPieceStyles.isPassMove("a2a3,a3a2"))
        assertFalse(VariantPieceStyles.isPassMove("P@a1"))
    }

    @Test fun castlingTargetFilesMatchEngine() {
        assertEquals(2 to 8, VariantPieceStyles.castlingFiles("capablanca"))
        assertEquals(2 to 8, VariantPieceStyles.castlingFiles("caparandom"))
        assertEquals(2 to 8, VariantPieceStyles.castlingFiles("gothic"))
        assertEquals(2 to 8, VariantPieceStyles.castlingFiles("capahouse"))
        assertEquals(2 to 8, VariantPieceStyles.castlingFiles("centaur"))
        assertEquals(1 to 7, VariantPieceStyles.castlingFiles("embassy"))
        assertEquals(1 to 8, VariantPieceStyles.castlingFiles("janus"))
        assertEquals(3 to 7, VariantPieceStyles.castlingFiles("shako"))
        assertEquals(3 to 7, VariantPieceStyles.castlingFiles("gustav3"))
        assertEquals(2 to 6, VariantPieceStyles.castlingFiles("chancellor"))
        assertEquals(2 to 6, VariantPieceStyles.castlingFiles("modern"))
        assertEquals(4 to 8, VariantPieceStyles.castlingFiles("omicron"))
        assertEquals(2 to 6, VariantPieceStyles.castlingFiles("chess960"))
        assertEquals(2 to 6, VariantPieceStyles.castlingFiles("seirawan"))
    }

    @Test fun variantGroupsAndFallbacksAreSane() {
        assertTrue(VariantPieceStyles.useKanji("supply"))
        assertTrue(VariantPieceStyles.useKanji("shogi_variant"))
        assertTrue(VariantPieceStyles.useKanji("amazons"))
        assertFalse(VariantPieceStyles.useKanji("chess960"))
        assertTrue(VariantPieceStyles.isShogiLike("dobutsu"))
        assertTrue(VariantPieceStyles.isPlainDisc("ataxx"))
        assertFalse(VariantPieceStyles.isPlainDisc("chess960"))
        assertEquals("复制", VariantPieceStyles.dropLabel("ataxx", "P"))
        assertEquals("と", VariantPieceStyles.dropLabel("shouse", "+P"))
    }

    @Test fun everyInitialFenLetterHasChineseLabel() {
        val lettersByVariant = mapOf(
            "ai-wok" to "AKNPRS",
            "almost" to "BCKNPR",
            "amazon" to "ABKNPR",
            "amazons" to "Q",
            "antichess" to "BKNPQR",
            "armageddon" to "BKNPQR",
            "asean" to "BKNPQR",
            "ataxx" to "P",
            "atomar" to "BKNPQR",
            "atomic" to "BKNPQR",
            "berolina" to "BKNPQR",
            "breakthrough" to "P",
            "cambodian" to "KMNPRS",
            "capablanca" to "ABCKNPQR",
            "capahouse" to "ABCKNPQR",
            "caparandom" to "ABCKNPQR",
            "centaur" to "BCKNPQR",
            "chancellor" to "BCKNPQR",
            "chaturanga" to "BKNPQR",
            "checkshogi" to "BGKLNPRS",
            "chess960" to "BKNPQR",
            "chessgi" to "BKNPQR",
            "chigorin" to "BCKNPQR",
            "clobber" to "P",
            "clobber10" to "P",
            "codrus" to "BKNPQR",
            "coregal" to "BKNPQR",
            "courier" to "BEFKMNPRW",
            "crazyhouse" to "BKNPQR",
            "dobutsu" to "CEGL",
            "dragon" to "BKNPQR",
            "duck" to "BKNPQR",
            "embassy" to "ABCKNPQR",
            "euroshogi" to "BGKNPR",
            "extinction" to "BKNPQR",
            "fairy" to "ACFKMNPQRS",
            "fivecheck" to "BKNPQR",
            "flipello" to "P",
            "flipello10" to "P",
            "flipersi" to "",
            "foxhounds" to "FH",
            "gardner" to "BKNPQR",
            "georgian" to "ABKNPR",
            "giveaway" to "BKNPQR",
            "gorogoro" to "GKPS",
            "gothic" to "ABCKNPQR",
            "grand" to "ABCKNPQR",
            "grasshopper" to "BGKNPQR",
            "gustav3" to "ABKNPQR",
            "hoppelpoppel" to "BKNPQR",
            "horde" to "BKNPQR",
            "isolation" to "P",
            "isolation7x7" to "P",
            "janggi" to "ABCKNPR",
            "janggicasual" to "ABCKNPR",
            "janggimodern" to "ABCKNPR",
            "janggitraditional" to "ABCKNPR",
            "janus" to "BJKNPQR",
            "jesonmor" to "N",
            "joust" to "N",
            "judkins" to "BGKNPRS",
            "karouk" to "KMNPRS",
            "kinglet" to "BKNPQR",
            "kingofthehill" to "BKNPQR",
            "knightmate" to "BKMPQR",
            "koedem" to "BKNPQR",
            "kyoto" to "KLNPS",
            "legan" to "BKNPQR",
            "loopchess" to "BKNPQR",
            "losalamos" to "KNPQR",
            "losers" to "BKNPQR",
            "makpong" to "KMNPRS",
            "makruk" to "KMNPRS",
            "manchu" to "ABCKMNPR",
            "micro" to "BKLPR",
                "minishogi" to "BGKPRS",
            "minixiangqi" to "CKNPR",
            "misere" to "BKNPQR",
            "modern" to "BKMNPQR",
            "newzealand" to "BKNPQR",
            "nightrider" to "BKNPQR",
            "nocastle" to "BKNPQR",
            "nocheckatomic" to "BKNPQR",
            "okisakishogi" to "BGKLNPQRS",
            "omicron" to "BCKNPQRW",
            "opulent" to "ABCKLNPQRW",
            "paradigm" to "BKNPQR",
            "pawnback" to "BKNPQR",
            "pawnsideways" to "BKNPQR",
            "perfect" to "BCGKMNPQR",
            "petrified" to "BKNPQR",
            "placement" to "P",
            "pocketknight" to "BKNPQR",
            "raazuvaa" to "BKNPQR",
            "racingkings" to "BKNQR",
            "seirawan" to "BKNPQR",
            "shako" to "BCEKNPQR",
            "shatar" to "BJKNPR",
            "shatranj" to "BKNPQR",
            "shogi_variant" to "BGKLNPRS",
            "shoshogi" to "BEGKLNPRS",
            "shouse" to "BKNPQR",
            "sittuyin" to "P",
            "snailtrail" to "P",
            "sortofalmost" to "BCKNPQR",
            "spartan" to "BCGHKLNPQRW",
            "suicide" to "BKNPQR",
            "supply" to "ABCKNPR",
            "tencubed" to "ABCKMNPQRW",
            "threecheck" to "BKNPQR",
            "threekings" to "BKNPQ",
            "tori" to "CFKLPRS",
            "torpedo" to "BKNPQR",
            "troitzky" to "BKNPQR",
            "wolf" to "BFKNPQRSW",
            "yarishogi" to "BKNPR"
        )
        assertEquals(FairyVariants.specs.size, lettersByVariant.size)
        for ((id, letters) in lettersByVariant) {
            for (ch in letters) {
                val label = VariantPieceStyles.pieceLabel(id, ch.toString())
                assertTrue("$id/$ch -> $label", label.isNotBlank())
                assertFalse("$id/$ch 仍是英文字母: $label", label.length == 1 && label[0].isLetter() && label[0].code < 128)
                assertEquals("$id/$ch 大小写映射不一致", label, VariantPieceStyles.pieceLabel(id, ch.lowercaseChar().toString()))
            }
        }
    }

    @Test fun pocketCountsHandlePromotedAndPlainDrops() {
        // 活动传入的是不含方括号的口袋内容，如 FEN [PP] 对应 "PP"
        // 京都将棋口袋只存基础子，但空降时同时提供 +P@（翻面）与 P@
        assertEquals(2, VariantPieceStyles.pocketCount("PP", "+P", true))
        assertEquals(2, VariantPieceStyles.pocketCount("PP", "P", true))
        // 口袋已明确记录升变子时按升变子计数，同时保留基础子数量
        assertEquals(1, VariantPieceStyles.pocketCount("+PP", "+P", true))
        assertEquals(1, VariantPieceStyles.pocketCount("+PP", "P", true))
        // 黑方使用小写棋子
        assertEquals(2, VariantPieceStyles.pocketCount("pp", "+p", false))
        assertEquals(2, VariantPieceStyles.pocketCount("pp", "P", false))
        assertEquals(0, VariantPieceStyles.pocketCount("PP", "P", false))
        // 疯狂象棋的升变口袋带 ~ 后缀，空降令牌不带 ~，应按同字母统计
        assertEquals(1, VariantPieceStyles.pocketCount("Q~qP", "Q", true))
        assertEquals(1, VariantPieceStyles.pocketCount("Q~qP", "Q", false))
        // 空口袋或无效令牌返回 0
        assertEquals(0, VariantPieceStyles.pocketCount("", "P", true))
        assertEquals(0, VariantPieceStyles.pocketCount("P", "+", true))
        // 塞拉万口袋 FEN 同时含双方门控子，只提示当前一方仍可用的门控棋子
        assertEquals(listOf("鹰(H)", "战象(E)"), VariantPieceStyles.gatingReserveLabels("EHeh", true))
        assertEquals(listOf("战象(E)"), VariantPieceStyles.gatingReserveLabels("Eeh", true))
        assertEquals(emptyList<String>(), VariantPieceStyles.gatingReserveLabels("eh", true))
        assertEquals(listOf("鹰(H)", "战象(E)"), VariantPieceStyles.gatingReserveLabels("Eeh", false))
    }
}
