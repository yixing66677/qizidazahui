import numpy as np, ddz_ai
from ddz_ai import _to_app, _to_dz, POSITIONS
from douzero.env.game import GameEnv
from douzero.env.env import DummyAgent, deck

for game_i in range(2):
    np.random.seed(100 + game_i); np.random.shuffle(deck)
    L20 = sorted(deck[:20]); down = sorted(deck[20:37]); up = sorted(deck[37:54]); bottom = sorted(deck[17:20])
    tmp = list(L20)
    for c in bottom: tmp.remove(c)
    init_app = [_to_app(tmp), _to_app(down), _to_app(up)]
    bottom_app = _to_app(bottom)
    players = {p: DummyAgent(p) for p in POSITIONS}
    env = GameEnv(players)
    env.card_play_init({'landlord': L20, 'landlord_down': down, 'landlord_up': up, 'three_landlord_cards': bottom})
    pos_to_seat = {'landlord': 0, 'landlord_down': 1, 'landlord_up': 2}
    history = []
    steps = 0
    while not env.game_over and steps < 300:
        pos = env.acting_player_position
        seat = pos_to_seat[pos]
        res = ddz_ai.ddz_action({'seat': seat, 'landlord_seat': 0, 'initial_hands': init_app, 'bottom': bottom_app, 'history': history})
        assert res.get('ok'), res
        act = _to_dz(res['action']) if res['action'] else []
        assert act in env.game_infoset.legal_actions, (steps, res['action'])
        players[pos].set_action(act)
        history.append(res['action'])
        env.step(); steps += 1
    print('game %d: steps=%d winner=%s' % (game_i + 1, steps, env.get_winner()))
