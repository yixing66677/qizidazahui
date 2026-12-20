# -*- coding: utf-8 -*-
"""日本立直麻将（Mortal）与国标麻将（IJCAI-2026 kdens3）后端起手推理。

两个模型都不需要 PyTorch：
- 立直麻将：mortal.onnx + Mortal 的 libriichi（编译后的 CPython 扩展）做 mjai 状态/动作编码
- 国标麻将：HuggingFace 上 IJCAI-2026 冠军 kdens3（3 个 fp16 npz，纯 NumPy 前向）
"""
import json
import os
import sys
import threading
import time

import numpy as np

ROOT = os.path.dirname(os.path.abspath(__file__))
MCR_DIR = os.path.join(ROOT, "models", "mcr_champion")
MORTAL_MODEL = os.path.join(ROOT, "models", "mortal", "mortal.onnx")

TILE_NAMES = (
    [f"W{i}" for i in range(1, 10)]
    + [f"T{i}" for i in range(1, 10)]
    + [f"B{i}" for i in range(1, 10)]
    + [f"F{i}" for i in range(1, 5)]
    + [f"J{i}" for i in range(1, 4)]
)
CODE2IDX = {c: i for i, c in enumerate(TILE_NAMES)}

# 与 MCR champion FeatureAgent 完全一致的常量
OBS_SIZE = 38
ACT_SIZE = 235
OFF_WIND = 0
OFF_PREVALENT = 1
OFF_HAND = 2
OFF_DISCARD = 6
OFF_MELD = 22
ACT_PASS = 0
ACT_HU = 1
ACT_PLAY = 2
ACT_CHI = 36
ACT_PENG = 99
ACT_GANG = 133
ACT_ANGANG = 167
ACT_BUGANG = 201

_mcr_lock = threading.Lock()
_mcr_ens = None
_mcr_ready = False

_mortal_lock = threading.Lock()
_mortal_engine = None
_mortal_error = None


# ---------------------------------------------------------------------------
# 日本立直麻将：Mortal v3 ONNX + libriichi
# ---------------------------------------------------------------------------
class _MortalOnnxEngine:
    engine_type = "mortal"
    name = "mortal"
    is_oracle = False
    version = 3
    enable_quick_eval = True
    enable_rule_based_agari_guard = True

    def __init__(self, model_path):
        import onnxruntime as ort

        so = ort.SessionOptions()
        so.intra_op_num_threads = 4
        so.inter_op_num_threads = 1
        so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_ALL
        self.sess = ort.InferenceSession(
            model_path, sess_options=so, providers=["CPUExecutionProvider"]
        )
        self.calls = 0

    def react_batch(self, obs, masks, invisible_obs):
        obs = np.stack(obs, axis=0).astype(np.float32)
        masks = np.stack(masks, axis=0).astype(bool)
        with _mortal_lock:
            q = self.sess.run(None, {"obs": obs, "mask": masks})[0]
        self.calls += 1
        actions = q.argmax(-1).tolist()
        return actions, q.tolist(), masks.tolist(), [True] * len(actions)


def _get_mortal():
    global _mortal_engine, _mortal_error
    if _mortal_engine is not None:
        return _mortal_engine
    try:
        import libriichi  # noqa: F401

        if not os.path.exists(MORTAL_MODEL):
            raise FileNotFoundError("缺少 mortal.onnx: " + MORTAL_MODEL)
        _mortal_engine = _MortalOnnxEngine(MORTAL_MODEL)
        _mortal_error = None
        return _mortal_engine
    except Exception as e:
        _mortal_error = str(e)
        raise


def riichi_action(body):
    """events 为 mjai 事件数组；最后一个事件触发 AI 决策（Bot.react 的 can_act 仅最后为 true）。"""
    events = body.get("events")
    if not isinstance(events, list) or not events:
        raise ValueError("events 不能为空")
    seat = int(body.get("seat", 0))
    if seat not in (0, 1, 2, 3):
        raise ValueError("seat 必为 0..3")
    import libriichi

    eng = _get_mortal()
    bot = libriichi.mjai.Bot(eng, seat)
    reply = None
    for i, ev in enumerate(events):
        last = i == len(events) - 1
        line = ev if isinstance(ev, str) else json.dumps(ev, ensure_ascii=False)
        r = bot.react(line, can_act=last)
        if last:
            reply = r
    if reply is None:
        return {
            "ok": True,
            "action": None,
            "reply": None,
            "engine": "Mortal v3 · mortal3-b40c192 (ONNX)",
        }
    obj = json.loads(reply)
    return {
        "ok": True,
        "action": obj,
        "type": obj.get("type"),
        "reply": obj,
        "engine": "Mortal v3 · mortal3-b40c192 (ONNX)",
    }


# ---------------------------------------------------------------------------
# 国标麻将：IJCAI-2026 冠军 kdens3（3×KD 学生平均概率）
# ---------------------------------------------------------------------------
def _get_mcr_ens():
    global _mcr_ens, _mcr_ready
    if _mcr_ready:
        return _mcr_ens
    with _mcr_lock:
        if _mcr_ready:
            return _mcr_ens
        if MCR_DIR not in sys.path:
            sys.path.insert(0, MCR_DIR)
        from numpy_resfused import NumpyResFused

        paths = [
            os.path.join(MCR_DIR, "kdens_s0_fp16.npz"),
            os.path.join(MCR_DIR, "kdens_s1_fp16.npz"),
            os.path.join(MCR_DIR, "kdens_s2_fp16.npz"),
        ]
        for p in paths:
            if not os.path.exists(p):
                raise FileNotFoundError("缺少国标权重: " + p)
        _mcr_ens = [NumpyResFused(p) for p in paths]
        _mcr_ready = True
        return _mcr_ens


def _mcr_available():
    try:
        import MahjongGB  # noqa: F401
    except Exception as e:
        return False, "MahjongGB 不可用: " + str(e)
    for i in range(3):
        p = os.path.join(MCR_DIR, f"kdens_s{i}_fp16.npz")
        if not os.path.exists(p):
            return False, "缺少 " + p
    try:
        import libriichi  # noqa: F401
    except Exception:
        pass
    return True, ""


def _fan_calc(pack, hand_codes, win_code, is_self_drawn, is4th, is_about_kong,
              is_wall_last, seat_wind, prevalent_wind):
    from MahjongGB import MahjongFanCalculator

    try:
        fans = MahjongFanCalculator(
            pack=tuple(pack),
            hand=tuple(hand_codes),
            winTile=win_code,
            flowerCount=0,
            isSelfDrawn=bool(is_self_drawn),
            is4thTile=bool(is4th),
            isAboutKong=bool(is_about_kong),
            isWallLast=bool(is_wall_last),
            seatWind=int(seat_wind),
            prevalentWind=int(prevalent_wind),
            verbose=True,
        )
        total = sum(v * c for v, c, _cn, _en in fans)
        return total, fans
    except Exception:
        return 0, []


def _pack_code(pack, owner_abs, seat_wind):
    """把 App/后端通用副露对象转为 PyMahjongGB 的 (type, code, offer)。"""
    ptype = str(pack.get("type", "")).upper()
    if ptype not in ("CHI", "PENG", "GANG"):
        raise ValueError("未知副露类型: " + ptype)
    tile = int(pack.get("tile", -1))
    if not (0 <= tile < 34):
        raise ValueError("副露 tile 越界")
    concealed = bool(pack.get("concealed", False))
    if concealed and ptype == "GANG":
        offer = 0
    else:
        if "offer" in pack and pack["offer"] is not None:
            offer = int(pack["offer"])
        elif "from_seat" in pack and pack["from_seat"] is not None:
            offer = (owner_abs - int(pack["from_seat"])) % 4
        else:
            offer = 1
        offer = offer % 4
        if offer == 0:
            offer = 1  # 明副露不能是 0（0 表示暗手）
    return ptype, TILE_NAMES[tile], offer


def _hand_counts(tiles):
    c = [0] * 34
    for t in tiles:
        t = int(t)
        if 0 <= t < 34:
            c[t] += 1
    return c


def _pack_tiles_for_obs(pack, owner_rel):
    ptype = str(pack.get("type", "")).upper()
    tile = int(pack.get("tile", -1))
    if not (0 <= tile < 34):
        return []
    concealed = bool(pack.get("concealed", False))
    if ptype == "CHI":
        suit = tile // 9
        rank = tile % 9
        tiles = []
        for r in (rank - 1, rank, rank + 1):
            if 0 <= r < 9:
                tiles.append(suit * 9 + r)
        return tiles
    if ptype == "PENG":
        return [tile, tile, tile]
    if ptype == "GANG":
        if concealed and owner_rel != 0:
            return []
        return [tile, tile, tile, tile]
    return []


def _build_mcr_obs_and_mask(body):
    seat_wind = int(body.get("seat_wind", 0)) % 4
    prevalent_wind = int(body.get("prevalent_wind", 0)) % 4
    hand = [int(t) for t in body.get("hand", [])]
    win_tile = int(body.get("win_tile", -1))
    action = str(body.get("action", "draw")).lower()
    is_self_drawn = bool(body.get("is_self_drawn", action == "draw"))
    wall_remaining = int(body.get("wall_remaining", 70))
    wall_last = bool(body.get("wall_last", wall_remaining <= 0))
    after_kong = bool(body.get("after_kong", False))
    last_discard = int(body.get("last_discard", -1))
    last_discarder = int(body.get("last_discarder", -1))

    packs_by_player = body.get("packs", [[], [], [], []])
    discards_by_player = body.get("discards", [[], [], [], []])
    if len(packs_by_player) != 4 or len(discards_by_player) != 4:
        raise ValueError("packs/discards 需要按 4 个座位给数组")

    obs = np.zeros((OBS_SIZE, 36), dtype=np.float32)
    obs[OFF_WIND, 27 + seat_wind] = 1.0
    obs[OFF_PREVALENT, 27 + prevalent_wind] = 1.0

    # 手牌通道 2..5
    hc = _hand_counts(hand)
    for t, c in enumerate(hc):
        for k in range(min(c, 4)):
            obs[OFF_HAND + k, t] = 1.0

    # 弃牌 + 副露（按相对座位 p = (abs - seat_wind) % 4）
    for p in range(4):
        abs_seat = (seat_wind + p) % 4
        dc = _hand_counts(discards_by_player[abs_seat])
        for t, c in enumerate(dc):
            for k in range(min(c, 4)):
                obs[OFF_DISCARD + 4 * p + k, t] = 1.0
        meld_tiles = []
        for pk in packs_by_player[abs_seat]:
            meld_tiles.extend(_pack_tiles_for_obs(pk, p))
        mc = _hand_counts(meld_tiles)
        for t, c in enumerate(mc):
            for k in range(min(c, 4)):
                obs[OFF_MELD + 4 * p + k, t] = 1.0

    self_packs = packs_by_player[seat_wind]
    mask = np.zeros(ACT_SIZE, dtype=np.float32)

    def fan_check(hand_without_win, win_idx, self_drawn):
        codes = [TILE_NAMES[t] for t in hand_without_win if 0 <= t < 34]
        if not (0 <= win_idx < 34):
            return 0, []
        pack_tuple = []
        for pk in self_packs:
            ptype, code, offer = _pack_code(pk, seat_wind, seat_wind)
            pack_tuple.append((ptype, code, offer))
        # 和绝张：其他 3 张都可见（明副露+弃牌，不计自己手牌）
        shown = _hand_counts(
            [t for arr in discards_by_player for t in arr]
            + [
                t
                for i, arr in enumerate(packs_by_player)
                for pk in arr
                for t in _pack_tiles_for_obs(pk, (i - seat_wind) % 4)
                if not bool(pk.get("concealed", False))
            ]
        )
        if self_drawn:
            # 自己的手牌中不含 win_idx 的那张以外，另外 3 张需全部可见
            others = shown[win_idx] + max(0, hand_without_win.count(win_idx))
            is4th = others >= 3
        else:
            others = shown[win_idx] - 1  # 弃牌里的这张和牌张本身不算“已见三张”
            is4th = others >= 3
        return _fan_calc(
            pack_tuple, codes, TILE_NAMES[win_idx], self_drawn, is4th,
            after_kong, wall_last, seat_wind, prevalent_wind,
        )

    if action == "draw":
        # hand 含刚摸到的牌；win_tile 默认取最后一张（App 会显式传入）
        if not (0 <= win_tile < 34):
            raise ValueError("draw 动作需要 win_tile")
        h13 = list(hand)
        if win_tile in h13:
            h13.remove(win_tile)
        total, _fans = fan_check(h13, win_tile, True)
        if total >= 8:
            mask[ACT_HU] = 1.0
        for t in sorted(set(hand)):
            if 0 <= t < 34:
                mask[ACT_PLAY + t] = 1.0
        # 暗杠
        if not wall_last and wall_remaining > 0:
            for t, c in enumerate(hc):
                if c >= 4:
                    mask[ACT_ANGANG + t] = 1.0
            for pk in self_packs:
                if str(pk.get("type", "")).upper() == "PENG":
                    t = int(pk.get("tile", -1))
                    if 0 <= t < 34 and hc[t] >= 1 and wall_remaining > 0:
                        mask[ACT_BUGANG + t] = 1.0
    elif action == "after_meld":
        for t in sorted(set(hand)):
            if 0 <= t < 34:
                mask[ACT_PLAY + t] = 1.0
    elif action == "discard":
        if not (0 <= last_discard < 34):
            raise ValueError("discard 动作需要 last_discard")
        total, _fans = fan_check(hand, last_discard, False)
        if total >= 8:
            mask[ACT_HU] = 1.0
        if wall_remaining > 0 and not wall_last:
            if hc[last_discard] >= 2:
                mask[ACT_PENG + last_discard] = 1.0
            if hc[last_discard] >= 3:
                mask[ACT_GANG + last_discard] = 1.0
        p = (last_discarder + 4 - seat_wind) % 4 if 0 <= last_discarder < 4 else -1
        if p == 3 and last_discard < 27:
            suit = last_discard // 9
            num = last_discard % 9  # 0..8
            # 与 FeatureAgent 相同的 63 个吃动作编码
            for i in range(-2, 3):
                pass
            def has(s, r):
                return 0 <= r < 9 and hc[s * 9 + r] > 0
            if num >= 2 and has(suit, num - 2) and has(suit, num - 1):
                # num 为顺子最高张；中间张 rank = num-1 (1-based num)；k = num-2? FeatureAgent: (num1based-3)
                k = (num + 1) - 3
                mask[ACT_CHI + suit * 21 + k * 3 + 2] = 1.0
            if num >= 1 and num <= 7 and has(suit, num - 1) and has(suit, num + 1):
                k = (num + 1) - 2
                mask[ACT_CHI + suit * 21 + k * 3 + 1] = 1.0
            if num <= 6 and has(suit, num + 1) and has(suit, num + 2):
                k = (num + 1) - 1
                mask[ACT_CHI + suit * 21 + k * 3 + 0] = 1.0
        mask[ACT_PASS] = 1.0
    else:
        raise ValueError("未知 action: " + action)

    return obs.reshape((OBS_SIZE, 4, 9)).copy(), mask, action


def _decode_mcr_action(a):
    a = int(a)
    if a == ACT_PASS:
        return {"type": "pass"}
    if a == ACT_HU:
        return {"type": "hu"}
    if ACT_PLAY <= a < ACT_CHI:
        return {"type": "play", "tile": a - ACT_PLAY, "tile_code": TILE_NAMES[a - ACT_PLAY]}
    if ACT_CHI <= a < ACT_PENG:
        rel = a - ACT_CHI
        pos = rel % 3
        t = rel // 3
        suit = t // 7
        k = t % 7  # 0..6
        mid_rank = k + 2  # 2..8 (1-based)
        base = suit * 9
        if pos == 2:
            claimed = base + mid_rank  # mid+1 (0-based rank = mid_rank)
            consumed = [base + mid_rank - 2, base + mid_rank - 1]
        elif pos == 1:
            claimed = base + mid_rank - 1
            consumed = [base + mid_rank - 2, base + mid_rank]
        else:
            claimed = base + mid_rank - 2
            consumed = [base + mid_rank - 1, base + mid_rank]
        return {
            "type": "chi",
            "suit": suit,
            "middle": base + mid_rank - 1,
            "claimed": claimed,
            "consumed": consumed,
            "tiles": sorted([claimed] + consumed),
        }
    if ACT_PENG <= a < ACT_GANG:
        idx = a - ACT_PENG
        return {"type": "peng", "tile": idx, "tile_code": TILE_NAMES[idx]}
    if ACT_GANG <= a < ACT_ANGANG:
        idx = a - ACT_GANG
        return {"type": "gang", "tile": idx, "tile_code": TILE_NAMES[idx]}
    if ACT_ANGANG <= a < ACT_BUGANG:
        idx = a - ACT_ANGANG
        return {"type": "angang", "tile": idx, "tile_code": TILE_NAMES[idx]}
    idx = a - ACT_BUGANG
    return {"type": "bugang", "tile": idx, "tile_code": TILE_NAMES[idx]}


def mcr_action(body):
    obs, mask, action = _build_mcr_obs_and_mask(body)
    legal = np.where(mask > 0)[0]
    if len(legal) == 0:
        raise ValueError("当前局面没有可执行动作（请检查手牌/动作类型）")
    ens = _get_mcr_ens()
    t0 = time.time()
    with _mcr_lock:
        acc = None
        m = mask.astype(np.float32)
        for mdl in ens:
            lg = mdl.logits(obs, mask)
            lg = np.where(m > 0, lg, -1e30)
            lg = lg - lg.max()
            p = np.exp(lg) * (m > 0)
            s = p.sum()
            p = p / s if s > 0 else (m / max(1.0, m.sum()))
            acc = p if acc is None else acc + p
        avg = acc / len(ens)
        best = int(np.argmax(avg))
        if mask[best] <= 0:
            best = int(legal[0])
    out = _decode_mcr_action(best)
    out.update({
        "ok": True,
        "action": best,
        "engine": "IJCAI-2026 MCR kdens3 (3×KD, NumPy)",
        "legal_actions": int(len(legal)),
        "elapsed_ms": int((time.time() - t0) * 1000),
    })
    return out


def health_info():
    mcr_ok, mcr_err = _mcr_available()
    mortal_ok = os.path.exists(MORTAL_MODEL)
    try:
        import libriichi  # noqa: F401
        riichi_ok = mortal_ok
        riichi_err = "" if riichi_ok else "缺少 mortal.onnx"
    except Exception as e:
        riichi_ok = False
        riichi_err = "libriichi 不可用: " + str(e)
    return {
        "mortal": riichi_ok,
        "mcr_kdens3": mcr_ok,
    }, {"mortal": riichi_err, "mcr_kdens3": mcr_err}