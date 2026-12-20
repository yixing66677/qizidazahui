import json, mahjong_ai
exec(open('test_mortal_flow.py',encoding='utf-8').read().split('r2=')[0])
base2=base+[{"type":"dahai","actor":1,"pai":"9m","tsumogiri":True}]
base3=base2+[{"type":"tsumo","actor":2,"pai":"4p"}]
r3=mahjong_ai.riichi_action({"seat":2,"events":base3})
print('seat2 after draw:', r3.get('type'), (r3.get('reply') or {}).get('pai'))
