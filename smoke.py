import datetime as dt, json, os, uuid, urllib.request, urllib.error, concurrent.futures
client=urllib.request.build_opener(urllib.request.ProxyHandler({}))
BASE=os.environ.get('AWORDLATER_BASE_URL','http://127.0.0.1:8080').rstrip('/')
def api(path,token='',body=None,method='POST',status=200):
    req=urllib.request.Request(BASE+'/v1/'+path,
        None if body is None else json.dumps(body).encode(),
        {'Content-Type':'application/json','Authorization':'Bearer '+token},method=method)
    try: res=client.open(req,timeout=10)
    except urllib.error.HTTPError as ex: res=ex
    data=res.read()
    assert res.status==status,(path,res.status,data)
    return json.loads(data) if data else None

user=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC')
a=api('register',body=user,status=201)['token']
api('register',body=user,status=409)
api('login',body=user)
b=api('register',body=dict(user,email='x'+user['email']),status=201)['token']
api('words',method='GET',status=401)
word=dict(word='Eventually',meanings=['Sonunda','Nihayetinde'],synonyms=['Ultimately'])
api('words',a,dict(word,meanings=[]),status=400)
entry=api('words',a,word,status=201)
path='words/'+entry['id']
api(path,b,word,'PUT',404)
api(path,b,None,'DELETE',404)
assert api('words',b,method='GET')==[]
api(path,a,word,'PUT')
api(path,a,None,'DELETE',204)
def add(i):
    try: api('words',a,dict(word,word=str(i)),status=201)
    except AssertionError as e:
        if e.args[0][1]!=429: raise
with concurrent.futures.ThreadPoolExecutor(5) as pool: list(pool.map(add,range(14)))
assert len(api('words',a,method='GET'))==9
assert api('me',a,method='GET')['used']['additions']==10
start=dt.datetime.now(dt.timezone.utc)+dt.timedelta(minutes=2)
if start.hour==23: start+=dt.timedelta(hours=1)
plan=dict(start=start.isoformat(),minutes=12,count=10)
key='plans/'+str(uuid.uuid4())
events=api(key,a,plan,'PUT')
assert len(events)==10 and len({x['wordId'] for x in events[:9]})==9
assert events==api(key,a,plan,'PUT')
api(key,a,dict(plan,count=3),'PUT',409)
api('plans/'+str(uuid.uuid4()),a,plan,'PUT',429)
api('logout',a,status=204)
api('me',a,method='GET',status=401)
print('PASS: auth, isolation, validation, CRUD, concurrent quotas, plan replay, shuffle, logout')
