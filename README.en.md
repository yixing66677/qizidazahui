# Qizi Mix (棋子大杂烩)

English | [简体中文](README.md)

An **all-in-one, fully offline board, card, and puzzle game collection** for Android, built with Kotlin. It bundles a wide range of open-source AI engines and on-device AI algorithms, and supports a Chinese/English UI, auto-save, hints, undo, and a variety of match settings.

> Everything runs on the phone by default. The optional desktop backend (Windows + Python) is an **optional enhancement** — all games are playable without it.

---

## Games

### 1. Games powered by open-source AI engines

| Category | Contents |
| --- | --- |
| Mainstream abstract games | Xiangqi / Chinese Chess (Pikafish), Chess (Stockfish), Shogi (YaneuraOu), Go / Weiqi (KataGo), Reversi / Othello (Edax), Gomoku / Standard Gomoku / Renju with forbidden moves (Rapfi) |
| Connection & draughts family | Connect Four, Connect6, International Draughts 100-square (Scan), English Draughts, Russian Draughts, Brazilian Draughts, Frisian Draughts, Antidraughts, Killer Draughts |
| Fairy-Stockfish variants | Atomic Chess, Crazyhouse, Antichess, Three-check, King of the Hill, Racing Kings, Horde, Chess960, Capablanca Chess, Grand Chess, Seirawan Chess, Janggi (Korean Chess), Makruk (Thai Chess), Shatranj (Persian Chess), Shatar (Mongolian Chess), Amazons, and 100+ rule variants |
| Games with built-in local AI | Backgammon, Malaysian Chess, Aeroplane Chess, Junqi (Luzhanqi), Jieqi, Banqi (dark chess), Nine Men's Morris, Tic-Tac-Toe, Chinese Checkers, etc. |

### 2. Niche local-AI games (14 titles, no backend required)

- **Puzzles**: 15 Puzzle (sliding numbers), Sudoku, Mastermind, Sokoban (**100 levels**)
- **Strategy / abstract**: Hex, Quoridor, Havannah, Pentago, Dots and Boxes, Oware
- **Cards**: Guandan (two-deck, 4-player), Texas Hold'em (heads-up), UNO (1 vs 3 AI)

Each title includes local AI, hints, new-game/settings options, auto-save and restore, and English localization. See the in-game screens for rules and controls.

### 3. Popular casual games

Dou Dizhu (Landlord), Mahjong (Simplified / MCR / Riichi), Blackjack, 2048, Snake, Minesweeper (custom board sizes), Tetris, Klondike Solitaire, Spider Solitaire, FreeCell.

---

## Key Features

- **Fully offline**: bundled engines and local AI need no network by default; the optional desktop backend provides extra compute power.
- **Multiple AI strength levels**: Beginner / Intermediate / Master, plus hint levels and first-player options.
- **Ready to play**: per-game match settings, board flipping, undo/take-back, hints, and assisted moves.
- **Auto-save**: the current game is saved when you exit or switch to the background, and restored when you return.
- **Chinese & English UI**: switch languages in Settings; covers menus, buttons, game status, and prompt messages.
- **Portrait & landscape support**: layouts adapt to device orientation and safe areas; card and solitaire games mainly use landscape.
- **100-level Sokoban**: 10 classic levels + 90 generated, guaranteed-solvable levels (100 total), with level select, progress tracking, and undo.

---

## Build & Test

### Requirements

- Android SDK Platform **37** (`compileSdk / targetSdk = 37`)
- **JDK 17 or newer** (verified with JDK 25)
- Bundled Gradle Wrapper (AGP 9.4.0)
- Minimum Android version: **Android 8.0 (API 26)**
- ABI: **arm64-v8a** only (the native engines are 64-bit ARM libraries)

### Getting the source

Large native engine libraries and model weights are stored with **Git LFS**. Install and initialize LFS before cloning:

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

The unsigned APK is written to:

```
app/build/outputs/apk/release/app-release-unsigned.apk
```

Align and sign the Release APK with your own keystore:

```bash
zipalign -p -f 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
apksigner sign --ks <your-keystore> --ks-key-alias <alias> --out qizi-mix.apk app-release-aligned.apk
```

**Do not commit signing keys, passwords, or `local.properties` to the repository** — they are excluded by `.gitignore`.

### Run unit tests

```bat
gradlew.bat testDebugUnitTest
```

Tests cover core rules for board, card, and puzzle games, AI decisions, solvability validation for all 100 Sokoban levels, and localization audit logic: **300 tests** in total.

---

## Optional: Desktop Backend Inference Service

Use **Connect Backend** in the top-right corner of the main screen to enter your PC's LAN address (e.g. `http://192.168.1.23:8765`) and offload compute-heavy engine games to native engines running on the PC.

- Startup, API, and notes: [`backend/README.md`](backend/README.md) (in Chinese)
- The backend only serves games powered by native engines; the 14 niche local-AI games and casual games always run on-device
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
│   │   ├── games/popular/        Dou Dizhu, Mahjong, solitaire, Minesweeper, etc.
│   │   └── games/other/          Niche board/card/puzzle games (local AI)
│   ├── src/main/assets/          Cards, opening books, model weights, i18n_en.json
│   ├── src/main/jniLibs/         arm64-v8a native engine libraries
│   └── src/test/                 JUnit unit tests
├── backend/                      Optional Windows desktop backend (Python)
├── docs/                         Game rules and UI audit documents (Chinese)
├── gradle/                       Gradle Wrapper and version catalog
├── .gitattributes                Git LFS rules
└── .gitignore
```

---

## Rules & Known Simplifications

- **Sokoban**: levels 11–100 are generated by a reverse-pull algorithm, with every level guaranteed solvable; the hint solver is limited to about 1.1 seconds / 160,000 nodes.
- **Hive**: standard 11-piece rules; the third repetition of the same position is a draw (persisted in saves).
- **UNO**: standard 108-card deck; Settings includes a **Play immediately after drawing** toggle (on by default — after drawing a playable card, you may play it right away or choose not to).
- **Texas Hold'em**: simplified heads-up no-limit version (fixed raise amount; uncalled all-in chips are returned automatically).
- **Guandan**: simplified rules (4 players, two decks, fixed level rank 2; no tribute/return tribute, wild cards, or multi-round level upgrades yet).
- **Sudoku / 15 Puzzle / Mastermind**: built-in local generators and logical solvers/hints, no network required.

---

## Third-Party Engines & Notices

This project uses multiple open-source engines and assets (including but not limited to Pikafish, Stockfish, YaneuraOu, KataGo, Edax, Rapfi, Scan, Fairy-Stockfish, and Mortal / MahjongGB). Copyrights and licenses belong to their respective authors; follow each project's license when using them. Before public distribution or commercial use, verify the license terms of every engine and model, and add an open-source license (`LICENSE`) for this repository.