import json, time
import mahjong_ai

events = [
 {"type":"start_game","names":["A","B","C","D"],"seed":[123,456]},
 {"type":"start_kyoku","bakaze":"E","dora_marker":"5s","kyoku":1,"honba":0,"kyotaku":0,"oya":0,"scores":[25000,25000,25000,25000],"tehais":[["N","3p","W","W","7m","N","S","C","7m","P","8p","2m","5m"],["7p","1p","2m","3m","4m","C","7s","7s","9s","9p","1m","C","1s"],["3s","E","5m","P","5m","F","7p","6m","5s","9p","1s","S","N"],["2p","4s","4p","E","5p","F","3p","1s","8p","6s","8s","7s","5p"]]},
 {"type":"tsumo","actor":0,"pai":"1m"},
]
print('riichi:', json.dumps(mahjong_ai.riichi_action({"seat":0,"events":events}), ensure_ascii=False)[:500])

# MCR winning draw: 清龙手牌 + 自摸, should allow Hu
hand = [0,0,0,1,2,3,4,5,6,7,8,9,9,9]  # 1112345678999 + T1? win_tile=9 removes one 9 -> 111234567899 + T1? let's test fan
body = {"seat_wind":0,"prevalent_wind":0,"action":"draw","hand":hand,"win_tile":9,"packs":[[],[],[],[]],"discards":[[],[],[],[]],"wall_remaining":60}
obs, mask, act = mahjong_ai._build_mcr_obs_and_mask(body)
print('mcr hu legal:', bool(mask[1]), 'play legal:', int(mask[2:36].sum()))
t0=time.time(); res = mahjong_ai.mcr_action(body); print('mcr infer ms', int((time.time()-t0)*1000), res)
print('health', mahjong_ai.health_info())
