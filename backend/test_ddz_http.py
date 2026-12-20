import json, urllib.request
body={"seat":0,"landlord_seat":0,"initial_hands":[[3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,17,17],[3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10,11],[12,12,13,13,14,14,15,15,16,3,4,5,6,7,8,9,10]],"bottom":[17,17,16],"history":[]}
# 上面这个示例手牌不一定是合法54张组合，但重放只看地主的20张与另两家17张合法性；先调用看返回
req=urllib.request.Request("http://127.0.0.1:8765/api/ddz/action", data=json.dumps(body).encode(), headers={"Content-Type":"application/json"})
try:
    print(urllib.request.urlopen(req, timeout=15).read().decode())
except Exception as e:
    print("ERR", e, getattr(e,'read',lambda:b'')().decode(errors='ignore'))
