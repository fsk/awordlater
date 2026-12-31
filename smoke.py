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

def v2(path,token='',body=None,method='POST',status=200):
    req=urllib.request.Request(BASE+'/v2/'+path,
        None if body is None else json.dumps(body).encode(),
        {'Content-Type':'application/json','Authorization':'Bearer '+token},method=method)
    try: res=client.open(req,timeout=10)
    except urllib.error.HTTPError as ex: res=ex
    data=res.read()
    assert res.status==status,(path,res.status,data)
    return json.loads(data) if data else None

user=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC',
          installationId=str(uuid.uuid4()),displayName='Smoke',platform='IOS')
registered=v2('register',body=user,status=201)
a=registered['token']
v2('register',body=user,status=409)
v2('login',body=dict(email=user['email'],password=user['password'],installationId=user['installationId'],
                     deviceCredential=registered['deviceCredential'],displayName='Smoke',platform='IOS'))
other=dict(user,email='x'+user['email'],installationId=str(uuid.uuid4()))
b=v2('register',body=other,status=201)['token']
api('register',body=dict(email=user['email'],password=user['password'],zone='UTC'),status=400)
devices=api('me/devices',a,method='GET')
assert len(devices)==1 and devices[0]['current'] is True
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
v2word=dict(word='abandon',sourceLanguage='en',targetLanguage='tr',
            meanings=[dict(meaning='terk etmek',sourceSynonyms=['leave'],targetSynonyms=['bırakmak'],
                           sourceAntonyms=[],targetAntonyms=[],examples=[dict(sentence='They abandoned it.',translation='Onu terk ettiler.')])])
created=v2('words',a,v2word,status=429)
# Daily addition quota is already exhausted; recycle coverage uses a fresh account.
quota_user=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC',
                installationId=str(uuid.uuid4()),displayName='Smoke vocab',platform='IOS')
vocab=v2('register',body=quota_user,status=201)
c=vocab['token']
created=v2('words',c,v2word,status=201)
dup=v2('words',c,dict(v2word,word='Abandon'),status=409)
assert dup['code']=='WORD_ALREADY_EXISTS' and dup['wordId']==created['id']
v2('words/'+created['id'],c,method='DELETE',status=204)
assert v2('words',c,method='GET')['items']==[]
assert len(v2('words/recycle-bin',c,method='GET')['items'])==1
v2('words/'+created['id']+'/restore',c,body={},status=200)
v2('words/'+created['id'],c,method='DELETE',status=204)
v2('words/'+created['id']+'/permanent',c,method='DELETE',status=204)
api('logout',a,status=204)
api('me',a,method='GET',status=401)
print('PASS: auth, devices, isolation, validation, CRUD, v2 vocabulary, recycle, concurrent quotas, plan replay, shuffle, logout')
