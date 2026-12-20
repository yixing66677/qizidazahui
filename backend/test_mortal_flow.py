import json, mahjong_ai
base=[
 {"type":"start_game","names":["A","B","C","D"],"seed":[123,456]},
 {"type":"start_kyoku","bakaze":"E","dora_marker":"5s","kyoku":1,"honba":0,"kyotaku":0,"oya":0,"scores":[25000,25000,25000,25000],"tehais":[["N","3p","W","W","7m","N","S","C","7m","P","8p","2m","5m"],["7p","1p","2m","3m","4m","C","7s","7s","9s","9p","1m","C","1s"],["3s","E","5m","P","5m","F","7p","6m","5s","9p","1s","S","N"],["2p","4s","4p","E","5p","F","3p","1s","8p","6s","8s","7s","5p"]]},
 {"type":"tsumo","actor":0,"pai":"1m"},
 {"type":"dahai","actor":0,"pai":"1m","tsumogiri":True},
 {"type":"tsumo","actor":1,"pai":"9m"},
]
r=mahjong_ai.riichi_action({"seat":1,"events":base})
print('seat1 after draw:', r.get('type'), r.get('reply',{}).get('pai'), r.get('engine'))
base2=base+[{"type":"dahai","actor":1,"pai":"9m","tsumogiri":True}]
r2=mahjong_ai.riichi_action({"seat":2,"events":base2})
print('seat2 after seat1 discard:', r2.get('type'), r2.get('reply',{}).get('type'))
base3=base2+[{"type":"tsumo","actor":2,"pai":"4p"}]
r3=mahjong_ai.riichi_action({"seat":2,"events":base3})
print('seat2 after draw:', r3.get('type'), r3.get('reply',{}).get('pai'))
