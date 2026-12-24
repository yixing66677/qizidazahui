package com.example.xiangqi.core

import com.example.xiangqi.games.variant.FairyVariants

/**
 * 棋种目录：统一维护主界面（有 AI 引擎）与「其他棋种」（暂无 AI 引擎）的入口信息。
 *
 * 第 1 轮只负责把入口和占位页面框架搭好：
 * - implemented = true 的棋种点击后进入已做好的对局界面；
 * - implemented = false 的棋种点击后进入通用占位页，后续轮次逐个接入规则与引擎。
 */
data class GameInfo(
    val id: String,
    val name: String,
    val engine: String,
    val hasAi: Boolean,
    val implemented: Boolean = false,
    val note: String = ""
)

object GameCatalog {

    /** 主界面：全部是有开源 AI 引擎的棋种（已接入 + 后续接入）。 */
    val aiGames: List<GameInfo> = (listOf(
        // ===== 已接入的 6 个棋种 =====
        GameInfo("xiangqi", "中国象棋", "Pikafish", true, true),
        GameInfo("chess", "国际象棋", "Stockfish", true, true),
        GameInfo("shogi", "日本将棋", "YaneuraOu", true, true),
        GameInfo("go", "围棋", "KataGo", true, true),
        GameInfo("reversi", "黑白棋", "Edax", true, true),
        GameInfo("gomoku", "五子棋（自由）", "Rapfi", true, true),

        // ===== 五子棋家族（Rapfi 规则扩展）=====
        GameInfo("gomoku_standard", "标准五子棋", "Rapfi", true, true, note = "长连不算赢，使用 Rapfi 标准规则权重（15 路）"),
        GameInfo("renju", "连珠（禁手）", "Rapfi", true, true, note = "黑方三三、四四、长连禁手，使用 Rapfi 连珠规则权重（15 路）"),

        // ===== 连珠类 =====
        GameInfo("connect4", "四子棋", "Connect4 Solver", true, true, note = "Pascal Pons 完美解算器，7×6 棋盘"),
        GameInfo("connect6", "六子棋", "Cloudict", true, true, note = "19 路棋盘，每手两子"),

        // ===== 跳棋家族（Scan / Cake）=====
        GameInfo("draughts100", "国际跳棋", "Scan 3.1", true, true, note = "100 格国际跳棋规则（Scan HUB 引擎）"),
        GameInfo("draughts64", "西洋跳棋", "内置跳棋 AI（英式规则）", true, true, note = "64 格英式/美式跳棋规则"),
        GameInfo("russian_draughts", "俄罗斯跳棋", "内置跳棋 AI（俄式规则）", true, true, note = "8×8 俄罗斯跳棋规则（带飞王）"),
        GameInfo("brazilian_draughts", "巴西跳棋", "内置跳棋 AI（巴西规则）", true, true, note = "8×8 巴西跳棋规则"),
        GameInfo("frisian_draughts", "弗里斯兰跳棋", "Scan 3.1", true, true, note = "Frisian 规则（Scan HUB 引擎）"),
        GameInfo("losing_draughts", "反跳棋（Losing）", "Scan 3.1", true, true, note = "无子可走者胜的 Losing 规则（Scan HUB 引擎）"),
        GameInfo("killer_draughts", "Killer 跳棋", "Scan 3.1", true, true, note = "Killer 规则（Scan HUB 引擎）"),

        // ===== 双陆棋 =====
        GameInfo("backgammon", "双陆棋", "内置双陆棋 AI", true, true, note = "掷骰、进牢、吃子、离盘、倍投骰子、Gammon/Backgammon 计分"),

        // ===== 国际象棋变体（Fairy-Stockfish）=====
        GameInfo("atomic", "原子象棋", "Fairy-Stockfish", true, note = "吃子会爆炸，炸到自己王即负"),
        GameInfo("crazyhouse", "双狂象棋（疯狂象棋）", "Fairy-Stockfish", true, note = "Crazyhouse 两人版：吃子进俘虏口袋，可当回合空降；升变兵还原成兵，兵不可落底线"),
        GameInfo("bughouse", "双盘搭档棋", "Fairy-Stockfish", true, true, note = "四人两盘团队棋：专属双棋盘界面，吃子传给搭档空投；任意一盘将死/困毙即整队定胜负"),
        GameInfo("antichess", "反象棋", "Fairy-Stockfish", true, note = "强制吃子，被吃光者胜"),
        GameInfo("threecheck", "三将棋", "Fairy-Stockfish", true, note = "将到对方王三次获胜"),
        GameInfo("kingofthehill", "占山为王", "Fairy-Stockfish", true, note = "王走到中心四格获胜"),
        GameInfo("racingkings", "赛跑王", "Fairy-Stockfish", true, note = "王先抵达对方底线获胜"),
        GameInfo("horde", "虫群", "Fairy-Stockfish", true, note = "白方成群兵对抗完整黑方"),
        GameInfo("chess960", "随机象棋 960", "Fairy-Stockfish", true, note = "菲舍尔随机象棋 Chess960"),
        GameInfo("capablanca", "卡帕布兰卡象棋", "Fairy-Stockfish", true, note = "10×8 大棋盘"),
        GameInfo("grand", "大象棋", "Fairy-Stockfish", true, note = "10×10 大棋盘"),
        GameInfo("seirawan", "塞拉万棋", "Fairy-Stockfish", true, note = "Seirawan 规则"),

        // ===== 东亚 / 民族象棋（Fairy-Stockfish）=====
        GameInfo("janggi", "韩国象棋", "Fairy-Stockfish", true, note = "Janggi（朝鲜象棋）规则"),
        GameInfo("minishogi", "小将棋", "Fairy-Stockfish", true, note = "5×5 将棋"),
        GameInfo("dobutsu", "动物将棋", "Fairy-Stockfish", true, note = "3×4 动物将棋"),
        GameInfo("kyoto", "京都将棋", "Fairy-Stockfish", true, note = "5×5 变体将棋"),
        GameInfo("gorogoro", "五五将棋", "Fairy-Stockfish", true, note = "Goro Goro Shogi"),
        GameInfo("tori", "鸟将棋", "Fairy-Stockfish", true, note = "Tori Shogi"),
        GameInfo("makruk", "泰国象棋", "Fairy-Stockfish", true, note = "Makruk 规则"),
        GameInfo("sittuyin", "缅甸象棋", "Fairy-Stockfish", true, note = "Sittuyin 规则"),
        GameInfo("cambodian", "柬埔寨象棋", "Fairy-Stockfish", true, note = "Ouk Chatrang 规则"),
        GameInfo("malaysian", "马来西亚象棋", "内置 Main Chator AI", true, note = "真实 Main Chator 规则（含待升变兵退回对角线升变）"),
        GameInfo("shatranj", "波斯象棋", "Fairy-Stockfish", true, note = "古代波斯 Shatranj"),
        GameInfo("shatar", "蒙古象棋", "Fairy-Stockfish", true, note = "Shatar 规则"),
        GameInfo("minixiangqi", "小号中国象棋", "Fairy-Stockfish", true, note = "7×7 Minixiangqi"),
        GameInfo("manchu", "满族象棋", "Fairy-Stockfish", true, note = "Manchu 规则"),

        // ===== 各国 / 各地区小众棋种 =====
        GameInfo("asean", "东南亚象棋", "Fairy-Stockfish", true),
        GameInfo("chaturanga", "印度古象棋", "Fairy-Stockfish", true),
        GameInfo("janggimodern", "现代韩国象棋", "Fairy-Stockfish", true),
        GameInfo("janggitraditional", "传统韩国象棋", "Fairy-Stockfish", true),
        GameInfo("janggicasual", "休闲韩国象棋", "Fairy-Stockfish", true),
        GameInfo("raazuvaa", "马尔代夫象棋", "Fairy-Stockfish", true),
        GameInfo("newzealand", "新西兰象棋", "Fairy-Stockfish", true),
        GameInfo("georgian", "格鲁吉亚象棋", "Fairy-Stockfish", true),
        GameInfo("makpong", "泰式斗棋", "Fairy-Stockfish", true),
        GameInfo("shako", "沙科象棋", "Fairy-Stockfish", true),
        GameInfo("embassy", "使馆象棋", "Fairy-Stockfish", true),
        GameInfo("gothic", "哥特象棋", "Fairy-Stockfish", true),
        GameInfo("courier", "信使象棋", "Fairy-Stockfish", true),
        GameInfo("euroshogi", "欧洲将棋", "Fairy-Stockfish", true),
        GameInfo("okisakishogi", "冲绳将棋", "Fairy-Stockfish", true),
        GameInfo("yarishogi", "镰仓将棋", "Fairy-Stockfish", true),
        GameInfo("chigorin", "奇戈林象棋", "Fairy-Stockfish", true),
        GameInfo("janus", "两面神象棋", "Fairy-Stockfish", true),
        GameInfo("amazon", "亚马逊象棋", "Fairy-Stockfish", true),
        GameInfo("chancellor", "大臣象棋", "Fairy-Stockfish", true),
        GameInfo("dragon", "龙王象棋", "Fairy-Stockfish", true),
        GameInfo("clobber", "夹吃棋", "Fairy-Stockfish", true),
        GameInfo("ataxx", "翻转棋（Ataxx）", "Fairy-Stockfish", true),
        GameInfo("breakthrough", "突破棋", "Fairy-Stockfish", true),
        GameInfo("knightmate", "骑士王象棋", "Fairy-Stockfish", true),
        GameInfo("extinction", "灭绝象棋", "Fairy-Stockfish", true),
        GameInfo("supply", "补给象棋", "Fairy-Stockfish", true),
        GameInfo("ai-wok", "泰国神象棋（Ai-wok）", "Fairy-Stockfish", true, note = "8×8 泰国象棋变体，Met 换为车+马+Met 超级棋子 Ai-wok"),
        GameInfo("jesonmor", "中央夺城棋", "Fairy-Stockfish", true),

        // ===== 第三批扩展棋种 =====
        GameInfo("fivecheck", "五将棋", "Fairy-Stockfish", true, note = "将到对方王五次获胜"),
        GameInfo("armageddon", "末日象棋", "Fairy-Stockfish", true, note = "Armageddon 规则"),
        GameInfo("atomar", "原子将棋", "Fairy-Stockfish", true, note = "Atomar 规则"),
        GameInfo("berolina", "柏林兵象棋", "Fairy-Stockfish", true, note = "兵斜走直吃"),
        GameInfo("capahouse", "卡帕疯狂象棋", "Fairy-Stockfish", true, note = "Capablanca + 疯狂象棋"),
        GameInfo("caparandom", "卡帕随机象棋", "Fairy-Stockfish", true, note = "随机卡帕布兰卡象棋"),
        GameInfo("centaur", "半人马象棋", "Fairy-Stockfish", true, note = "Centaur 规则"),
        GameInfo("checkshogi", "将军将棋", "Fairy-Stockfish", true, note = "Check Shogi 规则"),
        GameInfo("chessgi", "国际疯狂象棋", "Fairy-Stockfish", true, note = "Chessgi 规则"),
        GameInfo("clobber10", "十路夹吃棋", "Fairy-Stockfish", true, note = "10×10 Clobber"),
        GameInfo("giveaway", "送子象棋", "Fairy-Stockfish", true, note = "送子获胜规则"),
        GameInfo("grasshopper", "蚱蜢象棋", "Fairy-Stockfish", true, note = "Grasshopper 规则"),
        GameInfo("hoppelpoppel", "跳跳象棋", "Fairy-Stockfish", true, note = "Hoppelpoppel 规则"),
        GameInfo("isolation", "隔离棋", "Fairy-Stockfish", true, note = "Isolation 规则"),
        GameInfo("joust", "骑枪象棋", "Fairy-Stockfish", true, note = "Joust 规则"),
        GameInfo("kinglet", "小王象棋", "Fairy-Stockfish", true, note = "Kinglet 规则"),
        GameInfo("losers", "败者象棋", "Fairy-Stockfish", true, note = "Losers 规则"),
        GameInfo("micro", "微型象棋", "Fairy-Stockfish", true, note = "Micro 规则"),
        GameInfo("misere", "苦难象棋", "Fairy-Stockfish", true, note = "Misère 规则"),
        GameInfo("modern", "现代象棋", "Fairy-Stockfish", true, note = "Modern 规则"),
        GameInfo("nightrider", "夜骑象棋", "Fairy-Stockfish", true, note = "Nightrider 规则"),
        GameInfo("nocastle", "无易位象棋", "Fairy-Stockfish", true, note = "禁止王车易位"),
        GameInfo("omicron", "奥米克戎象棋", "Fairy-Stockfish", true, note = "Omicron 规则"),
        GameInfo("opulent", "华丽象棋", "Fairy-Stockfish", true, note = "Opulent 规则"),
        GameInfo("pawnback", "回兵象棋", "Fairy-Stockfish", true, note = "兵可后退规则"),
        GameInfo("pawnsideways", "横兵象棋", "Fairy-Stockfish", true, note = "兵可横走规则"),
        GameInfo("shogi_variant", "本将棋（通用页）", "Fairy-Stockfish", true, note = "标准 9×9 将棋"),
        GameInfo("shoshogi", "小将棋", "Fairy-Stockfish", true, note = "Shosho Shogi 规则"),
        GameInfo("suicide", "自杀象棋", "Fairy-Stockfish", true, note = "Suicide 规则"),
        GameInfo("threekings", "三王象棋", "Fairy-Stockfish", true, note = "Three Kings 规则"),
        GameInfo("torpedo", "鱼雷象棋", "Fairy-Stockfish", true, note = "Torpedo 规则"),
        GameInfo("troitzky", "特罗伊茨基象棋", "Fairy-Stockfish", true, note = "Troitzky 规则"),
        GameInfo("wolf", "狼象棋", "Fairy-Stockfish", true, note = "Wolf 规则"),
        GameInfo("spartan", "斯巴达象棋", "Fairy-Stockfish", true, note = "Spartan 规则"),
        GameInfo("losalamos", "洛斯阿拉莫斯象棋", "Fairy-Stockfish", true, note = "Los Alamos 规则"),

        // ===== 第四批扩展棋种 =====
        GameInfo("almost", "近似象棋", "Fairy-Stockfish", true, note = "Almost Chess"),
        GameInfo("codrus", "科德鲁斯象棋", "Fairy-Stockfish", true, note = "Codrus 规则"),
        GameInfo("coregal", "共治象棋", "Fairy-Stockfish", true, note = "Coregal 规则"),
        GameInfo("fairy", "仙灵象棋", "Fairy-Stockfish", true, note = "Fairy 规则"),
        GameInfo("flipello", "翻转黑白棋", "Fairy-Stockfish", true, note = "Flipello 规则"),
        GameInfo("flipello10", "十路翻转黑白棋", "Fairy-Stockfish", true, note = "10×10 Flipello"),
        GameInfo("flipersi", "翻转波斯棋", "Fairy-Stockfish", true, note = "Flipersi 规则"),
        GameInfo("foxhounds", "狐与猎犬", "Fairy-Stockfish", true, note = "Fox and Hounds 规则"),
        GameInfo("gardner", "加德纳象棋", "Fairy-Stockfish", true, note = "Gardner 规则"),
        GameInfo("gustav3", "古斯塔夫三世象棋", "Fairy-Stockfish", true, note = "Gustav III 规则"),
        GameInfo("isolation7x7", "7×7 隔离棋", "Fairy-Stockfish", true, note = "7×7 Isolation"),
        GameInfo("judkins", "贾德金斯象棋", "Fairy-Stockfish", true, note = "Judkins 规则"),
        GameInfo("karouk", "卡鲁克象棋", "Fairy-Stockfish", true, note = "Karouk 规则"),
        GameInfo("koedem", "格斗象棋", "Fairy-Stockfish", true, note = "Koedem 规则"),
        GameInfo("legan", "莱甘象棋", "Fairy-Stockfish", true, note = "Legan 规则"),
        GameInfo("loopchess", "循环象棋", "Fairy-Stockfish", true, note = "Loop Chess 规则"),
        GameInfo("paradigm", "范式象棋", "Fairy-Stockfish", true, note = "Paradigm 规则"),
        GameInfo("petrified", "石化象棋", "Fairy-Stockfish", true, note = "Petrified 规则"),
        GameInfo("pocketknight", "口袋骑士", "Fairy-Stockfish", true, note = "Pocket Knight 规则"),
        GameInfo("shouse", "舍斯象棋", "Fairy-Stockfish", true, note = "Shouse 规则"),
        GameInfo("snailtrail", "蜗牛赛跑", "Fairy-Stockfish", true, note = "Snail Trail 规则"),
        GameInfo("tencubed", "立方象棋", "Fairy-Stockfish", true, note = "Ten Cubed 规则"),

        // ===== 2026-12 新版 Fairy-Stockfish 新增变体 =====
        GameInfo("amazons", "亚马逊棋（Amazons）", "Fairy-Stockfish", true, note = "放亚马逊女战士与箭，封锁对手"),
        GameInfo("duck", "鸭子棋", "Fairy-Stockfish", true, note = "每方多一只会挡路的鸭子"),
        GameInfo("nocheckatomic", "无将军原子象棋", "Fairy-Stockfish", true, note = "不判将军的原子象棋"),
        GameInfo("sortofalmost", "近似变体象棋", "Fairy-Stockfish", true, note = "Sort of Almost 规则"),
        GameInfo("perfect", "完美象棋", "Fairy-Stockfish", true, note = "加入大臣、大主教、亚马逊等强化棋子"),
        GameInfo("placement", "预置象棋", "Fairy-Stockfish", true, note = "开局先在底线摆放后排棋子")
    )).map { info ->
        // 凡是已接入 Fairy-Stockfish 通用变体页面的棋种，自动标记为可进入
        if (info.hasAi && !info.implemented && FairyVariants.find(info.id) != null) info.copy(implemented = true) else info
    }

    /** 「其他棋种」：棋盘与策略棋类（本地内置 AI，不依赖后端引擎）。 */
    val otherGames: List<GameInfo> = listOf(
        GameInfo("banqi", "翻棋（暗棋）", "内置本地 AI", true, true, note = "4×8 半棋盘 · 32 子暗置 · 首翻定色 · 支持人机/双人"),
        GameInfo("banqi_god", "翻棋上帝版", "内置本地 AI", true, true, note = "翻暗子时从气泡自选棋子并移出剩余池 · 支持人机/双人"),
        GameInfo("junqi", "军棋 / 四国军棋", "内置本地 AI", true, true, note = "标准 5×12 陆战棋三种玩法：明棋、暗棋（布阵暗置+系统裁判）、翻棋（50 子混洗·首翻定色）"),
        GameInfo("jungle", "斗兽棋", "内置本地 AI", true, true, note = "7×9 棋盘，含河流、兽穴、陷阱、狮虎跳河、鼠吃象"),
        GameInfo("chinese_checkers", "中国跳棋", "内置本地 AI", true, true, note = "121 孔标准六角星棋盘，支持连跳"),
        GameInfo("aeroplane", "飞行棋", "内置本地 AI", true, true, note = "经典中国飞行棋（图3棋盘）：四角基地、52 格外圈、A–W 字母格、加油站虚线捷径、四色跑道与中心箭头"),
        GameInfo("jieqi", "揭棋", "内置本地 AI", true, true, note = "简化版 9×10 暗子象棋，首次移动翻开"),
        GameInfo("nine_mens_morris", "九子棋", "内置本地 AI", true, true, note = "摆子、走子、成三吃子、三子飞行"),
        GameInfo("tic_tac_toe", "井字棋", "内置本地 AI", true, true, note = "3×3，电脑使用必不败搜索"),
        GameInfo("hex", "六角棋 Hex", "内置本地 AI", true, true, note = "9×9 菱形棋盘，红方左右连通、蓝方上下连通，本地 MCTS AI"),
        GameInfo("quoridor", "步步为营（Quoridor 围栏棋）", "内置本地 AI", true, true, note = "9×9 棋盘、每方 10 道围栏，先到底线者胜"),
        GameInfo("oware", "播棋（Oware / Awale）", "内置本地 AI", true, true, note = "12 坑每坑 4 子，逆时针播种（超 11 子跳起手坑）、2/3 连吃，先满 25 子胜"),
        GameInfo("hive", "昆虫棋（Hive / Mzinga）", "内置本地 AI", true, true, note = "标准 11 子：蜂后/蜘蛛/甲虫/蚱蜢/蚂蚁，围死对方蜂后胜"),
        GameInfo("dots_boxes", "点格棋（Dots and Boxes）", "内置本地 AI", true, true, note = "5×5 点阵成盒计分，残局精确搜索，盒多者胜"),
        GameInfo("havannah", "六边形连线棋（Havannah）", "内置本地 AI", true, true, note = "边长 5 六角棋盘，连成环或连接两角/三边胜"),
        GameInfo("pentago", "Pentago（五子转盘）", "内置本地 AI", true, true, note = "6×6 四象限，每手落子后旋转一个象限，五连者胜")
    )

    /** 非棋类的小众本地 AI 游戏（牌类与益智解谜），归入「其他游戏」。 */
    val casualGames: List<GameInfo> = listOf(
        GameInfo("rubik3d", "3D 魔方（2～32 阶）", "OpenGL 3D", true, true, note = "2～32 阶经典 N×N 正方体魔方，实体塑料风格，支持拖动转层、缩放、随机打乱、提示与自动还原"),
        GameInfo("puzzle15", "数字华容道（3×3～8×8）", "内置本地 AI", true, true, note = "3×3～8×8 滑块拼图，小盘面精确求解，大盘面启发式提示与帮走"),
        GameInfo("sudoku", "数独", "内置本地 AI", true, true, note = "标准 9×9，候选数显示、唯一候选/隐性单数提示与回溯提示"),
        GameInfo("guandan", "掼蛋", "内置本地 AI", true, true, note = "两副牌 108 张组队，固定级牌 2，含连对/钢板/接风与双上单上结算"),
        GameInfo("texas_holdem", "德州扑克", "内置本地 AI", true, true, note = "单挑 1000 筹码、盲注 10/20，本地蒙特卡洛胜率决策"),
        GameInfo("mastermind", "猜数字（Mastermind）", "内置本地 AI", true, true, note = "4 位彩钉猜谜，几 A 几 B 提示，Knuth 极小化极大提示器"),
        GameInfo("sokoban", "推箱子（Sokoban）", "内置本地 AI", true, true, note = "10 个仓库关卡，A* 推箱搜索（死格剪枝）提供提示/帮走一步"),
        GameInfo("uno", "UNO", "内置本地 AI", true, true, note = "标准 108 张四色牌，你与 3 个电脑对战，先出完手牌胜")
    )

    private val allById: Map<String, GameInfo> = (aiGames + otherGames + casualGames).associateBy { it.id }

    fun find(id: String?): GameInfo? = id?.let { allById[it] }
}