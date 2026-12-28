"""Stage 5 acceptance. Run on an isolated instance with demo/init.sql and UTF-8 comments."""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib import request, error, parse
from uuid import uuid4
import json
import os
from session import login

api = os.getenv('OC_TEST_URL', 'http://127.0.0.1:8080') + "/api"
client = login()
anon = request.build_opener(request.ProxyHandler({}))
prefix = 'kg-' + uuid4().hex[:8]
base = '/domains/' + prefix
sources = '/knowledge/sources'


def call(path, data=None, status=200, method=None, http=client):
    req = request.Request(api + path, data=None if data is None else json.dumps(data).encode(),
                          headers={"Content-Type": "application/json"}, method=method)
    try:
        res = http.open(req, timeout=40)
    except error.HTTPError as exc:
        res = exc
    with res:
        body = res.read().decode()
        assert res.status == status, (path, res.status, body[:500])
        return json.loads(body) if body else None


def new(kind):
    return call(sources, dict(kind=kind, name=prefix+kind, domain=prefix, enabled=True))


def source(s):
    return sources + '/' + s['id']


def sync(s, items, force=False):
    run = start(s)
    if items:
        call(run + '/merge', items)
    return call(run + '/finish?force=' + str(force).lower(), {})


def start(s):
    path = source(s) + '/runs'
    return path + '/' + str(call(path + '?expected='+str(s['revision']), {})['runId'])


def find(q='', **params):
    return call('/knowledge/search?' + parse.urlencode(dict(q=q, domain=prefix, limit=500, **params)))['items']


def remove(s):
    call(source(s)+'?expected='+str(s['revision']), method='DELETE')


call('/domains', status=401, http=anon)
call(sources, {}, 403, http=anon)
call('/session', dict(username='admin', password='invalid-test-password'), 401)
model = json.loads((Path(__file__).resolve().parents[1]/'fronted/src/example.json').read_text(encoding='utf8'))
model['domain'] = prefix
model = call(base+'?expected=0&publish=true', model, method='PUT')['model']
md = new('MARKDOWN')
md.update(baseUrl='https://example.org/rules', name='人力资源制度')
md = call(source(md), md, method='PUT')
call(source(md), dict(md, revision=1), 409, method='PUT')
disabled = call(source(md), dict(md, enabled=False), method='PUT')
call(source(md)+'/runs?expected=3', {}, 400)
md = call(source(md), dict(disabled, enabled=True), method='PUT')
temp = new('API')
remove(temp)
assert not any(s['id']==temp['id'] for s in call(sources))
print('PASS S5-01 source CRUD, login, concurrency, disable')
files = [dict(name='hr.md', text='# 人力资源\n## 在岗人员统计口径\n按照 `hr.people` 编号去重。\n## 任职次数\n按 hr.employment 编号统计。')]
items = call(source(md)+'/preview', files)
assert len(items)==2 and items[0]['tables']==['hr.people']
assert not find(type='SNIPPET')
assert sync(md,items)['created']==2
print('PASS S5-02 Markdown')
csv = new('CSV_GLOSSARY')
rows = call(source(csv)+'/preview', [dict(name='dict.csv', text='term,definition,synonyms,tables\n员工,"正式,人员",职员;雇员,hr.people')])
assert rows[0]['body']=='正式,人员' and rows[0]['synonyms']==['职员','雇员']
assert sync(csv,rows)['created']==1
assert len(find('雇员', source=csv['id']))==1
print('PASS S5-03 CSV')
pg = new('POSTGRES_METADATA')
notes = call(source(pg)+'/preview', [])
assert any(i['externalId']=='table/hr.employment' for i in notes)
assert any(i['column']=='since' and i['tables']==['hr.employment'] for i in notes)
assert sync(pg, notes)['created']==len(notes)
print('PASS S5-04 PG comments')
assert sync(md,items)['unchanged']==2
print('PASS S5-05 unchanged')
items[0].update(body='仅统计主表在岗人员',updated='2026-01-02T00:00:00Z')
r = sync(md,items)
assert (r['unchanged'], r['replaced'])==(1,1)
print('PASS S5-06 incremental')
older = dict(items[0], updated='2026-01-01T00:00:00Z', body='不应写入')
assert sync(md,[older,items[1]])['stale']==1 and not find('不应写入')
print('PASS S5-07 stale')
push = new('API')
bulk = [dict(externalId=str(i),title='业务'+str(i),body='数据规范') for i in range(100)]
assert sync(push,bulk)['created']==100
r=sync(push,bulk[:10])
assert r['state']=='FAILED_SAFE' and r['pendingDrop']==90 and len(find(source=push['id']))==100
assert sync(push,bulk[:10],True)['dropped']==90
print('PASS S5-08 fail-safe and confirmed rerun')
assert sync(push,[],True)['state']=='FAILED_SAFE'
call(source(md)+'/preview', [dict(name='empty.md',text='')],400)
call(source(csv)+'/preview', [dict(name='bad.csv',text='bad')],400)
r=sync(push,[dict(bulk[0],body='')])
assert r['state']=='FAILED' and len(call('/knowledge/runs/'+r['id']+'/errors'))==1
assert len(find(source=push['id']))==10
print('PASS S5-09 empty or failed sync')
with ThreadPoolExecutor(2) as pool:
    a,b=sorted(pool.map(start,[push,push]),key=lambda x:int(x.split('/')[-1]))
call(a+'/merge',bulk,409)
call(a+'/finish',{},409)
with ThreadPoolExecutor(2) as pool:
    results=list(pool.map(lambda batch:call(b+'/merge',batch),[bulk[:5],bulk[5:10]]))
assert call(b+'/finish',{})['unchanged']==10
call(b+'/merge',bulk,409)
print('PASS S5-10 concurrent runs and merge')
hit=find('在岗人员',source=md['id'])[0]
path='/knowledge/snippets/'+hit['id']+'/promote'
doc=call(path,dict(domain=prefix))
assert not call(base+'/pages?live=true')
page=call(base+'/pages')[0]['page']
page['notes']['body']='人工审核口径'
call(base+'/pages?expected=1&publish=true',page,method='PUT')
print('PASS S5-11 promote draft then publish')
items[0].update(body='新文档口径',updated='2026-01-03T00:00:00Z')
sync(md,items)
assert call(base+'/pages?live=true')[0]['page']['notes']['body']=='人工审核口径'
print('PASS S5-12 human edits protected')
origins='/knowledge/origins/'+doc['target']
snap=call(origins)[0]['snapshot']
assert snap['body']=='仅统计主表在岗人员' and snap['url'].endswith('hr.md')
print('PASS S5-13 lineage')
assert [i['type'] for i in find('在岗人员统计口径')]==['DEFAULT','SNIPPET']
call('/tags',dict(asset='hr',key=prefix,value='测试'),method='PUT')
assert any(i['type']=='COLUMN' for i in find('full_name'))
print('PASS S5-14 unified search')
assert find('在岗人员',type='DEFAULT')[0]['title']=='在岗人员统计口径'
print('PASS S5-15 Chinese substring')
assert len(find(type='SNIPPET',table='hr.people',schema='hr'))>=2
assert any(i['type']=='CLASS' for i in find(table='hr.people'))
person=model['objects'][0]
for rev,target in enumerate([person,person['properties'][0],model['links'][0]],1):
    path='/knowledge/snippets/'+find('在岗人员',source=md['id'])[0]['id']+'/promote'
    call(path,dict(domain=prefix,target=target['id'],expected=rev))
    assert call(origins.replace(doc['target'],target['id']))[0]['revision']==rev+1
assert call(base+'?live=true')['revision']==1
assert '新文档口径' in call(base)['model']['objects'][0]['notes']['body']
print('PASS S5-16 assets and typed drafts')
for s in (md,csv,pg,push):
    remove(s)
assert call(origins)[0]['snapshot']==snap and not find(source=md['id'])
call(base+'/pages/'+doc['target']+'?expected=2',method='DELETE')
call('/tags?asset=hr&key='+prefix, method='DELETE')
call(base+'?expected=4&force=true',method='DELETE')
print('PASS cleanup and snapshots after source deletion')
