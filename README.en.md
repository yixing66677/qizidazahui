# Qizi Mix (棋子大杂烩)

English | [简体中文](README.md)

An **all-in-one, fully offline board, card, puzzle, and 3D Rubik's cube game collection** for Android, built with Kotlin. It bundles a wide range of open-source AI engines and on-device AI algorithms, and supports a Chinese/English UI, online multiplayer, auto-save, hints, undo, and a variety of match settings.

> Everything runs on the phone by default. The optional desktop backend (Windows + Python) is an **optional enhancement** — all games are playable without it.

---

## Games

### 1. Games powered by open-source AI engines

| Category | Contents |
| --- | --- |
| Mainstream abstract games | Xiangqi / Chinese Chess (Pikafish), Chess (Stockfish), Shogi (YaneuraOu), Go / Weiqi (KataGo), Reversi / Othello (Edax), Gomoku / Standard Gomoku / Renju with forbidden moves (Rapfi) |
| Connection & draughts family | Connect Four, Connect6, International Draughts 100-square (Scan), English Draughts, Russian Draughts, Brazilian Draughts, Frisian Draughts, Antidraughts, Killer Draughts |
| Fairy-Stockfish variants | Atomic Chess, Crazyhouse, Antichess, Three-check, King of the Hill, Racing Kings, Horde, Chess960, Capablanca Chess, Grand Chess, Seirawan Chess, Janggi (Korean Chess), Makruk (Thai Chess), Shatranj (Persian Chess), Shatar (Mongolian Chess), Amazons, and 100+ rule variants |
| Bughouse | Bughouse (dedicated double-board UI; each of the four seats can be set to human or computer) |
| Games with built-in local AI | Backgammon, Malaysian Chess, Aeroplane Chess, Junqi / Luzhanqi (open, dark, and flip modes), Jieqi, Banqi (dark chess), Nine Men's Morris, Tic-Tac-Toe, Chinese Checkers, etc. |

### 2. Local-AI board, card, and puzzle games (no backend required)

- **Puzzles**: 15 Puzzle / sliding numbers (3×3 to 8×8), Sudoku, Mastermind, Sokoban (**500 levels**, increasing difficulty)
- **Strategy / abstract**: Hex, Quoridor, Havannah, Pentago, Dots and Boxes, Oware
- **Cards**: Guandan (two-deck, 4-player), Texas Hold'em (heads-up), UNO (1 vs 3 AI)

Each title includes local AI, hints, new-game/settings options, auto-save and restore, and English localization. See the in-game screens for rules and controls.

### 3. Popular casual games

Dou Dizhu (Landlord), Mahjong (Simplified / MCR / Riichi), Blackjack, 2048, Snake, Minesweeper (custom board sizes, pinch zoom), Tetris, Klondike Solitaire, Spider Solitaire, FreeCell.

### 4. 3D Rubik's Cubes & Online Multiplayer

- **3D Rubik's Cubes**: standard 2×2 to 32×32 cubes plus irregular puzzles such as Mirror, Pyraminx, Skewb, Megaminx, and Square-1; rendered in a physical plastic-cube style with drag-to-turn, camera zoom, scramble, hints, undo, and step-by-step auto-solve based on the current real state.
- **Online mode**: LAN and Bluetooth connections covering Xiangqi, Chess, Shogi, Go, and Gomoku (three variants); random first-player assignment, pop-up hint/undo requests to the opponent, and a menu with flip board, move history, settings, about, resign, and chat.

---

## Key Features

- **Fully offline**: bundled engines and local AI need no network by default; the optional desktop backend provides extra compute power, and online mode only communicates over LAN / Bluetooth.
- **Multi-architecture native engines**: ARM64 uses Pikafish / Stockfish / YaneuraOu / KataGo / Edax / Rapfi / Scan / Fairy-Stockfish; x86_64 uses Fairy-Stockfish for Xiangqi, Chess, Shogi, and variants. The main screen shows the engine actually in use.
- **Multiple AI strength levels**: Beginner / Intermediate / Master, plus hint levels and first-player options.
- **Ready to play**: per-game match settings, board flipping, undo/take-back, hints, and assisted moves.
- **Auto-save**: the current game is saved when you exit or switch to the background, and restored when you return.
- **Complete Chinese & English UI**: switch languages in Settings; covers menus, buttons, rules, dynamic status, dialogs, chat, and prompts.
- **Portrait & landscape support**: layouts adapt to device orientation and safe areas; card and solitaire games mainly use landscape, while Minesweeper stays portrait with pinch zoom.
- **500-level Sokoban**: increasing difficulty with level select, progress tracking, hints, and undo.

---

## Build & Test

### Requirements

- Android SDK Platform **37** (`compileSdk / targetSdk = 37`)
- **JDK 17 or newer** (verified with JDK 25)
- Bundled Gradle Wrapper (AGP 9.4.0)
- Minimum Android version: **Android 8.0 (API 26)**
- ABI: **arm64-v8a + x86_64** (ARM64 bundles the full native engines; x86_64 only carries Fairy-Stockfish with its Xiangqi and Shogi weights)

### Getting the source

Large native engine libraries and weight files (`*.so`, `*.nnue`, opening books, and evaluation files) are stored with **Git LFS**. Install and initialize LFS before cloning:

```bash
git lfs install
git clone https://github.com/yixing66677/qizidazahui.git
cd qizidazahui
```

> Cloning without pulling LFS objects is fine for reading code, but the native AI engines will not work in the app. To try the app directly, download the APK from GitHub Releases.

Before building from source, configure the Android SDK location: opening the project in Android Studio generates `local.properties` automatically; for command-line builds, set `ANDROID_HOME` or create `local.properties` in the project root with `sdk.dir=<SDK path>`.

### Build the Debug APK

Windows:

```bat
gradlew.bat testDebugUnitTest assembleDebug
```

macOS / Linux:

```bash
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to:

```
app/build/outputs/apk/debug/app-debug.apk
```

### Build the Release APK

Windows:

```bat
gradlew.bat assembleRelease
```

macOS / Linux:

```bash
./gradlew assembleRelease
```

The APK is written to:

```
app/build/outputs/apk/release/app-release.apk
```

If a local `keystore.properties` exists in the project root, the release build is automatically signed with that key and written as `app-release.apk` above. Otherwise it produces `app-release-unsigned.apk`, which you can align and sign manually:

```bash
zipalign -p -f 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
apksigner sign --ks <your-keystore> --ks-key-alias <alias> --out qizi-mix.apk app-release-aligned.apk
```

**Do not commit signing keys, passwords, or `local.properties` to the repository** — they are excluded by `.gitignore`. Release builds enable R8 minification, resource shrinking, and optimization; keep rules live in `app/src/main/keepRules/rules.keep`.

### Run unit tests

```bat
gradlew.bat testDebugUnitTest
```

Tests cover core rules for board, card, and puzzle games, built-in AI decisions, solvability of all 500 Sokoban levels, 3D Rubik's cube solvers, Bughouse rules, menu search, and localization audit logic.

---

## Optional: Desktop Backend Inference Service

Use **Connect Backend** in the top-right corner of the main screen to enter your PC's LAN address (e.g. `http://192.168.1.23:8765`) and offload compute-heavy engine games to native engines running on the PC.

- Startup, API, and notes: [`backend/README.md`](backend/README.md) (in Chinese)
- The backend only serves games powered by native engines; local-AI board/card/puzzle games and casual games always run on-device
- `backend/engines/`, `backend/models/`, `backend/downloads/`, `backend/third_party/`, `backend/src/fairy_new/`, and `backend/src/connect4/` contain large binaries, models, or third-party source copies and are **not included in the main repository**. Prepare them locally as described in the backend docs. `backend/README.md` and `backend/server.py` document the expected directory layout.

---

## Project Structure

```
.
├── app/                          Android app (Kotlin)
│   ├── src/main/java/com/example/xiangqi/
│   │   ├── core/                 Game catalog, saves, engine IPC, GameStore
│   │   ├── games/chess/          Chess
│   │   ├── games/gomoku/         Gomoku / Renju
│   │   ├── games/reversi/        Reversi / Othello
│   │   ├── games/shogi/          Shogi
│   │   ├── games/go/             Go / Weiqi
│   │   ├── games/variant/        Fairy-Stockfish variants
│   │   ├── games/popular/        Dou Dizhu, Mahjong, solitaire, Minesweeper, Tetris, Snake, etc.
│   │   ├── games/other/          Local-AI board/card/puzzle games
│   │   ├── games/rubik3d/        3D Rubik's cubes (2×2–32×32 and irregular puzzles)
│   │   ├── games/bughouse/       Bughouse double-board chess
│   │   └── online/               LAN / Bluetooth lobby and match sync
│   ├── src/main/assets/          Cards, opening books, model weights, Shogi pieces, i18n_en.json
│   ├── src/main/jniLibs/         arm64-v8a / x86_64 native engine libraries
│   ├── src/main/keepRules/       R8 keep rules
│   └── src/test/                 JUnit unit tests
├── backend/                      Optional Windows desktop backend (Python)
├── docs/                         Game rules and UI audit documents (Chinese)
├── gradle/                       Gradle Wrapper and version catalog
├── .gitattributes                Git LFS rules
└── .gitignore
```

---

## Rules & Known Simplifications

- **Sokoban**: 500 levels with gradually increasing difficulty, all guaranteed solvable; hint search has time and node limits to avoid freezing.
- **Hive**: standard 11-piece rules; the third repetition of the same position is a draw (persisted in saves).
- **UNO**: standard 108-card deck; Settings includes a **Play immediately after drawing** toggle (on by default — after drawing a playable card, you may play it right away or choose not to).
- **Texas Hold'em**: simplified heads-up no-limit version (fixed raise amount; uncalled all-in chips are returned automatically).
- **Guandan**: simplified rules (4 players, two decks, fixed level rank 2; no tribute/return tribute, wild cards, or multi-round level upgrades yet).
- **Sudoku / 15 Puzzle / Mastermind**: built-in local generators and logical solvers/hints, no network required.

---

## Third-Party Engines & Notices

This project uses multiple open-source engines and assets (including but not limited to Pikafish, Stockfish, YaneuraOu, KataGo, Edax, Rapfi, Scan, Fairy-Stockfish, and Mortal / MahjongGB). Copyrights and licenses belong to their respective authors; follow each project's license when using them. Before public distribution or commercial use, verify the license terms of every engine and model, and add an open-source license (`LICENSE`) for this repository.

### Chinese Chess Audio Credits

Chinese Chess uses bundled local WAV sound effects (no network and no system TTS) from MIT-licensed open-source projects:

- Piece move `xiangqi_move.wav`, capture `xiangqi_capture.wav`, and checkmate voice `xiangqi_checkmate.wav`: [zfdang/chinese-chess-fish-android](https://github.com/zfdang/chinese-chess-fish-android) (Copyright (c) 2024 Zhengfa Dang, MIT)
- "吃" (capture) voice `xiangqi_eat.wav` and "将军" (check) voice `xiangqi_check.wav`: [jinkdx/xiangqi-android](https://github.com/jinkdx/xiangqi-android) (Copyright (c) 2026 jinkdx, MIT)

The clips were trimmed of silence and peak-normalized. Full MIT license texts are bundled in `app/src/main/assets/licenses/`. Card games (Dou Dizhu / Guandan / Texas Hold'em / Blackjack / UNO / Solitaire / Mahjong) keep using the existing local card/mahjong PNG assets and need no additional network assets.