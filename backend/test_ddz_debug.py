import numpy as np, ddz_ai
print(ddz_ai.health_info())
eng = ddz_ai._ENGINE
print('sessions', list(eng.sessions.keys()))
print('errors', eng.load_errors)
from douzero.env.game import GameEnv
from douzero.env.env import DummyAgent, get_obs, deck
np.random.seed(42); np.random.shuffle(deck)
L20 = sorted(deck[:20]); down = sorted(deck[20:37]); up = sorted(deck[37:54]); bottom = sorted(deck[17:20])
players = {p: DummyAgent(p) for p in ddz_ai.POSITIONS}
env = GameEnv(players); env.card_play_init({'landlord': L20, 'landlord_down': down, 'landlord_up': up, 'three_landlord_cards': bottom})
obs = get_obs(env.game_infoset)
print('pos', obs['position'], 'n', len(obs['legal_actions']), 'x', obs['x_batch'].shape, 'z', obs['z_batch'].shape)
sess = eng.sessions[('douzero_ADP','landlord')]
print([(i.name,i.shape) for i in sess.get_inputs()])
try:
    out = sess.run(None, {'z': np.asarray(obs['z_batch'], dtype=np.float32), 'x': np.asarray(obs['x_batch'], dtype=np.float32)})
    print('out', out[0].shape, out[0][:5])
except Exception as e:
    import traceback; traceback.print_exc()
