"""Exercise a running demo-profile server using only Python 3 standard libraries."""
from concurrent.futures import ThreadPoolExecutor
from copy import deepcopy
import json
import os
from pathlib import Path
from urllib import request, error, parse
from uuid import uuid4

client = request.build_opener(request.ProxyHandler({}))
model = json.loads((Path(__file__).resolve().parents[1] /
                    'fronted/src/example.json').read_text(encoding='utf-8'))
model['domain'] = 'verify-' + uuid4().hex[:10]
root = os.getenv('OC_TEST_URL','http://127.0.0.1:8080') + '/api'
base = root + '/domains/' + model['domain']


def call(path='', data=None, status=200):
    req = request.Request(base + path, method='GET' if data is None else 'PUT',
                          headers={'Content-Type': 'application/json'},
                          data=None if data is None else json.dumps(data).encode())
    try:
        resp = client.open(req, timeout=30)
    except error.HTTPError as e:
        resp = e
    with resp:
        body = resp.read().decode()
        assert resp.status == status, (path, resp.status, body)
        return json.loads(body)


def rows(path):
    return call('/objects/' + path)['rows']


assert call('?expected=0', model)['revision'] == 1
call('?live=true', status=404)
call('/export.ttl', status=404)
assert call('?expected=1&publish=true', model)['revision'] == 2
call('?expected=1', model, 409)
assert any(hit['name']=='姓名' for hit in call('/search?q=full_name'))
people = rows('Person')
assert len(people) == 4 and people[0]['email'] == 'zhang@example.org'
assert people[2]['email'] is None and people[3]['name'] is None
assert rows('Person?limit=1&offset=1') == [people[1]]
assert rows('Person?property=personId&value=P1') == [people[0]]
assert not rows('Person?property=personId&value=P1%27%20OR%20true--')
assert rows('Person/links/department?id=P1')[0]['code'] == 'D1'
assert len(rows('Department/links/employees?id=D1')) == 2
assert len(rows('Person/links/projects?id=P1')) == 2
assert len(rows('Project/links/members?id=J2')) == 2
edges = rows('Person/links/jobHistory?id=P1')
assert [r['$edge']['id'] for r in edges] == ['E1', 'E2']
assert len(rows('Department/links/previousEmployees?id=D1')) == 2
call('/objects/Person/links/members?id=P1', status=400)
call('/objects/Person?property=unknown&value=1', status=400)
call('/objects/Person?limit=9999', status=400)
for key, value in [('column', 'missing'), ('table', 'pg_catalog.pg_roles'), ('type', 'DATE')]:
    bad = deepcopy(model)
    bad['objects'][0]['properties'][0][key] = value
    call('?expected=2&publish=true', bad, 400)
bad = deepcopy(model)
bad['links'][-1]['targetLink'] = 'employee'
call('?expected=2&publish=true', bad, 400)
assert len(call('/history')) == 2
draft = deepcopy(model)
draft['objects'][0]['properties'][0]['label'] = '新版姓名'
assert call('?expected=2', draft)['revision'] == 3
assert call('?live=true')['revision'] == 2
with client.open(base + '/export.ttl', timeout=30) as resp:
    assert resp.headers.get_content_type() == 'text/turtle'
    assert model['domain'] + '-v2.ttl' in resp.headers['Content-Disposition']
    ttl = resp.read().decode('utf-8')
    assert '新版姓名' not in ttl and '姓名' in ttl and 'oc:revision 2' in ttl
    assert ttl.count(' a owl:Class') == 4 and ttl.count(' a owl:ObjectProperty') == 5
    assert 'hr.contact/columns/email>' in ttl and 'oc:backingClass' in ttl
assert call('?expected=3&publish=true', draft)['revision'] == 4
assert any(hit['name']=='新版姓名' for hit in call('/search?q=full_name'))
original = call('?revision=2')['model']
assert call('?expected=4&publish=true', original)['revision'] == 5
assert rows('Person') == people and call('?live=true')['model'] == original
assert any(hit['name']=='姓名' for hit in call('/search?q=full_name'))
def race(_):
    try:
        call('?expected=5', original)
        return 200
    except AssertionError as exc:
        if exc.args[0][1] == 409:
            return 409
        raise


with ThreadPoolExecutor(2) as pool:
    assert sorted(pool.map(race, range(2))) == [200, 409]
assert call()['revision'] == 6 and call('?live=true')['revision'] == 5
# Only change tags owned by this random test domain.
def assets():
    with client.open(root+'/assets',timeout=20) as resp:
        return {a['table']:a['domains'] for a in json.load(resp)}


tag = {'asset':'hr','key':model['domain'],'value':'demo'}
with client.open(request.Request(root+'/tags',method='PUT',headers={'Content-Type':'application/json'},
                  data=json.dumps(tag).encode()),timeout=20) as resp:
    assert json.load(resp) == tag
assert model['domain'] in assets()['hr.people']
with client.open(request.Request(root+'/tags?'+parse.urlencode({'asset':'hr','key':model['domain']}),
                  method='DELETE'),timeout=20) as resp:
    assert json.load(resp)['deleted']
assert model['domain'] not in assets()['hr.people']
print('PASS', model['domain'], 'draft, publish, conflict, MDO, filters, links, validation, rollback')
