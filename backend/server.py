#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
棋子大杂烩 - 本地后端推理网关

在这台 Windows 电脑上运行各个原生 AI 引擎，App 填了后端地址后会通过
HTTP 请求这里算棋，不再在手机上跑本地引擎。

接口：
  GET  /api/health            健康检查 + 引擎清单
  POST /api/move              让指定引擎算一手
  POST /api/state             Fairy-Stockfish 变体局面解析（FEN + 合法着法）
"""
import argparse
import json
import os
import queue
import re
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import mahjong_ai
import ddz_ai

ROOT = os.path.dirname(os.path.abspath(__file__))
ENG = os.path.join(ROOT, "engines")
SELF = os.path.abspath(__file__)


def exe(*parts):
    return os.path.join(ENG, *parts)


ENGINE_FILES = {
    "pikafish": exe("pikafish", "pikafish.exe"),
    "stockfish": exe("stockfish", "stockfish.exe"),
    "fairy": exe("fairy", "fairy-latest.exe"),
    "yaneuraou": exe("yaneuraou", "YaneuraOu.exe"),
    "rapfi": exe("rapfi", "pbrain-rapfi-windows-avx2.exe"),
    "edax": exe("edax", "wEdax-x86-64-v3.exe"),
    "katago": exe("katago", "katago.exe"),
    "scan": exe("scan", "scan.exe"),
    "connect4": exe("connect4", "connect4.exe"),
    "connect6": exe("cloudict", "cloudict.exe"),
}


def log(msg):
    print(time.strftime("%H:%M:%S"), msg, flush=True)


class LineProcess:
    def __init__(self, cmd, cwd=None):
        self.proc = subprocess.Popen(
            cmd,
            cwd=cwd,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
        )
        self.q = queue.Queue()
        self.closed = False
        self._t = threading.Thread(target=self._reader, daemon=True)
        self._t.start()

    def _reader(self):
        try:
            for line in self.proc.stdout:
                self.q.put(line.rstrip("\r\n"))
        except Exception:
            pass
        finally:
            self.closed = True
            self.q.put(None)

    def send(self, line):
        try:
            self.proc.stdin.write(line + "\n")
            self.proc.stdin.flush()
        except Exception:
            pass

    def read_until(self, predicate, timeout, collect=None):
        deadline = time.time() + timeout
        while time.time() < deadline:
            remain = max(0.01, deadline - time.time())
            try:
                line = self.q.get(timeout=min(0.25, remain))
            except queue.Empty:
                if self.proc.poll() is not None and self.q.empty():
                    return None
                continue
            if line is None:
                return None
            if collect is not None:
                collect.append(line)
            if predicate(line):
                return line
        return None

    def drain(self, timeout=0.1):
        out = []
        end = time.time() + timeout
        while time.time() < end:
            try:
                line = self.q.get(timeout=0.02)
            except queue.Empty:
                break
            if line is None:
                break
            out.append(line)
        return out

    def kill(self):
        try:
            self.proc.kill()
        except Exception:
            pass
        try:
            self.proc.stdin.close()
        except Exception:
            pass
        try:
            self.proc.wait(timeout=1)
        except Exception:
            pass


def level_value(level, default_type="movetime", default_value=1500):
    if not isinstance(level, dict):
        return default_type, default_value
    t = str(level.get("type", default_type))
    try:
        v = int(level.get("value", default_value))
    except Exception:
        v = default_value
    return t, max(1, v)


def clamp_int(v, lo, hi, default):
    try:
        n = int(v)
    except Exception:
        n = default
    return max(lo, min(hi, n))


# ---------------------------------------------------------------------------
# UCI / USI 类引擎
# ---------------------------------------------------------------------------

def _uci_go_cmd(t, v, max_depth=18):
    if t == "depth":
        return "go depth %d" % clamp_int(v, 1, max_depth, 6), 8 + clamp_int(v, 1, max_depth, 6) * 6
    ms = clamp_int(v, 50, 30000, 1500)
    return "go movetime %d" % ms, ms / 1000.0 + 12


def pikafish_move(body):
    """中国象棋 Pikafish：支持 FEN + 历史着法 + MultiPV。"""
    fen = str(body.get("fen", "")).strip()
    moves = body.get("moves") or []
    if not fen:
        raise ValueError("缺少 fen")
    depth = clamp_int(body.get("depth", 12), 1, 24, 12)
    multipv = clamp_int(body.get("multipv", 1), 1, 5, 1)
    threads = clamp_int(body.get("threads", 2), 1, 16, 2)
    p = LineProcess([ENGINE_FILES["pikafish"]], cwd=os.path.dirname(ENGINE_FILES["pikafish"]))
    try:
        p.send("uci")
        p.send("setoption name EvalFile value " + exe("pikafish", "pikafish.nnue"))
        p.send("setoption name Threads value %d" % threads)
        p.send("setoption name Hash value 256")
        p.send("setoption name MultiPV value %d" % multipv)
        p.send("setoption name Repetition Rule value AsianRule")
        p.send("setoption name Sixty Move Rule value true")
        p.send("isready")
        pos = "position fen " + fen
        if moves:
            pos += " moves " + " ".join(str(m) for m in moves)
        p.send(pos)
        p.send("go depth %d" % depth)
        timeout = 6 + depth * 6 + multipv * 2
        lines = []
        best = p.read_until(lambda l: l.startswith("bestmove"), timeout, lines)
        if not best:
            raise RuntimeError("pikafish 超时未返回 bestmove")
        pv = {}
        for line in lines:
            if not line.startswith("info") or " multipv " not in (" " + line + " "):
                continue
            mm = re.search(r"\bmultipv\s+(\d+)\b", line)
            mp = re.search(r"\bpv\s+(\S+)", line)
            if mm and mp:
                pv[int(mm.group(1))] = mp.group(1)
        first = best.split()[1] if len(best.split()) > 1 else "(none)"
        result = [first]
        for k in sorted(pv):
            if pv[k] not in result:
                result.append(pv[k])
        return {"move": first, "moves": result, "engine": "pikafish"}
    finally:
        p.kill()


def stockfish_move(body):
    fen = str(body.get("position", body.get("fen", ""))).strip()
    if not fen:
        raise ValueError("缺少 position(FEN)")
    t, v = level_value(body.get("level"), "depth", 10)
    go, timeout = _uci_go_cmd(t, v, 20)
    threads = clamp_int(body.get("threads", 2), 1, 16, 2)
    p = LineProcess([ENGINE_FILES["stockfish"]], cwd=os.path.dirname(ENGINE_FILES["stockfish"]))
    try:
        p.send("uci")
        p.send("setoption name Threads value %d" % threads)
        p.send("setoption name Hash value 256")
        p.send("isready")
        p.send("position fen " + fen)
        p.send(go)
        best = p.read_until(lambda l: l.startswith("bestmove"), timeout)
        if not best:
            raise RuntimeError("stockfish 超时未返回 bestmove")
        mv = best.split()[1] if len(best.split()) > 1 else "(none)"
        return {"move": mv, "engine": "stockfish"}
    finally:
        p.kill()


def fairy_setup(p, variant, threads=2):
    p.send("uci")
    # Fairy-Stockfish 经典评估即可覆盖全部变种；不指定不存在的权重文件，避免部分变种初始化报错
    if variant:
        p.send("setoption name UCI_Variant value " + str(variant))
    p.send("setoption name Threads value %d" % threads)
    p.send("isready")
    ready = p.read_until(lambda l: l == "readyok" or l.startswith("bestmove"), 20)
    if not ready:
        raise RuntimeError("fairy 初始化超时")


def fairy_move(body):
    variant = str(body.get("variant", "chess")).strip() or "chess"
    moves = body.get("moves")
    if moves is None:
        pos_raw = str(body.get("position", "")).strip()
        moves = pos_raw.split() if pos_raw else []
    if isinstance(moves, str):
        moves = moves.split()
    t, v = level_value(body.get("level"), "movetime", 1500)
    if t == "depth":
        go = "go depth %d" % clamp_int(v, 1, 14, 8)
        timeout = 8 + clamp_int(v, 1, 14, 8) * 5
    else:
        ms = clamp_int(v, 100, 15000, 1500)
        go = "go movetime %d" % ms
        timeout = ms / 1000.0 + 15
    p = LineProcess([ENGINE_FILES["fairy"]], cwd=os.path.dirname(ENGINE_FILES["fairy"]))
    try:
        fairy_setup(p, variant, clamp_int(body.get("threads", 2), 1, 16, 2))
        pos = "position startpos"
        if moves:
            pos += " moves " + " ".join(str(m) for m in moves)
        p.send(pos)
        p.send(go)
        best = p.read_until(lambda l: l.startswith("bestmove"), timeout)
        if not best:
            raise RuntimeError("fairy 超时未返回 bestmove")
        mv = best.split()[1] if len(best.split()) > 1 else "(none)"
        return {"move": mv, "engine": "fairy", "variant": variant}
    finally:
        p.kill()


def fairy_state(body):
    """返回 startpos + moves 后的 FEN 与全部合法着法。"""
    variant = str(body.get("variant", "chess")).strip() or "chess"
    moves = body.get("moves") or []
    if isinstance(moves, str):
        moves = moves.split()
    p = LineProcess([ENGINE_FILES["fairy"]], cwd=os.path.dirname(ENGINE_FILES["fairy"]))
    try:
        fairy_setup(p, variant, 1)
        pos = "position startpos"
        if moves:
            pos += " moves " + " ".join(str(m) for m in moves)
        p.send(pos)
        p.send("d")
        collected = []
        fen_line = p.read_until(lambda l: l.startswith("Fen: "), 6, collected)
        if not fen_line:
            raise RuntimeError("fairy 未返回 FEN")
        fen = fen_line[len("Fen: "):].strip()
        p.send("go perft 1")
        done = p.read_until(lambda l: l.startswith("Nodes searched"), 8, collected)
        legal = []
        seg = r"(?:[a-z]\d{1,2}[a-z]\d{1,2}[a-z+\-]*|\+?[A-Za-z]@[a-z]\d{1,2})"
        move_re = re.compile(r"^" + seg + r"(?:," + seg + r")*$")
        for l in collected:
            m = re.match(r"^([A-Za-z0-9+@,\-]+):\s+\d+", l.strip())
            if m and move_re.match(m.group(1)) and m.group(1) not in legal:
                legal.append(m.group(1))
        if not done:
            raise RuntimeError("fairy perft 超时")
        checkers = ""
        for l in collected:
            if l.startswith("Checkers:"):
                checkers = l.split(":", 1)[1].strip()
                break
        outcome = None
        if not legal:
            probe = []
            p.send("go depth 1")
            p.read_until(lambda l: l.startswith("bestmove"), 5, probe)
            for l in probe:
                if " score " in l:
                    outcome = l.split(" score ", 1)[1].strip()
                    break
        return {"ok": True, "fen": fen, "legal": legal, "variant": variant,
                "outcome": outcome, "checkers": checkers}
    finally:
        p.kill()


def yaneuraou_move(body):
    sfen = str(body.get("position", body.get("sfen", ""))).strip()
    if not sfen:
        raise ValueError("缺少 position(SFEN)")
    t, v = level_value(body.get("level"), "depth", 8)
    go, timeout = _uci_go_cmd(t, v, 18)
    p = LineProcess([ENGINE_FILES["yaneuraou"]], cwd=os.path.dirname(ENGINE_FILES["yaneuraou"]))
    try:
        p.send("usi")
        p.send("setoption name EvalDir value " + exe("yaneuraou", "eval"))
        p.send("setoption name USI_Hash value 256")
        p.send("setoption name USI_OwnBook value false")
        p.send("setoption name MinimumThinkingTime value 1")
        p.send("setoption name RoundUpToFullSecond value false")
        p.send("setoption name Threads value %d" % clamp_int(body.get("threads", 2), 1, 16, 2))
        p.send("isready")
        p.send("position sfen " + sfen)
        p.send(go)
        best = p.read_until(lambda l: l.startswith("bestmove"), timeout)
        if not best:
            raise RuntimeError("yaneuraou 超时未返回 bestmove")
        mv = best.split()[1] if len(best.split()) > 1 else "(none)"
        return {"move": mv, "engine": "yaneuraou"}
    finally:
        p.kill()


# ---------------------------------------------------------------------------
# Rapfi（Piskvork 协议）
# ---------------------------------------------------------------------------

RAPFI_MOVE_RE = re.compile(r"^(\d{1,2}),\s*(\d{1,2})$|^[a-zA-Z]\d{1,2}$")


def rapfi_move(body):
    position = str(body.get("position", "")).strip()
    if not position:
        raise ValueError("缺少 position(BOARD 文本)")
    rule = clamp_int(body.get("rule", 0), 0, 2, 0)
    threads = clamp_int(body.get("threads", 2), 1, 16, 2)
    t, v = level_value(body.get("level"), "movetime", 1500)
    ms = clamp_int(v, 100, 12000, 1500) if t == "movetime" else 2000
    p = LineProcess([ENGINE_FILES["rapfi"]], cwd=os.path.dirname(ENGINE_FILES["rapfi"]))
    try:
        p.send("START 15")
        ok = p.read_until(lambda l: l.strip() == "OK", 8)
        if not ok:
            raise RuntimeError("rapfi START 超时")
        p.send("INFO timeout_turn %d" % ms)
        p.send("INFO THREAD_NUM %d" % threads)
        p.send("INFO RULE %d" % rule)
        for line in position.splitlines():
            if line.strip():
                p.send(line)
        timeout = ms / 1000.0 + 15
        deadline = time.time() + timeout
        mv = None
        while time.time() < deadline:
            line = p.read_until(lambda l: bool(RAPFI_MOVE_RE.match(l.strip())), max(0.2, deadline - time.time()))
            if line is None:
                break
            mv = line.strip()
            # pbrain 可能先输出 OK/MESSAGE，再输出坐标；坐标即最终着法
            break
        if not mv:
            raise RuntimeError("rapfi 超时未返回着法")
        return {"move": mv, "engine": "rapfi"}
    finally:
        p.kill()


# ---------------------------------------------------------------------------
# Edax（黑白棋）
# ---------------------------------------------------------------------------

def edax_move(body):
    position = str(body.get("position", "")).strip()
    if not position:
        raise ValueError("缺少 position(init/play/go 文本)")
    t, v = level_value(body.get("level"), "movetime", 2000)
    if t == "depth":
        sec = 2
    else:
        sec = clamp_int((v + 999) // 1000, 1, 60, 2)
    threads = clamp_int(body.get("threads", 2), 1, 16, 2)
    cmd = [
        ENGINE_FILES["edax"], "-edax", "-n", str(threads), "-q",
        "-book-usage", "off", "-eval-file", exe("edax", "data", "eval.dat")
    ]
    p = LineProcess(cmd, cwd=os.path.dirname(ENGINE_FILES["edax"]))
    try:
        p.send("move-time %d" % sec)
        for line in position.splitlines():
            if line.strip():
                p.send(line)
        timeout = sec + 15
        line = p.read_until(lambda l: l.strip().startswith("Edax plays"), timeout)
        if not line:
            raise RuntimeError("edax 超时未返回着法")
        mv = line.strip().split("Edax plays", 1)[1].strip()
        if not mv:
            raise RuntimeError("edax 返回空着法")
        return {"move": mv, "engine": "edax"}
    finally:
        p.kill()


# ---------------------------------------------------------------------------
# KataGo（常驻 GTP 进程，带锁串行）
# ---------------------------------------------------------------------------

class KataGoWorker:
    def __init__(self):
        self.lock = threading.Lock()
        self.proc = None

    def _start(self):
        home = exe("katago", "home")
        os.makedirs(home, exist_ok=True)
        cfg = exe("katago", "default_gtp.cfg")
        model = exe("katago", "model.bin.gz")
        override = ",".join([
            "numSearchThreads=2",
            "ponderingEnabled=false",
            "logAllGTPCommunication=false",
            "logSearchInfo=false",
            "logToStderr=false",
            "allowResignation=false",
            "homeDataDir=" + home.replace("\\", "/"),
        ])
        cmd = [ENGINE_FILES["katago"], "gtp", "-model", model, "-config", cfg, "-override-config", override]
        self.proc = LineProcess(cmd, cwd=os.path.dirname(ENGINE_FILES["katago"]))

    def _stop(self):
        if self.proc:
            try:
                self.proc.send("quit")
            except Exception:
                pass
            self.proc.kill()
            self.proc = None

    def _command(self, cmd, timeout):
        self.proc.send(cmd)
        """读取到以 = 或 ? 开头的响应行。"""
        deadline = time.time() + timeout
        while time.time() < deadline:
            line = self.proc.read_until(lambda l: l.startswith("=") or l.startswith("?"),
                                        max(0.2, deadline - time.time()))
            if line is None:
                if self.proc.proc.poll() is not None:
                    raise RuntimeError("katago 进程已退出")
                raise TimeoutError("katago 响应超时: " + cmd)
            if line.startswith("?"):
                raise RuntimeError("katago 错误: " + line)
            return line[1:].strip()
        raise TimeoutError("katago 响应超时: " + cmd)

    def move(self, position, sec):
        with self.lock:
            try:
                if not self.proc or self.proc.proc.poll() is not None:
                    self._start()
                self._command("time_settings 0 %d 1" % sec, 8)
                lines = [l.strip() for l in position.splitlines() if l.strip()]
                last = ""
                for l in lines:
                    last = self._command(l, sec + 90)
                return last
            except Exception:
                self._stop()
                raise


KATAGO = KataGoWorker()


def depth_to_go_sec(depth):
    if depth <= 6: return 1
    if depth <= 10: return 3
    if depth <= 14: return 6
    if depth <= 18: return 12
    if depth <= 24: return 25
    return 50


def katago_move(body):
    position = str(body.get("position", "")).strip()
    if not position:
        raise ValueError("缺少 position(GTP 命令文本)")
    t, v = level_value(body.get("level"), "depth", 10)
    if t == "depth":
        sec = depth_to_go_sec(int(v))
    else:
        sec = clamp_int((v + 999) // 1000, 1, 60, 3)
    mv = KATAGO.move(position, sec)
    if mv == "" or mv.startswith("?"):
        raise RuntimeError("katago 未返回着法")
    return {"move": mv, "engine": "katago"}


# ---------------------------------------------------------------------------
# Scan（10×10 跳棋 HUB 协议）
# ---------------------------------------------------------------------------

def scan_move(body):
    variant = str(body.get("variant", "normal")).strip()
    if variant not in ("normal", "killer", "frisian", "losing"):
        raise ValueError("不支持的 Scan 规则: " + variant)
    pos = str(body.get("position", "")).strip()
    if not re.match(r"^[WB][wWbBe]{50}$", pos):
        raise ValueError("Scan position 格式错误")
    t, v = level_value(body.get("level"), "movetime", 1000)
    move_sec = clamp_int(v, 200, 10000, 1000) / 1000.0 if t == "movetime" else 1.0
    p = LineProcess([ENGINE_FILES["scan"], "hub"], cwd=os.path.dirname(ENGINE_FILES["scan"]))
    try:
        p.send("hub")
        wait = p.read_until(lambda l: l.strip() == "wait", 8)
        if not wait:
            raise RuntimeError("scan 握手超时")
        p.send("set-param name=variant value=" + variant)
        p.send("set-param name=book value=false")
        p.send("set-param name=threads value=1")
        p.send("init")
        ready = p.read_until(lambda l: l.strip() == "ready", 25)
        if not ready:
            raise RuntimeError("scan 初始化超时")
        p.send("pos pos=" + pos)
        p.send("level move-time=%.2f" % move_sec)
        p.send("go think")
        done = p.read_until(lambda l: l.strip().startswith("done"), move_sec + 20)
        if not done:
            raise RuntimeError("scan 超时未返回着法")
        m = re.search(r"move=(\S+)", done)
        mv = m.group(1) if m else ""
        if not mv or mv in ("none", "pass"):
            raise RuntimeError("scan 无合法着法")
        return {"move": mv, "engine": "scan", "variant": variant}
    finally:
        try:
            p.send("quit")
        except Exception:
            pass
        p.kill()


# ---------------------------------------------------------------------------
# Connect4 / Connect6
# ---------------------------------------------------------------------------

def _c4_legal(history):
    heights = [0] * 7
    for c in history:
        if c in range(7):
            heights[c] += 1
    return [c for c in range(7) if heights[c] < 6]


def _c4_fallback(history):
    """轻量快速评估：当完美解算器在早盘超时时，用迭代加深 minimax 选列。"""
    grid = [[0] * 7 for _ in range(6)]
    for i, c in enumerate(history):
        if c not in range(7):
            continue
        for r in range(5, -1, -1):
            if grid[r][c] == 0:
                grid[r][c] = 1 if i % 2 == 0 else 2
                break
    me = 1 if len(history) % 2 == 0 else 2

    def win(p):
        for r in range(6):
            for c in range(7):
                if grid[r][c] != p:
                    continue
                for dr, dc in ((1, 0), (0, 1), (1, 1), (1, -1)):
                    ok = True
                    for k in range(1, 4):
                        rr, cc = r + dr * k, c + dc * k
                        if not (0 <= rr < 6 and 0 <= cc < 7) or grid[rr][cc] != p:
                            ok = False
                            break
                    if ok:
                        return True
        return False

    def drop(c, p):
        for r in range(5, -1, -1):
            if grid[r][c] == 0:
                grid[r][c] = p
                return r
        return -1

    def score(p):
        s = 0
        center = sum(1 for r in range(6) if grid[r][3] == p)
        s += center * 3
        for r in range(6):
            for c in range(4):
                vals = [grid[r][c + k] for k in range(4)]
                s += _window_score(vals, p)
        for c in range(7):
            for r in range(3):
                vals = [grid[r + k][c] for k in range(4)]
                s += _window_score(vals, p)
        for r in range(3):
            for c in range(4):
                s += _window_score([grid[r + k][c + k] for k in range(4)], p)
                s += _window_score([grid[r + k][c + 3 - k] for k in range(4)], p)
        return s

    def _window_score(vals, p):
        o = 3 - p
        mine = vals.count(p)
        theirs = vals.count(o)
        if mine and theirs:
            return 0
        if mine == 3:
            return 50
        if mine == 2:
            return 8
        if theirs == 3:
            return -60
        if theirs == 2:
            return -10
        return 0

    best_col, best_val = _c4_legal(history)[0], -10 ** 9

    def negamax(turn, depth, alpha, beta):
        if win(me):
            return 100000 + depth
        if win(3 - me):
            return -100000 - depth
        legal = [c for c in range(7) if grid[0][c] == 0]
        if not legal or depth == 0:
            return score(me)
        if turn == me:
            val = -10 ** 9
            for c in sorted(legal, key=lambda x: abs(x - 3)):
                r = drop(c, turn)
                val = max(val, negamax(3 - turn, depth - 1, alpha, beta))
                grid[r][c] = 0
                alpha = max(alpha, val)
                if alpha >= beta:
                    break
            return val
        else:
            val = 10 ** 9
            for c in sorted(legal, key=lambda x: abs(x - 3)):
                r = drop(c, turn)
                val = min(val, negamax(3 - turn, depth - 1, alpha, beta))
                grid[r][c] = 0
                beta = min(beta, val)
                if alpha >= beta:
                    break
            return val

    for c in sorted(_c4_legal(history), key=lambda x: abs(x - 3)):
        r = drop(c, me)
        val = negamax(3 - me, 4, -10 ** 9, 10 ** 9)
        grid[r][c] = 0
        if val > best_val:
            best_val = val
            best_col = c
    return best_col


def connect4_move(body):
    raw_hist = body.get("history") or []
    history = []
    for x in raw_hist:
        try:
            c = int(x)
            if 0 <= c <= 6:
                history.append(c)
        except Exception:
            pass
    legal = _c4_legal(history)
    if not legal:
        raise ValueError("棋盘已满")
    solver_error = None
    # 开局前几手完美解算器耗时太久，直接用服务端快速搜索，避免手机等待。
    if len(history) >= 6:
        try:
            seq = "".join(str(c + 1) for c in history)
            cp = subprocess.run(
                [ENGINE_FILES["connect4"], "-w", "-a"],
                cwd=os.path.dirname(ENGINE_FILES["connect4"]),
                input=(seq + "\n").encode(),
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                timeout=3.0,
            )
            text = cp.stdout.decode("utf-8", "replace").strip()
            if text:
                toks = text.split()
                scores = [int(x) for x in toks[-7:]]
                if len(scores) == 7:
                    best = max(legal, key=lambda c: scores[c])
                    return {"ok": True, "column": best, "move": str(best), "engine": "connect4", "solver": True}
        except subprocess.TimeoutExpired:
            solver_error = "solver timeout"
        except Exception as e:
            solver_error = str(e)
    else:
        solver_error = "opening-fast-search"
    best = _c4_fallback(history)
    return {"ok": True, "column": best, "move": str(best), "engine": "connect4", "solver": False, "note": solver_error or "fallback"}


def connect6_move(body):
    ai_black = bool(body.get("aiIsBlack", True))
    blacks = body.get("blackStones") or []
    whites = body.get("whiteStones") or []

    def coord(pair):
        r, c = int(pair[0]), int(pair[1])
        return chr(ord("A") + max(0, min(18, c))) + chr(ord("A") + max(0, min(18, r)))

    script = []
    script.append("new black" if ai_black else "new white")
    script.append("depth 3")
    for r, c in blacks:
        script.append("black " + coord((r, c)))
    for r, c in whites:
        script.append("white " + coord((r, c)))
    script.append("next")
    script.append("quit")
    try:
        cp = subprocess.run(
            [ENGINE_FILES["connect6"]],
            cwd=os.path.dirname(ENGINE_FILES["connect6"]),
            input=("\n".join(script) + "\n").encode(),
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            timeout=15.0,
        )
        text = cp.stdout.decode("utf-8", "replace")
        m = re.search(r"(?m)^move\s+([A-Sa-s]{2,4})\s*$", text)
        if not m:
            raise RuntimeError("cloudict 未返回走法")
        s = m.group(1).upper()
        out = []
        i = 0
        while i + 1 < len(s) and len(out) < 2:
            col = ord(s[i]) - ord("A")
            row = ord(s[i + 1]) - ord("A")
            if 0 <= row < 19 and 0 <= col < 19:
                out.append([row, col])
            i += 2
        if not out:
            raise RuntimeError("cloudict 着法解析失败")
        return {"ok": True, "move": s, "positions": out, "engine": "connect6"}
    except subprocess.TimeoutExpired:
        raise RuntimeError("cloudict 超时")


# ---------------------------------------------------------------------------
# 分发
# ---------------------------------------------------------------------------

def dispatch_move(body):
    engine = str(body.get("engine", "")).strip().lower()
    if not engine:
        raise ValueError("缺少 engine")
    if not os.path.exists(ENGINE_FILES.get(engine, "")):
        raise ValueError("未知引擎或引擎文件不存在: " + engine)
    if engine == "pikafish":
        return pikafish_move(body)
    if engine == "stockfish":
        return stockfish_move(body)
    if engine == "fairy":
        return fairy_move(body)
    if engine == "yaneuraou":
        return yaneuraou_move(body)
    if engine == "rapfi":
        return rapfi_move(body)
    if engine == "edax":
        return edax_move(body)
    if engine == "katago":
        return katago_move(body)
    if engine == "scan":
        return scan_move(body)
    if engine == "connect4":
        return connect4_move(body)
    if engine == "connect6":
        return connect6_move(body)
    raise ValueError("未知引擎: " + engine)


class Handler(BaseHTTPRequestHandler):
    server_version = "ChessBackend/1.0"
    protocol_version = "HTTP/1.1"

    def _send_json(self, code, obj):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(data)

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        if path in ("/api/health", "/health"):
            engines = {}
            for k, v in ENGINE_FILES.items():
                engines[k] = os.path.exists(v)
            mj_eng, mj_err = mahjong_ai.health_info()
            engines.update(mj_eng)
            ddz_eng, ddz_err = ddz_ai.health_info()
            engines.update(ddz_eng)
            mj_err = dict(mj_err)
            mj_err.update(ddz_err)
            self._send_json(200, {
                "ok": True,
                "name": "棋子大杂烩后端推理服务",
                "version": 3,
                "time": int(time.time()),
                "engines": engines,
                "engine_errors": mj_err,
            })
            return
        if path in ("/", "/index.html"):
            html = (
                "<!doctype html><meta charset='utf-8'><title>棋子大杂烩后端</title>"
                "<body style='font-family:sans-serif;max-width:720px;margin:40px auto;line-height:1.7'>"
                "<h2>棋子大杂烩 · 后端推理服务正在运行</h2>"
                "<p>在 App 主界面右上角点击 <b>接入后端</b>，填写本机地址，例如：</p>"
                "<pre style='background:#f3f3f3;padding:12px;border-radius:8px'>http://本机局域网IP:8765</pre>"
                "<p>健康检查：<a href='/api/health'>/api/health</a></p>"
                "<p>支持引擎：Pikafish / Stockfish / Fairy-Stockfish / YaneuraOu / Rapfi / Edax / KataGo / Scan / Connect4 / Connect6 / Mortal / kdens3 / DouZero</p>"
                "</body>"
            ).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(html)
            return
        self._send_json(404, {"ok": False, "error": "not found"})

    def do_POST(self):
        path = self.path.split("?", 1)[0]
        try:
            n = int(self.headers.get("Content-Length", "0"))
            if n > 2 * 1024 * 1024:
                raise ValueError("请求体过大")
            raw = self.rfile.read(n) if n > 0 else b"{}"
            body = json.loads(raw.decode("utf-8"))
        except Exception as e:
            self._send_json(400, {"ok": False, "error": "JSON 解析失败: " + str(e)})
            return
        try:
            if path == "/api/move":
                res = dispatch_move(body)
                res.setdefault("ok", True)
                self._send_json(200, res)
                return
            if path == "/api/state":
                res = fairy_state(body)
                self._send_json(200, res)
                return
            if path == "/api/mahjong/riichi":
                res = mahjong_ai.riichi_action(body)
                res.setdefault("ok", True)
                self._send_json(200, res)
                return
            if path == "/api/mahjong/mcr":
                res = mahjong_ai.mcr_action(body)
                res.setdefault("ok", True)
                self._send_json(200, res)
                return
            if path == "/api/ddz/action":
                res = ddz_ai.ddz_action(body)
                res.setdefault("ok", True)
                self._send_json(200, res)
                return
            self._send_json(404, {"ok": False, "error": "not found"})
        except Exception as e:
            log("ERR %s %s: %s" % (path, body.get("engine", ""), e))
            self._send_json(500, {"ok": False, "error": str(e)})

    def log_message(self, fmt, *args):
        # 只打印错误与关键请求，避免刷屏
        try:
            log("[HTTP] " + (fmt % args))
        except Exception:
            pass


def local_ips():
    ips = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ips.append(s.getsockname()[0])
        s.close()
    except Exception:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            ip = info[4][0]
            if not ip.startswith("127.") and ip not in ips:
                ips.append(ip)
    except Exception:
        pass
    return ips


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8765)
    args = ap.parse_args()
    httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    httpd.daemon_threads = True
    log("棋子大杂烩后端推理服务启动，监听 %s:%d" % (args.host, args.port))
    for ip in local_ips():
        log("App 可填写的后端地址： http://%s:%d" % (ip, args.port))
    log("本机测试： http://127.0.0.1:%d/api/health" % args.port)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        log("正在关闭...")
    finally:
        KATAGO._stop()
        httpd.server_close()


if __name__ == "__main__":
    main()