"""Semantic compilation acceptance. Only run on an isolated demo/init.sql installation."""
import json
import os
import threading
import time
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from uuid import uuid4

from ai import login

tables = {
    'hr.people': ('Person', '人员', 'full_name'),
    'hr.contact': ('Contact', '联系方式', 'email'),
    'hr.departments': ('Department', '部门', 'title'),
    'hr.projects': ('Project', '项目', 'title'),
    'hr.members': ('Participation', '项目参与', ''),
    'hr.employment': ('Employment', '任职记录', 'job'),
}
fields = {
    'person_id': ('personId', '人员编号', 'hr.people'),
    'full_name': ('fullName', '姓名'),
    'dept_id': ('departmentId', '部门编号', 'hr.departments'),
    'project_id': ('projectId', '项目编号', 'hr.projects'),
    'title': ('title', '名称'),
    'code': ('code', '编码'),
    'user_id': ('userId', '用户编号'),
    'email': ('email', '电子邮箱'),
    'job': ('job', '职务'),
    'since': ('startDate', '任职日期'),
    'id': ('id', '任职编号'),
}


def proposal(data):
    path = data['table']
    code, label, title = tables[path]
    cols = []
    for col in data['columns']:
        key = col['column']
        name, text, *targets = fields[key]
        item = dict(column=key, name=name, label=text, description=text+'的业务说明')
        if targets and targets[0] != path:
            item['target'] = targets[0]
            item['link'] = dict(name='to'+name.title(), inverse='from'+name.title(), label='所属'+text[:-2])
        cols.append(item)
    return dict(name=code, label=label, description=label+'的业务信息', title=title,
                mergeInto='hr.people' if path == 'hr.contact' else '', columns=cols,
                association=dict(name='participatesIn', inverse='participants', label='参与项目') if path == 'hr.members' else None)


@contextmanager
def fixture():
    admin = login(os.getenv('OC_ADMIN_USER', 'admin'), os.getenv('OC_ADMIN_PASSWORD', '123456'))
    token = uuid4().hex[:8]
    key = uuid4().hex
    state = dict(chat=[], vectors=[], delay=0, fail='', entered=threading.Event())

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_POST(self):
            assert self.headers['Authorization'] == 'Bearer '+key
            body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
            if self.path == '/v1/embeddings':
                state['vectors'].extend(body['input'])
                rows = [dict(index=i, embedding=[1, 2, i+1]) for i in range(len(body['input']))]
                response = dict(data=rows[::-1])
            else:
                assert self.path == '/v1/chat/completions'
                data = json.loads(body['messages'][1]['content'])
                state['chat'].append(data)
                state['entered'].set()
                time.sleep(state['delay'])
                result = proposal(data)
                if data['table'] == state['fail']:
                    result['columns'] = []
                response = dict(choices=[dict(message=dict(content=json.dumps(result)))])
            payload = json.dumps(dict(response, usage=dict(total_tokens=50))).encode()
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()
            try:
                self.wfile.write(payload)
            except BrokenPipeError:
                pass

    def call(path, data=None, status=200, method=None):
        r = admin.request(method or ('GET' if data is None else 'POST'), path, json=data)
        assert r.status_code == status, (status, r.status_code, path, r.text[:180])
        assert key not in r.text and 'encryptedKey' not in r.text
        return r.json() if r.content else None

    with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server:
        threading.Thread(target=server.serve_forever, daemon=True).start()
        ids = []
        try:
            for kind in ['CHAT', 'EMBEDDING']:
                m = call('models', dict(name=kind+token, modelType=kind, modelName='fixture', apiKey=key,
                                       baseUrl='http://127.0.0.1:%s/v1' % server.server_port,
                                       preferred=False, enabled=True), 201)
                ids.append(m['id'])
            yield call, token, state, dict(tables=list(tables), chat=ids[0], embedding=ids[1],
                                         profiling=True, examples=False, limit=1000, comments=False,
                                         matchExisting=True, merge=True, relations=True, instruction='人事管理')
        finally:
            for m in call('models'):
                if m['id'] in ids:
                    call('models/'+m['id']+'/delete', dict(expectedVersion=m['version']))
            server.shutdown()


def run():
    with fixture() as (call, token, state, opts):
        domain = 'compile-'+token
        base = 'domains/'+domain
        path = base+'/generation/semantic'
        start = path+'?expected=1'
        empty = dict(domain=domain, subtitle='人员与部门', objects=[], links=[])
        call(base+'?expected=0&publish=false', empty, method='PUT')

        def wait(job, expected='DONE'):
            for _ in range(160):
                job = call(path+'/'+job['id'])
                if job['status'] != 'RUNNING':
                    break
                time.sleep(.1)
            s = job['state']
            assert job['status'] == expected, (job['status'], s['failures'], s['stage'])
            return s

        user = 'v'+token
        pwd = uuid4().hex
        call('governance/users', dict(username=user, displayName=user, password=pwd, role='VIEWER', enabled=True))
        viewer = login(user, pwd)
        assert viewer.post(start, json=opts).status_code == viewer.get(path).status_code == 403
        call(start, dict(opts, tables=['hr.unknown']), 400)
        call(start, dict(opts, embedding=opts['chat']), 400)
        call(start, dict(opts, profiling=False, examples=True), 400)
        call(start, dict(opts, limit=1001), 400)
        call(path+'?expected=0', opts, 409)
        assert not state['chat'] and not state['vectors']
        print('PASS access, source scope, model types, privacy defaults, stale domain')

        state['delay'] = 1
        single = dict(opts, tables=['hr.members'], embedding=None, profiling=False, relations=False)
        first = call(start, single)
        assert state['entered'].wait(4)
        item = path+'/'+first['id']
        assert call(item+'/cancel', {})['status'] == 'CANCELLED'
        state['delay'] = 0
        s = wait(call(item+'/retry', {}))
        assert s['plans'][0]['role'] == 'LOGICAL' and not state['vectors'] and not s['stats']
        assert all('comment' not in q and 'profile' not in q['columns'][0] for q in state['chat'])
        logical = call(base+'/generation/preview?expected=1', dict(plans=s['plans']))['preview']['model']['objects'][0]
        assert not logical['sources'] and not any(a['table'] for a in logical['properties'])
        print('PASS cancellation, resume, no-vector fallback and logical object without a key')

        state['chat'].clear()
        state['fail'] = 'hr.projects'
        j = call(start, opts)
        partial = wait(j, 'PARTIAL')
        assert len(partial['terms']) == 5 and list(partial['failures']) == ['hr.projects']
        before = len(state['chat'])
        state['fail'] = ''
        result = wait(call(path+'/'+j['id']+'/retry', {}))
        assert len(state['chat']) == before+1
        assert result['tokens'] > 0 and state['vectors'] and result['matches']['hr.people.dept_id →']
        assert '张三' not in json.dumps([result,state['chat'],state['vectors']], ensure_ascii=False)
        assert all('comment' not in q and 'examples' not in q['columns'][0] for q in state['chat'])
        assert result['stats']['hr.people']['person_id']['distinct']==3
        assert result['stats']['hr.people']['dept_id']['distinct']==2
        assert call(base)['revision']==1 and call(path)[0]['id']==j['id']
        print('PASS profiles, vector candidates, persisted progress, partial failure, retry only failed table')

        plans = result['plans']
        assert {p['role'] for p in plans} == {'OBJECT','EDGE','MERGE','JOIN'}, plans
        assert not result['warnings'] or len(result['warnings'])==1,result['warnings']
        call(base+'/generation/preview?expected=1',dict(plans=plans,semanticJob=first['id']),400)
        preview = call(base+'/generation/preview?expected=1',dict(plans=plans,semanticJob=j['id']))
        m = preview['preview']['model']
        person = next(o for o in m['objects'] if o['name']=='Person')
        assert len(person['sources'])==2 and person['label']=='人员' and person['title']=='fullName'
        assert person['notes']['description']=='人员的业务信息'
        assert next(f for f in person['properties'] if f['name']=='email')['notes']['description']=='电子邮箱的业务说明'
        assert len(m['links'])==5 and len(m['objects'])==4
        assert {l['method'] for l in m['links']}=={'OBJECT_BACKED','FOREIGN_KEY','JOIN_TABLE'}
        draft = call(base+'/generation/draft?expected=1',dict(plans=plans,token=preview['token'],semanticJob=j['id']))
        assert draft['revision']==2 and not draft['published']
        call(base+'?live=true',status=404)
        call(base+'?expected=2&publish=true',draft['model'],method='PUT')
        assert len(call(base+'/objects/Person')['rows'])==4
        assert len(call(base+'/objects/Person/links/participatesIn?id=P1')['rows'])==2
        print('PASS bilingual model, multi-source merge, foreign key, edge, junction, manual publish and traversal')

        again = wait(call(path+'?expected=3',opts))
        assert 'hr.people' in again['matches'] and again['matches']['hr.people.full_name']
        replay = call(base+'/generation/preview?expected=3',dict(plans=again['plans']))
        assert not replay['preview']['changes'],replay['preview']['changes']
        print('PASS semantic matching against existing objects and properties, idempotent replay')

        state['entered'].clear()
        state['delay'] = .6
        stale = call(path+'?expected=3', single)
        assert state['entered'].wait(5)
        call(base+'?expected=3&publish=false', call(base)['model'],method='PUT')
        assert '版本' in wait(stale, 'FAILED')['stage']
        call(path+'/'+stale['id']+'/retry', {},409)
        assert call(base+'?live=true')['revision']==3
        print('PASS concurrent manual edits invalidate the semantic task and prevent stale retries')


if __name__ == '__main__':
    run()
