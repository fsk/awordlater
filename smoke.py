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

def gone(path, method='GET'):
    req=urllib.request.Request(BASE+path, method=method)
    try: res=client.open(req,timeout=10)
    except urllib.error.HTTPError as ex: res=ex
    assert res.status in (401,403,404,405),(path,res.status)

user=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC',
          installationId=str(uuid.uuid4()),displayName='Smoke',platform='IOS')
registered=api('register',body=user,status=201)
a=registered['token']
api('register',body=user,status=409)
api('login',body=dict(email=user['email'],password=user['password'],installationId=user['installationId'],
                     deviceCredential=registered['deviceCredential'],displayName='Smoke',platform='IOS'))
other=dict(user,email='x'+user['email'],installationId=str(uuid.uuid4()))
b=api('register',body=other,status=201)['token']
api('register',body=dict(email=user['email'],password=user['password'],zone='UTC'),status=400)
gone('/v2/register','POST')
gone('/v2/words')
devices=api('me/devices',a,method='GET')
assert len(devices)==1 and devices[0]['current'] is True
api('words',method='GET',status=401)
word=dict(word='Eventually',sourceLanguage='en',targetLanguage='tr',
          meanings=[dict(meaning='Sonunda'),dict(meaning='Nihayetinde')])
api('words',a,dict(word,meanings=[]),status=400)
api('words',a,dict(word='Eventually',meanings=['Sonunda']),status=400)
entry=api('words',a,word,status=201)
path='words/'+entry['id']
api(path,b,word,'PUT',404)
api(path,b,None,'DELETE',404)
assert api('words',b,method='GET')['items']==[]
api(path,a,word,'PUT')
api(path,a,None,'DELETE',204)
def add(i):
    try: api('words',a,dict(word,word=str(i)),status=201)
    except AssertionError as e:
        if e.args[0][1]!=429: raise
with concurrent.futures.ThreadPoolExecutor(5) as pool: list(pool.map(add,range(14)))
assert len(api('words',a,method='GET')['items'])==9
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
vword=dict(word='abandon',sourceLanguage='en',targetLanguage='tr',
            meanings=[dict(meaning='terk etmek',sourceSynonyms=['leave'],targetSynonyms=['bırakmak'],
                           sourceAntonyms=[],targetAntonyms=[],examples=[dict(sentence='They abandoned it.',translation='Onu terk ettiler.')])])
created=api('words',a,vword,status=429)
quota_user=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC',
                installationId=str(uuid.uuid4()),displayName='Smoke vocab',platform='IOS')
vocab=api('register',body=quota_user,status=201)
c=vocab['token']
created=api('words',c,vword,status=201)
dup=api('words',c,dict(vword,word='Abandon'),status=409)
assert dup['code']=='WORD_ALREADY_EXISTS' and dup['wordId']==created['id']
api('words/'+created['id'],c,method='DELETE',status=204)
assert api('words',c,method='GET')['items']==[]
assert len(api('words/recycle-bin',c,method='GET')['items'])==1
api('words/'+created['id']+'/restore',c,body={},status=200)
api('words/'+created['id'],c,method='DELETE',status=204)
api('words/'+created['id']+'/permanent',c,method='DELETE',status=204)
api('logout',a,status=204)
api('me',a,method='GET',status=401)
api('ai/dictionary/complete', c, dict(word='abandon', sourceLanguage='en', targetLanguage='tr'), status=403)
learn=dict(email=str(uuid.uuid4())+'@example.org',password=str(uuid.uuid4()),zone='UTC',
           installationId=str(uuid.uuid4()),displayName='Smoke learn',platform='IOS')
d=api('register',body=learn,status=201)['token']
api('learning/flashcards/next',d,dict(requestId=str(uuid.uuid4()),mode='RANDOM'))
empty=api('learning/flashcards/next',d,dict(requestId=str(uuid.uuid4()),mode='RANDOM'))
assert empty['status']=='EMPTY' and empty['reason']=='NO_VOCABULARY'
created=api('words',d,vword,status=201)
card=api('learning/flashcards/next',d,dict(requestId=str(uuid.uuid4()),mode='RANDOM'))
assert card['status']=='DELIVERED' and card['word']=='abandon'
assessed=api('learning/flashcards/'+card['interactionId']+'/assessment',d,dict(result='REMEMBERED'))
assert assessed['rememberedCount']==1 and assessed['learned'] is False
api('words/'+created['id']+'/learned',d,dict(learned=True),'PUT')
assert api('words?learned=true',d,method='GET')['items'][0]['learned'] is True
api('words/'+created['id']+'/learned',d,dict(learned=False),'PUT')
assert api('learning/progress',d,method='GET')['remainingStudy']==1
assert len(api('learning/history',d,method='GET')['items'])==1
api('learning/flashcards/next',d,dict(requestId=str(uuid.uuid4()),mode='SPACED_REPETITION'),status=403)
print('PASS: auth, devices, isolation, validation, CRUD, vocabulary, recycle, concurrent quotas, plan replay, learning, logout')
