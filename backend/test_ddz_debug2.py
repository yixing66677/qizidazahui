import numpy as np, ddz_ai
ddz_ai.health_info()
from douzero.env.game import GameEnv
from douzero.env.env import DummyAgent, get_obs, deck
np.random.seed(42); np.random.shuffle(deck)
L20 = sorted(deck[:20]); down = sorted(deck[20:37]); up = sorted(deck[37:54]); bottom = sorted(deck[17:20])
players = {p: DummyAgent(p) for p in ddz_ai.POSITIONS}
env = GameEnv(players); env.card_play_init({'landlord': L20, 'landlord_down': down, 'landlord_up': up, 'three_landlord_cards': bottom})
obs = get_obs(env.game_infoset)
sess = ddz_ai._ENGINE.sessions[('douzero_ADP','landlord')]
print('outputs:', [(o.name,o.shape) for o in sess.get_outputs()])
try:
    vals = sess.run(['values'], {'z': np.asarray(obs['z_batch'], dtype=np.float32), 'x': np.asarray(obs['x_batch'], dtype=np.float32)})[0].reshape(-1)
    print('vals ok', vals.shape)
except Exception as e:
    import traceback; traceback.print_exc()
print('order', ddz_ai._ENGINE.evaluate('landlord', obs))

