# -*- coding: utf-8 -*-
import time, numpy as np
import ddz_ai
from ddz_ai import _to_app, _to_dz, POSITIONS
from douzero.env.game import GameEnv
from douzero.env.env import DummyAgent, deck

np.random.seed(42)
np.random.shuffle(deck)
L20 = sorted(deck[:20]); down = sorted(deck[20:37]); up = sorted(deck[37:54]); bottom = sorted(deck[17:20])
tmp = list(L20)
for c in bottom: tmp.remove(c)
init_L = tmp  # 17 cards
# app seats: 0=landlord, 1=landlord_down, 2=landlord_up
init_app = [_to_app(init_L), _to_app(down), _to_app(up)]
bottom_app = _to_app(bottom)
players = {p: DummyAgent(p) for p in POSITIONS}
env = GameEnv(players)
env.card_play_init({'landlord': L20, 'landlord_down': down, 'landlord_up': up, 'three_landlord_cards': bottom})
pos_to_seat = {'landlord': 0, 'landlord_down': 1, 'landlord_up': 2}
history = []
steps = 0
t0 = time.time()
while not env.game_over and steps < 60:
    info = env.game_infoset
    pos = info.player_position
    seat = pos_to_seat[pos]
    if steps < 14 or steps % 5 == 0:
        body = {'seat': seat, 'landlord_seat': 0, 'initial_hands': init_app, 'bottom': bottom_app, 'history': history}
        st = time.time()
        res = ddz_ai.ddz_action(body)
        dt = (time.time() - st) * 1000
        assert res.get('ok'), res
        top = _to_dz(res['action']) if res['action'] else []
        assert top in info.legal_actions, (res['action'], len(info.legal_actions))
        print('step %2d pos=%-13s legal=%2d -> %-20s %.0fms' % (steps, pos, len(info.legal_actions), str(res['action']), dt))
    # random legal playout
    act = info.legal_actions[np.random.randint(len(info.legal_actions))]
    players[pos].set_action(act)
    history.append(_to_app(act) if act else [])
    env.step()
    steps += 1
print('done steps=%d game_over=%s total=%.2fs' % (steps, env.game_over, time.time()-t0))
print('health:', ddz_ai.health_info())
