# -*- coding: utf-8 -*-
"""斗地主 DouZero (ONNX) 后端推理。

直接复用 DouZero 官方 GameEnv / get_obs 做状态与合法动作计算，
再用导出的 ONNX 权重（ADP 为主，WP 兜底）给所有合法动作打分。
App 只需要发送：地主座位、三家初始手牌、底牌、从地主第一手开始的完整动作历史。
后端用官方 GameEnv 重放历史，保证与训练时的特征、动作编码完全一致。
"""
import os
import sys
import threading

import numpy as np
import onnxruntime as ort

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DOUZERO_SRC = os.path.join(BASE_DIR, "third_party", "douzero")
if DOUZERO_SRC not in sys.path:
    sys.path.insert(0, DOUZERO_SRC)

from douzero.env.game import GameEnv  # noqa: E402
from douzero.env.env import get_obs, DummyAgent  # noqa: E402

MODELS_DIR = os.path.join(BASE_DIR, "models", "douzero")
POSITIONS = ("landlord", "landlord_up", "landlord_down")
OBJ_ORDER = ("douzero_ADP", "douzero_WP")  # ADP 主模型，WP 备用/集成

# App 牌号 -> DouZero 牌号
# App: 3..14 普通牌, 15=2, 16=小王, 17=大王
# DouZero: 3..14 普通牌, 17=2, 20=小王, 30=大王
APP_TO_DZ = {r: r for r in range(3, 15)}
APP_TO_DZ.update({15: 17, 16: 20, 17: 30})
DZ_TO_APP = {v: k for k, v in APP_TO_DZ.items()}


def _to_dz(cards):
    out = []
    for c in cards:
        c = int(c)
        if c not in APP_TO_DZ:
            raise ValueError("非法牌号: %s" % c)
        out.append(APP_TO_DZ[c])
    return sorted(out)


def _to_app(cards):
    return sorted(DZ_TO_APP[int(c)] for c in cards)


def _model_path(obj_name, position):
    return os.path.join(MODELS_DIR, obj_name, position + ".onnx")


class _Engine:
    def __init__(self):
        self.lock = threading.Lock()
        self.sessions = {}  # (obj_name, position) -> InferenceSession
        self.load_errors = {}
        self.loaded = False

    def _ensure_loaded(self):
        if self.loaded:
            return
        with self.lock:
            if self.loaded:
                return
            so = ort.SessionOptions()
            so.intra_op_num_threads = 2
            so.inter_op_num_threads = 1
            so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
            for obj_name in OBJ_ORDER:
                for pos in POSITIONS:
                    path = _model_path(obj_name, pos)
                    key = (obj_name, pos)
                    if not os.path.exists(path):
                        self.load_errors[key] = "模型不存在: " + path
                        continue
                    try:
                        self.sessions[key] = ort.InferenceSession(
                            path, sess_options=so, providers=["CPUExecutionProvider"]
                        )
                    except Exception as e:  # noqa: BLE001
                        self.load_errors[key] = str(e)
            self.loaded = True

    def available(self):
        self._ensure_loaded()
        ok = any((obj, pos) in self.sessions for obj in OBJ_ORDER for pos in POSITIONS)
        return ok

    def health(self):
        self._ensure_loaded()
        missing = []
        for obj_name in OBJ_ORDER:
            for pos in POSITIONS:
                if (obj_name, pos) not in self.sessions:
                    missing.append("%s/%s: %s" % (obj_name, pos, self.load_errors.get((obj_name, pos), "未加载")))
        return bool(self.sessions), ("; ".join(missing) if missing else "")

    def evaluate(self, position, obs):
        """对 obs 中所有合法动作打分，返回按分值从高到低的动作下标列表。"""
        self._ensure_loaded()
        n = len(obs["legal_actions"])
        if n <= 1:
            return list(range(n))
        x = np.asarray(obs["x_batch"], dtype=np.float32)
        z = np.asarray(obs["z_batch"], dtype=np.float32)
        value_sets = []
        for obj_name in OBJ_ORDER:
            sess = self.sessions.get((obj_name, position))
            if sess is None:
                continue
            try:
                vals = sess.run(["values"], {"z": z, "x": x})[0].reshape(-1)
                value_sets.append(np.asarray(vals, dtype=np.float32))
            except Exception:  # noqa: BLE001
                # 单个模型推理失败时尝试下一个
                continue
        if not value_sets:
            return None
        # ADP 与 WP 的值尺度不同（ADP 会按炸弹翻倍），不能直接平均；
        # 每个模型各自归一化后等权融合，稳定选点。
        merged = np.zeros(n, dtype=np.float32)
        for vals in value_sets:
            if n > 1 and float(vals.max() - vals.min()) > 1e-9:
                merged += (vals - vals.mean()) / (vals.std() + 1e-9)
            else:
                merged += vals
        return list(np.argsort(-merged))


_ENGINE = _Engine()


def health_info():
    ok, err = _ENGINE.health()
    return {"ddz_douzero": ok}, {"ddz_douzero": err}


def _position_for_seat(landlord_seat, seat):
    if seat == landlord_seat:
        return "landlord"
    if seat == (landlord_seat + 1) % 3:
        return "landlord_down"
    if seat == (landlord_seat + 2) % 3:
        return "landlord_up"
    raise ValueError("seat 非 0..2")


def _build_env(body):
    landlord = int(body["landlord_seat"])
    seat = int(body["seat"])
    if landlord not in (0, 1, 2) or seat not in (0, 1, 2):
        raise ValueError("座位号必须是 0/1/2")
    initial = body.get("initial_hands")
    bottom = body.get("bottom")
    history = body.get("history") or []
    if not isinstance(initial, list) or len(initial) != 3:
        raise ValueError("initial_hands 必须是三家初始手牌")
    if not isinstance(bottom, list) or len(bottom) != 3:
        raise ValueError("bottom 必须是 3 张底牌")

    players = {pos: DummyAgent(pos) for pos in POSITIONS}
    env = GameEnv(players)
    landlord_20 = list(initial[landlord]) + list(bottom)
    data = {
        "landlord": _to_dz(landlord_20),
        "landlord_down": _to_dz(initial[(landlord + 1) % 3]),
        "landlord_up": _to_dz(initial[(landlord + 2) % 3]),
        "three_landlord_cards": _to_dz(bottom),
    }
    if len(data["landlord"]) != 20:
        raise ValueError("地主手牌+底牌必须是 20 张，实际 %d" % len(data["landlord"]))
    if len(data["landlord_down"]) != 17 or len(data["landlord_up"]) != 17:
        raise ValueError("农民初始手牌必须是 17 张")
    env.card_play_init(data)

    for step, raw_action in enumerate(history):
        if env.game_over:
            raise ValueError("历史动作已让对局结束，不能再行动")
        action = _to_dz(raw_action) if raw_action else []
        acting = env.acting_player_position
        legal = env.game_infoset.legal_actions
        if action not in legal:
            raise ValueError(
                "历史第 %d 步动作 %s 不在 DouZero 合法动作内（当前行动方 %s）"
                % (step + 1, raw_action, acting)
            )
        env.players[acting].set_action(action)
        env.step()

    if env.game_over:
        raise ValueError("对局已结束")
    expected = _position_for_seat(landlord, seat)
    if env.acting_player_position != expected:
        raise ValueError(
            "座位与历史不匹配：期望 %s 行动，实际 %s 行动"
            % (expected, env.acting_player_position)
        )
    return env


def ddz_action(body):
    """输入一局斗地主状态，返回 DouZero 推荐动作。

    请求：
      { seat, landlord_seat, initial_hands:[[17],[17],[17]], bottom:[3], history:[[...], [], ...] }
    返回：
      { ok, position, action:[App牌号...], actions:[[...]...], score, engine }
    """
    env = _build_env(body)
    infoset = env.game_infoset
    legal = infoset.legal_actions
    position = infoset.player_position
    obs = get_obs(infoset)
    order = _ENGINE.evaluate(position, obs)
    if not order:
        return {"ok": False, "error": "DouZero 模型未加载或推理失败"}
    # 按价值从高到低返回前若干个动作，App 端会按本地规则再校验；
    # 通常第一个就是最优动作。
    ranked = []
    for idx in order[:12]:
        a = legal[int(idx)]
        ranked.append({"cards": _to_app(a) if a else [], "value": None})
    # 附上主模型原始分值，便于排查（读取顺序可能含 ADP+WP 融合，这里仅给排名）
    if obs.get("legal_actions") is None:
        return {"ok": False, "error": "无法获取合法动作"}
    primary = ranked[0]["cards"]
    return {
        "ok": True,
        "engine": "DouZero ONNX (ADP+WP)",
        "position": position,
        "legal_count": len(legal),
        "action": primary,
        "actions": [r["cards"] for r in ranked],
    }