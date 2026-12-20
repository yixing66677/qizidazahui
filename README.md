# 棋子大杂烩

简体中文 | [English](README.en.md)

一款基于 Android（Kotlin）的**全离线棋牌 / 益智游戏合集**，内置大量开源 AI 引擎与本地 AI 算法，支持中英文界面、自动存档、提示、撤销与多种对局设置。

> 默认只靠手机本地算力运行；电脑后端（Windows + Python）属于**可选增强**，不接后端也能玩全部内容。

---

## 游戏内容

### 1. 开源 AI 引擎棋种

| 类别 | 内容 |
| --- | --- |
| 主流棋类 | 中国象棋（Pikafish）、国际象棋（Stockfish）、日本将棋（YaneuraOu）、围棋（KataGo）、黑白棋（Edax）、五子棋 / 标准五子棋 / 连珠禁手（Rapfi） |
| 连珠 / 跳棋 | 四子棋、六子棋、国际跳棋 100 格（Scan）、西洋跳棋、俄罗斯跳棋、巴西跳棋、弗里斯兰跳棋、反跳棋、Killer 跳棋 |
| Fairy-Stockfish 变体 | 原子象棋、疯狂象棋、反象棋、三将棋、占山为王、赛跑王、虫群、Chess960、卡帕布兰卡、大象棋、塞拉万棋、韩国象棋、泰国象棋、波斯象棋、蒙古象棋、亚马逊象棋等一百多种规则变体 |
| 内置本地 AI 棋类 | 双陆棋、马来西亚象棋、经典中国飞行棋、军棋、揭棋、翻棋（暗棋）、九子棋、井字棋、中国跳棋等 |

### 2. 小众本地 AI 棋牌（14 款，不接后端）

- **益智类**：15 数码（数字华容道）、数独、猜数字 Mastermind、推箱子（**100 关**）
- **对弈类**：六角棋 Hex、步步为营 Quoridor、Havannah 六角连线、旋转五子棋 Pentago、点格棋 Dots & Boxes、播棋 Oware
- **牌类**：掼蛋（两副牌 4 人）、德州扑克（单挑）、UNO（1 对 3）

每款都带本地 AI、提示、新局 / 设置、自动存档读档与英文翻译；入口与玩法说明见游戏内界面。

### 3. 热门休闲游戏

斗地主、麻将（简化 / 国标 / 立直）、21 点、2048、贪吃蛇、扫雷（支持自定义棋盘）、俄罗斯方块、纸牌接龙、蜘蛛纸牌、空当接龙。

---

## 主要特性

- **全离线运行**：内置引擎和本地 AI 默认无需联网；可选的电脑后端用于更强算力。
- **多档 AI 强度**：支持入门 / 进阶 / 大师等档位、提示等级与先手设置。
- **开局即玩**：棋类对局设置、翻转棋盘、悔棋 / 撤销、提示与帮走。
- **自动存档**：退出或切后台时保存当前对局，重新进入可继续。
- **中英文界面**：设置里可切换语言，覆盖菜单、按钮、对局状态与提示文案。
- **横竖屏适配**：按设备方向与安全区自动排布，牌类与纸牌游戏主要使用横屏。
- **百关推箱子**：10 个经典关 + 90 个保证可解的生成关，共 100 关；支持选关、通关进度与撤销。

---

## 构建与测试

### 环境要求

- Android SDK Platform **37**（`compileSdk / targetSdk = 37`）
- **JDK 17 或以上**（本项目在 JDK 25 下验证）
- Gradle 使用仓库自带 Wrapper（AGP 9.4.0）
- 最低 Android 版本：**Android 8.0（API 26）**
- ABI：**arm64-v8a**（原生引擎只有 64 位 ARM 库）

### 获取代码

大体积的原生引擎库与权重文件使用 **Git LFS** 存放，克隆前先安装并初始化 LFS：

```bash
git lfs install
git clone https://github.com/yixing66677/qizidazahui.git
cd qizidazahui
```

> 如果只克隆源码、不拉取 LFS 文件，可以正常阅读代码，但 App 内的原生 AI 引擎无法运行。只想体验可以直接下载 GitHub Releases 里的 APK。

首次从源码构建前，需要配置 Android SDK 路径：用 Android Studio 打开工程会自动生成 `local.properties`；命令行构建可设置 `ANDROID_HOME` 环境变量，或在工程根目录新建 `local.properties` 并写入 `sdk.dir=<SDK 路径>`。

### 编译 Debug APK

Windows：

```bat
gradlew.bat testDebugUnitTest assembleDebug
```

macOS / Linux：

```bash
./gradlew testDebugUnitTest assembleDebug
```

构建产物位于：

```
app/build/outputs/apk/debug/app-debug.apk
```

### 编译 Release 正式版

Windows：

```bat
gradlew.bat assembleRelease
```

macOS / Linux：

```bash
./gradlew assembleRelease
```

构建产物位于：

```
app/build/outputs/apk/release/app-release-unsigned.apk
```

正式版 APK 需要对齐并用自己的签名密钥签名：

```bash
zipalign -p -f 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
apksigner sign --ks <你的密钥库> --ks-key-alias <别名> --out 棋子大杂烩.apk app-release-aligned.apk
```

**签名密钥、密码与 `local.properties` 都不要提交到仓库**，它们已被 `.gitignore` 排除。

### 运行单元测试

```bat
gradlew.bat testDebugUnitTest
```

测试覆盖棋类 / 牌类 / 益智类核心规则、AI 决策、100 关推箱子可解性校验、翻译审计相关逻辑等，共 **300 项** 测试。

---

## 可选：电脑后端推理服务

主界面右上角「接入后端」可填写电脑的局域网地址（例如 `http://192.168.1.23:8765`），把计算量大的引擎棋种交给电脑上的原生引擎。

- 启动方式、接口与注意事项见 [`backend/README.md`](backend/README.md)
- 后端只负责原生引擎棋种；14 款小众本地 AI 棋牌与热门休闲游戏始终在手机本地运行
- `backend/engines/`、`backend/models/`、`backend/downloads/`、`backend/third_party/`、`backend/src/fairy_new/`、`backend/src/connect4/` 等目录包含大型二进制、模型或第三方源码副本，**未纳入主仓库**，需要按后端说明在本机自行准备。`backend/README.md` 与 `backend/server.py` 保留了完整的目录约定。

---

## 项目结构

```
.
├── app/                          Android App（Kotlin）
│   ├── src/main/java/com/example/xiangqi/
│   │   ├── core/                 游戏目录、存档、引擎通信、GameStore
│   │   ├── games/chess/          国际象棋
│   │   ├── games/gomoku/         五子棋 / 连珠
│   │   ├── games/reversi/        黑白棋
│   │   ├── games/shogi/          将棋
│   │   ├── games/go/             围棋
│   │   ├── games/variant/        Fairy-Stockfish 变体
│   │   ├── games/popular/        斗地主、麻将、纸牌、扫雷等
│   │   └── games/other/          小众棋牌与益智游戏（本地 AI）
│   ├── src/main/assets/          牌面、开局库、模型权重、i18n_en.json
│   ├── src/main/jniLibs/         arm64-v8a 原生引擎库
│   └── src/test/                  JUnit 单元测试
├── backend/                      Windows 本机后端（Python）
├── docs/                         棋种玩法与外观核对文档
├── gradle/                       Gradle Wrapper 与版本目录
├── .gitattributes                Git LFS 规则
└── .gitignore
```

---

## 规则说明与已知简化

- **推箱子**：第 11–100 关由逆向拉箱算法生成，保证每个关卡可解；求解提示限制在约 1.1 秒 / 16 万节点内。
- **昆虫棋 Hive**：标准 11 子规则；同一局面第三次出现判和（写入存档）。
- **UNO**：标准 108 张牌；设置里可开关「抽牌后可立即出」（默认开启，摸到能出的牌可以立刻打出或选择不出）。
- **德州扑克**：单挑无限注简化版（固定加注额、全下时自动退回未跟注筹码）。
- **掼蛋**：简化规则（两副牌 4 人、固定级牌 2；暂未实现进贡 / 还贡、逢人配与跨局升级）。
- **数独 / 15 数码 / Mastermind**：内置本地生成器与逻辑求解 / 提示，不依赖网络。

---

## 第三方引擎与声明

本项目使用了多个开源引擎与素材（包括但不限于 Pikafish、Stockfish、YaneuraOu、KataGo、Edax、Rapfi、Scan、Fairy-Stockfish、Mortal / MahjongGB 等），其版权与许可归各自作者所有，使用时请遵守对应项目的开源协议。若准备公开分发或商用，请核对每个引擎 / 模型的许可条款，并补充本仓库的开源许可证（`LICENSE`）。