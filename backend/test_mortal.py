# -*- coding: utf-8 -*-
import json, os, sys
import numpy as np
import onnxruntime as ort
import libriichi
Bot = libriichi.mjai.Bot

class OnnxMortal:
    engine_type = 'mortal'
    name = 'mortal'
    is_oracle = False
    version = 3
    enable_quick_eval = True
    enable_rule_based_agari_guard = True
    def __init__(self, model_path):
        so = ort.SessionOptions()
        so.intra_op_num_threads = 4
        so.inter_op_num_threads = 1
        self.sess = ort.InferenceSession(model_path, sess_options=so, providers=['CPUExecutionProvider'])
        self.n = 0
    def react_batch(self, obs, masks, invisible_obs):
        obs = np.stack(obs, axis=0).astype(np.float32)
        masks = np.stack(masks, axis=0).astype(bool)
        q = self.sess.run(None, {'obs': obs, 'mask': masks})[0]
        actions = q.argmax(-1).tolist()
        self.n += 1
        return actions, q.tolist(), masks.tolist(), [True] * len(actions)

model = os.path.join(os.path.dirname(__file__), 'models', 'mortal', 'mortal.onnx')
eng = OnnxMortal(model)
bot = Bot(eng, 0)
events = [
 {"type":"start_game","names":["Equim","Mortal","akochan","NoName"],"seed":[123,456]},
 {"type":"start_kyoku","bakaze":"E","dora_marker":"5s","kyoku":1,"honba":0,"kyotaku":0,"oya":0,"scores":[25000,25000,25000,25000],"tehais":[["N","3p","W","W","7m","N","S","C","7m","P","8p","2m","5m"],["7p","1p","2m","3m","4m","C","7s","7s","9s","9p","1m","C","1s"],["3s","E","5m","P","5m","F","7p","6m","5s","9p","1s","S","N"],["2p","4s","4p","E","5p","F","3p","1s","8p","6s","8s","7s","5p"]]},
 {"type":"tsumo","actor":0,"pai":"1m"},
]
for e in events:
    r = bot.react(json.dumps(e, ensure_ascii=False))
    print(e['type'], '->', r)
print('inference calls', eng.n)